package com.oneread.speech

import android.content.Context
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.VoiceGender
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Native Android System TextToSpeech backend reusing a single persistent [TextToSpeech] instance
 * across sentences, paragraphs, chapters, and previews until explicit shutdown or engine change.
 */
class AndroidSystemTtsBackend(
    private val appContext: Context
) : SystemTtsBackend {

    override val isSupportedOnPlatform: Boolean = true

    private val lifecycleMutex = Mutex()
    private val audioManager: AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var activeEnginePackage: String? = null

    @Volatile
    private var activeEngineName: String? = null

    @Volatile
    private var activeVoice: SystemTtsVoiceInfo? = null

    @Volatile
    private var callbackRef: SystemTtsCallback? = null

    @Volatile
    private var speechRate: Float = 1.0f

    @Volatile
    private var speechPitch: Float = 1.0f

    @Volatile
    private var streamMode: AudioOutputStreamMode = AudioOutputStreamMode.MEDIA

    @Volatile
    private var handleAudioFocus: Boolean = true

    @Volatile
    private var lastStreamType: Int = AudioManager.STREAM_MUSIC

    @Volatile
    private var audioFocusGranted: Boolean = false

    private var activeFocusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                audioFocusGranted = false
                callbackRef?.onAudioFocusLost(transientPause = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                callbackRef?.onAudioFocusLost(transientPause = true)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                audioFocusGranted = true
            }
        }
    }

    override val isInitialized: Boolean
        get() = initialized && tts != null

    override val currentEnginePackage: String?
        get() = activeEnginePackage

    override val currentEngineName: String?
        get() = activeEngineName

    override val currentVoice: SystemTtsVoiceInfo?
        get() = activeVoice

    override val supportsRangeCallbacks: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

    override fun setCallback(callback: SystemTtsCallback?) {
        callbackRef = callback
    }

    override suspend fun initialize(
        preferredEnginePackage: String?,
        preferredVoiceId: String?,
        preferredLocaleTag: String?
    ): SystemTtsInitResult = lifecycleMutex.withLock {
        initializeLocked(
            preferredEnginePackage = preferredEnginePackage,
            preferredVoiceId = preferredVoiceId,
            preferredLocaleTag = preferredLocaleTag,
            forceReinit = false
        )
    }

    override suspend fun refreshEnginesAndVoices(
        preferredEnginePackage: String?
    ): SystemTtsInitResult = lifecycleMutex.withLock {
        val forceReinit = preferredEnginePackage != null &&
            preferredEnginePackage.isNotBlank() &&
            preferredEnginePackage != activeEnginePackage
        initializeLocked(
            preferredEnginePackage = preferredEnginePackage ?: activeEnginePackage,
            preferredVoiceId = activeVoice?.id,
            preferredLocaleTag = activeVoice?.localeTag,
            forceReinit = forceReinit
        )
    }

    override suspend fun selectVoice(
        enginePackage: String?,
        voiceId: String?,
        preferredLocaleTag: String?
    ): Result<SystemTtsVoiceInfo> = lifecycleMutex.withLock {
        val requestedEngine = enginePackage?.takeIf { it.isNotBlank() }
        val initRes = if (!isInitialized || (requestedEngine != null && requestedEngine != activeEnginePackage)) {
            initializeLocked(
                preferredEnginePackage = requestedEngine ?: activeEnginePackage,
                preferredVoiceId = voiceId,
                preferredLocaleTag = preferredLocaleTag,
                forceReinit = requestedEngine != null && requestedEngine != activeEnginePackage
            )
        } else {
            val engine = tts ?: return@withLock Result.failure(IllegalStateException("Android TextToSpeech is unavailable."))
            val engines = discoverEnginesSafe(engine)
            val engineLabel = resolveEngineLabel(engine, engines, activeEnginePackage)
            val voices = discoverVoicesSafe(engine, activeEnginePackage.orEmpty(), engineLabel)
            val resolved = SystemTtsVoicePrioritizer.pickPreferredVoice(
                voices = voices,
                preferredVoiceId = voiceId,
                preferredLocaleTag = preferredLocaleTag,
                fallbackLanguage = "en"
            )
            if (resolved != null) {
                applyVoiceToEngine(engine, resolved)
                activeVoice = resolved
                SystemTtsInitResult(
                    success = true,
                    initDurationMs = 0L,
                    enginePackage = activeEnginePackage,
                    engineName = activeEngineName,
                    resolvedVoice = resolved,
                    engines = engines,
                    voices = voices,
                    supportsRangeCallbacks = supportsRangeCallbacks
                )
            } else {
                SystemTtsInitResult(
                    success = false,
                    initDurationMs = 0L,
                    enginePackage = activeEnginePackage,
                    engineName = activeEngineName,
                    engines = engines,
                    voices = voices,
                    supportsRangeCallbacks = supportsRangeCallbacks,
                    errorMessage = "No compatible voice found on ${activeEngineName ?: "System TTS"}."
                )
            }
        }

        val v = initRes.resolvedVoice
        if (initRes.success && v != null) {
            Result.success(v)
        } else {
            Result.failure(
                IllegalStateException(
                    initRes.errorMessage ?: "Selected Android System TTS engine or voice is unavailable."
                )
            )
        }
    }

    private suspend fun initializeLocked(
        preferredEnginePackage: String?,
        preferredVoiceId: String?,
        preferredLocaleTag: String?,
        forceReinit: Boolean
    ): SystemTtsInitResult {
        val existing = tts
        val normalizedReqEngine = preferredEnginePackage?.takeIf { it.isNotBlank() }
        if (!forceReinit && existing != null && initialized &&
            (normalizedReqEngine == null || normalizedReqEngine == activeEnginePackage)
        ) {
            val engines = discoverEnginesSafe(existing)
            val enginePkg = activeEnginePackage ?: existing.defaultEngine
            val engineName = resolveEngineLabel(existing, engines, enginePkg)
            val voices = discoverVoicesSafe(existing, enginePkg.orEmpty(), engineName)
            val targetVoice = SystemTtsVoicePrioritizer.pickPreferredVoice(
                voices = voices,
                preferredVoiceId = preferredVoiceId ?: activeVoice?.id,
                preferredLocaleTag = preferredLocaleTag ?: activeVoice?.localeTag,
                fallbackLanguage = "en"
            )
            if (targetVoice != null) {
                applyVoiceToEngine(existing, targetVoice)
                activeVoice = targetVoice
            }
            return SystemTtsInitResult(
                success = true,
                initDurationMs = 0L,
                enginePackage = enginePkg,
                engineName = engineName,
                resolvedVoice = targetVoice ?: activeVoice,
                engines = engines,
                voices = voices,
                supportsRangeCallbacks = supportsRangeCallbacks
            )
        }

        // Shutdown previous engine only when initializing for the first time, recovering, or changing engine package
        shutdownInternalLocked()

        val initStartNano = TtsPipelineDiagnostics.nowNano()
        val deferredStatus = CompletableDeferred<Int>()
        var createdEngine: TextToSpeech? = null

        val status = withContext(Dispatchers.Main.immediate) {
            val initListener = TextToSpeech.OnInitListener { statusCode ->
                if (!deferredStatus.isCompleted) {
                    deferredStatus.complete(statusCode)
                }
            }
            createdEngine = if (normalizedReqEngine != null) {
                TextToSpeech(appContext, initListener, normalizedReqEngine)
            } else {
                TextToSpeech(appContext, initListener)
            }
            withTimeoutOrNull(8_000L) {
                deferredStatus.await()
            } ?: TextToSpeech.ERROR
        }

        val initDurationMs = TtsPipelineDiagnostics.sinceNanoMs(initStartNano)
        val engine = createdEngine
        if (status != TextToSpeech.SUCCESS || engine == null) {
            runCatching { engine?.shutdown() }
            tts = null
            initialized = false
            return SystemTtsInitResult(
                success = false,
                initDurationMs = initDurationMs,
                enginePackage = normalizedReqEngine,
                engineName = normalizedReqEngine,
                supportsRangeCallbacks = supportsRangeCallbacks,
                errorMessage = "Android TextToSpeech initialization failed (status=$status, engine=${normalizedReqEngine ?: "default"})."
            )
        }

        tts = engine
        initialized = true
        val engines = discoverEnginesSafe(engine)
        val resolvedPkg = normalizedReqEngine ?: engine.defaultEngine ?: engines.firstOrNull { it.isSystemDefault }?.packageName
        val resolvedEngineName = resolveEngineLabel(engine, engines, resolvedPkg)
        activeEnginePackage = resolvedPkg
        activeEngineName = resolvedEngineName

        attachProgressListener(engine)
        applyAudioAttributesToEngine(engine, streamMode)
        runCatching { engine.setSpeechRate(speechRate) }
        runCatching { engine.setPitch(speechPitch) }

        val voices = discoverVoicesSafe(engine, resolvedPkg.orEmpty(), resolvedEngineName)
        val targetVoice = SystemTtsVoicePrioritizer.pickPreferredVoice(
            voices = voices,
            preferredVoiceId = preferredVoiceId,
            preferredLocaleTag = preferredLocaleTag,
            fallbackLanguage = "en"
        )
        if (targetVoice != null) {
            applyVoiceToEngine(engine, targetVoice)
            activeVoice = targetVoice
        }

        return SystemTtsInitResult(
            success = true,
            initDurationMs = initDurationMs,
            enginePackage = resolvedPkg,
            engineName = resolvedEngineName,
            resolvedVoice = targetVoice,
            engines = engines,
            voices = voices,
            supportsRangeCallbacks = supportsRangeCallbacks
        )
    }

    private fun attachProgressListener(engine: TextToSpeech) {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                val id = utteranceId ?: return
                callbackRef?.onStart(id, TtsPipelineDiagnostics.monotonicMs())
            }

            override fun onDone(utteranceId: String?) {
                val id = utteranceId ?: return
                callbackRef?.onDone(id, TtsPipelineDiagnostics.monotonicMs())
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val id = utteranceId ?: return
                callbackRef?.onError(id, null, "Android TextToSpeech synthesis error", TtsPipelineDiagnostics.monotonicMs())
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                val id = utteranceId ?: return
                val msg = describeTtsError(errorCode)
                if (errorCode == TextToSpeech.ERROR_SERVICE) {
                    initialized = false
                    callbackRef?.onEngineDisconnected(msg)
                }
                callbackRef?.onError(id, errorCode, msg, TtsPipelineDiagnostics.monotonicMs())
            }

            override fun onStop(utteranceId: String?, interrupted: Boolean) {
                val id = utteranceId ?: return
                callbackRef?.onStop(id, interrupted, TtsPipelineDiagnostics.monotonicMs())
            }

            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                val id = utteranceId ?: return
                callbackRef?.onRangeStart(id, start, end, frame, TtsPipelineDiagnostics.monotonicMs())
            }
        })
    }

    private fun discoverEnginesSafe(engine: TextToSpeech): List<SystemTtsEngineInfo> {
        val defaultPkg = runCatching { engine.defaultEngine }.getOrNull()
        val raw = runCatching { engine.engines }.getOrDefault(emptyList())
        return raw.map { info ->
            SystemTtsEngineInfo(
                packageName = info.name.orEmpty(),
                displayName = info.label?.takeIf { it.isNotBlank() } ?: info.name.orEmpty(),
                isSystemDefault = info.name == defaultPkg
            )
        }.sortedWith(
            compareBy<SystemTtsEngineInfo>(
                { !it.isSystemDefault },
                { !it.packageName.contains("google", ignoreCase = true) },
                { it.displayName.lowercase() }
            )
        )
    }

    private fun resolveEngineLabel(
        @Suppress("UNUSED_PARAMETER") engine: TextToSpeech,
        engines: List<SystemTtsEngineInfo>,
        enginePackage: String?
    ): String {
        if (enginePackage.isNullOrBlank()) return "Android System TTS"
        engines.firstOrNull { it.packageName == enginePackage }?.displayName?.let { return it }
        return when {
            enginePackage.contains("google", ignoreCase = true) -> "Google Speech Recognition & Synthesis"
            enginePackage.contains("samsung", ignoreCase = true) -> "Samsung TTS"
            else -> enginePackage
        }
    }

    private fun discoverVoicesSafe(
        engine: TextToSpeech,
        enginePkg: String,
        engineName: String
    ): List<SystemTtsVoiceInfo> {
        val platformVoices: Set<Voice> = runCatching { engine.voices }.getOrNull() ?: emptySet()
        if (platformVoices.isNotEmpty()) {
            val mapped = platformVoices.mapNotNull { v ->
                val vName = v.name?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val loc = v.locale ?: Locale.US
                val features = runCatching { v.features }.getOrNull() ?: emptySet()
                val notInstalled = features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)
                val reliableGender = extractReliableGender(features)
                SystemTtsVoiceInfo(
                    id = vName,
                    name = formatReadableVoiceName(vName, loc),
                    enginePackage = enginePkg,
                    engineName = engineName,
                    language = loc.language.ifBlank { "en" }.lowercase(),
                    localeTag = loc.toLanguageTag(),
                    gender = reliableGender,
                    requiresNetwork = v.isNetworkConnectionRequired,
                    quality = v.quality,
                    isInstalled = !notInstalled
                )
            }
            return SystemTtsVoicePrioritizer.sortAndPrioritize(mapped)
        }

        val fallbackLocales = runCatching { engine.availableLanguages }.getOrNull().orEmpty()
            .ifEmpty { setOf(Locale.US, Locale.UK) }
        val fallbackList = fallbackLocales.mapNotNull { loc ->
            val availability = runCatching { engine.isLanguageAvailable(loc) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
            if (availability < TextToSpeech.LANG_AVAILABLE) return@mapNotNull null
            val tag = loc.toLanguageTag()
            SystemTtsVoiceInfo(
                id = tag,
                name = loc.displayName.ifBlank { tag },
                enginePackage = enginePkg,
                engineName = engineName,
                language = loc.language.ifBlank { "en" }.lowercase(),
                localeTag = tag,
                gender = null,
                requiresNetwork = null,
                quality = 0,
                isInstalled = availability != TextToSpeech.LANG_MISSING_DATA
            )
        }
        return SystemTtsVoicePrioritizer.sortAndPrioritize(fallbackList)
    }

    private fun extractReliableGender(features: Set<String>): VoiceGender? {
        // Only report gender if explicitly advertised by engine feature flags.
        var sawMale = false
        var sawFemale = false
        for (f in features) {
            val lower = f.lowercase()
            when {
                lower == "gender=male" || lower == "male" -> sawMale = true
                lower == "gender=female" || lower == "female" -> sawFemale = true
            }
        }
        return when {
            sawMale && !sawFemale -> VoiceGender.MALE
            sawFemale && !sawMale -> VoiceGender.FEMALE
            else -> null
        }
    }

    private fun formatReadableVoiceName(rawName: String, locale: Locale): String {
        val localeLabel = locale.displayName.takeIf { it.isNotBlank() } ?: locale.toLanguageTag()
        return "$rawName ($localeLabel)"
    }

    private fun applyVoiceToEngine(engine: TextToSpeech, voiceInfo: SystemTtsVoiceInfo) {
        val nativeVoice = runCatching {
            engine.voices?.firstOrNull {
                it.name.equals(voiceInfo.id, ignoreCase = true) ||
                    it.name.equals(voiceInfo.name, ignoreCase = true)
            }
        }.getOrNull()

        if (nativeVoice != null) {
            val code = runCatching { engine.setVoice(nativeVoice) }.getOrDefault(TextToSpeech.ERROR)
            if (code == TextToSpeech.SUCCESS) return
        }

        val parsedLocale = Locale.forLanguageTag(voiceInfo.localeTag)
        runCatching { engine.setLanguage(parsedLocale) }
    }

    override fun setSpeechRate(rate: Float) {
        val clamped = rate.coerceIn(0.4f, 3.0f)
        speechRate = clamped
        runCatching { tts?.setSpeechRate(clamped) }
    }

    override fun setPitch(pitch: Float) {
        val clamped = pitch.coerceIn(0.5f, 2.0f)
        speechPitch = clamped
        runCatching { tts?.setPitch(clamped) }
    }

    override fun configureAudioAttributes(
        streamMode: AudioOutputStreamMode,
        handleAudioFocus: Boolean
    ) {
        this.streamMode = streamMode
        this.handleAudioFocus = handleAudioFocus
        this.lastStreamType = when (streamMode) {
            AudioOutputStreamMode.MEDIA -> AudioManager.STREAM_MUSIC
            AudioOutputStreamMode.ACCESSIBILITY -> AudioManager.STREAM_ACCESSIBILITY
            AudioOutputStreamMode.NOTIFICATION -> AudioManager.STREAM_NOTIFICATION
        }
        tts?.let { applyAudioAttributesToEngine(it, streamMode) }
    }

    private fun applyAudioAttributesToEngine(engine: TextToSpeech, mode: AudioOutputStreamMode) {
        val usage = when (mode) {
            AudioOutputStreamMode.MEDIA -> AndroidAudioAttributes.USAGE_MEDIA
            AudioOutputStreamMode.ACCESSIBILITY -> AndroidAudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
            AudioOutputStreamMode.NOTIFICATION -> AndroidAudioAttributes.USAGE_NOTIFICATION
        }
        val attrs = AndroidAudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AndroidAudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        runCatching { engine.setAudioAttributes(attrs) }
    }

    override fun requestAudioFocus(): Boolean {
        if (!handleAudioFocus) return true
        val am = audioManager ?: return true
        if (audioFocusGranted) return true
        val granted = if (Build.VERSION.SDK_INT >= 26) {
            val attrs = AndroidAudioAttributes.Builder()
                .setUsage(AndroidAudioAttributes.USAGE_MEDIA)
                .setContentType(AndroidAudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .build()
            activeFocusRequest = req
            am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(
                focusChangeListener,
                lastStreamType,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
        audioFocusGranted = granted
        return granted
    }

    override fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (!audioFocusGranted && activeFocusRequest == null) return
        if (Build.VERSION.SDK_INT >= 26) {
            activeFocusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            activeFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusChangeListener)
        }
        audioFocusGranted = false
    }

    override fun maxSpeechInputLength(): Int {
        return TextToSpeech.getMaxSpeechInputLength().coerceIn(512, 3900)
    }

    override fun speak(
        text: String,
        queueModeAdd: Boolean,
        utteranceId: String,
        volume: Float
    ): Boolean {
        val engine = tts ?: return false
        if (!initialized) return false
        val queueMode = if (queueModeAdd) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, volume.coerceIn(0f, 1.0f))
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, lastStreamType)
        }
        val code = runCatching {
            engine.speak(text, queueMode, params, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        return code == TextToSpeech.SUCCESS
    }

    override fun playSilence(
        durationMs: Long,
        queueModeAdd: Boolean,
        utteranceId: String
    ): Boolean {
        val engine = tts ?: return false
        if (!initialized || durationMs <= 0L) return false
        val queueMode = if (queueModeAdd) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH
        val code = runCatching {
            engine.playSilentUtterance(durationMs, queueMode, utteranceId)
        }.getOrDefault(TextToSpeech.ERROR)
        return code == TextToSpeech.SUCCESS
    }

    override fun stop(): Boolean {
        val engine = tts ?: return false
        return runCatching { engine.stop() == TextToSpeech.SUCCESS }.getOrDefault(false)
    }

    override fun shutdown() {
        abandonAudioFocus()
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        initialized = false
        activeEnginePackage = null
        activeEngineName = null
        activeVoice = null
    }

    private fun shutdownInternalLocked() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        initialized = false
    }

    private fun describeTtsError(errorCode: Int): String = when (errorCode) {
        TextToSpeech.ERROR_SYNTHESIS -> "ERROR_SYNTHESIS (engine synthesis failure)"
        TextToSpeech.ERROR_SERVICE -> "ERROR_SERVICE (TTS service disconnected)"
        TextToSpeech.ERROR_OUTPUT -> "ERROR_OUTPUT (audio output device failure)"
        TextToSpeech.ERROR_NETWORK -> "ERROR_NETWORK (network required or unreachable)"
        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        TextToSpeech.ERROR_INVALID_REQUEST -> "ERROR_INVALID_REQUEST"
        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "ERROR_NOT_INSTALLED_YET (voice data missing)"
        else -> "ERROR ($errorCode)"
    }
}
