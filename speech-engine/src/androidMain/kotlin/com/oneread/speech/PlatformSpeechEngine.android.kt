package com.oneread.speech

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsZipVoiceModelConfig
import com.oneread.database.ModelEngineType
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

actual class PlatformSpeechEngine actual constructor() : SpeechSynthesisEngine {

    private val ttsMutex = Mutex()
    private val nativeLock = Any()
    @Volatile
    private var currentTts: OfflineTts? = null
    @Volatile
    private var currentConfig: TtsModelLaunchConfig? = null
    @Volatile
    private var _lifecycleState: EngineLifecycleState = EngineLifecycleState.UNINITIALIZED
    @Volatile
    private var activeCallbackCancel: AtomicBoolean? = null

    override val loadedModelId: String?
        get() = currentConfig?.modelId

    override val supportsPitch: Boolean = true // Real WSOLA pitch shift applied in AudioDspProcessor

    override val lifecycleState: EngineLifecycleState
        get() = _lifecycleState

    private fun setLifecycle(next: EngineLifecycleState) {
        _lifecycleState = next
        TtsPipelineDiagnostics.recordLifecycleState(next)
    }

    override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        ttsMutex.withLock {
            currentCoroutineContext().ensureActive()
            val existing = currentConfig
            if (_lifecycleState == EngineLifecycleState.READY &&
                currentTts != null &&
                existing?.modelId == config.modelId &&
                existing.numThreads == config.numThreads &&
                existing.onnxModelPath == config.onnxModelPath &&
                existing.vocoderPath == config.vocoderPath &&
                File(config.onnxModelPath).isFile &&
                File(config.tokensPath).isFile
            ) {
                if (config.engineType == ModelEngineType.SUPERTONIC || existing.language == config.language) {
                    currentConfig = config
                    return@withLock Result.success(Unit)
                }
            }

            try {
                require(File(config.onnxModelPath).isFile) {
                    "Missing ONNX model file for '${config.modelId}': ${File(config.onnxModelPath).name}"
                }
                require(File(config.tokensPath).isFile) {
                    "Missing tokens file for '${config.modelId}': ${File(config.tokensPath).name}"
                }
                if (config.vocoderPath != null) {
                    require(File(config.vocoderPath).isFile) {
                        "Missing vocoder file for '${config.modelId}': ${File(config.vocoderPath).name}"
                    }
                }
                if (config.voicesPath != null) {
                    require(File(config.voicesPath).isFile) {
                        "Missing voices file for '${config.modelId}': ${File(config.voicesPath).name}"
                    }
                }

                synchronized(nativeLock) {
                    val old = currentTts
                    if (old != null) {
                        setLifecycle(EngineLifecycleState.STOPPING)
                        currentTts = null
                        currentConfig = null
                        runCatching { old.release() }
                    }
                    setLifecycle(EngineLifecycleState.INITIALIZING)
                }

                val is32BitArm = Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("armeabi") == true
                val cores = Runtime.getRuntime().availableProcessors()
                // Sweet-spot cap measured on Supertonic 3 / ONNX Runtime: avoid oversubscribing audio & UI threads.
                val maxArmThreads = when {
                    cores <= 2 -> cores.coerceAtLeast(1)
                    is32BitArm && cores <= 4 -> 3
                    cores >= 6 -> 3
                    else -> 3
                }
                val defaultIdeal = if (cores >= 4) 3 else 2
                val requestedThreads = if (config.numThreads > 0) config.numThreads else defaultIdeal
                val threads = requestedThreads.coerceIn(1, maxArmThreads)
                val modelConfig = when (config.engineType) {
                    ModelEngineType.VITS_PIPER -> {
                        val vits = OfflineTtsVitsModelConfig(
                            model = config.onnxModelPath,
                            lexicon = config.lexiconPath.orEmpty(),
                            tokens = config.tokensPath,
                            dataDir = config.dataDirPath.orEmpty(),
                            dictDir = config.dictDirPath.orEmpty()
                        )
                        OfflineTtsModelConfig(
                            vits = vits,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.KOKORO -> {
                        val kokoro = OfflineTtsKokoroModelConfig(
                            model = config.onnxModelPath,
                            voices = config.voicesPath ?: error("Kokoro voices.bin path is required"),
                            tokens = config.tokensPath,
                            dataDir = config.dataDirPath.orEmpty(),
                            lexicon = config.lexiconPath.orEmpty(),
                            lang = config.language,
                            dictDir = config.dictDirPath.orEmpty()
                        )
                        OfflineTtsModelConfig(
                            kokoro = kokoro,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.KITTEN -> {
                        val kitten = OfflineTtsKittenModelConfig(
                            model = config.onnxModelPath,
                            voices = config.voicesPath ?: error("Kitten voices.bin path is required"),
                            tokens = config.tokensPath,
                            dataDir = config.dataDirPath.orEmpty()
                        )
                        OfflineTtsModelConfig(
                            kitten = kitten,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.MATCHA -> {
                        val matcha = OfflineTtsMatchaModelConfig(
                            acousticModel = config.onnxModelPath,
                            vocoder = config.vocoderPath ?: error("Matcha vocoder ONNX file is missing"),
                            lexicon = config.lexiconPath.orEmpty(),
                            tokens = config.tokensPath,
                            dataDir = config.dataDirPath.orEmpty(),
                            dictDir = config.dictDirPath.orEmpty()
                        )
                        OfflineTtsModelConfig(
                            matcha = matcha,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.SUPERTONIC -> {
                        val supertonic = OfflineTtsSupertonicModelConfig(
                            durationPredictor = config.supertonicDurationPredictorPath ?: error("Supertonic duration_predictor missing"),
                            textEncoder = config.supertonicTextEncoderPath ?: error("Supertonic text_encoder missing"),
                            vectorEstimator = config.supertonicVectorEstimatorPath ?: error("Supertonic vector_estimator missing"),
                            vocoder = config.vocoderPath ?: error("Supertonic vocoder missing"),
                            ttsJson = config.supertonicTtsJsonPath ?: error("Supertonic tts.json missing"),
                            unicodeIndexer = config.supertonicUnicodeIndexerPath ?: error("Supertonic unicode_indexer.bin missing"),
                            voiceStyle = config.supertonicVoiceStylePath ?: error("Supertonic voice.bin missing")
                        )
                        OfflineTtsModelConfig(
                            supertonic = supertonic,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.ZIPVOICE -> {
                        val zipvoice = OfflineTtsZipVoiceModelConfig(
                            tokens = config.tokensPath,
                            encoder = config.encoderPath ?: error("ZipVoice encoder missing"),
                            decoder = config.decoderPath ?: error("ZipVoice decoder missing"),
                            vocoder = config.vocoderPath ?: error("ZipVoice vocos_24khz.onnx vocoder missing"),
                            dataDir = config.dataDirPath.orEmpty(),
                            lexicon = config.lexiconPath.orEmpty()
                        )
                        OfflineTtsModelConfig(
                            zipvoice = zipvoice,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                    ModelEngineType.POCKET -> {
                        val pocket = OfflineTtsPocketModelConfig(
                            lmFlow = config.pocketLmFlowPath ?: error("PocketTTS lm_flow missing"),
                            lmMain = config.pocketLmMainPath ?: error("PocketTTS lm_main missing"),
                            encoder = config.encoderPath ?: error("PocketTTS encoder missing"),
                            decoder = config.decoderPath ?: error("PocketTTS decoder missing"),
                            textConditioner = config.pocketTextConditionerPath ?: error("PocketTTS text_conditioner missing"),
                            vocabJson = config.pocketVocabJsonPath ?: error("PocketTTS vocab.json missing"),
                            tokenScoresJson = config.pocketTokenScoresJsonPath ?: error("PocketTTS token_scores.json missing")
                        )
                        OfflineTtsModelConfig(
                            pocket = pocket,
                            numThreads = threads,
                            debug = false,
                            provider = "cpu"
                        )
                    }
                }

                TtsPipelineDiagnostics.recordEngineStatus(
                    modelId = config.modelId,
                    speakerId = 0,
                    speakerName = null,
                    status = EngineInitStatus.INITIALIZING
                )
                val loadStartNano = TtsPipelineDiagnostics.nowNano()
                val ttsConfig = OfflineTtsConfig(
                    model = modelConfig,
                    ruleFsts = config.ruleFstsPaths.orEmpty(),
                    maxNumSentences = 1
                )

                synchronized(nativeLock) {
                    val created = OfflineTts(assetManager = null, config = ttsConfig)
                    val sr = created.sampleRate()
                    if (sr <= 0) {
                        runCatching { created.release() }
                        throw IllegalStateException("Sherpa-ONNX returned invalid sampleRate=$sr for '${config.modelId}'")
                    }
                    currentTts = created
                    currentConfig = config
                    setLifecycle(EngineLifecycleState.READY)
                }
                TtsPipelineDiagnostics.recordEngineStatus(
                    modelId = config.modelId,
                    speakerId = 0,
                    speakerName = null,
                    status = EngineInitStatus.READY,
                    loadMs = TtsPipelineDiagnostics.sinceNanoMs(loadStartNano)
                )
                Result.success(Unit)
            } catch (ce: CancellationException) {
                setLifecycle(if (currentTts != null) EngineLifecycleState.READY else EngineLifecycleState.UNINITIALIZED)
                throw ce
            } catch (t: Throwable) {
                synchronized(nativeLock) {
                    currentTts = null
                    currentConfig = null
                    setLifecycle(EngineLifecycleState.ERROR)
                }
                TtsPipelineDiagnostics.recordFailure("loadModel(${config.modelId})", t)
                TtsPipelineDiagnostics.recordEngineStatus(
                    modelId = config.modelId,
                    speakerId = 0,
                    speakerName = null,
                    status = EngineInitStatus.ERROR
                )
                Result.failure(t)
            }
        }
    }

    override suspend fun synthesize(
        text: String,
        speakerId: Int,
        speed: Float
    ): Result<SynthesizedAudio> = withContext(Dispatchers.Default) {
        currentCoroutineContext().ensureActive()
        ttsMutex.withLock {
            currentCoroutineContext().ensureActive()
            val cancelled = AtomicBoolean(false)
            activeCallbackCancel = cancelled
            val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cancelled.set(true) }
            try {
                val audio = synchronized(nativeLock) {
                    val tts = currentTts ?: return@withLock Result.failure(
                        IllegalStateException("No TTS model is currently loaded.")
                    )
                    val cfg = currentConfig ?: return@withLock Result.failure(
                        IllegalStateException("TTS configuration is missing.")
                    )
                    if (_lifecycleState != EngineLifecycleState.READY && _lifecycleState != EngineLifecycleState.SYNTHESIZING) {
                        return@withLock Result.failure(
                            IllegalStateException("TTS engine is not ready (state=$_lifecycleState).")
                        )
                    }
                    val cleanText = text.trim()
                    if (cleanText.isEmpty()) {
                        return@withLock Result.failure(IllegalArgumentException("Cannot synthesize empty text."))
                    }
                    setLifecycle(EngineLifecycleState.SYNTHESIZING)
                    val safeSpeed = speed.coerceIn(0.5f, 2.2f)
                    val t0 = System.nanoTime()
                    // Explicit Java Function1<float[], Integer> class guarantees JVM method
                    // invoke([F)Ljava/lang/Integer; required by libsherpa-onnx-jni.so.
                    val cb = SherpaAndroidTtsCallback(t0, cancelled)
                    @Suppress("UNCHECKED_CAST")
                    val jniCallback = cb as Function1<FloatArray, Int>
                    val generated = when (cfg.engineType) {
                        ModelEngineType.SUPERTONIC -> {
                            val langCode = when {
                                cfg.language.startsWith("hi", ignoreCase = true) -> "hi"
                                cfg.language.startsWith("en", ignoreCase = true) -> "en"
                                else -> "na"
                            }
                            tts.generateWithConfigAndCallback(
                                text = cleanText,
                                config = GenerationConfig(
                                    sid = speakerId.coerceIn(0, 9),
                                    speed = safeSpeed,
                                    numSteps = 6,
                                    extra = mapOf("lang" to langCode)
                                ),
                                callback = jniCallback
                            )
                        }
                        ModelEngineType.ZIPVOICE -> {
                            val ref = ReferencePromptLoader.loadDefaultOrError(cfg)
                            tts.generateWithConfigAndCallback(
                                text = cleanText,
                                config = GenerationConfig(
                                    sid = speakerId,
                                    speed = safeSpeed,
                                    numSteps = 4,
                                    referenceAudio = ref.samples,
                                    referenceSampleRate = ref.sampleRate,
                                    referenceText = ref.transcript
                                ),
                                callback = jniCallback
                            )
                        }
                        ModelEngineType.POCKET -> {
                            val ref = ReferencePromptLoader.loadDefaultOrError(cfg)
                            tts.generateWithConfigAndCallback(
                                text = cleanText,
                                config = GenerationConfig(
                                    sid = speakerId,
                                    speed = safeSpeed,
                                    numSteps = 2,
                                    referenceAudio = ref.samples,
                                    referenceSampleRate = ref.sampleRate
                                ),
                                callback = jniCallback
                            )
                        }
                        else -> tts.generateWithCallback(
                            text = cleanText,
                            sid = speakerId,
                            speed = safeSpeed,
                            callback = jniCallback
                        )
                    }
                    if (cancelled.get()) {
                        throw CancellationException("TTS synthesis cancelled")
                    }
                    if (generated.samples.isEmpty()) {
                        throw IllegalStateException("TTS engine produced 0 audio samples for '${cfg.modelId}'.")
                    }
                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                    val sr = generated.sampleRate.takeIf { it > 0 } ?: tts.sampleRate()
                    val firstCbMs = cb.firstCallbackMs
                    val resolvedFirstCbMs = if (firstCbMs >= 0L) firstCbMs else elapsedMs
                    TtsPipelineDiagnostics.recordSynthesisStats(cb.callbackCount, elapsedMs, resolvedFirstCbMs)
                    setLifecycle(EngineLifecycleState.READY)
                    SynthesizedAudio(
                        samples = generated.samples,
                        sampleRate = sr,
                        synthesisTimeMs = elapsedMs,
                        firstCallbackMs = resolvedFirstCbMs,
                        callbackCount = cb.callbackCount,
                        callbackChunkSizes = cb.chunkSizesList
                    )
                }
                Result.success(audio)
            } catch (ce: CancellationException) {
                setLifecycle(if (currentTts != null) EngineLifecycleState.READY else EngineLifecycleState.UNINITIALIZED)
                throw ce
            } catch (t: Throwable) {
                setLifecycle(if (currentTts != null) EngineLifecycleState.READY else EngineLifecycleState.ERROR)
                TtsPipelineDiagnostics.recordFailure("synthesize(${currentConfig?.modelId ?: "none"})", t)
                Result.failure(t)
            } finally {
                activeCallbackCancel = null
                cancelHandle?.dispose()
            }
        }
    }

    override fun unloadModel() {
        activeCallbackCancel?.set(true)
        synchronized(nativeLock) {
            val toRelease = currentTts
            if (toRelease != null) {
                setLifecycle(EngineLifecycleState.STOPPING)
                currentTts = null
                currentConfig = null
                runCatching { toRelease.release() }
            } else {
                currentConfig = null
            }
            setLifecycle(EngineLifecycleState.UNINITIALIZED)
        }
    }
}
