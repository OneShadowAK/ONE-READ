package com.oneread.speech

import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.BookRecord
import com.oneread.database.SpeechProvider
import com.oneread.database.SpeechSettingsRecord
import com.oneread.document.WordToken
import com.oneread.document.WordTokenMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Bounded sequential queue orchestrator for Android System TTS (`TextToSpeech.QUEUE_ADD`).
 *
 * Designed in pure `commonJvmMain` over [SystemTtsBackend] so all queuing, long-text chunking,
 * paragraph transition silences, `onRangeStart` + approximate word highlighting, rapid skipping,
 * seek cancellation, and gap statistics can be tested deterministically on JVM as well as Android.
 */
class SystemTtsQueueManager(
    private val backend: SystemTtsBackend,
    private val callbacks: Callbacks,
    private val maxLookaheadUtterances: Int = 4
) {
    interface Callbacks {
        fun onStateUpdate(transform: (AudiobookPlaybackState) -> AudiobookPlaybackState)
        fun onSentenceStarted(item: QueuedSentence, queueIndex: Int)
        fun onSentenceCompleted(item: QueuedSentence, queueIndex: Int, isChapterEnd: Boolean)
        fun onAllUtterancesFinished(gen: Long, epoch: Long)
        fun onPlaybackError(message: String)
        fun onAudioFocusInterruption(transientPause: Boolean)
        fun syncMediaSession(
            isPlaying: Boolean,
            hasActiveItem: Boolean,
            itemId: String,
            title: String,
            artist: String,
            album: String,
            coverPath: String?
        )
    }

    data class TextChunk(
        val text: String,
        val startOffsetInSpoken: Int,
        val endOffsetInSpoken: Int,
        val chunkIndex: Int,
        val totalChunks: Int
    )

    private enum class UtteranceKind {
        SPOKEN_CHUNK,
        PARAGRAPH_SILENCE,
        CHAPTER_SILENCE
    }

    private data class QueuedUtteranceEntry(
        val utteranceId: String,
        val kind: UtteranceKind,
        val gen: Long,
        val epoch: Long,
        val queueIndex: Int,
        val item: QueuedSentence,
        val chunk: TextChunk? = null,
        val artificialDelayMs: Long = 0L,
        val submitMonoMs: Long = TtsPipelineDiagnostics.monotonicMs(),
        @Volatile var startMonoMs: Long? = null,
        @Volatile var sawRangeStart: Boolean = false
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val queueMutex = Mutex()
    private val previewMutex = Mutex()

    private val activeUtterances = ConcurrentHashMap<String, QueuedUtteranceEntry>()
    private val utteranceSeq = AtomicLong(0L)
    private val currentGen = AtomicLong(0L)
    private val currentEpoch = AtomicLong(0L)
    private val previewSeq = AtomicLong(0L)

    @Volatile
    private var activePreviewUtteranceId: String? = null
    @Volatile
    private var activePreviewLabel: String? = null

    @Volatile
    private var queue: List<QueuedSentence> = emptyList()
    @Volatile
    private var currentBook: BookRecord? = null
    @Volatile
    private var currentChapterTitle: String = ""
    @Volatile
    private var nextIndexToSubmit: Int = 0
    @Volatile
    private var hasSubmittedInEpoch: Boolean = false
    @Volatile
    private var repeatSingleSentence: Boolean = false
    @Volatile
    private var currentSpeed: Float = 1.0f
    @Volatile
    private var currentPitch: Float = 1.0f
    @Volatile
    private var currentVolume: Float = 1.0f
    @Volatile
    private var paragraphDelayMs: Int = 0
    @Volatile
    private var chapterDelayMs: Int = 0
    @Volatile
    private var highlightSpokenWords: Boolean = true
    @Volatile
    private var highlightNextSentenceImmediately: Boolean = true
    @Volatile
    private var sessionOriginMonoMs: Long = 0L
    @Volatile
    private var isFirstUtteranceInEpoch: Boolean = true
    @Volatile
    private var firstCompletedRecorded: Boolean = false
    @Volatile
    private var lastSpokenDoneMonoMs: Long? = null
    @Volatile
    private var lastArtificialDelayBetweenSpokenMs: Long = 0L
    @Volatile
    private var activeSpeakingQueueIndex: Int = 0
    @Volatile
    private var isPausedState: Boolean = false
    @Volatile
    private var consecutiveErrorCount = AtomicInteger(0)

    private var approxTickerJob: Job? = null
    private var activeApproxUtteranceId: String? = null

    init {
        backend.setCallback(object : SystemTtsCallback {
            override fun onStart(utteranceId: String, monoMs: Long) {
                handleUtteranceStart(utteranceId, monoMs)
            }

            override fun onDone(utteranceId: String, monoMs: Long) {
                handleUtteranceDone(utteranceId, monoMs)
            }

            override fun onError(utteranceId: String, errorCode: Int?, errorMessage: String?, monoMs: Long) {
                handleUtteranceError(utteranceId, errorCode, errorMessage)
            }

            override fun onStop(utteranceId: String, interrupted: Boolean, monoMs: Long) {
                handleUtteranceStop(utteranceId)
            }

            override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int, monoMs: Long) {
                handleRangeStart(utteranceId, start, end)
            }

            override fun onAudioFocusLost(transientPause: Boolean) {
                callbacks.onAudioFocusInterruption(transientPause)
            }

            override fun onEngineDisconnected(reason: String) {
                TtsPipelineDiagnostics.recordSystemTtsError("SystemTtsService", reason)
            }
        })
    }

    suspend fun initializeAndDiscover(
        preferredEnginePackage: String? = null,
        preferredVoiceId: String? = null,
        preferredLocaleTag: String? = null
    ): SystemTtsInitResult {
        val res = backend.initialize(
            preferredEnginePackage = preferredEnginePackage,
            preferredVoiceId = preferredVoiceId,
            preferredLocaleTag = preferredLocaleTag
        )
        publishProfileDiagnostics(res.resolvedVoice, res.enginePackage, res.engineName, res.initDurationMs, res.supportsRangeCallbacks)
        return res
    }

    suspend fun startQueuePlayback(
        book: BookRecord,
        chapterTitle: String,
        sentences: List<QueuedSentence>,
        startQueueIndex: Int,
        speechSettings: SpeechSettingsRecord,
        speed: Float,
        pitch: Float,
        volume: Float,
        repeatSentence: Boolean
    ): Result<SystemTtsVoiceInfo> = queueMutex.withLock {
        val gen = currentGen.incrementAndGet()
        val epoch = currentEpoch.incrementAndGet()

        approxTickerJob?.cancel()
        approxTickerJob = null
        activeApproxUtteranceId = null
        activeUtterances.clear()
        backend.stop()
        TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = false)
        TtsPipelineDiagnostics.resetSystemTtsSessionMetrics()

        currentBook = book
        currentChapterTitle = chapterTitle
        queue = sentences
        val safeStart = if (sentences.isEmpty()) 0 else startQueueIndex.coerceIn(0, sentences.lastIndex)
        activeSpeakingQueueIndex = safeStart
        nextIndexToSubmit = safeStart
        hasSubmittedInEpoch = false
        isPausedState = false
        repeatSingleSentence = repeatSentence
        currentSpeed = speed.coerceIn(0.4f, 3.0f)
        currentPitch = pitch.coerceIn(0.5f, 2.0f)
        currentVolume = volume.coerceIn(0f, 1.0f)
        paragraphDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000)
        chapterDelayMs = speechSettings.chapterPauseMs.coerceIn(0, 4000)
        highlightSpokenWords = speechSettings.highlightSpokenWords
        highlightNextSentenceImmediately = speechSettings.highlightNextSentenceImmediately
        sessionOriginMonoMs = TtsPipelineDiagnostics.monotonicMs()
        isFirstUtteranceInEpoch = true
        firstCompletedRecorded = false
        lastSpokenDoneMonoMs = null
        lastArtificialDelayBetweenSpokenMs = 0L
        consecutiveErrorCount.set(0)

        backend.configureAudioAttributes(speechSettings.audioOutputStream, speechSettings.audioFocusEnabled)
        val voiceRes = ensureConfiguredVoice(speechSettings, book.language)
        if (voiceRes.isFailure) {
            return@withLock voiceRes
        }
        val voice = voiceRes.getOrThrow()

        backend.setSpeechRate(currentSpeed)
        backend.setPitch(currentPitch)
        backend.requestAudioFocus()

        if (sentences.isNotEmpty() && speechSettings.speakImmediately) {
            fillLookaheadLocked(gen, epoch)
        }

        val item = sentences.getOrNull(safeStart)
        val nextItem = sentences.getOrNull(safeStart + 1)
        if (item != null) {
            callbacks.onStateUpdate { st ->
                st.copy(
                    playbackState = if (speechSettings.speakImmediately) PlaybackLifecycleState.PLAYING else PlaybackLifecycleState.PAUSED,
                    isActive = true,
                    isPlaying = speechSettings.speakImmediately,
                    isSynthesizing = false,
                    bookId = book.id,
                    bookTitle = book.title,
                    chapterTitle = chapterTitle,
                    chapterIndex = item.chapterIndex,
                    paragraphIndex = item.paragraphIndex,
                    sentenceIndex = item.sentenceIndex,
                    activeSegmentId = item.segmentId,
                    nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
                    nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
                    currentQueueIndex = safeStart,
                    totalQueuedSentences = sentences.size,
                    activeModelId = "system_tts:${voice.id}",
                    activeSpeakerName = "${voice.name} · ${voice.engineName}",
                    alignmentSource = if (backend.supportsRangeCallbacks) AlignmentSource.EXACT_TIMESTAMPS else AlignmentSource.ACOUSTIC_APPROXIMATE,
                    errorMessage = null,
                    unavailableVoiceReason = null
                )
            }
            if (speechSettings.speakImmediately) {
                syncSession(book, chapterTitle, item, voice, isPlaying = true)
            }
        }
        Result.success(voice)
    }

    suspend fun updateFullQueue(newQueue: List<QueuedSentence>) = queueMutex.withLock {
        queue = newQueue
        if (!isPausedState && activeUtterances.size < maxLookaheadUtterances) {
            fillLookaheadLocked(currentGen.get(), currentEpoch.get())
        }
    }

    suspend fun jumpToQueueIndex(
        targetIndex: Int,
        speechSettings: SpeechSettingsRecord,
        repeatSentence: Boolean = this.repeatSingleSentence
    ) = queueMutex.withLock {
        if (queue.isEmpty()) return@withLock
        val gen = currentGen.get()
        val epoch = currentEpoch.incrementAndGet()
        approxTickerJob?.cancel()
        approxTickerJob = null
        activeApproxUtteranceId = null
        activeUtterances.clear()
        backend.stop()
        TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = true)

        val safe = targetIndex.coerceIn(0, queue.lastIndex)
        activeSpeakingQueueIndex = safe
        nextIndexToSubmit = safe
        hasSubmittedInEpoch = false
        isPausedState = false
        repeatSingleSentence = repeatSentence
        paragraphDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000)
        chapterDelayMs = speechSettings.chapterPauseMs.coerceIn(0, 4000)
        highlightSpokenWords = speechSettings.highlightSpokenWords
        highlightNextSentenceImmediately = speechSettings.highlightNextSentenceImmediately
        lastSpokenDoneMonoMs = null
        lastArtificialDelayBetweenSpokenMs = 0L
        consecutiveErrorCount.set(0)

        backend.requestAudioFocus()
        fillLookaheadLocked(gen, epoch)

        val item = queue[safe]
        val nextItem = queue.getOrNull(safe + 1)
        callbacks.onStateUpdate { st ->
            st.copy(
                playbackState = PlaybackLifecycleState.PLAYING,
                isActive = true,
                isPlaying = true,
                isSynthesizing = false,
                currentQueueIndex = safe,
                chapterIndex = item.chapterIndex,
                paragraphIndex = item.paragraphIndex,
                sentenceIndex = item.sentenceIndex,
                activeSegmentId = item.segmentId,
                nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
                nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
                activeWordIndex = -1,
                activeWordStartOffset = -1,
                activeWordEndOffset = -1,
                activeWordText = ""
            )
        }
        val book = currentBook
        val voice = backend.currentVoice
        if (book != null) {
            syncSession(book, currentChapterTitle, item, voice, isPlaying = true)
        }
    }

    fun pausePlaybackImmediate() {
        currentEpoch.incrementAndGet()
        isPausedState = true
        approxTickerJob?.cancel()
        approxTickerJob = null
        activeApproxUtteranceId = null
        activeUtterances.clear()
        backend.stop()
        backend.abandonAudioFocus()
        TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = true)
        TtsPipelineDiagnostics.recordSystemTtsQueueDepth(0)

        val book = currentBook
        val item = queue.getOrNull(activeSpeakingQueueIndex)
        if (book != null && item != null) {
            syncSession(book, currentChapterTitle, item, backend.currentVoice, isPlaying = false)
        }
    }

    suspend fun pausePlayback() = queueMutex.withLock {
        pausePlaybackImmediate()
    }

    fun updateSentenceRepeat(repeat: Boolean) {
        repeatSingleSentence = repeat
    }

    suspend fun resumePlayback(speechSettings: SpeechSettingsRecord) = queueMutex.withLock {
        if (queue.isEmpty()) return@withLock
        isPausedState = false
        val gen = currentGen.get()
        val epoch = currentEpoch.incrementAndGet()
        approxTickerJob?.cancel()
        approxTickerJob = null
        activeApproxUtteranceId = null
        activeUtterances.clear()
        backend.stop()

        val resumeIdx = activeSpeakingQueueIndex.coerceIn(0, queue.lastIndex)
        nextIndexToSubmit = resumeIdx
        hasSubmittedInEpoch = false
        lastSpokenDoneMonoMs = null
        lastArtificialDelayBetweenSpokenMs = 0L
        paragraphDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000)
        chapterDelayMs = speechSettings.chapterPauseMs.coerceIn(0, 4000)
        highlightSpokenWords = speechSettings.highlightSpokenWords
        highlightNextSentenceImmediately = speechSettings.highlightNextSentenceImmediately

        ensureConfiguredVoice(speechSettings, currentBook?.language ?: "en")
        backend.setSpeechRate(currentSpeed)
        backend.setPitch(currentPitch)
        backend.requestAudioFocus()
        fillLookaheadLocked(gen, epoch)

        val item = queue[resumeIdx]
        val book = currentBook
        if (book != null) {
            syncSession(book, currentChapterTitle, item, backend.currentVoice, isPlaying = true)
        }
    }

    fun stopPlaybackImmediate() {
        currentGen.incrementAndGet()
        currentEpoch.incrementAndGet()
        isPausedState = false
        approxTickerJob?.cancel()
        approxTickerJob = null
        activeApproxUtteranceId = null
        activeUtterances.clear()
        queue = emptyList()
        currentBook = null
        nextIndexToSubmit = 0
        hasSubmittedInEpoch = false
        backend.stop()
        backend.abandonAudioFocus()
        TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = false)
        TtsPipelineDiagnostics.recordSystemTtsQueueDepth(0)
        callbacks.syncMediaSession(
            isPlaying = false,
            hasActiveItem = false,
            itemId = "oneread_idle",
            title = "ONE READ",
            artist = "System TTS",
            album = "Audiobook",
            coverPath = null
        )
    }

    suspend fun stopPlayback() = queueMutex.withLock {
        stopPlaybackImmediate()
    }

    suspend fun updateRatePitchVolume(
        speed: Float? = null,
        pitch: Float? = null,
        volume: Float? = null,
        paragraphPauseMs: Int? = null,
        chapterPauseMs: Int? = null,
        speechSettings: SpeechSettingsRecord? = null
    ) = queueMutex.withLock {
        speed?.let {
            currentSpeed = it.coerceIn(0.4f, 3.0f)
            backend.setSpeechRate(currentSpeed)
        }
        pitch?.let {
            currentPitch = it.coerceIn(0.5f, 2.0f)
            backend.setPitch(currentPitch)
        }
        volume?.let {
            currentVolume = it.coerceIn(0f, 1.0f)
        }
        paragraphPauseMs?.let { this.paragraphDelayMs = it.coerceIn(0, 3000) }
        chapterPauseMs?.let { this.chapterDelayMs = it.coerceIn(0, 4000) }

        if ((speed != null || pitch != null) && !isPausedState && queue.isNotEmpty()) {
            val gen = currentGen.get()
            val epoch = currentEpoch.incrementAndGet()
            activeUtterances.clear()
            backend.stop()
            TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = true)
            nextIndexToSubmit = activeSpeakingQueueIndex.coerceIn(0, queue.lastIndex)
            hasSubmittedInEpoch = false
            speechSettings?.let {
                this.paragraphDelayMs = it.paragraphPauseMs.coerceIn(0, 3000)
                this.chapterDelayMs = it.chapterPauseMs.coerceIn(0, 4000)
            }
            fillLookaheadLocked(gen, epoch)
        }
    }

    suspend fun switchVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        speechSettings: SpeechSettingsRecord
    ): Result<SystemTtsVoiceInfo> = queueMutex.withLock {
        val selected = backend.selectVoice(enginePackage, voiceId, localeTag)
        if (selected.isFailure) return@withLock selected
        val voice = selected.getOrThrow()
        publishProfileDiagnostics(
            voice = voice,
            enginePkg = voice.enginePackage,
            engineName = voice.engineName,
            initDurationMs = null,
            rangeSupported = backend.supportsRangeCallbacks
        )
        if (!isPausedState && queue.isNotEmpty()) {
            val gen = currentGen.get()
            val epoch = currentEpoch.incrementAndGet()
            activeUtterances.clear()
            backend.stop()
            TtsPipelineDiagnostics.recordSystemTtsFlush(isInterruption = true)
            nextIndexToSubmit = activeSpeakingQueueIndex.coerceIn(0, queue.lastIndex)
            hasSubmittedInEpoch = false
            paragraphDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000)
            chapterDelayMs = speechSettings.chapterPauseMs.coerceIn(0, 4000)
            fillLookaheadLocked(gen, epoch)
        }
        Result.success(voice)
    }

    suspend fun previewVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        sampleText: String,
        speed: Float,
        pitch: Float,
        volume: Float,
        shouldPauseChapterFirst: Boolean
    ): Result<SystemTtsVoiceInfo> = previewMutex.withLock {
        val reqId = previewSeq.incrementAndGet()
        activePreviewUtteranceId = null

        if (shouldPauseChapterFirst) {
            pausePlayback()
        } else {
            backend.stop()
        }

        if (reqId != previewSeq.get()) {
            return@withLock Result.failure(IllegalStateException("Preview superseded by newer request"))
        }

        val voiceRes = backend.selectVoice(enginePackage, voiceId, localeTag)
        if (voiceRes.isFailure) {
            val msg = voiceRes.exceptionOrNull()?.message ?: "Selected System TTS voice unavailable"
            TtsPipelineDiagnostics.recordPreviewState("ERROR", voiceId)
            TtsPipelineDiagnostics.recordSystemTtsError("previewVoice", msg)
            return@withLock voiceRes
        }
        val voice = voiceRes.getOrThrow()
        publishProfileDiagnostics(
            voice = voice,
            enginePkg = voice.enginePackage,
            engineName = voice.engineName,
            initDurationMs = null,
            rangeSupported = backend.supportsRangeCallbacks
        )

        if (reqId != previewSeq.get()) {
            return@withLock Result.success(voice)
        }

        backend.setSpeechRate(speed.coerceIn(0.4f, 3.0f))
        backend.setPitch(pitch.coerceIn(0.5f, 2.0f))
        backend.requestAudioFocus()

        val previewUtt = "or_p:${reqId}:${utteranceSeq.incrementAndGet()}"
        activePreviewUtteranceId = previewUtt
        activePreviewLabel = voice.id
        val ok = backend.speak(
            text = sampleText.ifBlank { DEFAULT_PREVIEW_SAMPLE },
            queueModeAdd = false,
            utteranceId = previewUtt,
            volume = volume.coerceIn(0f, 1.0f)
        )
        if (!ok) {
            activePreviewUtteranceId = null
            val err = IllegalStateException("System TTS rejected preview utterance for ${voice.name}")
            TtsPipelineDiagnostics.recordPreviewState("ERROR", voice.id)
            TtsPipelineDiagnostics.recordSystemTtsError("previewSpeak", err.message.orEmpty())
            return@withLock Result.failure(err)
        }
        TtsPipelineDiagnostics.recordPreviewState("PLAYING", voice.id)
        Result.success(voice)
    }

    fun stopPreview() {
        previewSeq.incrementAndGet()
        val hadPreview = activePreviewUtteranceId != null
        activePreviewUtteranceId = null
        activePreviewLabel = null
        if (hadPreview) {
            backend.stop()
            TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
        }
    }

    fun shutdown() {
        approxTickerJob?.cancel()
        activeUtterances.clear()
        backend.shutdown()
        scope.cancel()
    }

    private suspend fun ensureConfiguredVoice(
        speechSettings: SpeechSettingsRecord,
        language: String
    ): Result<SystemTtsVoiceInfo> {
        val current = backend.currentVoice
        val targetEng = speechSettings.systemTtsEnginePackage?.takeIf { it.isNotBlank() }
        val targetVoiceId = speechSettings.systemTtsVoiceId?.takeIf { it.isNotBlank() }
        if (backend.isInitialized &&
            current != null &&
            (targetEng == null || current.enginePackage == targetEng) &&
            (targetVoiceId == null || current.id.equals(targetVoiceId, ignoreCase = true))
        ) {
            publishProfileDiagnostics(current, current.enginePackage, current.engineName, null, backend.supportsRangeCallbacks)
            return Result.success(current)
        }

        val initRes = if (!backend.isInitialized || (targetEng != null && targetEng != backend.currentEnginePackage)) {
            backend.initialize(
                preferredEnginePackage = targetEng,
                preferredVoiceId = targetVoiceId,
                preferredLocaleTag = speechSettings.systemTtsLocale ?: language
            )
        } else {
            val sel = backend.selectVoice(
                enginePackage = targetEng ?: backend.currentEnginePackage,
                voiceId = targetVoiceId,
                preferredLocaleTag = speechSettings.systemTtsLocale ?: language
            )
            if (sel.isSuccess) {
                val v = sel.getOrThrow()
                publishProfileDiagnostics(v, v.enginePackage, v.engineName, null, backend.supportsRangeCallbacks)
                return sel
            } else {
                return sel
            }
        }

        if (!initRes.success || initRes.resolvedVoice == null) {
            val msg = initRes.errorMessage ?: "Android System TTS engine could not be initialized."
            TtsPipelineDiagnostics.recordSystemTtsError("initialize", msg)
            return Result.failure(IllegalStateException(msg))
        }
        publishProfileDiagnostics(
            voice = initRes.resolvedVoice,
            enginePkg = initRes.enginePackage,
            engineName = initRes.engineName,
            initDurationMs = initRes.initDurationMs,
            rangeSupported = initRes.supportsRangeCallbacks
        )
        return Result.success(initRes.resolvedVoice)
    }

    private fun fillLookaheadLocked(gen: Long, epoch: Long) {
        if (gen != currentGen.get() || epoch != currentEpoch.get() || isPausedState) return
        val maxUtterances = if (repeatSingleSentence) 1 else maxLookaheadUtterances.coerceIn(1, 8)
        val maxLen = backend.maxSpeechInputLength()

        while (activeUtterances.count { it.value.kind == UtteranceKind.SPOKEN_CHUNK } < maxUtterances &&
            nextIndexToSubmit < queue.size
        ) {
            val qIdx = nextIndexToSubmit
            val item = queue[qIdx]
            val chunks = splitForSpeechLength(item.spokenText, maxLen)
            var submittedChunkOk = true

            for (chunk in chunks) {
                val seqId = utteranceSeq.incrementAndGet()
                val uttId = "or_u:$gen:$epoch:$qIdx:${chunk.chunkIndex}:$seqId"
                val useQueueAdd = hasSubmittedInEpoch
                val nowMono = TtsPipelineDiagnostics.monotonicMs()

                val entry = QueuedUtteranceEntry(
                    utteranceId = uttId,
                    kind = UtteranceKind.SPOKEN_CHUNK,
                    gen = gen,
                    epoch = epoch,
                    queueIndex = qIdx,
                    item = item,
                    chunk = chunk,
                    submitMonoMs = nowMono
                )
                activeUtterances[uttId] = entry
                if (isFirstUtteranceInEpoch) {
                    isFirstUtteranceInEpoch = false
                    val relSubmit = (nowMono - sessionOriginMonoMs).coerceAtLeast(0L)
                    TtsPipelineDiagnostics.recordSystemTtsFirstTimestamps(firstSubmitMs = relSubmit)
                }

                val ok = backend.speak(
                    text = chunk.text,
                    queueModeAdd = useQueueAdd,
                    utteranceId = uttId,
                    volume = currentVolume
                )
                if (!ok) {
                    activeUtterances.remove(uttId)
                    submittedChunkOk = false
                    TtsPipelineDiagnostics.recordSystemTtsError("speak($uttId)", "TextToSpeech.speak failed")
                    break
                }
                hasSubmittedInEpoch = true
            }

            if (!submittedChunkOk) {
                break
            }

            // Submit non-blocking native pause only between paragraphs (or optional chapter tail), never between sentences
            val delayMs = when {
                repeatSingleSentence -> 0
                item.isChapterEnd -> chapterDelayMs.coerceIn(0, 4000)
                item.isParagraphEnd -> paragraphDelayMs.coerceIn(0, 3000)
                else -> 0
            }
            if (delayMs > 0) {
                val kind = if (item.isChapterEnd) UtteranceKind.CHAPTER_SILENCE else UtteranceKind.PARAGRAPH_SILENCE
                val silSeq = utteranceSeq.incrementAndGet()
                val silId = "or_s:$gen:$epoch:$qIdx:${if (item.isChapterEnd) "c" else "p"}:$silSeq"
                val silEntry = QueuedUtteranceEntry(
                    utteranceId = silId,
                    kind = kind,
                    gen = gen,
                    epoch = epoch,
                    queueIndex = qIdx,
                    item = item,
                    artificialDelayMs = delayMs.toLong(),
                    submitMonoMs = TtsPipelineDiagnostics.monotonicMs()
                )
                activeUtterances[silId] = silEntry
                val silOk = backend.playSilence(
                    durationMs = delayMs.toLong(),
                    queueModeAdd = true,
                    utteranceId = silId
                )
                if (!silOk) {
                    activeUtterances.remove(silId)
                }
            }

            nextIndexToSubmit++
            if (repeatSingleSentence) {
                break
            }
        }

        val spokenDepth = activeUtterances.count { it.value.kind == UtteranceKind.SPOKEN_CHUNK }
        TtsPipelineDiagnostics.recordSystemTtsQueueDepth(spokenDepth)
        callbacks.onStateUpdate { it.copy(prebufferedSentenceCount = (spokenDepth - 1).coerceAtLeast(0)) }
    }

    private fun handleUtteranceStart(utteranceId: String, monoMs: Long) {
        if (utteranceId == activePreviewUtteranceId) {
            TtsPipelineDiagnostics.recordPreviewState("PLAYING", activePreviewLabel)
            callbacks.onStateUpdate { it.copy(isPreviewGenerating = false, isPreviewPlaying = true) }
            return
        }
        val entry = activeUtterances[utteranceId] ?: return
        if (entry.gen != currentGen.get() || entry.epoch != currentEpoch.get()) return
        entry.startMonoMs = monoMs

        if (entry.kind != UtteranceKind.SPOKEN_CHUNK) {
            return
        }

        consecutiveErrorCount.set(0)
        val synthLatencyMs = (monoMs - entry.submitMonoMs).coerceAtLeast(0L)
        if (TtsPipelineDiagnostics.snapshot.value.systemTtsFirstStartMs == null) {
            val relStart = (monoMs - sessionOriginMonoMs).coerceAtLeast(0L)
            TtsPipelineDiagnostics.recordSystemTtsFirstTimestamps(firstStartMs = relStart)
        }

        val prevDone = lastSpokenDoneMonoMs
        val artDelay = lastArtificialDelayBetweenSpokenMs
        lastArtificialDelayBetweenSpokenMs = 0L
        val rawGap = if (prevDone != null) (monoMs - prevDone).coerceAtLeast(0L) else null
        val playbackGapMs = rawGap?.let { (it - artDelay).coerceAtLeast(0L) }
        TtsPipelineDiagnostics.recordSystemTtsTimingSample(
            engineSynthLatencyMs = synthLatencyMs,
            interUtteranceGapMs = playbackGapMs,
            artificialParagraphDelayMs = artDelay
        )

        activeSpeakingQueueIndex = entry.queueIndex
        val nextItem = queue.getOrNull(entry.queueIndex + 1)
        val firstWord = if (highlightSpokenWords) entry.item.wordTokens.firstOrNull() else null
        callbacks.onStateUpdate { st ->
            st.copy(
                playbackState = PlaybackLifecycleState.PLAYING,
                isActive = true,
                isPlaying = true,
                isSynthesizing = false,
                currentQueueIndex = entry.queueIndex,
                chapterIndex = entry.item.chapterIndex,
                paragraphIndex = entry.item.paragraphIndex,
                sentenceIndex = entry.item.sentenceIndex,
                activeSegmentId = entry.item.segmentId,
                nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
                nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
                activeWordIndex = firstWord?.wordIndex ?: -1,
                activeWordStartOffset = firstWord?.startOffsetInSentence ?: -1,
                activeWordEndOffset = firstWord?.endOffsetInSentence ?: -1,
                activeWordText = firstWord?.text.orEmpty(),
                alignmentSource = if (backend.supportsRangeCallbacks && TtsPipelineDiagnostics.snapshot.value.systemTtsRangeCallbacksObserved) {
                    AlignmentSource.EXACT_TIMESTAMPS
                } else {
                    AlignmentSource.ACOUSTIC_APPROXIMATE
                },
                errorMessage = null
            )
        }
        callbacks.onSentenceStarted(entry.item, entry.queueIndex)
        currentBook?.let { b ->
            syncSession(b, currentChapterTitle, entry.item, backend.currentVoice, isPlaying = true)
        }

        if (highlightSpokenWords) {
            startApproximateFallbackTicker(entry, monoMs)
        }
    }

    private fun handleRangeStart(utteranceId: String, start: Int, end: Int) {
        if (utteranceId == activePreviewUtteranceId) return
        val entry = activeUtterances[utteranceId] ?: return
        if (entry.gen != currentGen.get() || entry.epoch != currentEpoch.get()) return
        if (entry.kind != UtteranceKind.SPOKEN_CHUNK || !highlightSpokenWords) return

        entry.sawRangeStart = true
        if (activeApproxUtteranceId == utteranceId) {
            approxTickerJob?.cancel()
            approxTickerJob = null
        }
        TtsPipelineDiagnostics.recordSystemTtsRangeObserved()

        val chunkOffset = entry.chunk?.startOffsetInSpoken ?: 0
        val absStart = chunkOffset + start
        val absEnd = chunkOffset + end
        val token = resolveTokenForSpokenRange(entry.item, absStart, absEnd) ?: return

        callbacks.onStateUpdate { st ->
            if (!st.isActive || st.activeSegmentId != entry.item.segmentId) {
                st
            } else {
                st.copy(
                    alignmentSource = AlignmentSource.EXACT_TIMESTAMPS,
                    activeWordIndex = token.wordIndex,
                    activeWordStartOffset = token.startOffsetInSentence,
                    activeWordEndOffset = token.endOffsetInSentence,
                    activeWordText = token.wordTextTextSafe(entry.item.originalText)
                )
            }
        }
    }

    private fun handleUtteranceDone(utteranceId: String, monoMs: Long) {
        if (utteranceId == activePreviewUtteranceId) {
            activePreviewUtteranceId = null
            activePreviewLabel = null
            TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
            callbacks.onStateUpdate {
                it.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = false,
                    previewingModelId = null,
                    previewingSpeakerId = null
                )
            }
            return
        }

        val entry = activeUtterances.remove(utteranceId) ?: return
        if (entry.gen != currentGen.get() || entry.epoch != currentEpoch.get()) return

        if (activeApproxUtteranceId == utteranceId) {
            approxTickerJob?.cancel()
            approxTickerJob = null
        }

        val spokenDepth = activeUtterances.count { it.value.kind == UtteranceKind.SPOKEN_CHUNK }
        TtsPipelineDiagnostics.recordSystemTtsQueueDepth(spokenDepth)

        when (entry.kind) {
            UtteranceKind.PARAGRAPH_SILENCE,
            UtteranceKind.CHAPTER_SILENCE -> {
                lastArtificialDelayBetweenSpokenMs += entry.artificialDelayMs
                lastSpokenDoneMonoMs = monoMs
            }
            UtteranceKind.SPOKEN_CHUNK -> {
                lastSpokenDoneMonoMs = monoMs
                if (!firstCompletedRecorded) {
                    firstCompletedRecorded = true
                    val relComplete = (monoMs - sessionOriginMonoMs).coerceAtLeast(0L)
                    TtsPipelineDiagnostics.recordSystemTtsFirstTimestamps(firstCompleteMs = relComplete)
                }
                val chunk = entry.chunk
                val isLastChunk = chunk == null || chunk.chunkIndex >= chunk.totalChunks - 1
                if (isLastChunk) {
                    callbacks.onSentenceCompleted(entry.item, entry.queueIndex, entry.item.isChapterEnd)
                }
            }
        }

        scope.launch {
            queueMutex.withLock {
                if (entry.gen != currentGen.get() || entry.epoch != currentEpoch.get() || isPausedState) {
                    return@withLock
                }
                fillLookaheadLocked(entry.gen, entry.epoch)
                if (activeUtterances.isEmpty() && nextIndexToSubmit >= queue.size && !repeatSingleSentence) {
                    callbacks.onAllUtterancesFinished(entry.gen, entry.epoch)
                }
            }
        }
    }

    private fun handleUtteranceStop(utteranceId: String) {
        if (utteranceId == activePreviewUtteranceId) {
            activePreviewUtteranceId = null
            TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
            callbacks.onStateUpdate {
                it.copy(isPreviewGenerating = false, isPreviewPlaying = false)
            }
            return
        }
        activeUtterances.remove(utteranceId)
        if (activeApproxUtteranceId == utteranceId) {
            approxTickerJob?.cancel()
            approxTickerJob = null
        }
    }

    private fun handleUtteranceError(utteranceId: String, errorCode: Int?, errorMessage: String?) {
        val msg = errorMessage ?: "System TTS synthesis error (code=$errorCode)"
        TtsPipelineDiagnostics.recordSystemTtsError("utterance($utteranceId)", msg)

        if (utteranceId == activePreviewUtteranceId) {
            activePreviewUtteranceId = null
            TtsPipelineDiagnostics.recordPreviewState("ERROR", activePreviewLabel)
            callbacks.onStateUpdate {
                it.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = false,
                    previewErrorMessage = msg
                )
            }
            return
        }

        val entry = activeUtterances.remove(utteranceId) ?: return
        if (entry.gen != currentGen.get() || entry.epoch != currentEpoch.get()) return
        if (activeApproxUtteranceId == utteranceId) {
            approxTickerJob?.cancel()
            approxTickerJob = null
        }

        val errorsSoFar = consecutiveErrorCount.incrementAndGet()
        scope.launch {
            if (errorsSoFar <= 1) {
                // Attempt clean recovery from the current sentence without tearing down the chapter
                val recoveryVoice = backend.initialize(
                    preferredEnginePackage = backend.currentEnginePackage,
                    preferredVoiceId = backend.currentVoice?.id,
                    preferredLocaleTag = backend.currentVoice?.localeTag
                )
                if (recoveryVoice.success) {
                    queueMutex.withLock {
                        if (entry.gen == currentGen.get() && !isPausedState) {
                            val newEpoch = currentEpoch.incrementAndGet()
                            activeUtterances.clear()
                            nextIndexToSubmit = entry.queueIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
                            hasSubmittedInEpoch = false
                            fillLookaheadLocked(entry.gen, newEpoch)
                        }
                    }
                    return@launch
                }
            }
            callbacks.onPlaybackError(msg)
        }
    }

    private fun startApproximateFallbackTicker(entry: QueuedUtteranceEntry, utteranceStartMonoMs: Long) {
        val tokens = entry.item.wordTokens
        if (tokens.isEmpty()) return
        approxTickerJob?.cancel()
        activeApproxUtteranceId = entry.utteranceId

        val estDurationMs = ((entry.chunk?.text?.length ?: entry.item.spokenText.length) * 62L / currentSpeed)
            .toLong()
            .coerceIn(320L, 25_000L)
        val dummyAudioSamples = FloatArray(160) // Dummy count only used for proportional distribution fallback
        val alignment = WordTimingAligner.buildAcousticAlignment(
            sentenceText = entry.item.originalText,
            tokens = tokens,
            speechSamples = dummyAudioSamples,
            sampleRate = 16000
        ).let { base ->
            // Re-scale uniform timings onto estDurationMs using syllable weights cleanly
            val timings = scaleTimingsToDuration(tokens, estDurationMs)
            base.copy(timings = timings, source = AlignmentSource.ACOUSTIC_APPROXIMATE, speechStartMs = 0L, speechEndMs = estDurationMs)
        }

        approxTickerJob = scope.launch {
            delay(180L)
            while (isActive && !entry.sawRangeStart && entry.gen == currentGen.get() && entry.epoch == currentEpoch.get()) {
                val elapsed = (TtsPipelineDiagnostics.monotonicMs() - utteranceStartMonoMs).coerceAtLeast(0L)
                val word = WordTimingAligner.wordAtPosition(alignment, elapsed)
                if (word != null) {
                    callbacks.onStateUpdate { st ->
                        if (!st.isActive || st.activeSegmentId != entry.item.segmentId || entry.sawRangeStart) {
                            st
                        } else {
                            st.copy(
                                alignmentSource = AlignmentSource.ACOUSTIC_APPROXIMATE,
                                activeWordIndex = word.wordIndex,
                                activeWordStartOffset = word.startOffsetInSentence,
                                activeWordEndOffset = word.endOffsetInSentence,
                                activeWordText = word.wordText
                            )
                        }
                    }
                }
                if (elapsed >= estDurationMs) break
                delay(75L)
            }
        }
    }

    private fun scaleTimingsToDuration(tokens: List<WordToken>, totalDurationMs: Long): List<WordTiming> {
        if (tokens.isEmpty()) return emptyList()
        val span = totalDurationMs.coerceAtLeast(tokens.size * 40L)
        val weights = tokens.map { tok -> tok.estimatedSyllables.toFloat().coerceAtLeast(1f) + tok.pauseWeight * 0.4f }
        val sum = weights.sum().coerceAtLeast(1f)
        var cursor = 0.0
        return tokens.mapIndexed { i, tok ->
            val start = cursor.toLong()
            cursor += (weights[i] / sum) * span
            val end = if (i == tokens.lastIndex) span else cursor.toLong().coerceAtLeast(start + 20L)
            WordTiming(
                wordIndex = tok.wordIndex,
                wordText = tok.text,
                startOffsetInSentence = tok.startOffsetInSentence,
                endOffsetInSentence = tok.endOffsetInSentence,
                startMs = start,
                endMs = end
            )
        }
    }

    private fun publishProfileDiagnostics(
        voice: SystemTtsVoiceInfo?,
        enginePkg: String?,
        engineName: String?,
        initDurationMs: Long?,
        rangeSupported: Boolean
    ) {
        TtsPipelineDiagnostics.recordSystemTtsProfile(
            enginePackage = voice?.enginePackage ?: enginePkg,
            engineName = voice?.engineName ?: engineName,
            voiceId = voice?.id,
            voiceName = voice?.name,
            locale = voice?.localeTag,
            offlineClass = voice?.offlineLabel,
            initDurationMs = initDurationMs,
            rangeSupported = rangeSupported
        )
    }

    private fun syncSession(
        book: BookRecord,
        chapterTitle: String,
        item: QueuedSentence,
        voice: SystemTtsVoiceInfo?,
        isPlaying: Boolean
    ) {
        callbacks.syncMediaSession(
            isPlaying = isPlaying,
            hasActiveItem = true,
            itemId = item.segmentId,
            title = book.title,
            artist = voice?.let { "${it.name} · System TTS" } ?: "Android System TTS",
            album = chapterTitle,
            coverPath = book.coverPath
        )
    }

    private fun WordToken.wordTextTextSafe(originalSentence: String): String {
        val s = startOffsetInSentence.coerceIn(0, originalSentence.length)
        val e = endOffsetInSentence.coerceIn(s, originalSentence.length)
        return originalSentence.substring(s, e)
    }

    companion object {
        const val DEFAULT_PREVIEW_SAMPLE =
            "Hello from ONE READ. The quiet scholar walked beside the stone bridge while offline narration continued without pause."

        fun splitForSpeechLength(text: String, maxLength: Int): List<TextChunk> {
            val clean = text
            val safeMax = maxLength.coerceAtLeast(120)
            if (clean.length <= safeMax) {
                return listOf(TextChunk(clean, 0, clean.length, 0, 1))
            }
            val rawRanges = mutableListOf<Pair<Int, Int>>()
            var cursor = 0
            while (cursor < clean.length) {
                if (clean.length - cursor <= safeMax) {
                    rawRanges += cursor to clean.length
                    break
                }
                val windowEnd = cursor + safeMax
                var splitAt = -1
                // Prefer sentence/clause punctuation break
                for (idx in windowEnd - 1 downTo cursor + (safeMax / 2)) {
                    val ch = clean[idx]
                    if ((ch == '.' || ch == '?' || ch == '!' || ch == ';' || ch == '।') &&
                        (idx + 1 >= clean.length || clean[idx + 1].isWhitespace())
                    ) {
                        splitAt = idx + 1
                        break
                    }
                }
                // Next prefer comma/whitespace break
                if (splitAt < 0) {
                    for (idx in windowEnd downTo cursor + (safeMax / 3)) {
                        if (clean[idx - 1].isWhitespace()) {
                            splitAt = idx
                            break
                        }
                    }
                }
                // Hard cut if one giant unbroken token
                if (splitAt <= cursor) {
                    splitAt = windowEnd
                }
                rawRanges += cursor to splitAt
                cursor = splitAt
            }
            val total = rawRanges.size
            return rawRanges.mapIndexed { idx, (s, e) ->
                TextChunk(
                    text = clean.substring(s, e),
                    startOffsetInSpoken = s,
                    endOffsetInSpoken = e,
                    chunkIndex = idx,
                    totalChunks = total
                )
            }
        }

        fun resolveTokenForSpokenRange(
            item: QueuedSentence,
            spokenStart: Int,
            spokenEnd: Int
        ): WordToken? {
            val origTokens = item.wordTokens
            if (origTokens.isEmpty()) return null
            if (item.spokenText == item.originalText) {
                val safeStart = spokenStart.coerceIn(0, item.originalText.length)
                val safeEnd = spokenEnd.coerceAtLeast(safeStart + 1).coerceAtMost(item.originalText.length)
                origTokens.firstOrNull { tok ->
                    safeStart < tok.endOffsetInSentence && safeEnd > tok.startOffsetInSentence
                }?.let { return it }
                return origTokens.minByOrNull { tok ->
                    kotlin.math.abs(tok.startOffsetInSentence - safeStart)
                }
            }
            // When pronunciation substitution modified string lengths, map by word-index ratio cleanly
            val spokenTokens = WordTokenMapper.tokenizeSentence(item.spokenText)
            if (spokenTokens.isEmpty()) return origTokens.firstOrNull()
            val spokenIdx = spokenTokens.indexOfFirst { tok ->
                spokenStart < tok.endOffsetInSentence && spokenEnd.coerceAtLeast(spokenStart + 1) > tok.startOffsetInSentence
            }.let { found ->
                if (found >= 0) found else spokenTokens.indices.minByOrNull { i ->
                    kotlin.math.abs(spokenTokens[i].startOffsetInSentence - spokenStart)
                } ?: 0
            }
            val mappedOrigIdx = ((spokenIdx.toFloat() / spokenTokens.size.coerceAtLeast(1)) * origTokens.size)
                .roundToInt()
                .coerceIn(0, origTokens.lastIndex)
            return origTokens[mappedOrigIdx]
        }
    }
}
