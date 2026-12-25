package com.oneread.speech

import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.BookVoicePreferenceRecord
import com.oneread.database.CustomReadingRule
import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.PlayPauseBehavior
import com.oneread.database.PlaybackHistoryRecord
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.RepeatConfigurationRecord
import com.oneread.database.RepeatMode
import com.oneread.database.SettingsScope
import com.oneread.database.SleepTimerConfigurationRecord
import com.oneread.database.SpeechProvider
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.database.VoiceConfigurationRecord
import com.oneread.database.VoiceProfileRecord
import com.oneread.document.PronunciationPipeline
import com.oneread.document.WordToken
import com.oneread.document.WordTokenMapper
import com.oneread.models.ModelFileInspector
import com.oneread.models.ResolvedModelFiles
import com.oneread.models.VerifiedModelCatalog
import com.oneread.models.VoiceProfileResolver
import com.oneread.models.VoiceResolutionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class PlaybackLifecycleState {
    IDLE,
    LOADING,
    BUFFERING,
    PLAYING,
    PAUSED,
    STOPPING,
    STOPPED,
    ERROR
}

data class QueuedSentence(
    val globalQueueIndex: Int,
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val originalText: String,
    val spokenText: String,
    val language: String,
    val isParagraphEnd: Boolean = false,
    val isChapterEnd: Boolean = false,
    val preferredVoiceId: String? = null,
    val wordTokens: List<WordToken> = emptyList(),
    val enqueueTimestampMs: Long = TtsPipelineDiagnostics.monotonicMs()
) {
    val segmentId: String
        get() = "$bookId:$chapterIndex:$paragraphIndex:$sentenceIndex"
}

data class PreparedAudioSegment(
    val cacheKey: String,
    val pcm16Bytes: ByteArray,
    val sampleRate: Int,
    val channels: Int = 1,
    val durationMs: Long,
    val alignment: SentenceWordAlignment?,
    val wavFile: File? = null,
    val synthesisMs: Long = 0L,
    val firstCallbackMs: Long = 0L,
    val callbackCount: Int = 0,
    val dspConvMs: Long = 0L,
    val wavWriteMs: Long = 0L,
    val naturalTrailingSilenceMs: Long = 0L,
    val synthStartTimestampMs: Long? = null,
    val synthCompleteTimestampMs: Long? = null,
    val queueDepthAtSynthStart: Int = 0
)

data class CachedSynthesizedAudio(
    val wavFile: File?,
    val pcm16Bytes: ByteArray?,
    val sampleRate: Int,
    val alignment: SentenceWordAlignment?,
    val cacheHit: Boolean = false,
    val synthesizedAhead: Boolean = false,
    val firstCallbackMs: Long = 0L,
    val callbackCount: Int = 0,
    val synthesisMs: Long = 0L,
    val dspConvMs: Long = 0L,
    val wavWriteMs: Long = 0L,
    val engineWaitMs: Long = 0L,
    val audioDurationMs: Long = 0L,
    val naturalTrailingSilenceMs: Long = 0L,
    val synthStartTimestampMs: Long? = null,
    val synthCompleteTimestampMs: Long? = null,
    val queueDepthAtSynthStart: Int = 0
)

data class AudiobookPlaybackState(
    val playbackState: PlaybackLifecycleState = PlaybackLifecycleState.IDLE,
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isSynthesizing: Boolean = false,
    val bookId: String? = null,
    val bookTitle: String = "",
    val chapterTitle: String = "",
    val chapterIndex: Int = 0,
    val paragraphIndex: Int = -1,
    val sentenceIndex: Int = -1,
    val activeSegmentId: String? = null,
    val activeWordIndex: Int = -1,
    val activeWordStartOffset: Int = -1,
    val activeWordEndOffset: Int = -1,
    val activeWordText: String = "",
    val nextSentenceParagraphIndex: Int = -1,
    val nextSentenceIndex: Int = -1,
    val alignmentSource: AlignmentSource? = null,
    val totalQueuedSentences: Int = 0,
    val currentQueueIndex: Int = 0,
    val prebufferedSentenceCount: Int = 0,
    val narratorId: String = "female",
    val narratorLabel: String = "Female Narrator",
    val activeModelId: String? = null,
    val activeSpeakerId: Int = 0,
    val activeSpeakerName: String? = null,
    val isPerBookVoiceOverride: Boolean = false,
    val language: String = "en",
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val volume: Float = 1.0f,
    val repeatSentence: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.DISABLED,
    val autoNextChapter: Boolean = true,
    val sleepTimerRemainingSeconds: Int? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastSynthesisLatencyMs: Long? = null,
    val errorMessage: String? = null,
    val unavailableVoiceReason: String? = null,
    val isPreviewGenerating: Boolean = false,
    val isPreviewPlaying: Boolean = false,
    val previewingModelId: String? = null,
    val previewingSpeakerId: Int? = null,
    val previewErrorMessage: String? = null,
    val activeSpeechProvider: SpeechProvider = SpeechProvider.SHERPA_ONNX
)

class AudiobookPlaybackController(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths,
    private val speechEngine: SpeechSynthesisEngine,
    private val audioPlayer: AudioPlayer,
    private val isModelBusy: (String) -> Boolean = { false },
    private val synthesisWorkerCount: Int = 1,
    private val additionalEngineFactory: (() -> SpeechSynthesisEngine)? = null,
    private val systemTtsBackend: SystemTtsBackend? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val synthMutex = Mutex()
    private val previewMutex = Mutex()
    private val wavCache = AudioWavCache(storagePaths.audioCacheDir)
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(AudiobookPlaybackState())
    val state: StateFlow<AudiobookPlaybackState> = _state.asStateFlow()

    private val playbackGeneration = AtomicLong(0L)
    private val synthesisEpoch = AtomicLong(0L)
    private val urgentPrioritySynthesis = AtomicBoolean(false)
    private val explicitlyPaused = AtomicBoolean(false)

    private val queueLock = Any()
    @Volatile
    private var queue: List<QueuedSentence> = emptyList()
    @Volatile
    private var pendingPrefixParagraphs: List<ParagraphRecord> = emptyList()
    @Volatile
    private var pendingPrefixActiveModelId: String? = null
    private var currentBook: BookRecord? = null
    private var currentChapterTitle: String = ""

    @Volatile
    private var currentSentenceAlignment: SentenceWordAlignment? = null
    @Volatile
    private var currentAlignmentSegmentId: String? = null
    @Volatile
    private var activePlaybackItemId: String? = null
    @Volatile
    private var activePreviewItemId: String? = null
    private val previewRequestSeq = AtomicLong(0L)

    // Lock-free engine residency fast-path & cached directory file lookups (avoids walking 500 espeak-ng files/sentence)
    @Volatile
    private var loadedEngineKey: String? = null
    private val resolvedFilesCache = ConcurrentHashMap<String, Pair<String, ResolvedModelFiles>>()

    // Bounded in-memory sliding PCM segment cache (zero disk roundtrip during continuous playback)
    private val preparedPcmMap = ConcurrentHashMap<String, PreparedAudioSegment>()
    private val preparedLruOrder = Collections.synchronizedList(ArrayList<String>())
    private var currentInMemoryPcmBytes = AtomicLong(0L)
    @Volatile
    private var maxInMemoryPcmBytes: Long = 32L * 1024L * 1024L

    private var playJob: Job? = null
    private var prebufferJob: Job? = null
    private var queueBuildJob: Job? = null
    private var prewarmJob: Job? = null
    private val prewarmControlLock = Any()
    @Volatile
    private var activePrewarmTargetKey: String? = null
    private var idleUnloadJob: Job? = null
    private var sleepTimerJob: Job? = null

    @Volatile
    private var activePrebufferGen: Long = -1L
    @Volatile
    private var activePrebufferEpoch: Long = -1L
    private val schedulerFromIndex = AtomicInteger(0)
    private val schedulerWakeSignal = Channel<Unit>(Channel.CONFLATED)

    private data class InFlightSynth(
        val key: String,
        val deferred: CompletableDeferred<Result<PreparedAudioSegment>>
    )

    private data class BufferTargets(
        val minReadyMs: Long,
        val lowMs: Long,
        val highMs: Long,
        val maxMs: Long
    )

    private data class BufferHealthMetrics(
        val pendingSynthesisJobs: Int,
        val currentlySynthesizingJobs: Int,
        val completedAudioSegments: Int,
        val readyToPlaySegments: Int,
        val currentlyPlayingSegments: Int,
        val totalBufferedAudioMs: Long,
        val targets: BufferTargets
    )

    private class SynthesisWorker(
        val engine: SpeechSynthesisEngine,
        val mutex: Mutex = Mutex(),
        @Volatile var loadedKey: String? = null
    )

    private val inFlightSynths = ConcurrentHashMap<String, InFlightSynth>()
    private val activeSynthJobsCount = AtomicInteger(0)
    private val extraSynthesisWorkers = Collections.synchronizedList(mutableListOf<SynthesisWorker>())
    private val workerOrderEnqueueLock = Mutex()

    @Volatile
    private var cachedReadingSettings: ReadingSettingsRecord = ReadingSettingsRecord()
    @Volatile
    private var cachedSpeechSettings: SpeechSettingsRecord = SpeechSettingsRecord()
    @Volatile
    private var cachedRepeatConfig: RepeatConfigurationRecord = RepeatConfigurationRecord()
    @Volatile
    private var cachedSleepConfig: SleepTimerConfigurationRecord = SleepTimerConfigurationRecord()
    @Volatile
    private var cachedVoiceProfiles: Map<String, VoiceProfileRecord> = emptyMap()
    @Volatile
    private var cachedModelsById: Map<String, ModelRegistryRecord> = emptyMap()
    @Volatile
    private var cachedBookPref: BookVoicePreferenceRecord? = null
    @Volatile
    private var cachedResolvedVoice: VoiceResolutionResult.Ready? = null

    @Volatile
    private var ewmaRtf: Double = 0.0
    private val sessionUnderrunCounter = AtomicInteger(0)

    @Volatile
    private var sessionStartNano: Long = 0L
    @Volatile
    private var lastSegmentEndedNano: Long = 0L
    @Volatile
    private var awaitingFirstAudioLatency: Boolean = false
    @Volatile
    private var lastQueuePrepMs: Long = 0L
    @Volatile
    private var lastInspectFilesMs: Long = 0L
    @Volatile
    private var lastModelLoadMs: Long = 0L

    private var sentenceRepeatDone = 0
    private var paragraphRepeatDone = 0
    private var documentRepeatDone = 0

    private var onChapterFinishedCallback: (suspend (BookRecord, Int) -> Unit)? = null
    private var onNextChapterPrefetchCallback: (suspend (BookRecord, Int) -> Pair<String, List<ParagraphRecord>>?)? = null
    private var onPlaylistAdvanceCallback: (suspend (currentBookId: String, shuffle: Boolean) -> Unit)? = null
    private var onProgressSyncCallback: (suspend (BookRecord, Int, Int, Int, Long) -> Unit)? = null
    private var onHeadsetBookmarkCallback: (suspend (BookRecord, Int, Int, Int) -> Unit)? = null
    private var onVisibleSentenceRequestCallback: (() -> Pair<Int, Int>?)? = null

    val isSystemTtsSupported: Boolean = systemTtsBackend?.isSupportedOnPlatform == true
    private val _systemTtsEngines = MutableStateFlow<List<SystemTtsEngineInfo>>(emptyList())
    val systemTtsEngines: StateFlow<List<SystemTtsEngineInfo>> = _systemTtsEngines.asStateFlow()
    private val _systemTtsVoices = MutableStateFlow<List<SystemTtsVoiceInfo>>(emptyList())
    val systemTtsVoices: StateFlow<List<SystemTtsVoiceInfo>> = _systemTtsVoices.asStateFlow()
    private val _systemTtsActiveVoice = MutableStateFlow<SystemTtsVoiceInfo?>(null)
    val systemTtsActiveVoice: StateFlow<SystemTtsVoiceInfo?> = _systemTtsActiveVoice.asStateFlow()
    private val _systemTtsInitError = MutableStateFlow<String?>(null)
    val systemTtsInitError: StateFlow<String?> = _systemTtsInitError.asStateFlow()

    @Volatile
    private var activeSessionUsesSystemTts: Boolean = false

    private val systemTtsManager: SystemTtsQueueManager? = systemTtsBackend
        ?.takeIf { it.isSupportedOnPlatform }
        ?.let { backend ->
            SystemTtsQueueManager(
                backend = backend,
                callbacks = object : SystemTtsQueueManager.Callbacks {
                    override fun onStateUpdate(transform: (AudiobookPlaybackState) -> AudiobookPlaybackState) {
                        _state.update(transform)
                    }

                    override fun onSentenceStarted(item: QueuedSentence, queueIndex: Int) {
                        val book = currentBook ?: return
                        val remainingAhead = (queue.size - 1 - queueIndex).coerceAtLeast(0)
                        if (cachedReadingSettings.autoNextChapter && remainingAhead <= 2 && onNextChapterPrefetchCallback != null) {
                            val nextChapter = item.chapterIndex + 1
                            if (nextChapter < book.totalChapters) {
                                scope.launch(Dispatchers.IO) {
                                    runCatching { onNextChapterPrefetchCallback?.invoke(book, nextChapter) }
                                }
                            }
                        }
                        scope.launch(Dispatchers.IO) {
                            onProgressSyncCallback?.invoke(
                                book,
                                item.chapterIndex,
                                item.paragraphIndex,
                                item.sentenceIndex,
                                0L
                            )
                            repository.recordPlaybackHistory(
                                PlaybackHistoryRecord(
                                    id = UUID.randomUUID().toString(),
                                    bookId = book.id,
                                    chapterIndex = item.chapterIndex,
                                    paragraphIndex = item.paragraphIndex,
                                    sentenceIndex = item.sentenceIndex,
                                    narratorId = _state.value.narratorId,
                                    language = item.language,
                                    durationMs = 0L,
                                    playedAt = System.currentTimeMillis()
                                )
                            )
                        }
                    }

                    override fun onSentenceCompleted(item: QueuedSentence, queueIndex: Int, isChapterEnd: Boolean) {
                        val st = _state.value
                        val repeatCfg = cachedRepeatConfig
                        if (st.repeatSentence || repeatCfg.repeatEachSentence) {
                            val maxRepeats = repeatCfg.sentenceRepeatCount
                            if (maxRepeats == 0 || sentenceRepeatDone + 1 < maxRepeats) {
                                sentenceRepeatDone++
                                scope.launch {
                                    systemTtsManager?.jumpToQueueIndex(queueIndex, cachedSpeechSettings, true)
                                }
                                return
                            }
                        }
                        sentenceRepeatDone = 0

                        if (repeatCfg.repeatEachParagraph && item.isParagraphEnd) {
                            val maxPRepeats = repeatCfg.paragraphRepeatCount
                            if (maxPRepeats == 0 || paragraphRepeatDone + 1 < maxPRepeats) {
                                paragraphRepeatDone++
                                val paraStartIdx = queue.indexOfFirst {
                                    it.chapterIndex == item.chapterIndex && it.paragraphIndex == item.paragraphIndex
                                }.coerceAtLeast(0)
                                scope.launch {
                                    systemTtsManager?.jumpToQueueIndex(paraStartIdx, cachedSpeechSettings, st.repeatSentence)
                                }
                                return
                            }
                            paragraphRepeatDone = 0
                        }
                    }

                    override fun onAllUtterancesFinished(gen: Long, epoch: Long) {
                        scope.launch {
                            handleEndOfChapter(playbackGeneration.get(), synthesisEpoch.get())
                        }
                    }

                    override fun onPlaybackError(message: String) {
                        _state.update {
                            it.copy(
                                playbackState = PlaybackLifecycleState.ERROR,
                                isActive = false,
                                isPlaying = false,
                                isSynthesizing = false,
                                errorMessage = message
                            )
                        }
                    }

                    override fun onAudioFocusInterruption(transientPause: Boolean) {
                        if (activeSessionUsesSystemTts && _state.value.isPlaying) {
                            pause()
                        }
                    }

                    override fun syncMediaSession(
                        isPlaying: Boolean,
                        hasActiveItem: Boolean,
                        itemId: String,
                        title: String,
                        artist: String,
                        album: String,
                        coverPath: String?
                    ) {
                        audioPlayer.syncExternalSessionMetadata(
                            isPlaying = isPlaying,
                            hasActiveItem = hasActiveItem,
                            itemId = itemId,
                            title = title,
                            artist = artist,
                            album = album,
                            coverPath = coverPath
                        )
                    }
                }
            )
        }

    init {
        TtsPipelineDiagnostics.setActiveSpeechProvider(SpeechProvider.SHERPA_ONNX, isSystemTtsSupported)
        scope.launch {
            repository.observeSpeechSettings().collect { ss ->
                cachedSpeechSettings = ss
                TtsPipelineDiagnostics.setActiveSpeechProvider(ss.speechProvider, isSystemTtsSupported)
                _state.update { it.copy(activeSpeechProvider = ss.speechProvider) }
                applyTransitionPauses(ss)
                if (_state.value.isActive) {
                    applyAudioPolicy(ss, cachedReadingSettings)
                }
                if (activeSessionUsesSystemTts && systemTtsManager != null) {
                    systemTtsManager.updateRatePitchVolume(
                        paragraphPauseMs = ss.paragraphPauseMs,
                        chapterPauseMs = ss.chapterPauseMs
                    )
                }
            }
        }
        scope.launch {
            repository.observeSettings().collect { rs ->
                cachedReadingSettings = rs
                applyCacheLimit(rs)
                if (_state.value.isActive) {
                    schedulerWakeSignal.trySend(Unit)
                }
            }
        }
        scope.launch {
            repository.observeRepeatConfiguration().collect { rc ->
                cachedRepeatConfig = rc
            }
        }
        scope.launch {
            repository.observeSleepTimerConfiguration().collect { sc ->
                cachedSleepConfig = sc
            }
        }
        scope.launch {
            audioPlayer.state.collect { playerState ->
                val curSt = _state.value
                val expectedPreviewId = activePreviewItemId
                if (expectedPreviewId != null && playerState.currentItemId == expectedPreviewId) {
                    val nextPlaying = playerState.isPlaying
                    if (curSt.isPreviewPlaying != nextPlaying || playerState.errorMessage != null) {
                        _state.value = curSt.copy(
                            isPreviewPlaying = nextPlaying,
                            previewErrorMessage = playerState.errorMessage ?: curSt.previewErrorMessage
                        )
                        if (playerState.errorMessage != null) {
                            TtsPipelineDiagnostics.recordPreviewState("ERROR", curSt.previewingModelId)
                            TtsPipelineDiagnostics.recordFailure("previewAudio", IllegalStateException(playerState.errorMessage))
                        } else {
                            TtsPipelineDiagnostics.recordPreviewState(
                                if (nextPlaying) "PLAYING" else "IDLE",
                                if (nextPlaying) curSt.previewingModelId else null
                            )
                        }
                    }
                }
                if (!curSt.isActive || curSt.playbackState == PlaybackLifecycleState.STOPPING) {
                    return@collect
                }
                val expectedItemId = activePlaybackItemId
                if (playerState.errorMessage == null && (expectedItemId == null || playerState.currentItemId != expectedItemId)) {
                    return@collect
                }
                val itemMatches = expectedItemId != null && playerState.currentItemId == expectedItemId
                val align = if (curSt.activeSegmentId != null && curSt.activeSegmentId == currentAlignmentSegmentId) {
                    currentSentenceAlignment
                } else {
                    null
                }
                val activeWord = if (curSt.isActive && !curSt.isSynthesizing && align != null && itemMatches) {
                    WordTimingAligner.wordAtPosition(align, playerState.positionMs)
                } else {
                    null
                }

                val nextLifecycle = when {
                    playerState.errorMessage != null -> PlaybackLifecycleState.ERROR
                    explicitlyPaused.get() -> PlaybackLifecycleState.PAUSED
                    curSt.playbackState == PlaybackLifecycleState.LOADING ||
                        curSt.playbackState == PlaybackLifecycleState.BUFFERING -> curSt.playbackState
                    playerState.isPlaying -> PlaybackLifecycleState.PLAYING
                    curSt.playbackState == PlaybackLifecycleState.PAUSED -> PlaybackLifecycleState.PAUSED
                    else -> PlaybackLifecycleState.PAUSED
                }

                _state.value = curSt.copy(
                    playbackState = nextLifecycle,
                    isActive = nextLifecycle != PlaybackLifecycleState.STOPPED &&
                        nextLifecycle != PlaybackLifecycleState.IDLE &&
                        nextLifecycle != PlaybackLifecycleState.ERROR,
                    isPlaying = nextLifecycle == PlaybackLifecycleState.PLAYING,
                    isSynthesizing = nextLifecycle == PlaybackLifecycleState.LOADING || nextLifecycle == PlaybackLifecycleState.BUFFERING,
                    positionMs = if (itemMatches) playerState.positionMs else curSt.positionMs,
                    durationMs = if (itemMatches && playerState.durationMs > 0L) playerState.durationMs else curSt.durationMs,
                    volume = playerState.volume,
                    activeWordIndex = activeWord?.wordIndex ?: -1,
                    activeWordStartOffset = activeWord?.startOffsetInSentence ?: -1,
                    activeWordEndOffset = activeWord?.endOffsetInSentence ?: -1,
                    activeWordText = activeWord?.wordText.orEmpty(),
                    alignmentSource = align?.source ?: curSt.alignmentSource,
                    errorMessage = playerState.errorMessage ?: curSt.errorMessage
                )
            }
        }
        scope.launch {
            audioPlayer.completedItems.collect { completedId ->
                if (activePreviewItemId != null && completedId == activePreviewItemId) {
                    activePreviewItemId = null
                    _state.value = _state.value.copy(
                        isPreviewGenerating = false,
                        isPreviewPlaying = false,
                        previewingModelId = null,
                        previewingSpeakerId = null
                    )
                    TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
                }
                val st = _state.value
                if (!st.isActive || st.playbackState == PlaybackLifecycleState.STOPPING) return@collect
                val expected = activePlaybackItemId
                if (expected != null && completedId == expected) {
                    TtsPipelineDiagnostics.markSegmentPlaybackCompleted(
                        segmentId = expected,
                        playbackCompleteMs = TtsPipelineDiagnostics.monotonicMs()
                    )
                    if (explicitlyPaused.get()) {
                        val nextIdx = st.currentQueueIndex + 1
                        if (nextIdx < queue.size) {
                            val nextItem = queue[nextIdx]
                            activePlaybackItemId = null
                            _state.value = st.copy(
                                currentQueueIndex = nextIdx,
                                paragraphIndex = nextItem.paragraphIndex,
                                sentenceIndex = nextItem.sentenceIndex,
                                activeSegmentId = nextItem.segmentId,
                                isPlaying = false
                            )
                        }
                        return@collect
                    }
                    handleCurrentSentenceCompleted()
                }
            }
        }
        scope.launch {
            audioPlayer.externalCommands.collect { cmd ->
                handleExternalMediaCommand(cmd)
            }
        }
    }

    fun setCallbacks(
        onChapterFinished: suspend (BookRecord, nextChapterIndex: Int) -> Unit,
        onProgressSync: suspend (BookRecord, chapterIndex: Int, paragraphIndex: Int, sentenceIndex: Int, positionMs: Long) -> Unit,
        onPlaylistAdvance: (suspend (currentBookId: String, shuffle: Boolean) -> Unit)? = null,
        onHeadsetBookmark: (suspend (BookRecord, Int, Int, Int) -> Unit)? = null,
        onVisibleSentenceRequest: (() -> Pair<Int, Int>?)? = null,
        onNextChapterPrefetch: (suspend (BookRecord, nextChapterIndex: Int) -> Pair<String, List<ParagraphRecord>>?)? = null
    ) {
        onChapterFinishedCallback = onChapterFinished
        onProgressSyncCallback = onProgressSync
        onPlaylistAdvanceCallback = onPlaylistAdvance
        onHeadsetBookmarkCallback = onHeadsetBookmark
        onVisibleSentenceRequestCallback = onVisibleSentenceRequest
        if (onNextChapterPrefetch != null) {
            onNextChapterPrefetchCallback = onNextChapterPrefetch
        }
    }

    /**
     * Pre-initializes the selected voice model and executes a tiny short warm-up synthesis
     * in the background (without blocking UI) so first Play starts immediately from warm arenas.
     */
    fun prewarmSelectedVoice(
        languageOverride: String? = null,
        bookId: String? = null
    ) {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (_state.value.isPlaying || _state.value.isActive) return
        val requestedLang = languageOverride?.let {
            if (it.startsWith("hi", ignoreCase = true)) "hi" else "en"
        }
        val targetKey = "${requestedLang ?: "default"}|${bookId.orEmpty()}"
        synchronized(prewarmControlLock) {
            if (prewarmJob?.isActive == true && activePrewarmTargetKey == targetKey) {
                return
            }
            prewarmJob?.cancel()
            activePrewarmTargetKey = targetKey
            prewarmJob = scope.launch {
                var resolvedModelId: String? = null
                var resolvedSpeakerId = 0
                var resolvedSpeakerName: String? = null
                try {
                    val initStartNano = TtsPipelineDiagnostics.nowNano()
                    val speechSettings = runCatching { repository.getSpeechSettings() }.getOrDefault(SpeechSettingsRecord())
                    if (speechSettings.speechProvider == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager != null) {
                        val res = refreshSystemTtsCatalog(speechSettings.systemTtsEnginePackage)
                        val v = res?.resolvedVoice
                        if (res != null && res.success && v != null && !_state.value.isActive) {
                            _state.value = _state.value.copy(
                                activeSpeechProvider = SpeechProvider.ANDROID_SYSTEM_TTS,
                                activeModelId = "system_tts:${v.id}",
                                activeSpeakerName = "${v.name} · ${v.engineName}",
                                language = v.language
                            )
                        }
                        return@launch
                    } else if (isSystemTtsSupported && _systemTtsVoices.value.isEmpty()) {
                        // Discover installed Android voices opportunistically in background without changing active Sherpa model
                        scope.launch(Dispatchers.IO) {
                            runCatching { refreshSystemTtsCatalog(speechSettings.systemTtsEnginePackage) }
                        }
                    }
                    val settings = runCatching { repository.getSettings() }.getOrNull() ?: return@launch
                    val lang = requestedLang ?: if (settings.defaultLanguage.startsWith("hi", ignoreCase = true)) "hi" else "en"
                    if (!isActive || _state.value.isPlaying || _state.value.isActive) return@launch
                    val modelsDir = settings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir
                    val bookPref = bookId?.let { runCatching { repository.getBookVoicePreference(it) }.getOrNull() }
                    val resolved = resolveVoiceConfiguration(
                        bookId = bookId,
                        narratorId = settings.defaultNarratorId,
                        language = lang,
                        overrideModelId = null,
                        bookPref = bookPref
                    )
                    if (resolved !is VoiceResolutionResult.Ready) return@launch
                    if (resolved.model.installStatus != ModelInstallStatus.READY) return@launch

                    resolvedModelId = resolved.model.id
                    resolvedSpeakerId = resolved.speakerId
                    val speakerName = VerifiedModelCatalog.speakerOptionsFor(resolved.model.id)
                        .firstOrNull { it.speakerId == resolved.speakerId }?.name
                        ?: resolved.model.speakerName
                    resolvedSpeakerName = speakerName

                    val key = "${resolved.model.id}|${resolved.language}|${settings.ttsThreads}"
                    if (speechEngine.loadedModelId == resolved.model.id && loadedEngineKey == key) {
                        TtsPipelineDiagnostics.recordEngineStatus(
                            modelId = resolved.model.id,
                            speakerId = resolved.speakerId,
                            speakerName = speakerName,
                            status = EngineInitStatus.READY
                        )
                        return@launch
                    }

                    val files = getCachedOrInspectFiles(resolved.model, modelsDir) ?: return@launch
                    if (!files.onnxModelFile.exists() || !files.tokensFile.exists()) return@launch
                    if (!isActive || _state.value.isPlaying || _state.value.isActive) return@launch

                    TtsPipelineDiagnostics.recordEngineStatus(
                        modelId = resolved.model.id,
                        speakerId = resolved.speakerId,
                        speakerName = speakerName,
                        status = EngineInitStatus.INITIALIZING
                    )

                    val launchCfg = buildLaunchConfig(resolved.model, files, resolved.language, settings.ttsThreads)
                    val loadStartNano = TtsPipelineDiagnostics.nowNano()
                    val loadRes = synthMutex.withLock {
                        coroutineContext.ensureActive()
                        if (_state.value.isPlaying || _state.value.isActive) {
                            return@withLock Result.failure(CancellationException("Playback started before prewarm load"))
                        }
                        speechEngine.loadModel(launchCfg)
                    }
                    val loadMs = TtsPipelineDiagnostics.sinceNanoMs(loadStartNano)
                    if (loadRes.isFailure) {
                        loadedEngineKey = null
                        TtsPipelineDiagnostics.recordEngineStatus(
                            modelId = resolved.model.id,
                            speakerId = resolved.speakerId,
                            speakerName = speakerName,
                            status = EngineInitStatus.ERROR,
                            loadMs = loadMs
                        )
                        return@launch
                    }
                    loadedEngineKey = key

                    // Short warm-up synthesis (~0.4s clip) to prime ONNX Runtime buffers/JIT cleanly
                    TtsPipelineDiagnostics.recordEngineStatus(
                        modelId = resolved.model.id,
                        speakerId = resolved.speakerId,
                        speakerName = speakerName,
                        status = EngineInitStatus.WARMING_UP,
                        loadMs = loadMs
                    )
                    val warmStartNano = TtsPipelineDiagnostics.nowNano()
                    val warmupText = if (resolved.language == "hi") "नमस्ते।" else "Hi."
                    val warmRes = synthMutex.withLock {
                        coroutineContext.ensureActive()
                        if (!_state.value.isPlaying && !_state.value.isActive && speechEngine.loadedModelId == resolved.model.id) {
                            speechEngine.synthesize(warmupText, resolved.speakerId, 1.0f)
                        } else {
                            Result.failure(CancellationException("Playback became active before warmup synthesis"))
                        }
                    }
                    val warmMs = TtsPipelineDiagnostics.sinceNanoMs(warmStartNano)
                    if (warmRes.isFailure) {
                        TtsPipelineDiagnostics.recordEngineStatus(
                            modelId = resolved.model.id,
                            speakerId = resolved.speakerId,
                            speakerName = speakerName,
                            status = EngineInitStatus.ERROR,
                            loadMs = loadMs,
                            warmupMs = warmMs
                        )
                        return@launch
                    }
                    val totalInitMs = TtsPipelineDiagnostics.sinceNanoMs(initStartNano)

                    TtsPipelineDiagnostics.recordEngineStatus(
                        modelId = resolved.model.id,
                        speakerId = resolved.speakerId,
                        speakerName = speakerName,
                        status = EngineInitStatus.READY,
                        initDurationMs = totalInitMs,
                        loadMs = loadMs,
                        warmupMs = warmMs
                    )

                    if (!_state.value.isActive) {
                        _state.value = _state.value.copy(
                            activeModelId = resolved.model.id,
                            activeSpeakerId = resolved.speakerId,
                            activeSpeakerName = speakerName,
                            language = resolved.language
                        )
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Prewarming must never crash the app or block subsequent explicit Play/Preview.
                    TtsPipelineDiagnostics.recordEngineStatus(
                        modelId = resolvedModelId,
                        speakerId = resolvedSpeakerId,
                        speakerName = resolvedSpeakerName,
                        status = EngineInitStatus.ERROR
                    )
                } finally {
                    synchronized(prewarmControlLock) {
                        if (activePrewarmTargetKey == targetKey) {
                            activePrewarmTargetKey = null
                        }
                    }
                }
            }
        }
    }

    suspend fun buildSentenceQueue(
        book: BookRecord,
        chapterTitle: String,
        chapterIndex: Int,
        paragraphs: List<ParagraphRecord>,
        speechSettings: SpeechSettingsRecord,
        activeModelId: String? = null
    ): List<QueuedSentence> {
        val dictionaries = repository.getAllPronunciationDictionaries()
        val entries = repository.getAllPronunciationEntries()
        val customRules = parseCustomRules(speechSettings.customReadingRulesJson)
        val effectiveParagraphs = applyHtmlHeadingSlice(book, paragraphs, speechSettings)
        return buildSentenceSlice(
            book = book,
            chapterTitle = chapterTitle,
            chapterIndex = chapterIndex,
            effectiveParagraphs = effectiveParagraphs,
            speechSettings = speechSettings,
            activeModelId = activeModelId,
            dictionaries = dictionaries,
            entries = entries,
            customRules = customRules,
            includeChapterAnnouncement = true,
            markChapterEndOnLast = true,
            startingQueueIndex = 0
        )
    }

    private fun applyHtmlHeadingSlice(
        book: BookRecord,
        paragraphs: List<ParagraphRecord>,
        speechSettings: SpeechSettingsRecord
    ): List<ParagraphRecord> {
        return if (book.format == BookFormat.HTML && speechSettings.startHtmlFromFirstHeading) {
            val firstHeadingIdx = paragraphs.indexOfFirst {
                it.kind == ParagraphKind.HEADING_1 || it.kind == ParagraphKind.HEADING_2 || it.kind == ParagraphKind.HEADING_3
            }
            if (firstHeadingIdx > 0) paragraphs.drop(firstHeadingIdx) else paragraphs
        } else {
            paragraphs
        }
    }

    private fun buildSentenceSlice(
        book: BookRecord,
        chapterTitle: String,
        chapterIndex: Int,
        effectiveParagraphs: List<ParagraphRecord>,
        speechSettings: SpeechSettingsRecord,
        activeModelId: String?,
        dictionaries: List<PronunciationDictionaryRecord>,
        entries: List<PronunciationEntryRecord>,
        customRules: List<CustomReadingRule>,
        includeChapterAnnouncement: Boolean,
        markChapterEndOnLast: Boolean,
        startingQueueIndex: Int
    ): List<QueuedSentence> {
        val items = mutableListOf<QueuedSentence>()
        if (includeChapterAnnouncement &&
            speechSettings.announceChapterTitles &&
            chapterTitle.isNotBlank() &&
            effectiveParagraphs.firstOrNull()?.text?.equals(chapterTitle, ignoreCase = true) != true
        ) {
            val chSpoken = PronunciationPipeline.transformText(
                originalText = chapterTitle,
                bookId = book.id,
                fallbackLanguage = book.language,
                activeModelId = activeModelId,
                settings = speechSettings,
                dictionaries = dictionaries,
                entries = entries,
                customRules = customRules
            )
            if (chSpoken.spokenText.isNotBlank()) {
                items += QueuedSentence(
                    globalQueueIndex = startingQueueIndex,
                    bookId = book.id,
                    chapterIndex = chapterIndex,
                    paragraphIndex = effectiveParagraphs.firstOrNull()?.paragraphIndex ?: 0,
                    sentenceIndex = -1,
                    originalText = chapterTitle,
                    spokenText = chSpoken.spokenText,
                    language = chSpoken.detectedLanguage,
                    isParagraphEnd = true,
                    isChapterEnd = effectiveParagraphs.isEmpty()
                )
            }
        }

        for (p in effectiveParagraphs) {
            val prepared = PronunciationPipeline.prepareParagraphSentences(
                paragraph = p,
                bookId = book.id,
                bookLanguage = book.language,
                activeModelId = activeModelId,
                settings = speechSettings,
                dictionaries = dictionaries,
                entries = entries,
                customRules = customRules
            )
            prepared.forEachIndexed { idx, seg ->
                items += QueuedSentence(
                    globalQueueIndex = startingQueueIndex + items.size,
                    bookId = book.id,
                    chapterIndex = chapterIndex,
                    paragraphIndex = p.paragraphIndex,
                    sentenceIndex = seg.sentenceIndex,
                    originalText = seg.originalText,
                    spokenText = seg.spokenText,
                    language = seg.detectedLanguage,
                    isParagraphEnd = idx == prepared.lastIndex,
                    isChapterEnd = false,
                    preferredVoiceId = seg.preferredVoiceId,
                    wordTokens = WordTokenMapper.tokenizeSentence(seg.originalText, seg.appliedRules)
                )
            }
        }

        if (markChapterEndOnLast && items.isNotEmpty()) {
            val last = items.last()
            items[items.lastIndex] = last.copy(isChapterEnd = true)
        }
        return items
    }

    fun startPlayback(
        book: BookRecord,
        chapterTitle: String,
        chapterIndex: Int,
        paragraphs: List<ParagraphRecord>,
        startParagraphIndex: Int = 0,
        startSentenceIndex: Int = 0,
        narratorId: String? = null,
        speedOverride: Float? = null,
        pitchOverride: Float? = null,
        isChapterTransition: Boolean = false
    ) {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        synchronized(prewarmControlLock) {
            prewarmJob?.cancel()
            prewarmJob = null
            activePrewarmTargetKey = null
        }
        queueBuildJob?.cancel()
        queueBuildJob = null

        val gen = playbackGeneration.incrementAndGet()
        val epoch = synthesisEpoch.incrementAndGet()
        explicitlyPaused.set(false)
        sessionStartNano = TtsPipelineDiagnostics.nowNano()
        lastSegmentEndedNano = 0L
        awaitingFirstAudioLatency = true
        lastQueuePrepMs = 0L
        lastInspectFilesMs = 0L
        lastModelLoadMs = 0L
        playJob?.cancel()
        prebufferJob?.cancel()
        activePrebufferGen = -1L
        activePrebufferEpoch = -1L
        schedulerFromIndex.set(0)
        clearInFlightSynths()
        sessionUnderrunCounter.set(0)
        cachedResolvedVoice = null
        TtsPipelineDiagnostics.recordPerformanceWarning(false, null)
        activePlaybackItemId = null
        currentSentenceAlignment = null
        currentAlignmentSegmentId = null

        _state.value = _state.value.copy(
            playbackState = PlaybackLifecycleState.LOADING,
            isActive = true,
            isPlaying = false,
            isSynthesizing = true,
            bookId = book.id,
            bookTitle = book.title,
            chapterTitle = chapterTitle,
            chapterIndex = chapterIndex,
            activeWordIndex = -1,
            activeWordStartOffset = -1,
            activeWordEndOffset = -1,
            activeWordText = "",
            errorMessage = null,
            unavailableVoiceReason = null
        )

        playJob = scope.launch {
            if (gen != playbackGeneration.get()) return@launch
            val readingSettings = repository.getSettings()
            val speechSettings = repository.getSpeechSettings()
            val repeatConfig = repository.getRepeatConfiguration()
            val sleepConfig = repository.getSleepTimerConfiguration()
            val profilesMap = repository.getVoiceProfiles().associateBy { it.id }
            val modelsMap = repository.getAllModels().associateBy { it.id }
            val bookOverride = repository.getBookVoicePreference(book.id)

            cachedReadingSettings = readingSettings
            cachedSpeechSettings = speechSettings
            cachedRepeatConfig = repeatConfig
            cachedSleepConfig = sleepConfig
            cachedVoiceProfiles = profilesMap
            cachedModelsById = modelsMap
            cachedBookPref = bookOverride

            applyCacheLimit(readingSettings)
            applyTransitionPauses(speechSettings)
            applyAudioPolicy(speechSettings, readingSettings)

            if (isChapterTransition && speechSettings.chapterTransitionChime) {
                playChapterChime()
                if (gen != playbackGeneration.get()) return@launch
            }

            val useSystemTts = (speechSettings.speechProvider == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager != null)
            activeSessionUsesSystemTts = useSystemTts

            val activeNarrator = narratorId ?: readingSettings.defaultNarratorId
            val resolvedInitial = if (useSystemTts) null else resolveVoiceConfiguration(
                bookId = book.id,
                narratorId = activeNarrator,
                language = book.language,
                overrideModelId = null,
                bookPref = bookOverride,
                profilesOverride = profilesMap,
                modelsOverride = modelsMap,
                settingsOverride = readingSettings
            )
            val activeModelForPipeline = if (useSystemTts) {
                "system_tts:${speechSettings.systemTtsVoiceId ?: "default"}"
            } else {
                (resolvedInitial as? VoiceResolutionResult.Ready)?.model?.id
            }
            val voiceCfg = resolveVoiceRateConfig(activeNarrator, book.language, speechSettings, activeModelForPipeline)
            val activeSpeed = speedOverride ?: voiceCfg.first
            val activePitch = pitchOverride ?: voiceCfg.second

            // Incremental queue initialization: prepare starting paragraph window immediately (< 3ms),
            // leaving trailing chapter paragraphs for a background builder so Play begins without document delay.
            val qPrepStartNano = TtsPipelineDiagnostics.nowNano()
            val dictionaries = repository.getAllPronunciationDictionaries()
            val entries = repository.getAllPronunciationEntries()
            val customRules = parseCustomRules(speechSettings.customReadingRulesJson)
            val effectiveParagraphs = applyHtmlHeadingSlice(book, paragraphs, speechSettings)
            val anchorListIdx = effectiveParagraphs.indexOfFirst { it.paragraphIndex >= startParagraphIndex }.let {
                if (it >= 0) it else 0
            }
            val initialEndListIdx = minOf(effectiveParagraphs.size, anchorListIdx + 4)
            val initialSlice = if (effectiveParagraphs.isEmpty()) emptyList() else effectiveParagraphs.subList(anchorListIdx, initialEndListIdx)
            val prefixParagraphs = if (anchorListIdx > 0) effectiveParagraphs.subList(0, anchorListIdx) else emptyList()
            val trailingParagraphs = if (initialEndListIdx < effectiveParagraphs.size) effectiveParagraphs.subList(initialEndListIdx, effectiveParagraphs.size) else emptyList()

            val initialQueue = buildSentenceSlice(
                book = book,
                chapterTitle = chapterTitle,
                chapterIndex = chapterIndex,
                effectiveParagraphs = initialSlice,
                speechSettings = speechSettings,
                activeModelId = activeModelForPipeline,
                dictionaries = dictionaries,
                entries = entries,
                customRules = customRules,
                includeChapterAnnouncement = (anchorListIdx == 0),
                markChapterEndOnLast = prefixParagraphs.isEmpty() && trailingParagraphs.isEmpty(),
                startingQueueIndex = 0
            )
            lastQueuePrepMs = TtsPipelineDiagnostics.sinceNanoMs(qPrepStartNano)
            if (gen != playbackGeneration.get()) return@launch

            if (initialQueue.isEmpty() && effectiveParagraphs.isEmpty()) {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.ERROR,
                    isActive = false,
                    isPlaying = false,
                    isSynthesizing = false,
                    errorMessage = "This chapter has no readable text to synthesize."
                )
                return@launch
            }

            // If initial 4-paragraph slice happened to be empty headings/filtered ads, fallback to full synchronous scan
            val firstPlayableQueue = if (initialQueue.isNotEmpty()) initialQueue else {
                buildSentenceSlice(
                    book = book,
                    chapterTitle = chapterTitle,
                    chapterIndex = chapterIndex,
                    effectiveParagraphs = effectiveParagraphs,
                    speechSettings = speechSettings,
                    activeModelId = activeModelForPipeline,
                    dictionaries = dictionaries,
                    entries = entries,
                    customRules = customRules,
                    includeChapterAnnouncement = true,
                    markChapterEndOnLast = true,
                    startingQueueIndex = 0
                )
            }
            if (firstPlayableQueue.isEmpty()) {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.ERROR,
                    isActive = false,
                    isPlaying = false,
                    isSynthesizing = false,
                    errorMessage = "This chapter has no readable text to synthesize."
                )
                return@launch
            }

            synchronized(queueLock) {
                currentBook = book
                currentChapterTitle = chapterTitle
                queue = firstPlayableQueue
                pendingPrefixParagraphs = if (initialQueue.isNotEmpty()) prefixParagraphs else emptyList()
                pendingPrefixActiveModelId = activeModelForPipeline
            }
            sentenceRepeatDone = 0
            paragraphRepeatDone = 0
            if (!isChapterTransition) {
                documentRepeatDone = 0
            }

            // Append ONLY trailing paragraphs asynchronously so indices 0..firstPlayableQueue.lastIndex NEVER shift!
            if (initialQueue.isNotEmpty() && trailingParagraphs.isNotEmpty()) {
                queueBuildJob = scope.launch {
                    val afterItems = buildSentenceSlice(
                        book = book,
                        chapterTitle = chapterTitle,
                        chapterIndex = chapterIndex,
                        effectiveParagraphs = trailingParagraphs,
                        speechSettings = speechSettings,
                        activeModelId = activeModelForPipeline,
                        dictionaries = dictionaries,
                        entries = entries,
                        customRules = customRules,
                        includeChapterAnnouncement = false,
                        markChapterEndOnLast = true,
                        startingQueueIndex = firstPlayableQueue.size
                    )
                    if (!isActive || gen != playbackGeneration.get() || afterItems.isEmpty()) return@launch
                    synchronized(queueLock) {
                        if (gen != playbackGeneration.get()) return@synchronized
                        val base = queue.mapIndexed { idx, q ->
                            q.copy(globalQueueIndex = idx, isChapterEnd = false)
                        }
                        val tailOffset = base.size
                        val shiftedTail = afterItems.mapIndexed { idx, q ->
                            q.copy(globalQueueIndex = tailOffset + idx, isChapterEnd = idx == afterItems.lastIndex)
                        }
                        val merged = base + shiftedTail
                        queue = merged
                        val curSt = _state.value
                        if (curSt.isActive) {
                            _state.value = curSt.copy(totalQueuedSentences = merged.size)
                        }
                        if (useSystemTts) {
                            scope.launch {
                                systemTtsManager?.updateFullQueue(merged)
                            }
                        }
                    }
                }
            }

            val startIdx = if (startParagraphIndex == 0 && startSentenceIndex == 0 && firstPlayableQueue.firstOrNull()?.sentenceIndex == -1) {
                0
            } else {
                firstPlayableQueue.indexOfFirst {
                    it.sentenceIndex >= 0 && (
                        it.paragraphIndex > startParagraphIndex ||
                            (it.paragraphIndex == startParagraphIndex && it.sentenceIndex >= startSentenceIndex)
                        )
                }.let { if (it >= 0) it else 0 }
            }

            val firstItem = firstPlayableQueue[startIdx]
            val nextItem = firstPlayableQueue.getOrNull(startIdx + 1)

            _state.value = _state.value.copy(
                playbackState = PlaybackLifecycleState.BUFFERING,
                isActive = true,
                isSynthesizing = true,
                bookId = book.id,
                bookTitle = book.title,
                chapterTitle = chapterTitle,
                chapterIndex = chapterIndex,
                paragraphIndex = firstItem.paragraphIndex,
                sentenceIndex = firstItem.sentenceIndex,
                activeSegmentId = firstItem.segmentId,
                nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
                nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
                totalQueuedSentences = queue.size,
                currentQueueIndex = startIdx,
                narratorId = activeNarrator,
                activeModelId = activeModelForPipeline,
                activeSpeakerId = (resolvedInitial as? VoiceResolutionResult.Ready)?.speakerId ?: 0,
                isPerBookVoiceOverride = bookOverride != null,
                speed = activeSpeed,
                pitch = activePitch,
                volume = speechSettings.playbackVolume,
                repeatSentence = repeatConfig.repeatEachSentence,
                repeatMode = repeatConfig.repeatMode,
                autoNextChapter = readingSettings.autoNextChapter,
                errorMessage = null,
                unavailableVoiceReason = null
            )

            if (sleepConfig.enabled && _state.value.sleepTimerRemainingSeconds == null) {
                setSleepTimer(sleepConfig.durationMinutes)
            }

            if (useSystemTts && systemTtsManager != null) {
                val sysRes = systemTtsManager.startQueuePlayback(
                    book = book,
                    chapterTitle = chapterTitle,
                    sentences = synchronized(queueLock) { queue },
                    startQueueIndex = startIdx,
                    speechSettings = speechSettings,
                    speed = activeSpeed,
                    pitch = activePitch,
                    volume = speechSettings.playbackVolume,
                    repeatSentence = repeatConfig.repeatEachSentence
                )
                sysRes.onSuccess { v ->
                    _systemTtsActiveVoice.value = v
                    _systemTtsInitError.value = null
                    _state.update {
                        it.copy(
                            activeSpeechProvider = SpeechProvider.ANDROID_SYSTEM_TTS,
                            activeModelId = "system_tts:${v.id}",
                            activeSpeakerName = "${v.name} · ${v.engineName}"
                        )
                    }
                }.onFailure { err ->
                    _systemTtsInitError.value = err.message
                    _state.update {
                        it.copy(
                            playbackState = PlaybackLifecycleState.ERROR,
                            isActive = false,
                            isPlaying = false,
                            isSynthesizing = false,
                            errorMessage = err.message ?: "Android System TTS unavailable."
                        )
                    }
                }
            } else if (speechSettings.speakImmediately) {
                synthesizeAndPlayQueueIndex(startIdx, gen, epoch)
            } else {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.PAUSED,
                    isPlaying = false,
                    isSynthesizing = false,
                    paragraphIndex = firstItem.paragraphIndex,
                    sentenceIndex = firstItem.sentenceIndex,
                    activeSegmentId = firstItem.segmentId
                )
            }
        }
    }

    fun togglePlayPause() {
        val st = _state.value
        if (!st.isActive) return
        if (st.playbackState == PlaybackLifecycleState.PLAYING) {
            pause()
        } else if (st.playbackState == PlaybackLifecycleState.PAUSED) {
            resume()
        }
    }

    fun pause() {
        val st = _state.value
        if (!st.isActive || st.playbackState == PlaybackLifecycleState.PAUSED || st.playbackState == PlaybackLifecycleState.STOPPED) return
        explicitlyPaused.set(true)
        _state.value = st.copy(
            playbackState = PlaybackLifecycleState.PAUSED,
            isPlaying = false,
            isSynthesizing = false
        )
        TtsPipelineDiagnostics.updatePlaybackContext(
            playbackState = PlaybackLifecycleState.PAUSED.name,
            modelId = st.activeModelId,
            speakerId = st.activeSpeakerId,
            speakerName = st.activeSpeakerName,
            queueDepth = (queue.size - 1 - st.currentQueueIndex).coerceAtLeast(0),
            readySentenceCount = st.prebufferedSentenceCount
        )
        if (activeSessionUsesSystemTts) {
            systemTtsManager?.pausePlaybackImmediate()
        } else {
            audioPlayer.pause()
        }
        val book = currentBook
        if (book != null) {
            scope.launch {
                onProgressSyncCallback?.invoke(
                    book,
                    st.chapterIndex,
                    st.paragraphIndex.coerceAtLeast(0),
                    st.sentenceIndex.coerceAtLeast(0),
                    st.positionMs
                )
            }
        }
    }

    fun resume() {
        val st = _state.value
        if (!st.isActive) return
        explicitlyPaused.set(false)
        val gen = playbackGeneration.get()
        val epoch = synthesisEpoch.get()
        scope.launch {
            val speechSettings = repository.getSpeechSettings()
            if (speechSettings.startFromFirstVisibleIfOutside) {
                val visible = onVisibleSentenceRequestCallback?.invoke()
                if (visible != null && visible.first != st.paragraphIndex && queue.isNotEmpty()) {
                    val idx = queue.indexOfFirst { it.paragraphIndex >= visible.first }
                    if (idx >= 0) {
                        jumpToQueueIndex(idx)
                        return@launch
                    }
                }
            }
            val expectedItem = activePlaybackItemId
            if (activeSessionUsesSystemTts && systemTtsManager != null) {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.PLAYING,
                    isPlaying = true,
                    isSynthesizing = false
                )
                systemTtsManager.resumePlayback(speechSettings)
            } else if (expectedItem != null && audioPlayer.state.value.currentItemId == expectedItem) {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.PLAYING,
                    isPlaying = true,
                    isSynthesizing = false
                )
                audioPlayer.resume()
            } else if (queue.isNotEmpty()) {
                jumpToQueueIndex(st.currentQueueIndex.coerceIn(0, queue.lastIndex))
            } else if (gen == playbackGeneration.get() && epoch == synthesisEpoch.get()) {
                _state.value = _state.value.copy(playbackState = PlaybackLifecycleState.IDLE, isActive = false)
            }
        }
    }

    fun stop() {
        playbackGeneration.incrementAndGet()
        synthesisEpoch.incrementAndGet()
        explicitlyPaused.set(false)
        _state.value = _state.value.copy(
            playbackState = PlaybackLifecycleState.STOPPING,
            isActive = false,
            isPlaying = false,
            isSynthesizing = false,
            activeWordIndex = -1,
            activeWordStartOffset = -1,
            activeWordEndOffset = -1,
            activeWordText = ""
        )

        playJob?.cancel()
        prebufferJob?.cancel()
        queueBuildJob?.cancel()
        sleepTimerJob?.cancel()
        playJob = null
        prebufferJob = null
        queueBuildJob = null
        sleepTimerJob = null
        activePrebufferGen = -1L
        activePrebufferEpoch = -1L
        schedulerFromIndex.set(0)
        clearInFlightSynths()
        releaseExtraWorkers()
        cachedResolvedVoice = null
        activePlaybackItemId = null
        val wasSystemTts = activeSessionUsesSystemTts
        activeSessionUsesSystemTts = false

        if (wasSystemTts) {
            systemTtsManager?.stopPlaybackImmediate()
        }
        audioPlayer.stop()
        synchronized(queueLock) {
            queue = emptyList()
            pendingPrefixParagraphs = emptyList()
            pendingPrefixActiveModelId = null
        }
        currentBook = null
        currentSentenceAlignment = null
        currentAlignmentSegmentId = null

        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            val settings = runCatching { repository.getSettings() }.getOrNull()
            if (settings != null && settings.lowMemoryMode && settings.unloadUnusedModels) {
                loadedEngineKey = null
                speechEngine.unloadModel()
                TtsPipelineDiagnostics.recordEngineStatus(null, 0, null, EngineInitStatus.NOT_INITIALIZED)
            } else if (settings != null && settings.unloadUnusedModels) {
                // Grace period avoids throwing away a warm 2-second model during quick stop/play or chapter jumps
                delay(60_000L)
                if (!_state.value.isActive && !_state.value.isPlaying) {
                    loadedEngineKey = null
                    speechEngine.unloadModel()
                    TtsPipelineDiagnostics.recordEngineStatus(null, 0, null, EngineInitStatus.NOT_INITIALIZED)
                }
            }
        }

        _state.value = AudiobookPlaybackState(
            playbackState = PlaybackLifecycleState.STOPPED,
            isActive = false,
            isPlaying = false,
            isSynthesizing = false,
            paragraphIndex = -1,
            sentenceIndex = -1,
            activeSegmentId = null,
            activeWordIndex = -1,
            activeWordStartOffset = -1,
            activeWordEndOffset = -1,
            activeWordText = "",
            nextSentenceParagraphIndex = -1,
            nextSentenceIndex = -1,
            narratorId = _state.value.narratorId,
            activeModelId = _state.value.activeModelId,
            activeSpeakerId = _state.value.activeSpeakerId,
            activeSpeakerName = _state.value.activeSpeakerName,
            language = _state.value.language,
            speed = _state.value.speed,
            pitch = _state.value.pitch,
            volume = _state.value.volume,
            activeSpeechProvider = _state.value.activeSpeechProvider
        )
        TtsPipelineDiagnostics.updatePlaybackContext(
            playbackState = PlaybackLifecycleState.STOPPED.name,
            modelId = _state.value.activeModelId,
            speakerId = _state.value.activeSpeakerId,
            speakerName = _state.value.activeSpeakerName,
            queueDepth = 0,
            readySentenceCount = 0
        )
    }

    fun nextSentence(count: Int? = null) {
        val st = _state.value
        if (!st.isActive || queue.isEmpty()) return
        val skip = (count ?: cachedSpeechSettings.skipSentenceCount).coerceAtLeast(1)
        val next = st.currentQueueIndex + skip
        if (next < queue.size) {
            val targetItem = queue[next]
            sentenceRepeatDone = 0
            _state.value = st.copy(
                currentQueueIndex = next,
                paragraphIndex = targetItem.paragraphIndex,
                sentenceIndex = targetItem.sentenceIndex,
                activeSegmentId = targetItem.segmentId
            )
            jumpToQueueIndex(next)
        } else {
            scope.launch {
                handleEndOfChapter(playbackGeneration.get(), synthesisEpoch.get())
            }
        }
    }

    private suspend fun ensurePrefixMaterialized(): Int {
        val prefix = pendingPrefixParagraphs
        val book = currentBook ?: return 0
        if (prefix.isEmpty()) return 0
        val speechSettings = repository.getSpeechSettings()
        val beforeItems = buildSentenceSlice(
            book = book,
            chapterTitle = currentChapterTitle,
            chapterIndex = _state.value.chapterIndex,
            effectiveParagraphs = prefix,
            speechSettings = speechSettings,
            activeModelId = pendingPrefixActiveModelId,
            dictionaries = repository.getAllPronunciationDictionaries(),
            entries = repository.getAllPronunciationEntries(),
            customRules = parseCustomRules(speechSettings.customReadingRulesJson),
            includeChapterAnnouncement = true,
            markChapterEndOnLast = false,
            startingQueueIndex = 0
        )
        synchronized(queueLock) {
            if (pendingPrefixParagraphs.isEmpty()) return 0
            pendingPrefixParagraphs = emptyList()
            if (beforeItems.isEmpty()) return 0
            val merged = (beforeItems + queue).mapIndexed { idx, q ->
                q.copy(globalQueueIndex = idx, isChapterEnd = idx == beforeItems.size + queue.size - 1)
            }
            queue = merged
            _state.value = _state.value.copy(
                currentQueueIndex = _state.value.currentQueueIndex + beforeItems.size,
                totalQueuedSentences = merged.size
            )
            if (activeSessionUsesSystemTts) {
                scope.launch { systemTtsManager?.updateFullQueue(merged) }
            }
            return beforeItems.size
        }
    }

    fun previousSentence(count: Int? = null) {
        val st = _state.value
        if (!st.isActive || queue.isEmpty()) return
        if (!activeSessionUsesSystemTts && st.positionMs > 2500L && count == null) {
            audioPlayer.seekToMs(0L)
            return
        }
        val skip = (count ?: cachedSpeechSettings.skipSentenceCount).coerceAtLeast(1)
        val optimisticPrev = (st.currentQueueIndex - skip).coerceAtLeast(0)
        if (st.currentQueueIndex - skip >= 0 || pendingPrefixParagraphs.isEmpty()) {
            val targetItem = queue.getOrNull(optimisticPrev)
            sentenceRepeatDone = 0
            _state.value = st.copy(
                currentQueueIndex = optimisticPrev,
                paragraphIndex = targetItem?.paragraphIndex ?: st.paragraphIndex,
                sentenceIndex = targetItem?.sentenceIndex ?: st.sentenceIndex,
                activeSegmentId = targetItem?.segmentId ?: st.activeSegmentId
            )
            jumpToQueueIndex(optimisticPrev)
            return
        }
        scope.launch {
            val baseIdx = st.currentQueueIndex + ensurePrefixMaterialized()
            val prev = (baseIdx - skip).coerceAtLeast(0)
            sentenceRepeatDone = 0
            jumpToQueueIndex(prev)
        }
    }

    fun jumpToParagraph(paragraphIndex: Int) {
        scope.launch {
            if (pendingPrefixParagraphs.isNotEmpty() &&
                (queue.firstOrNull()?.paragraphIndex ?: Int.MAX_VALUE) > paragraphIndex
            ) {
                ensurePrefixMaterialized()
            }
            val idx = queue.indexOfFirst { it.paragraphIndex >= paragraphIndex }
            if (idx >= 0) jumpToQueueIndex(idx)
        }
    }

    fun rewind10s() {
        val st = _state.value
        if (!st.isActive) return
        if (st.positionMs > 10_000L) {
            audioPlayer.seekByMs(-10_000L)
        } else if (st.currentQueueIndex > 0) {
            jumpToQueueIndex(st.currentQueueIndex - 1)
        } else {
            audioPlayer.seekToMs(0L)
        }
    }

    fun forward10s() {
        val st = _state.value
        if (!st.isActive) return
        if (st.durationMs > 0L && st.positionMs + 10_000L < st.durationMs) {
            audioPlayer.seekByMs(10_000L)
        } else if (st.currentQueueIndex + 1 < queue.size) {
            jumpToQueueIndex(st.currentQueueIndex + 1)
        }
    }

    fun setSpeed(newSpeed: Float) {
        val clamped = newSpeed.coerceIn(0.5f, 2.2f)
        val epoch = synthesisEpoch.incrementAndGet()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        _state.value = _state.value.copy(speed = clamped, prebufferedSentenceCount = 0)
        scope.launch {
            persistVoiceSpeedPitch(clamped, _state.value.pitch)
        }
        val st = _state.value
        if (activeSessionUsesSystemTts && systemTtsManager != null) {
            scope.launch {
                systemTtsManager.updateRatePitchVolume(speed = clamped, speechSettings = cachedSpeechSettings)
            }
        } else if (st.isActive && st.isPlaying && queue.isNotEmpty()) {
            jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
        }
    }

    fun setPitch(newPitch: Float) {
        val clamped = newPitch.coerceIn(0.70f, 1.45f)
        val epoch = synthesisEpoch.incrementAndGet()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        _state.value = _state.value.copy(pitch = clamped, prebufferedSentenceCount = 0)
        scope.launch {
            persistVoiceSpeedPitch(_state.value.speed, clamped)
        }
        val st = _state.value
        if (activeSessionUsesSystemTts && systemTtsManager != null) {
            scope.launch {
                systemTtsManager.updateRatePitchVolume(pitch = clamped, speechSettings = cachedSpeechSettings)
            }
        } else if (st.isActive && st.isPlaying && queue.isNotEmpty()) {
            jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
        }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1.0f)
        audioPlayer.setVolume(clamped)
        _state.value = _state.value.copy(volume = clamped)
        scope.launch {
            if (activeSessionUsesSystemTts) {
                systemTtsManager?.updateRatePitchVolume(volume = clamped)
            }
            val cur = repository.getSpeechSettings()
            repository.saveSpeechSettings(cur.copy(playbackVolume = clamped, updatedAt = System.currentTimeMillis()))
        }
    }

    fun switchNarrator(narratorId: String) {
        val epoch = synthesisEpoch.incrementAndGet()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        clearInFlightSynths()
        cachedResolvedVoice = null
        _state.value = _state.value.copy(
            narratorId = narratorId,
            unavailableVoiceReason = null,
            prebufferedSentenceCount = 0
        )
        val st = _state.value
        if (st.isActive && queue.isNotEmpty()) {
            jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
        } else {
            prewarmSelectedVoice(languageOverride = st.language, bookId = currentBook?.id)
        }
    }

    /**
     * Switches playback to an explicit Model + Speaker ID directly from Expanded Player or Voice Studio,
     * preserving reading/playback position and invalidating stale pre-synthesized audio immediately.
     */
    fun switchActiveVoice(
        modelId: String,
        speakerId: Int,
        saveForBook: Boolean = false
    ) {
        val epoch = synthesisEpoch.incrementAndGet()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        clearInFlightSynths()
        cachedResolvedVoice = null

        val spec = VerifiedModelCatalog.findSpec(modelId)
        val speakerName = VerifiedModelCatalog.speakerOptionsFor(modelId)
            .firstOrNull { it.speakerId == speakerId }?.name
            ?: spec?.speakerName

        _state.value = _state.value.copy(
            activeModelId = modelId,
            activeSpeakerId = speakerId,
            activeSpeakerName = speakerName,
            isPerBookVoiceOverride = saveForBook,
            unavailableVoiceReason = null,
            prebufferedSentenceCount = 0
        )

        scope.launch {
            val book = currentBook
            val lang = spec?.language?.takeIf { it == "hi" || it == "en" } ?: _state.value.language
            if (saveForBook && book != null) {
                val pref = BookVoicePreferenceRecord(
                    bookId = book.id,
                    modelId = modelId,
                    speakerId = speakerId,
                    language = lang,
                    updatedAt = System.currentTimeMillis()
                )
                cachedBookPref = pref
                repository.saveBookVoicePreference(pref)
            } else {
                val narratorId = _state.value.narratorId
                val profile = repository.getVoiceProfile(narratorId)
                if (profile != null) {
                    val updated = if (lang == "hi") {
                        profile.copy(hindiModelId = modelId, hindiSpeakerId = speakerId, updatedAt = System.currentTimeMillis())
                    } else {
                        profile.copy(englishModelId = modelId, englishSpeakerId = speakerId, updatedAt = System.currentTimeMillis())
                    }
                    cachedVoiceProfiles = cachedVoiceProfiles + (updated.id to updated)
                    repository.saveVoiceProfile(updated)
                }
            }
            cachedModelsById = repository.getAllModels().associateBy { it.id }
            cachedResolvedVoice = null

            val st = _state.value
            if (st.isActive && queue.isNotEmpty()) {
                jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
            } else {
                prewarmSelectedVoice(languageOverride = lang, bookId = book?.id)
            }
        }
    }

    fun clearPerBookVoiceOverride() {
        val book = currentBook ?: return
        val epoch = synthesisEpoch.incrementAndGet()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        clearInFlightSynths()
        cachedBookPref = null
        cachedResolvedVoice = null
        _state.value = _state.value.copy(isPerBookVoiceOverride = false, prebufferedSentenceCount = 0)
        scope.launch {
            repository.deleteBookVoicePreference(book.id)
            cachedVoiceProfiles = repository.getVoiceProfiles().associateBy { it.id }
            cachedModelsById = repository.getAllModels().associateBy { it.id }
            val st = _state.value
            if (st.isActive && queue.isNotEmpty()) {
                jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
            } else {
                prewarmSelectedVoice(languageOverride = st.language, bookId = null)
            }
        }
    }

    fun setRepeatSentence(enabled: Boolean) {
        _state.value = _state.value.copy(repeatSentence = enabled)
        systemTtsManager?.updateSentenceRepeat(enabled)
        scope.launch {
            val cur = repository.getRepeatConfiguration()
            repository.saveRepeatConfiguration(cur.copy(repeatEachSentence = enabled, updatedAt = System.currentTimeMillis()))
        }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepTimerJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.value = _state.value.copy(sleepTimerRemainingSeconds = null)
            return
        }
        sleepTimerJob = scope.launch {
            var remaining = minutes * 60
            while (remaining > 0 && isActive) {
                _state.value = _state.value.copy(sleepTimerRemainingSeconds = remaining)
                delay(1000L)
                remaining--
            }
            if (isActive) {
                _state.value = _state.value.copy(sleepTimerRemainingSeconds = null)
                pause()
            }
        }
    }

    fun invalidateCachedModelFiles(modelId: String) {
        resolvedFilesCache.remove(modelId)
        scope.launch {
            synthMutex.withLock {
                if (speechEngine.loadedModelId == modelId && !_state.value.isPlaying && !_state.value.isActive) {
                    loadedEngineKey = null
                    speechEngine.unloadModel()
                }
            }
        }
    }

    fun stopPreview() {
        previewRequestSeq.incrementAndGet()
        systemTtsManager?.stopPreview()
        val hadPreviewAudio = activePreviewItemId != null
        activePreviewItemId = null
        if (hadPreviewAudio && !_state.value.isActive) {
            audioPlayer.stop()
        }
        _state.value = _state.value.copy(
            isPreviewGenerating = false,
            isPreviewPlaying = false,
            previewingModelId = null,
            previewingSpeakerId = null
        )
        TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
    }

    suspend fun refreshSystemTtsCatalog(enginePackage: String? = null): SystemTtsInitResult? {
        val backend = systemTtsBackend?.takeIf { it.isSupportedOnPlatform } ?: return null
        val speechSettings = runCatching { repository.getSpeechSettings() }.getOrDefault(SpeechSettingsRecord())
        val reqEngine = enginePackage ?: speechSettings.systemTtsEnginePackage
        val res = if (backend.isInitialized && (reqEngine.isNullOrBlank() || reqEngine == backend.currentEnginePackage)) {
            backend.refreshEnginesAndVoices(reqEngine)
        } else {
            backend.initialize(
                preferredEnginePackage = reqEngine,
                preferredVoiceId = speechSettings.systemTtsVoiceId,
                preferredLocaleTag = speechSettings.systemTtsLocale ?: "en-US"
            )
        }
        _systemTtsEngines.value = res.engines
        _systemTtsVoices.value = res.voices
        _systemTtsActiveVoice.value = res.resolvedVoice
        _systemTtsInitError.value = res.errorMessage
        if (res.success && res.resolvedVoice != null) {
            TtsPipelineDiagnostics.recordSystemTtsProfile(
                enginePackage = res.resolvedVoice.enginePackage,
                engineName = res.resolvedVoice.engineName,
                voiceId = res.resolvedVoice.id,
                voiceName = res.resolvedVoice.name,
                locale = res.resolvedVoice.localeTag,
                offlineClass = res.resolvedVoice.offlineLabel,
                initDurationMs = res.initDurationMs,
                rangeSupported = res.supportsRangeCallbacks
            )
        } else if (!res.success && !res.errorMessage.isNullOrBlank()) {
            TtsPipelineDiagnostics.recordSystemTtsError("discover", res.errorMessage)
        }
        return res
    }

    fun switchSpeechProvider(provider: SpeechProvider) {
        val target = if (provider == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager == null) {
            SpeechProvider.SHERPA_ONNX
        } else {
            provider
        }
        val wasActive = _state.value.isActive
        val wasPlaying = _state.value.isPlaying
        val book = currentBook
        val chTitle = currentChapterTitle
        val st = _state.value

        scope.launch {
            val cur = repository.getSpeechSettings()
            val updated = cur.copy(speechProvider = target, updatedAt = System.currentTimeMillis())
            repository.saveSpeechSettings(updated)
            cachedSpeechSettings = updated
            TtsPipelineDiagnostics.setActiveSpeechProvider(target, isSystemTtsSupported)
            _state.update { it.copy(activeSpeechProvider = target) }

            if (target == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager != null) {
                refreshSystemTtsCatalog(updated.systemTtsEnginePackage)
            } else {
                prewarmSelectedVoice(languageOverride = st.language, bookId = book?.id)
            }

            if (wasActive && book != null && queue.isNotEmpty()) {
                val targetPara = st.paragraphIndex.coerceAtLeast(0)
                val targetSent = st.sentenceIndex.coerceAtLeast(0)
                val chapterParagraphs = synchronized(queueLock) {
                    queue.map { q ->
                        ParagraphRecord(
                            id = "${book.id}:${q.chapterIndex}:${q.paragraphIndex}",
                            bookId = book.id,
                            chapterId = "${book.id}:ch:${q.chapterIndex}",
                            paragraphIndex = q.paragraphIndex,
                            globalIndex = q.paragraphIndex,
                            text = ""
                        )
                    }
                }
                // Restart active chapter cleanly via queue index on the new provider if playing/active
                if (wasPlaying) {
                    playbackGeneration.incrementAndGet()
                    synthesisEpoch.incrementAndGet()
                    playJob?.cancel()
                    prebufferJob?.cancel()
                    audioPlayer.stop()
                    systemTtsManager?.stopPlaybackImmediate()
                    activeSessionUsesSystemTts = (target == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager != null)
                    if (activeSessionUsesSystemTts && systemTtsManager != null) {
                        val sysRes = systemTtsManager.startQueuePlayback(
                            book = book,
                            chapterTitle = chTitle,
                            sentences = synchronized(queueLock) { queue },
                            startQueueIndex = st.currentQueueIndex,
                            speechSettings = updated,
                            speed = st.speed,
                            pitch = st.pitch,
                            volume = st.volume,
                            repeatSentence = st.repeatSentence
                        )
                        sysRes.onSuccess { v ->
                            _systemTtsActiveVoice.value = v
                            _state.update { s ->
                                s.copy(
                                    activeModelId = "system_tts:${v.id}",
                                    activeSpeakerName = "${v.name} · ${v.engineName}"
                                )
                            }
                        }
                    } else {
                        val gen = playbackGeneration.get()
                        val epoch = synthesisEpoch.get()
                        if (chapterParagraphs.isNotEmpty()) {
                            jumpToQueueIndex(st.currentQueueIndex, explicitEpoch = epoch)
                        } else {
                            playJob = scope.launch { synthesizeAndPlayQueueIndex(st.currentQueueIndex, gen, epoch) }
                        }
                    }
                    @Suppress("UNUSED_VARIABLE")
                    val ignored = targetPara + targetSent
                }
            }
        }
    }

    fun selectSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        voiceName: String?,
        activateProvider: Boolean = true
    ) {
        scope.launch {
            val cur = repository.getSpeechSettings()
            val nextProvider = if (activateProvider && systemTtsManager != null) SpeechProvider.ANDROID_SYSTEM_TTS else cur.speechProvider
            val updated = cur.copy(
                speechProvider = nextProvider,
                systemTtsEnginePackage = enginePackage ?: cur.systemTtsEnginePackage,
                systemTtsVoiceId = voiceId ?: cur.systemTtsVoiceId,
                systemTtsVoiceName = voiceName ?: cur.systemTtsVoiceName,
                systemTtsLocale = localeTag ?: cur.systemTtsLocale,
                updatedAt = System.currentTimeMillis()
            )
            repository.saveSpeechSettings(updated)
            cachedSpeechSettings = updated
            TtsPipelineDiagnostics.setActiveSpeechProvider(nextProvider, isSystemTtsSupported)

            val mgr = systemTtsManager ?: return@launch
            val switched = mgr.switchVoice(
                enginePackage = updated.systemTtsEnginePackage,
                voiceId = updated.systemTtsVoiceId,
                localeTag = updated.systemTtsLocale,
                speechSettings = updated
            )
            switched.onSuccess { v ->
                _systemTtsActiveVoice.value = v
                _systemTtsInitError.value = null
                refreshSystemTtsCatalog(v.enginePackage)
                if (activateProvider && cur.speechProvider != SpeechProvider.ANDROID_SYSTEM_TTS && _state.value.isActive) {
                    switchSpeechProvider(SpeechProvider.ANDROID_SYSTEM_TTS)
                } else {
                    _state.update { st ->
                        if (activeSessionUsesSystemTts || nextProvider == SpeechProvider.ANDROID_SYSTEM_TTS) {
                            st.copy(
                                activeSpeechProvider = nextProvider,
                                activeModelId = "system_tts:${v.id}",
                                activeSpeakerName = "${v.name} · ${v.engineName}",
                                language = v.language,
                                unavailableVoiceReason = null
                            )
                        } else st
                    }
                }
            }.onFailure { err ->
                _systemTtsInitError.value = err.message
                _state.update { it.copy(errorMessage = err.message) }
            }
        }
    }

    suspend fun previewSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        sampleText: String = SystemTtsQueueManager.DEFAULT_PREVIEW_SAMPLE,
        speed: Float = _state.value.speed,
        pitch: Float = _state.value.pitch,
        volume: Float = _state.value.volume
    ): Result<SystemTtsVoiceInfo> {
        val mgr = systemTtsManager
            ?: return Result.failure(UnsupportedOperationException("Android System TTS is only available on Android devices."))
        previewRequestSeq.incrementAndGet()
        activePreviewItemId = null
        if (!activeSessionUsesSystemTts && !_state.value.isActive) {
            audioPlayer.stop()
        }
        val shouldPauseSysChapter = activeSessionUsesSystemTts && _state.value.isPlaying
        if (shouldPauseSysChapter) {
            _state.update {
                it.copy(
                    playbackState = PlaybackLifecycleState.PAUSED,
                    isPlaying = false,
                    isSynthesizing = false
                )
            }
        }
        _state.update {
            it.copy(
                isPreviewGenerating = true,
                isPreviewPlaying = false,
                previewingModelId = "system_tts:${voiceId ?: "default"}",
                previewingSpeakerId = 0,
                previewErrorMessage = null
            )
        }
        val res = mgr.previewVoice(
            enginePackage = enginePackage,
            voiceId = voiceId,
            localeTag = localeTag,
            sampleText = sampleText,
            speed = speed,
            pitch = pitch,
            volume = volume,
            shouldPauseChapterFirst = shouldPauseSysChapter
        )
        res.onSuccess { v ->
            _systemTtsActiveVoice.value = v
            _state.update {
                it.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = true,
                    previewingModelId = "system_tts:${v.id}",
                    previewErrorMessage = null
                )
            }
        }.onFailure { err ->
            _state.update {
                it.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = false,
                    previewingModelId = null,
                    previewErrorMessage = err.message ?: "System TTS preview failed"
                )
            }
        }
        return res
    }

    suspend fun previewVoice(
        modelId: String,
        speakerId: Int,
        sampleText: String,
        speed: Float = 1.0f,
        pitch: Float = 1.0f,
        volume: Float = 1.0f
    ): Result<Unit> {
        val reqId = previewRequestSeq.incrementAndGet()
        synchronized(prewarmControlLock) {
            prewarmJob?.cancel()
            prewarmJob = null
            activePrewarmTargetKey = null
        }
        val previousPreviewId = activePreviewItemId
        activePreviewItemId = null
        if (previousPreviewId != null && !_state.value.isActive) {
            audioPlayer.stop()
        }

        if (isModelBusy(modelId)) {
            val err = IllegalStateException("Model '$modelId' is currently downloading or installing. Please wait until installation completes.")
            _state.value = _state.value.copy(
                isPreviewGenerating = false,
                isPreviewPlaying = false,
                previewingModelId = null,
                previewingSpeakerId = null,
                previewErrorMessage = err.message
            )
            TtsPipelineDiagnostics.recordPreviewState("ERROR", modelId)
            TtsPipelineDiagnostics.recordFailure("previewVoice($modelId)", err)
            return Result.failure(err)
        }

        return previewMutex.withLock {
            if (reqId != previewRequestSeq.get()) {
                return@withLock Result.success(Unit)
            }
            _state.value = _state.value.copy(
                isPreviewGenerating = true,
                isPreviewPlaying = false,
                previewingModelId = modelId,
                previewingSpeakerId = speakerId,
                previewErrorMessage = null
            )
            TtsPipelineDiagnostics.recordPreviewState("SYNTHESIZING", modelId)

            try {
                if (isModelBusy(modelId)) {
                    throw IllegalStateException("Model '$modelId' files are currently being modified.")
                }
                val models = repository.getAllModels().associateBy { it.id }
                val model = models[modelId] ?: throw IllegalArgumentException("Model $modelId not found")
                if (model.installStatus != ModelInstallStatus.READY) {
                    throw IllegalStateException("Model '${model.name}' is not ready (status=${model.installStatus.name}).")
                }
                val settings = repository.getSettings()
                val modelsDir = settings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir
                val resolved = getCachedOrInspectFiles(model, modelsDir)
                    ?: throw IllegalStateException("Model '${model.name}' files are missing or unverified.")
                val launchConfig = buildLaunchConfig(model, resolved, model.language, settings.ttsThreads)
                val key = "${model.id}|${model.language}|${settings.ttsThreads}"
                val rawAudio = synthMutex.withLock {
                    if (reqId != previewRequestSeq.get()) {
                        throw CancellationException("Preview superseded by newer request")
                    }
                    if (isModelBusy(modelId)) {
                        throw IllegalStateException("Model '${model.name}' download started; aborted preview safely.")
                    }
                    if (speechEngine.loadedModelId != model.id || loadedEngineKey != key) {
                        speechEngine.loadModel(launchConfig).getOrElse { throw it }
                        loadedEngineKey = key
                    }
                    speechEngine.synthesize(sampleText, speakerId, speed).getOrElse { throw it }
                }

                if (reqId != previewRequestSeq.get()) {
                    return@withLock Result.success(Unit)
                }

                val processedSamples = AudioDspProcessor.process(
                    samples = rawAudio.samples,
                    sampleRate = rawAudio.sampleRate,
                    pitch = pitch,
                    volume = volume,
                    trailingSilenceMs = 150
                )
                val pcmBytes = AudioWavCache.floatToPcm16LeBytes(processedSamples)
                audioPlayer.setVolume(volume)
                val itemId = "preview:$modelId:$speakerId:${System.currentTimeMillis()}"
                activePreviewItemId = itemId
                val meta = PlaybackMetadata(
                    bookId = "preview",
                    bookTitle = "Voice Studio Preview",
                    chapterTitle = model.name,
                    narratorLabel = "${model.speakerName} (#$speakerId)"
                )
                if (audioPlayer.supportsDirectPcm) {
                    audioPlayer.playPcm(itemId, pcmBytes, rawAudio.sampleRate, 1, meta)
                } else {
                    val finalAudio = SynthesizedAudio(processedSamples, rawAudio.sampleRate, rawAudio.synthesisTimeMs)
                    val cacheKey = wavCache.cacheKey("preview_${model.id}", speakerId, speed, pitch, 150, sampleText)
                    val wavFile = wavCache.writeWav(cacheKey, finalAudio)
                    audioPlayer.playFile(itemId, wavFile.absolutePath, meta)
                }
                _state.value = _state.value.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = true,
                    previewingModelId = modelId,
                    previewingSpeakerId = speakerId,
                    previewErrorMessage = null
                )
                TtsPipelineDiagnostics.recordPreviewState("PLAYING", modelId)
                Result.success(Unit)
            } catch (ce: CancellationException) {
                if (reqId == previewRequestSeq.get()) {
                    _state.value = _state.value.copy(
                        isPreviewGenerating = false,
                        isPreviewPlaying = false,
                        previewingModelId = null,
                        previewingSpeakerId = null
                    )
                    TtsPipelineDiagnostics.recordPreviewState("IDLE", null)
                }
                Result.success(Unit)
            } catch (t: Throwable) {
                activePreviewItemId = null
                _state.value = _state.value.copy(
                    isPreviewGenerating = false,
                    isPreviewPlaying = false,
                    previewingModelId = null,
                    previewingSpeakerId = null,
                    previewErrorMessage = t.message ?: "Voice preview failed"
                )
                TtsPipelineDiagnostics.recordPreviewState("ERROR", modelId)
                TtsPipelineDiagnostics.recordFailure("previewVoice($modelId)", t)
                Result.failure(t)
            }
        }
    }

    suspend fun speakAdHocText(
        rawText: String,
        title: String = "Quick Reading",
        language: String = "en",
        bookId: String? = null,
        applyPronunciationPipeline: Boolean = true
    ): Result<Unit> {
        val clean = rawText.trim()
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("No text selected or entered."))
        val speechSettings = repository.getSpeechSettings()
        val spoken = if (applyPronunciationPipeline) {
            PronunciationPipeline.transformText(
                originalText = clean,
                bookId = bookId,
                fallbackLanguage = language,
                activeModelId = _state.value.activeModelId,
                settings = speechSettings,
                dictionaries = repository.getAllPronunciationDictionaries(),
                entries = repository.getAllPronunciationEntries(),
                customRules = parseCustomRules(speechSettings.customReadingRulesJson)
            ).spokenText
        } else clean

        if (speechSettings.speechProvider == SpeechProvider.ANDROID_SYSTEM_TTS && systemTtsManager != null) {
            val res = previewSystemTtsVoice(
                enginePackage = speechSettings.systemTtsEnginePackage,
                voiceId = speechSettings.systemTtsVoiceId,
                localeTag = speechSettings.systemTtsLocale ?: language,
                sampleText = spoken,
                speed = _state.value.speed,
                pitch = _state.value.pitch,
                volume = speechSettings.playbackVolume
            )
            return res.map { }
        }

        val resolved = ensureEngineLoadedFor(
            bookId = bookId,
            narratorId = _state.value.narratorId,
            language = language,
            overrideModelId = null,
            gen = playbackGeneration.get()
        ) ?: return Result.failure(IllegalStateException(_state.value.unavailableVoiceReason ?: "Narrator voice not installed."))

        val rawAudio = synthMutex.withLock {
            speechEngine.synthesize(spoken, resolved.speakerId, _state.value.speed)
                .getOrElse { return Result.failure(it) }
        }
        val processedSamples = AudioDspProcessor.process(
            rawAudio.samples,
            rawAudio.sampleRate,
            _state.value.pitch,
            speechSettings.playbackVolume
        )
        val pcmBytes = AudioWavCache.floatToPcm16LeBytes(processedSamples)
        audioPlayer.setVolume(speechSettings.playbackVolume)
        val itemId = "adhoc:${System.currentTimeMillis()}"
        val meta = PlaybackMetadata(
            bookId = bookId ?: "editor",
            bookTitle = title,
            chapterTitle = "Quick Speech",
            narratorLabel = resolved.profile.displayName
        )
        if (audioPlayer.supportsDirectPcm) {
            audioPlayer.playPcm(itemId, pcmBytes, rawAudio.sampleRate, 1, meta)
        } else {
            val finalAudio = SynthesizedAudio(processedSamples, rawAudio.sampleRate, rawAudio.synthesisTimeMs)
            val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, _state.value.speed, _state.value.pitch, 0, spoken)
            val wavFile = wavCache.writeWav(key, finalAudio)
            audioPlayer.playFile(itemId, wavFile.absolutePath, meta)
        }
        return Result.success(Unit)
    }

    suspend fun runAudioDiagnostics(): Result<String> {
        val devices = audioPlayer.listOutputDevices()
        val chime = AudioDspProcessor.generateChime()
        val itemId = "diag:${System.currentTimeMillis()}"
        val meta = PlaybackMetadata("diag", "ONE READ Diagnostics", "Test Chime", "System Audio")
        if (audioPlayer.supportsDirectPcm) {
            audioPlayer.playPcm(itemId, AudioWavCache.floatToPcm16LeBytes(chime.samples), chime.sampleRate, 1, meta)
        } else {
            val chimeFile = wavCache.writeWav("diag_chime", chime)
            audioPlayer.playFile(itemId, chimeFile.absolutePath, meta)
        }
        val deviceSummary = if (devices.isEmpty()) "Default System Output" else "${devices.size} output(s): ${devices.take(3).joinToString()}"
        return Result.success("Played 22.05 kHz test chime. Available outputs: $deviceSummary")
    }

    fun listOutputDevices(): List<String> = audioPlayer.listOutputDevices()

    fun selectOutputDevice(deviceName: String?) = audioPlayer.selectOutputDevice(deviceName)

    fun clearAudioCache(): Long {
        val before = wavCache.currentSizeBytes()
        wavCache.clearAll()
        preparedPcmMap.clear()
        preparedLruOrder.clear()
        currentInMemoryPcmBytes.set(0L)
        return before
    }

    fun clearModelCache(modelId: String? = null) {
        if (modelId == null) resolvedFilesCache.clear() else resolvedFilesCache.remove(modelId)
    }

    fun currentAudioCacheBytes(): Long = wavCache.currentSizeBytes()

    fun release() {
        stop()
        idleUnloadJob?.cancel()
        systemTtsManager?.shutdown()
        audioPlayer.release()
        releaseExtraWorkers()
        loadedEngineKey = null
        speechEngine.unloadModel()
        scope.cancel()
    }

    private suspend fun playChapterChime() {
        val chime = AudioDspProcessor.generateChime()
        val itemId = "chime:${System.currentTimeMillis()}"
        val meta = PlaybackMetadata("chime", currentBook?.title.orEmpty(), currentChapterTitle, "Chapter Transition")
        if (audioPlayer.supportsDirectPcm) {
            audioPlayer.playPcm(itemId, AudioWavCache.floatToPcm16LeBytes(chime.samples), chime.sampleRate, 1, meta)
        } else {
            val f = wavCache.writeWav("chapter_chime", chime)
            audioPlayer.playFile(itemId, f.absolutePath, meta)
        }
        delay(380L)
    }

    private fun jumpToQueueIndex(index: Int, explicitEpoch: Long? = null) {
        if (queue.isEmpty()) return
        val safe = index.coerceIn(0, queue.lastIndex)
        if (activeSessionUsesSystemTts && systemTtsManager != null) {
            explicitlyPaused.set(false)
            playJob?.cancel()
            playJob = scope.launch {
                systemTtsManager.jumpToQueueIndex(
                    targetIndex = safe,
                    speechSettings = cachedSpeechSettings,
                    repeatSentence = _state.value.repeatSentence
                )
            }
            return
        }
        val gen = playbackGeneration.get()
        val epoch = explicitEpoch ?: synthesisEpoch.incrementAndGet()
        playJob?.cancel()
        prebufferJob?.cancel()
        activePrebufferEpoch = -1L
        clearInFlightSynths()
        schedulerFromIndex.set(safe)
        explicitlyPaused.set(false)
        lastSegmentEndedNano = 0L
        playJob = scope.launch {
            synthesizeAndPlayQueueIndex(safe, gen, epoch)
        }
    }

    private fun applyTransitionPauses(speechSettings: SpeechSettingsRecord) {
        audioPlayer.updateTransitionPauses(
            TransitionPauses(
                paragraphDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000),
                chapterDelayMs = speechSettings.chapterPauseMs.coerceIn(0, 4000)
            )
        )
    }

    private fun transitionKindFor(item: QueuedSentence): SegmentTransitionKind = when {
        item.isChapterEnd -> SegmentTransitionKind.CHAPTER
        item.isParagraphEnd -> SegmentTransitionKind.PARAGRAPH
        else -> SegmentTransitionKind.SENTENCE
    }

    private fun configuredPauseForTransition(item: QueuedSentence, speechSettings: SpeechSettingsRecord): Int = when {
        item.isChapterEnd -> speechSettings.chapterPauseMs.coerceIn(0, 4000)
        item.isParagraphEnd -> speechSettings.paragraphPauseMs.coerceIn(0, 3000)
        else -> 0
    }

    private suspend fun synthesizeAndPlayQueueIndex(queueIdx: Int, gen: Long, epoch: Long) {
        if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return
        val item = queue.getOrNull(queueIdx) ?: return
        val nextItem = queue.getOrNull(queueIdx + 1)
        val book = currentBook ?: return
        val readingSettings = cachedReadingSettings
        val speechSettings = cachedSpeechSettings
        applyTransitionPauses(speechSettings)

        val st = _state.value
        val curItemId = segmentPlaybackItemId(item, queueIdx, gen)
        val fastPathKey = st.activeModelId?.let { mid ->
            wavCache.cacheKey(mid, st.activeSpeakerId, st.speed, st.pitch, 0, item.spokenText)
        }
        val alreadyPreparedMem = fastPathKey?.let { preparedPcmMap[it] }
        val alreadyQueuedHardware = audioPlayer.isItemActiveOrQueued(curItemId)

        if (!alreadyPreparedMem.let { it != null } && !alreadyQueuedHardware) {
            if (speechSettings.highlightNextSentenceImmediately) {
                currentSentenceAlignment = null
                currentAlignmentSegmentId = null
                _state.value = st.copy(
                    playbackState = PlaybackLifecycleState.BUFFERING,
                    isActive = true,
                    isSynthesizing = true,
                    currentQueueIndex = queueIdx,
                    chapterIndex = item.chapterIndex,
                    paragraphIndex = item.paragraphIndex,
                    sentenceIndex = item.sentenceIndex,
                    activeSegmentId = item.segmentId,
                    activeWordIndex = -1,
                    activeWordStartOffset = -1,
                    activeWordEndOffset = -1,
                    activeWordText = "",
                    nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
                    nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
                    language = item.language,
                    errorMessage = null,
                    unavailableVoiceReason = null
                )
            } else {
                _state.value = st.copy(
                    playbackState = PlaybackLifecycleState.BUFFERING,
                    isActive = true,
                    isSynthesizing = true,
                    currentQueueIndex = queueIdx,
                    errorMessage = null,
                    unavailableVoiceReason = null
                )
            }
        }

        val ensureStartNano = TtsPipelineDiagnostics.nowNano()
        lastInspectFilesMs = 0L
        lastModelLoadMs = 0L
        val resolved = ensureEngineLoadedFor(
            bookId = book.id,
            narratorId = _state.value.narratorId,
            language = item.language,
            overrideModelId = item.preferredVoiceId,
            gen = gen,
            useCachedSession = true
        ) ?: return
        val ensureEngineMs = TtsPipelineDiagnostics.sinceNanoMs(ensureStartNano)

        if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return

        val effectiveSpeed = _state.value.speed.coerceIn(0.5f, 2.2f)
        val effectivePitch = _state.value.pitch.coerceIn(0.70f, 1.45f)

        val synthStartNano = TtsPipelineDiagnostics.nowNano()
        val synthItem = synthesizeOrGetCached(
            item = item,
            resolved = resolved,
            speed = effectiveSpeed,
            pitch = effectivePitch,
            needDiskWav = !audioPlayer.supportsDirectPcm,
            gen = gen,
            epoch = epoch
        ) ?: return
        val synthLookupWallMs = TtsPipelineDiagnostics.sinceNanoMs(synthStartNano)
        if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return

        currentSentenceAlignment = synthItem.alignment
        currentAlignmentSegmentId = item.segmentId
        val initialWord = WordTimingAligner.wordAtPosition(synthItem.alignment, 0L)
        val speakerName = VerifiedModelCatalog.speakerOptionsFor(resolved.model.id)
            .firstOrNull { it.speakerId == resolved.speakerId }?.name
            ?: resolved.model.speakerName

        val itemId = segmentPlaybackItemId(item, queueIdx, gen)
        activePlaybackItemId = itemId

        _state.value = _state.value.copy(
            playbackState = PlaybackLifecycleState.PLAYING,
            isActive = true,
            isPlaying = true,
            isSynthesizing = false,
            currentQueueIndex = queueIdx,
            chapterIndex = item.chapterIndex,
            paragraphIndex = item.paragraphIndex,
            sentenceIndex = item.sentenceIndex,
            activeSegmentId = item.segmentId,
            nextSentenceParagraphIndex = nextItem?.paragraphIndex ?: -1,
            nextSentenceIndex = nextItem?.sentenceIndex ?: -1,
            language = item.language,
            narratorLabel = resolved.profile.displayName,
            activeModelId = resolved.model.id,
            activeSpeakerId = resolved.speakerId,
            activeSpeakerName = speakerName,
            alignmentSource = synthItem.alignment?.source,
            activeWordIndex = initialWord?.wordIndex ?: -1,
            activeWordStartOffset = initialWord?.startOffsetInSentence ?: -1,
            activeWordEndOffset = initialWord?.endOffsetInSentence ?: -1,
            activeWordText = initialWord?.wordText.orEmpty()
        )

        val playCallStartNano = TtsPipelineDiagnostics.nowNano()
        val prevEndedNano = lastSegmentEndedNano
        val interSegmentGapMs = if (prevEndedNano > 0L) {
            TtsPipelineDiagnostics.sinceNanoMs(prevEndedNano)
        } else null

        val metadata = PlaybackMetadata(
            bookId = book.id,
            bookTitle = book.title,
            chapterTitle = currentChapterTitle,
            narratorLabel = resolved.profile.displayName,
            coverPath = book.coverPath
        )

        val transitionKind = transitionKindFor(item)
        val alreadyQueuedInPlayer = audioPlayer.isItemActiveOrQueued(itemId)
        if (audioPlayer.supportsDirectPcm && synthItem.pcm16Bytes != null) {
            audioPlayer.playPcm(
                itemId = itemId,
                pcm16Bytes = synthItem.pcm16Bytes,
                sampleRate = synthItem.sampleRate,
                channels = 1,
                metadata = metadata,
                trailingTransition = transitionKind
            )
        } else {
            val wavFile = synthItem.wavFile ?: error("WAV file unavailable for file-based AudioPlayer")
            audioPlayer.playFile(
                itemId = itemId,
                wavPath = wavFile.absolutePath,
                metadata = metadata
            )
        }

        val playerStartMs = TtsPipelineDiagnostics.sinceNanoMs(playCallStartNano)
        val isFirst = awaitingFirstAudioLatency
        if (isFirst) {
            awaitingFirstAudioLatency = false
            TtsPipelineDiagnostics.updateFirstAudioLatency(TtsPipelineDiagnostics.sinceNanoMs(sessionStartNano))
        }
        val hwUnderrunsNow = audioPlayer.hardwareUnderrunCount()
        if (hwUnderrunsNow > 0L) {
            TtsPipelineDiagnostics.recordHardwareAudioUnderruns(hwUnderrunsNow)
        }
        val playStartMonotonicMs = TtsPipelineDiagnostics.monotonicMs()
        val remainingAhead = (queue.size - 1 - queueIdx).coerceAtLeast(0)
        val health = measureBufferHealth(queueIdx + 1, resolved, effectiveSpeed, effectivePitch, readingSettings, gen)
        _state.value = _state.value.copy(prebufferedSentenceCount = health.readyToPlaySegments)
        TtsPipelineDiagnostics.updatePlaybackContext(
            playbackState = PlaybackLifecycleState.PLAYING.name,
            modelId = resolved.model.id,
            speakerId = resolved.speakerId,
            speakerName = speakerName,
            queueDepth = health.pendingSynthesisJobs,
            readySentenceCount = health.readyToPlaySegments
        )

        val prevItem = queue.getOrNull(queueIdx - 1)
        val expectedPauseFromPrev = if (!isFirst && prevItem != null && !alreadyQueuedInPlayer) {
            configuredPauseForTransition(prevItem, speechSettings)
        } else 0
        val rawGap = interSegmentGapMs ?: 0L
        val unintendedGap = if (isFirst) null else (rawGap - expectedPauseFromPrev).coerceAtLeast(0L)
        val missedDeadline = !isFirst && !alreadyQueuedInPlayer && (!synthItem.cacheHit || (unintendedGap ?: 0L) > 50L)
        val underrun = missedDeadline || (!isFirst && (unintendedGap ?: 0L) > 120L)
        val underrunDur = if (underrun) (unintendedGap ?: synthLookupWallMs).coerceAtLeast(0L) else 0L
        if (underrun) {
            sessionUnderrunCounter.incrementAndGet()
        }
        val rtf = if (synthItem.audioDurationMs > 0L) {
            synthItem.synthesisMs.toDouble() / synthItem.audioDurationMs.toDouble()
        } else 0.0
        val effectiveThr = effectiveTtsThreads(resolved.model.engineType, readingSettings.ttsThreads)
        val activeWorkers = effectiveWorkerCount(readingSettings)
        TtsPipelineDiagnostics.recordEvent(
            TtsSegmentTraceEvent(
                timestampEpochMs = System.currentTimeMillis(),
                monotonicMs = playStartMonotonicMs,
                eventType = if (isFirst) "FIRST_AUDIO" else "SEGMENT_PLAY_START",
                modelId = resolved.model.id,
                speakerId = resolved.speakerId,
                generationId = gen,
                segmentId = itemId,
                chapterIndex = item.chapterIndex,
                paragraphIndex = item.paragraphIndex,
                sentenceIndex = item.sentenceIndex,
                sentenceLengthChars = item.originalText.length,
                cacheHit = synthItem.cacheHit,
                synthesizedBeforePrevEnded = synthItem.cacheHit,
                queueDepth = health.pendingSynthesisJobs,
                readySentenceCount = health.readyToPlaySegments,
                bufferUnderrun = underrun,
                enqueueTimestampMs = item.enqueueTimestampMs,
                synthStartTimestampMs = synthItem.synthStartTimestampMs,
                synthCompleteTimestampMs = synthItem.synthCompleteTimestampMs,
                playbackStartTimestampMs = playStartMonotonicMs,
                queueDepthAtSynthStart = synthItem.queueDepthAtSynthStart,
                readyAudioDurationAtPlayStartMs = health.totalBufferedAudioMs,
                missedPlaybackDeadline = missedDeadline,
                inspectFilesMs = lastInspectFilesMs,
                modelLoadMs = lastModelLoadMs,
                queuePrepMs = if (isFirst) lastQueuePrepMs else 0L,
                engineWaitMs = synthItem.engineWaitMs,
                queueWaitMs = synthLookupWallMs,
                firstCallbackMs = synthItem.firstCallbackMs,
                callbackCount = synthItem.callbackCount,
                totalSynthesisMs = synthItem.synthesisMs,
                audioConversionResampleMs = synthItem.dspConvMs,
                audioBufferingMs = synthItem.wavWriteMs,
                audioEnqueueMs = playerStartMs,
                playerStartMs = playerStartMs,
                interSegmentGapMs = interSegmentGapMs,
                configuredPauseMs = expectedPauseFromPrev,
                unintendedGapMs = unintendedGap,
                naturalTrailingSilenceMs = synthItem.naturalTrailingSilenceMs,
                underrunDurationMs = underrunDur,
                audioDurationMs = synthItem.audioDurationMs,
                rtf = rtf,
                configuredThreads = effectiveThr,
                workerCount = activeWorkers,
                note = "ensure=${ensureEngineMs}ms synthWall=${synthLookupWallMs}ms queuedGapless=$alreadyQueuedInPlayer ewmaRtf=${"%.2f".format(ewmaRtf)}"
            )
        )
        publishBufferHealth(
            metrics = health,
            resolved = resolved,
            readingSettings = readingSettings,
            schedulerState = if (underrun) "STARVING" else if (health.totalBufferedAudioMs >= health.targets.highMs) "PAUSED_FULL" else "REPLENISHING"
        )

        // Immediately push any already-ready upcoming segments into the audio player's hardware queue
        if (audioPlayer.supportsGaplessQueue && !_state.value.repeatSentence) {
            enqueueReadyAheadIntoPlayer(
                fromIdx = queueIdx + 1,
                resolved = resolved,
                speed = effectiveSpeed,
                pitch = effectivePitch,
                readingSettings = readingSettings,
                metadata = metadata,
                gen = gen
            )
        }

        // Prefetch next chapter early when nearing chapter tail
        if (readingSettings.autoNextChapter && remainingAhead <= 2 && onNextChapterPrefetchCallback != null) {
            val nextChapter = item.chapterIndex + 1
            if (nextChapter < book.totalChapters) {
                scope.launch(Dispatchers.IO) {
                    runCatching { onNextChapterPrefetchCallback?.invoke(book, nextChapter) }
                }
            }
        }

        // Launch non-blocking background progress & history + signal persistent single-worker scheduler
        scope.launch(Dispatchers.IO) {
            onProgressSyncCallback?.invoke(
                book,
                item.chapterIndex,
                item.paragraphIndex,
                item.sentenceIndex,
                0L
            )
            repository.recordPlaybackHistory(
                PlaybackHistoryRecord(
                    id = UUID.randomUUID().toString(),
                    bookId = book.id,
                    chapterIndex = item.chapterIndex,
                    paragraphIndex = item.paragraphIndex,
                    sentenceIndex = item.sentenceIndex,
                    narratorId = resolved.profile.id,
                    language = item.language,
                    durationMs = 0L,
                    playedAt = System.currentTimeMillis()
                )
            )
        }

        ensureContinuousScheduler(
            fromQueueIndex = queueIdx + 1,
            resolved = resolved,
            speed = effectiveSpeed,
            pitch = effectivePitch,
            metadata = metadata,
            gen = gen,
            epoch = epoch
        )
    }

    private fun segmentPlaybackItemId(item: QueuedSentence, queueIdx: Int, gen: Long): String =
        "${item.bookId}:${item.chapterIndex}:${item.paragraphIndex}:${item.sentenceIndex}:$queueIdx:$gen"

    private fun countReadyAheadInCache(
        fromIdx: Int,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float
    ): Int {
        var ready = 0
        val limit = minOf(queue.size, fromIdx + 16)
        for (i in fromIdx until limit) {
            val q = queue.getOrNull(i) ?: break
            val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, speed, pitch, 0, q.spokenText)
            if (preparedPcmMap.containsKey(key) || wavCache.getCachedFile(key) != null) {
                ready++
            } else {
                break
            }
        }
        return ready
    }

    private suspend fun resolveVoiceConfiguration(
        bookId: String?,
        narratorId: String,
        language: String,
        overrideModelId: String?,
        bookPref: BookVoicePreferenceRecord?,
        profilesOverride: Map<String, VoiceProfileRecord>? = null,
        modelsOverride: Map<String, ModelRegistryRecord>? = null,
        settingsOverride: ReadingSettingsRecord? = null
    ): VoiceResolutionResult {
        val profiles = profilesOverride ?: repository.getVoiceProfiles().associateBy { it.id }
        val models = modelsOverride ?: repository.getAllModels().associateBy { it.id }
        val settings = settingsOverride ?: repository.getSettings()
        val modelsDir = settings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir

        val baseProfile = profiles[narratorId] ?: profiles.values.firstOrNull()
        val normLang = if (language.startsWith("hi", ignoreCase = true)) "hi" else "en"

        val selectedOverrideModel = overrideModelId
            ?: bookPref?.takeIf { pref ->
                val spec = VerifiedModelCatalog.findSpec(pref.modelId)
                spec?.supportsLanguage(normLang) ?: (models[pref.modelId]?.language == normLang)
            }?.modelId

        val selectedSpeaker = if (overrideModelId == null && selectedOverrideModel == bookPref?.modelId && bookPref != null) {
            bookPref.speakerId
        } else {
            null
        }

        val effectiveProfile = if (selectedOverrideModel != null && baseProfile != null) {
            if (normLang == "hi") {
                baseProfile.copy(
                    hindiModelId = selectedOverrideModel,
                    hindiSpeakerId = selectedSpeaker ?: baseProfile.hindiSpeakerId
                )
            } else {
                baseProfile.copy(
                    englishModelId = selectedOverrideModel,
                    englishSpeakerId = selectedSpeaker ?: baseProfile.englishSpeakerId
                )
            }
        } else {
            baseProfile
        }

        return VoiceProfileResolver.resolve(
            profile = effectiveProfile,
            language = normLang,
            modelsById = models,
            verifyFiles = { m -> !isModelBusy(m.id) && getCachedOrInspectFiles(m, modelsDir) != null }
        )
    }

    private fun getCachedOrInspectFiles(
        model: ModelRegistryRecord,
        modelsDir: String
    ): ResolvedModelFiles? {
        val dirKey = "${model.installDir ?: modelsDir}"
        val cached = resolvedFilesCache[model.id]
        if (cached != null && cached.first == dirKey && cached.second.onnxModelFile.exists()) {
            return cached.second
        }
        val inspectStart = TtsPipelineDiagnostics.nowNano()
        val res = ModelFileInspector.inspectInstalledModel(model, modelsDir)
        lastInspectFilesMs += TtsPipelineDiagnostics.sinceNanoMs(inspectStart)
        val files = res.resolvedFiles
        if (res.isValid && files != null) {
            resolvedFilesCache[model.id] = dirKey to files
            return files
        }
        resolvedFilesCache.remove(model.id)
        return null
    }

    private suspend fun ensureEngineLoadedFor(
        bookId: String?,
        narratorId: String,
        language: String,
        overrideModelId: String? = null,
        gen: Long,
        useCachedSession: Boolean = false
    ): VoiceResolutionResult.Ready? {
        if (gen != playbackGeneration.get()) return null
        val settings = if (useCachedSession) cachedReadingSettings else repository.getSettings()
        val modelsDir = settings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir

        val normLang = if (language.startsWith("hi", ignoreCase = true)) "hi" else "en"
        val cached = if (useCachedSession) cachedResolvedVoice else null
        if (cached != null &&
            overrideModelId == null &&
            cached.profile.id == narratorId &&
            cached.language == normLang &&
            !isModelBusy(cached.model.id) &&
            speechEngine.loadedModelId == cached.model.id &&
            loadedEngineKey == "${cached.model.id}|${cached.language}|${settings.ttsThreads}"
        ) {
            return cached
        }

        val bookPref = if (useCachedSession && cachedBookPref?.bookId == bookId) cachedBookPref else bookId?.let { repository.getBookVoicePreference(it) }
        val profilesOverride = if (useCachedSession && cachedVoiceProfiles.isNotEmpty()) cachedVoiceProfiles else null
        val modelsOverride = if (useCachedSession && cachedModelsById.isNotEmpty()) cachedModelsById else null

        val resolution = resolveVoiceConfiguration(
            bookId = bookId,
            narratorId = narratorId,
            language = language,
            overrideModelId = overrideModelId,
            bookPref = bookPref,
            profilesOverride = profilesOverride,
            modelsOverride = modelsOverride,
            settingsOverride = settings
        )

        return when (resolution) {
            is VoiceResolutionResult.Unavailable -> {
                _state.value = _state.value.copy(
                    playbackState = PlaybackLifecycleState.ERROR,
                    isActive = false,
                    isSynthesizing = false,
                    isPlaying = false,
                    unavailableVoiceReason = resolution.reason,
                    errorMessage = resolution.reason
                )
                null
            }
            is VoiceResolutionResult.Ready -> {
                val engineKey = "${resolution.model.id}|${resolution.language}|${settings.ttsThreads}"
                // Lock-free fast-path: NEVER block behind background prebuffer's synthMutex if model is already resident!
                if (speechEngine.loadedModelId == resolution.model.id && loadedEngineKey == engineKey) {
                    if (useCachedSession && overrideModelId == null) {
                        cachedResolvedVoice = resolution
                    }
                    return resolution
                }

                val files = getCachedOrInspectFiles(resolution.model, modelsDir)
                if (files == null) {
                    _state.value = _state.value.copy(
                        playbackState = PlaybackLifecycleState.ERROR,
                        isActive = false,
                        isSynthesizing = false,
                        isPlaying = false,
                        unavailableVoiceReason = "Model files missing on disk.",
                        errorMessage = "Model files missing on disk."
                    )
                    return null
                }

                val config = buildLaunchConfig(resolution.model, files, resolution.language, settings.ttsThreads)
                val loadStartNano = TtsPipelineDiagnostics.nowNano()
                urgentPrioritySynthesis.set(true)
                val loadRes = try {
                    synthMutex.withLock {
                        if (speechEngine.loadedModelId == resolution.model.id && loadedEngineKey == engineKey) {
                            Result.success(Unit)
                        } else {
                            speechEngine.loadModel(config).also { r ->
                                if (r.isSuccess) loadedEngineKey = engineKey
                            }
                        }
                    }
                } finally {
                    urgentPrioritySynthesis.set(false)
                }
                lastModelLoadMs = TtsPipelineDiagnostics.sinceNanoMs(loadStartNano)
                if (loadRes.isFailure) {
                    val err = loadRes.exceptionOrNull()?.message ?: "Failed to load TTS model"
                    _state.value = _state.value.copy(
                        playbackState = PlaybackLifecycleState.ERROR,
                        isActive = false,
                        isSynthesizing = false,
                        isPlaying = false,
                        errorMessage = err
                    )
                    null
                } else {
                    if (useCachedSession && overrideModelId == null) {
                        cachedResolvedVoice = resolution
                    }
                    resolution
                }
            }
        }
    }

    private fun buildLaunchConfig(
        model: ModelRegistryRecord,
        files: ResolvedModelFiles,
        language: String,
        threads: Int
    ): TtsModelLaunchConfig = TtsModelLaunchConfig(
        modelId = model.id,
        engineType = model.engineType,
        onnxModelPath = files.onnxModelFile.absolutePath,
        tokensPath = files.tokensFile.absolutePath,
        dataDirPath = files.dataDir?.absolutePath,
        voicesPath = files.voicesFile?.absolutePath,
        lexiconPath = files.lexiconPaths,
        dictDirPath = files.dictDir?.absolutePath,
        vocoderPath = files.vocoderFile?.absolutePath,
        ruleFstsPaths = files.ruleFstsPaths,
        supertonicDurationPredictorPath = files.supertonicDurationPredictorFile?.absolutePath,
        supertonicTextEncoderPath = files.supertonicTextEncoderFile?.absolutePath,
        supertonicVectorEstimatorPath = files.supertonicVectorEstimatorFile?.absolutePath,
        supertonicTtsJsonPath = files.supertonicTtsJsonFile?.absolutePath,
        supertonicUnicodeIndexerPath = files.supertonicUnicodeIndexerFile?.absolutePath,
        supertonicVoiceStylePath = files.supertonicVoiceStyleFile?.absolutePath,
        encoderPath = files.zipvoiceEncoderFile?.absolutePath ?: files.pocketEncoderFile?.absolutePath,
        decoderPath = files.zipvoiceDecoderFile?.absolutePath ?: files.pocketDecoderFile?.absolutePath,
        pocketLmFlowPath = files.pocketLmFlowFile?.absolutePath,
        pocketLmMainPath = files.pocketLmMainFile?.absolutePath,
        pocketTextConditionerPath = files.pocketTextConditionerFile?.absolutePath,
        pocketVocabJsonPath = files.pocketVocabJsonFile?.absolutePath,
        pocketTokenScoresJsonPath = files.pocketTokenScoresJsonFile?.absolutePath,
        language = language,
        numThreads = effectiveTtsThreads(model.engineType, threads)
    )

    private fun effectiveTtsThreads(engineType: ModelEngineType, configured: Int): Int {
        val safe = configured.coerceIn(1, 8)
        if (safe == 2 && engineType == ModelEngineType.SUPERTONIC && Runtime.getRuntime().availableProcessors() >= 4) {
            return 3
        }
        return safe
    }

    private fun clearInFlightSynths() {
        inFlightSynths.values.forEach { it.deferred.cancel() }
        inFlightSynths.clear()
        activeSynthJobsCount.set(0)
    }

    private fun readAvailableSystemMemoryMb(): Long? = runCatching {
        val f = File("/proc/meminfo")
        if (!f.canRead()) return@runCatching null
        val line = f.useLines { seq -> seq.firstOrNull { it.startsWith("MemAvailable:") } } ?: return@runCatching null
        val kb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: return@runCatching null
        kb / 1024L
    }.getOrNull()

    private fun resolveAdaptiveBufferTargets(readingSettings: ReadingSettingsRecord): BufferTargets {
        val rt = Runtime.getRuntime()
        val usedHeapMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val freeHeapHeadroomMb = (rt.maxMemory() / (1024L * 1024L) - usedHeapMb).coerceAtLeast(0L)
        val sysAvailMb = readAvailableSystemMemoryMb()
        val constrained = readingSettings.lowMemoryMode ||
            freeHeapHeadroomMb < 96L ||
            (sysAvailMb != null && sysAvailMb < 350L)

        return if (constrained) {
            maxInMemoryPcmBytes = 10L * 1024L * 1024L
            BufferTargets(minReadyMs = 5_000L, lowMs = 7_000L, highMs = 10_000L, maxMs = 14_000L)
        } else {
            maxInMemoryPcmBytes = 32L * 1024L * 1024L
            // Starting targets: 8s minimum, 12-18s normal hysteresis band, 25s hard max
            BufferTargets(minReadyMs = 8_000L, lowMs = 12_000L, highMs = 18_000L, maxMs = 25_000L)
        }
    }

    private fun effectiveWorkerCount(readingSettings: ReadingSettingsRecord): Int {
        val requested = synthesisWorkerCount.coerceIn(1, 3)
        if (requested <= 1 || additionalEngineFactory == null) return 1
        if (readingSettings.lowMemoryMode) return 1
        val sysAvailMb = readAvailableSystemMemoryMb()
        if (sysAvailMb != null && sysAvailMb < 900L) return 1
        return requested
    }

    private fun releaseExtraWorkers() {
        synchronized(extraSynthesisWorkers) {
            extraSynthesisWorkers.forEach { w ->
                runCatching { w.engine.unloadModel() }
            }
            extraSynthesisWorkers.clear()
        }
    }

    private fun getOrCreateWorkerList(
        desiredWorkers: Int,
        config: TtsModelLaunchConfig
    ): List<SynthesisWorker> {
        val result = mutableListOf(
            SynthesisWorker(speechEngine, synthMutex, loadedEngineKey)
        )
        val factory = additionalEngineFactory ?: return result
        val extraCount = (desiredWorkers - 1).coerceIn(0, 2)
        if (extraCount <= 0) return result
        synchronized(extraSynthesisWorkers) {
            while (extraSynthesisWorkers.size < extraCount) {
                extraSynthesisWorkers += SynthesisWorker(factory.invoke())
            }
            while (extraSynthesisWorkers.size > extraCount) {
                val removed = extraSynthesisWorkers.removeAt(extraSynthesisWorkers.lastIndex)
                runCatching { removed.engine.unloadModel() }
            }
            for (i in 0 until extraCount) {
                result += extraSynthesisWorkers[i]
            }
        }
        return result
    }

    private fun measureBufferHealth(
        fromIdx: Int,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float,
        readingSettings: ReadingSettingsRecord,
        gen: Long
    ): BufferHealthMetrics {
        val q = queue
        val targets = resolveAdaptiveBufferTargets(readingSettings)
        val start = fromIdx.coerceAtLeast(0)
        var readyContiguousCount = 0
        var readyContiguousBreak = false
        var totalCompletedAhead = 0
        var pendingJobs = 0
        val st = _state.value
        val activeRemainingMs = if (st.isPlaying && st.durationMs > 0L) {
            (st.durationMs - st.positionMs).coerceAtLeast(0L)
        } else 0L
        var contiguousBufferMs = activeRemainingMs

        for (i in start until q.size) {
            val item = q[i]
            val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, speed, pitch, 0, item.spokenText)
            val mem = preparedPcmMap[key]
            val itemId = segmentPlaybackItemId(item, i, gen)
            val inPlayer = audioPlayer.isItemActiveOrQueued(itemId)
            val isSynthNow = inFlightSynths.containsKey(key)

            if (mem != null || inPlayer) {
                totalCompletedAhead++
                if (!readyContiguousBreak) {
                    readyContiguousCount++
                    contiguousBufferMs += mem?.durationMs ?: 0L
                }
            } else {
                readyContiguousBreak = true
                if (!isSynthNow) {
                    pendingJobs++
                }
            }
        }

        val playingNow = if (st.isPlaying) 1 else 0
        return BufferHealthMetrics(
            pendingSynthesisJobs = pendingJobs,
            currentlySynthesizingJobs = activeSynthJobsCount.get().coerceAtLeast(0),
            completedAudioSegments = totalCompletedAhead,
            readyToPlaySegments = readyContiguousCount,
            currentlyPlayingSegments = playingNow,
            totalBufferedAudioMs = contiguousBufferMs,
            targets = targets
        )
    }

    private fun publishBufferHealth(
        metrics: BufferHealthMetrics,
        resolved: VoiceResolutionResult.Ready,
        readingSettings: ReadingSettingsRecord,
        schedulerState: String
    ) {
        val consumptionRate = (_state.value.speed * 1000f).toLong().coerceIn(500L, 2500L)
        TtsPipelineDiagnostics.updateBufferHealth(
            pendingSynthesisJobs = metrics.pendingSynthesisJobs,
            currentlySynthesizingJobs = metrics.currentlySynthesizingJobs,
            completedAudioSegments = metrics.completedAudioSegments,
            readyToPlaySegments = metrics.readyToPlaySegments,
            currentlyPlayingSegments = metrics.currentlyPlayingSegments,
            totalBufferedAudioMs = metrics.totalBufferedAudioMs,
            targetBufferLowMs = metrics.targets.lowMs,
            targetBufferHighMs = metrics.targets.highMs,
            targetBufferMaxMs = metrics.targets.maxMs,
            schedulerState = schedulerState,
            audioConsumptionRateMsPerSec = consumptionRate,
            configuredThreads = effectiveTtsThreads(resolved.model.engineType, readingSettings.ttsThreads),
            activeSynthesisWorkers = effectiveWorkerCount(readingSettings)
        )
    }

    private fun putPreparedSegment(segment: PreparedAudioSegment) {
        val prev = preparedPcmMap.put(segment.cacheKey, segment)
        if (prev != null) {
            currentInMemoryPcmBytes.addAndGet(-prev.pcm16Bytes.size.toLong())
        }
        currentInMemoryPcmBytes.addAndGet(segment.pcm16Bytes.size.toLong())
        synchronized(preparedLruOrder) {
            preparedLruOrder.remove(segment.cacheKey)
            preparedLruOrder.add(segment.cacheKey)
            while (currentInMemoryPcmBytes.get() > maxInMemoryPcmBytes && preparedLruOrder.size > 4) {
                val oldestKey = preparedLruOrder.removeAt(0)
                val evicted = preparedPcmMap.remove(oldestKey)
                if (evicted != null) {
                    currentInMemoryPcmBytes.addAndGet(-evicted.pcm16Bytes.size.toLong())
                }
            }
        }
    }

    private suspend fun synthesizeOrGetCached(
        item: QueuedSentence,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float,
        needDiskWav: Boolean,
        gen: Long,
        epoch: Long
    ): CachedSynthesizedAudio? {
        if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return null
        val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, speed, pitch, 0, item.spokenText)

        // 1. Zero-I/O in-memory sliding queue hit
        preparedPcmMap[key]?.let { mem ->
            val wavFile = if (needDiskWav) {
                mem.wavFile?.takeIf { it.exists() } ?: run {
                    wavCache.getCachedFile(key) ?: run {
                        val f = File(storagePaths.audioCacheDir, "$key.wav")
                        AudioWavCache.writePcm16MonoWavBytes(f, mem.pcm16Bytes, mem.sampleRate)
                        mem.alignment?.let { WordTimingAligner.saveSidecar(f, it) }
                        f
                    }
                }
            } else mem.wavFile
            return CachedSynthesizedAudio(
                wavFile = wavFile,
                pcm16Bytes = mem.pcm16Bytes,
                sampleRate = mem.sampleRate,
                alignment = mem.alignment,
                cacheHit = true,
                synthesizedAhead = true,
                audioDurationMs = mem.durationMs
            )
        }

        // 2. Persistent disk WAV cache hit
        wavCache.getCachedFile(key)?.let { cachedWav ->
            val alignStart = TtsPipelineDiagnostics.nowNano()
            val parsedWav = AudioWavCache.parseWavFile(cachedWav)
            val align = WordTimingAligner.loadSidecar(cachedWav)
                ?: WordTimingAligner.buildFromWavFile(item.originalText, item.wordTokens, cachedWav, 0)?.also {
                    WordTimingAligner.saveSidecar(cachedWav, it)
                }
            val alignMs = TtsPipelineDiagnostics.sinceNanoMs(alignStart)
            if (parsedWav != null) {
                val durMs = ((parsedWav.pcmBytes.size / (parsedWav.channels * 2)).toLong() * 1000L) / parsedWav.sampleRate
                putPreparedSegment(
                    PreparedAudioSegment(
                        cacheKey = key,
                        pcm16Bytes = parsedWav.pcmBytes,
                        sampleRate = parsedWav.sampleRate,
                        channels = parsedWav.channels,
                        durationMs = durMs,
                        alignment = align,
                        wavFile = cachedWav
                    )
                )
                return CachedSynthesizedAudio(
                    wavFile = cachedWav,
                    pcm16Bytes = parsedWav.pcmBytes,
                    sampleRate = parsedWav.sampleRate,
                    alignment = align,
                    cacheHit = true,
                    synthesizedAhead = true,
                    dspConvMs = alignMs,
                    audioDurationMs = durMs
                )
            }
        }

        // 3. Deduplicate if background scheduler or another worker is ALREADY synthesizing this exact segment right now!
        val inFlight = inFlightSynths[key]
        if (inFlight != null) {
            val waitStart = TtsPipelineDiagnostics.nowNano()
            val waited = runCatching { inFlight.deferred.await() }.getOrNull()
            val waitMs = TtsPipelineDiagnostics.sinceNanoMs(waitStart)
            if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return null
            if (waited != null && waited.isSuccess) {
                val seg = waited.getOrThrow()
                return CachedSynthesizedAudio(
                    wavFile = seg.wavFile,
                    pcm16Bytes = seg.pcm16Bytes,
                    sampleRate = seg.sampleRate,
                    alignment = seg.alignment,
                    cacheHit = false,
                    synthesizedAhead = false,
                    firstCallbackMs = seg.firstCallbackMs,
                    callbackCount = seg.callbackCount,
                    synthesisMs = seg.synthesisMs,
                    dspConvMs = seg.dspConvMs,
                    wavWriteMs = seg.wavWriteMs,
                    engineWaitMs = waitMs,
                    audioDurationMs = seg.durationMs,
                    naturalTrailingSilenceMs = seg.naturalTrailingSilenceMs,
                    synthStartTimestampMs = seg.synthStartTimestampMs,
                    synthCompleteTimestampMs = seg.synthCompleteTimestampMs,
                    queueDepthAtSynthStart = seg.queueDepthAtSynthStart
                )
            }
        }

        // 4. Priority foreground synthesis (preempts lookahead before next queued item)
        urgentPrioritySynthesis.set(true)
        var engineWaitMs = 0L
        val result = try {
            val lockStart = TtsPipelineDiagnostics.nowNano()
            synthMutex.withLock {
                engineWaitMs = TtsPipelineDiagnostics.sinceNanoMs(lockStart)
                if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) {
                    return@withLock Result.failure(IllegalStateException("Cancelled"))
                }
                preparedPcmMap[key]?.let { mem ->
                    return@withLock Result.success(
                        CachedSynthesizedAudio(
                            wavFile = mem.wavFile,
                            pcm16Bytes = mem.pcm16Bytes,
                            sampleRate = mem.sampleRate,
                            alignment = mem.alignment,
                            cacheHit = true,
                            synthesizedAhead = true,
                            engineWaitMs = engineWaitMs,
                            audioDurationMs = mem.durationMs,
                            naturalTrailingSilenceMs = mem.naturalTrailingSilenceMs,
                            synthStartTimestampMs = mem.synthStartTimestampMs,
                            synthCompleteTimestampMs = mem.synthCompleteTimestampMs,
                            queueDepthAtSynthStart = mem.queueDepthAtSynthStart
                        )
                    )
                }
                val allowDiskCache = !audioPlayer.supportsDirectPcm || ewmaRtf <= 0.85
                synthesizeAndCacheSegmentLocked(
                    item = item,
                    key = key,
                    resolved = resolved,
                    speed = speed,
                    pitch = pitch,
                    needDiskWav = needDiskWav,
                    backgroundDiskCache = allowDiskCache,
                    engineToUse = speechEngine,
                    queueRemainingAtStart = (queue.size - 1 - item.globalQueueIndex).coerceAtLeast(0)
                ).map { seg ->
                    CachedSynthesizedAudio(
                        wavFile = seg.wavFile,
                        pcm16Bytes = seg.pcm16Bytes,
                        sampleRate = seg.sampleRate,
                        alignment = seg.alignment,
                        cacheHit = false,
                        synthesizedAhead = false,
                        firstCallbackMs = seg.firstCallbackMs,
                        callbackCount = seg.callbackCount,
                        synthesisMs = seg.synthesisMs,
                        dspConvMs = seg.dspConvMs,
                        wavWriteMs = seg.wavWriteMs,
                        engineWaitMs = engineWaitMs,
                        audioDurationMs = seg.durationMs,
                        naturalTrailingSilenceMs = seg.naturalTrailingSilenceMs,
                        synthStartTimestampMs = seg.synthStartTimestampMs,
                        synthCompleteTimestampMs = seg.synthCompleteTimestampMs,
                        queueDepthAtSynthStart = seg.queueDepthAtSynthStart
                    )
                }
            }
        } finally {
            urgentPrioritySynthesis.set(false)
        }
        if (gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) return null
        return result.getOrElse { err ->
            _state.value = _state.value.copy(
                playbackState = PlaybackLifecycleState.ERROR,
                isActive = false,
                isSynthesizing = false,
                isPlaying = false,
                errorMessage = "Speech synthesis failed: ${err.message}"
            )
            null
        }
    }

    private suspend fun synthesizeAndCacheSegmentLocked(
        item: QueuedSentence,
        key: String,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float,
        needDiskWav: Boolean,
        backgroundDiskCache: Boolean,
        engineToUse: SpeechSynthesisEngine = speechEngine,
        queueRemainingAtStart: Int = 0
    ): Result<PreparedAudioSegment> {
        val synthStartTs = TtsPipelineDiagnostics.monotonicMs()
        activeSynthJobsCount.incrementAndGet()
        val synth = try {
            engineToUse.synthesize(item.spokenText, resolved.speakerId, speed)
        } finally {
            activeSynthJobsCount.decrementAndGet()
        }
        val synthEndTs = TtsPipelineDiagnostics.monotonicMs()
        return synth.map { audio ->
            _state.value = _state.value.copy(lastSynthesisLatencyMs = audio.synthesisTimeMs)
            val dspStartNano = TtsPipelineDiagnostics.nowNano()
            val speechSamples = AudioDspProcessor.process(
                samples = audio.samples,
                sampleRate = audio.sampleRate,
                pitch = pitch,
                volume = 1.0f,
                trailingSilenceMs = 0
            )
            val natTrailingSilenceMs = AudioDspProcessor.measureTrailingSilenceMs(speechSamples, audio.sampleRate)
            val alignment = WordTimingAligner.buildAcousticAlignment(
                sentenceText = item.originalText,
                tokens = item.wordTokens,
                speechSamples = speechSamples,
                sampleRate = audio.sampleRate
            )
            val pcmBytes = AudioWavCache.floatToPcm16LeBytes(speechSamples)
            val dspMs = TtsPipelineDiagnostics.sinceNanoMs(dspStartNano)
            val audioDurMs = if (audio.sampleRate > 0) (speechSamples.size.toLong() * 1000L) / audio.sampleRate else audio.durationMs

            if (audioDurMs > 0L) {
                val sampleRtf = audio.synthesisTimeMs.toDouble() / audioDurMs.toDouble()
                ewmaRtf = if (ewmaRtf <= 0.0) sampleRtf else (0.7 * ewmaRtf + 0.3 * sampleRtf)
                if (ewmaRtf > 1.05) {
                    TtsPipelineDiagnostics.recordPerformanceWarning(
                        true,
                        "Model runs slower than real-time (${"%.2f".format(ewmaRtf)}x RTF) on this CPU; buffering gaps may occur once look-ahead drains."
                    )
                } else {
                    TtsPipelineDiagnostics.recordPerformanceWarning(false, null)
                }
            }

            var wavFile: File? = null
            var wavWriteMs = 0L
            if (needDiskWav) {
                val wavStartNano = TtsPipelineDiagnostics.nowNano()
                wavFile = wavCache.writeWav(key, SynthesizedAudio(speechSamples, audio.sampleRate, audio.synthesisTimeMs))
                WordTimingAligner.saveSidecar(wavFile, alignment)
                wavWriteMs = TtsPipelineDiagnostics.sinceNanoMs(wavStartNano)
            } else if (backgroundDiskCache) {
                scope.launch(Dispatchers.IO) {
                    runCatching {
                        val wf = wavCache.writeWav(key, SynthesizedAudio(speechSamples, audio.sampleRate, audio.synthesisTimeMs))
                        WordTimingAligner.saveSidecar(wf, alignment)
                    }
                }
            }

            PreparedAudioSegment(
                cacheKey = key,
                pcm16Bytes = pcmBytes,
                sampleRate = audio.sampleRate,
                channels = 1,
                durationMs = audioDurMs,
                alignment = alignment,
                wavFile = wavFile,
                synthesisMs = audio.synthesisTimeMs,
                firstCallbackMs = audio.firstCallbackMs,
                callbackCount = audio.callbackCount,
                dspConvMs = dspMs,
                wavWriteMs = wavWriteMs,
                naturalTrailingSilenceMs = natTrailingSilenceMs,
                synthStartTimestampMs = synthStartTs,
                synthCompleteTimestampMs = synthEndTs,
                queueDepthAtSynthStart = queueRemainingAtStart
            ).also { prepared ->
                putPreparedSegment(prepared)
            }
        }
    }

    private suspend fun enqueueReadyAheadIntoPlayer(
        fromIdx: Int,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float,
        readingSettings: ReadingSettingsRecord,
        metadata: PlaybackMetadata,
        gen: Long
    ) {
        if (!audioPlayer.supportsGaplessQueue || _state.value.repeatSentence) return
        workerOrderEnqueueLock.withLock {
            val targets = resolveAdaptiveBufferTargets(readingSettings)
            val maxPushCount = if (readingSettings.lowMemoryMode) 6 else 18
            var pushedDurationMs = audioPlayer.bufferedAudioDurationMs()
            for (idx in fromIdx until minOf(queue.size, fromIdx + maxPushCount)) {
                val q = queue.getOrNull(idx) ?: break
                if (q.language != resolved.language || q.preferredVoiceId != null) break
                val itemId = segmentPlaybackItemId(q, idx, gen)
                val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, speed, pitch, 0, q.spokenText)
                val mem = preparedPcmMap[key] ?: break
                if (!audioPlayer.isItemActiveOrQueued(itemId)) {
                    audioPlayer.enqueueNext(
                        itemId = itemId,
                        wavPath = mem.wavFile?.absolutePath,
                        pcm16Bytes = mem.pcm16Bytes,
                        sampleRate = mem.sampleRate,
                        channels = mem.channels,
                        metadata = metadata,
                        trailingTransition = transitionKindFor(q)
                    )
                    pushedDurationMs += mem.durationMs
                }
                if (pushedDurationMs >= targets.maxMs) break
            }
        }
    }

    /**
     * Persistent duration-based continuous synthesis scheduler per active playback epoch.
     * Coordinates 1..N safe synthesis workers with hysteresis (pauses at high target, resumes below low target)
     * and never cancels in-flight synthesis during normal sentence or paragraph transitions.
     */
    private fun ensureContinuousScheduler(
        fromQueueIndex: Int,
        resolved: VoiceResolutionResult.Ready,
        speed: Float,
        pitch: Float,
        metadata: PlaybackMetadata,
        gen: Long,
        epoch: Long
    ) {
        val readingSettings = cachedReadingSettings
        if (!readingSettings.backgroundSynthesisEnabled || fromQueueIndex >= queue.size) {
            return
        }
        schedulerFromIndex.set(fromQueueIndex)
        if (prebufferJob?.isActive == true && activePrebufferGen == gen && activePrebufferEpoch == epoch) {
            schedulerWakeSignal.trySend(Unit)
            return
        }

        prebufferJob?.cancel()
        activePrebufferGen = gen
        activePrebufferEpoch = epoch

        prebufferJob = scope.launch {
            var pausedByHighWatermark = false
            while (isActive && gen == playbackGeneration.get() && epoch == synthesisEpoch.get()) {
                val curRs = cachedReadingSettings
                if (!curRs.backgroundSynthesisEnabled) break
                val startFrom = schedulerFromIndex.get().coerceAtLeast(0)
                enqueueReadyAheadIntoPlayer(startFrom, resolved, speed, pitch, curRs, metadata, gen)
                val health = measureBufferHealth(startFrom, resolved, speed, pitch, curRs, gen)
                _state.value = _state.value.copy(prebufferedSentenceCount = health.readyToPlaySegments)

                if (pausedByHighWatermark) {
                    if (health.totalBufferedAudioMs < health.targets.lowMs || health.readyToPlaySegments == 0) {
                        pausedByHighWatermark = false
                    } else {
                        publishBufferHealth(health, resolved, curRs, "PAUSED_FULL")
                        schedulerWakeSignal.receive()
                        continue
                    }
                } else if (health.totalBufferedAudioMs >= health.targets.highMs && health.readyToPlaySegments >= 1) {
                    pausedByHighWatermark = true
                    publishBufferHealth(health, resolved, curRs, "PAUSED_FULL")
                    schedulerWakeSignal.receive()
                    continue
                }

                val targetIndices = computePrebufferTargets(startFrom, curRs, resolved, speed, pitch)
                if (targetIndices.isEmpty()) {
                    pausedByHighWatermark = true
                    publishBufferHealth(health, resolved, curRs, "PAUSED_FULL")
                    schedulerWakeSignal.receive()
                    continue
                }

                publishBufferHealth(health, resolved, curRs, "REPLENISHING")

                val modelsDir = curRs.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir
                val files = getCachedOrInspectFiles(resolved.model, modelsDir) ?: break
                val launchCfg = buildLaunchConfig(resolved.model, files, resolved.language, curRs.ttsThreads)
                val workers = getOrCreateWorkerList(effectiveWorkerCount(curRs), launchCfg)
                val cursor = AtomicInteger(0)

                coroutineScope {
                    workers.mapIndexed { workerIdx, worker ->
                        launch {
                            val isPrimary = (workerIdx == 0)
                            while (isActive && gen == playbackGeneration.get() && epoch == synthesisEpoch.get()) {
                                if (isPrimary) {
                                    while (urgentPrioritySynthesis.get() && isActive) {
                                        delay(8L)
                                    }
                                }
                                if (!isActive || gen != playbackGeneration.get() || epoch != synthesisEpoch.get()) break

                                val posInTargets = cursor.getAndIncrement()
                                if (posInTargets >= targetIndices.size) break
                                val idx = targetIndices[posInTargets]
                                if (idx < schedulerFromIndex.get()) continue

                                val curHealth = measureBufferHealth(schedulerFromIndex.get(), resolved, speed, pitch, curRs, gen)
                                if (curHealth.totalBufferedAudioMs >= curHealth.targets.maxMs && curHealth.readyToPlaySegments >= 1) {
                                    break
                                }

                                val nextItem = queue.getOrNull(idx) ?: continue
                                if (nextItem.language != resolved.language || nextItem.preferredVoiceId != null) continue
                                val key = wavCache.cacheKey(resolved.model.id, resolved.speakerId, speed, pitch, 0, nextItem.spokenText)

                                if (preparedPcmMap.containsKey(key)) {
                                    enqueueReadyAheadIntoPlayer(schedulerFromIndex.get(), resolved, speed, pitch, curRs, metadata, gen)
                                    continue
                                }

                                val existingDisk = wavCache.getCachedFile(key)
                                if (existingDisk != null) {
                                    val parsed = AudioWavCache.parseWavFile(existingDisk)
                                    if (parsed != null) {
                                        val align = WordTimingAligner.loadSidecar(existingDisk)
                                            ?: WordTimingAligner.buildFromWavFile(nextItem.originalText, nextItem.wordTokens, existingDisk, 0)
                                        val durMs = ((parsed.pcmBytes.size / (parsed.channels * 2)).toLong() * 1000L) / parsed.sampleRate
                                        putPreparedSegment(
                                            PreparedAudioSegment(
                                                cacheKey = key,
                                                pcm16Bytes = parsed.pcmBytes,
                                                sampleRate = parsed.sampleRate,
                                                channels = parsed.channels,
                                                durationMs = durMs,
                                                alignment = align,
                                                wavFile = existingDisk
                                            )
                                        )
                                        enqueueReadyAheadIntoPlayer(schedulerFromIndex.get(), resolved, speed, pitch, curRs, metadata, gen)
                                    }
                                    continue
                                }

                                val deferred = CompletableDeferred<Result<PreparedAudioSegment>>()
                                val flight = InFlightSynth(key, deferred)
                                if (inFlightSynths.putIfAbsent(key, flight) != null) {
                                    continue
                                }
                                try {
                                    val res = worker.mutex.withLock {
                                        if (gen == playbackGeneration.get() &&
                                            epoch == synthesisEpoch.get() &&
                                            (!isPrimary || !urgentPrioritySynthesis.get())
                                        ) {
                                            if (workerIdx > 0) {
                                                val wKey = "${launchCfg.modelId}|${launchCfg.language}|${launchCfg.numThreads}"
                                                if (worker.engine.loadedModelId != launchCfg.modelId || worker.loadedKey != wKey) {
                                                    val loadRes = worker.engine.loadModel(launchCfg)
                                                    if (loadRes.isSuccess) worker.loadedKey = wKey
                                                }
                                            }
                                            val cachedNow = preparedPcmMap[key]
                                            if (cachedNow != null) {
                                                Result.success(cachedNow)
                                            } else if (worker.engine.loadedModelId == resolved.model.id) {
                                                synthesizeAndCacheSegmentLocked(
                                                    item = nextItem,
                                                    key = key,
                                                    resolved = resolved,
                                                    speed = speed,
                                                    pitch = pitch,
                                                    needDiskWav = !audioPlayer.supportsDirectPcm,
                                                    backgroundDiskCache = false,
                                                    engineToUse = worker.engine,
                                                    queueRemainingAtStart = (queue.size - 1 - idx).coerceAtLeast(0)
                                                )
                                            } else {
                                                Result.failure(CancellationException("Engine not loaded on worker $workerIdx"))
                                            }
                                        } else {
                                            Result.failure(CancellationException("Superseded by priority or new epoch"))
                                        }
                                    }
                                    deferred.complete(res)
                                    if (res.isSuccess) {
                                        enqueueReadyAheadIntoPlayer(schedulerFromIndex.get(), resolved, speed, pitch, curRs, metadata, gen)
                                        val nowHealth = measureBufferHealth(schedulerFromIndex.get(), resolved, speed, pitch, curRs, gen)
                                        _state.value = _state.value.copy(prebufferedSentenceCount = nowHealth.readyToPlaySegments)
                                        publishBufferHealth(
                                            nowHealth,
                                            resolved,
                                            curRs,
                                            if (nowHealth.totalBufferedAudioMs >= nowHealth.targets.highMs) "PAUSED_FULL" else "REPLENISHING"
                                        )
                                    }
                                } catch (ce: CancellationException) {
                                    deferred.cancel(ce)
                                    throw ce
                                } catch (t: Throwable) {
                                    deferred.complete(Result.failure(t))
                                } finally {
                                    inFlightSynths.remove(key, flight)
                                }
                                yield()
                            }
                        }
                    }
                }

                val afterHealth = measureBufferHealth(schedulerFromIndex.get(), resolved, speed, pitch, curRs, gen)
                _state.value = _state.value.copy(prebufferedSentenceCount = afterHealth.readyToPlaySegments)
                if (afterHealth.totalBufferedAudioMs >= afterHealth.targets.highMs || afterHealth.pendingSynthesisJobs == 0) {
                    pausedByHighWatermark = afterHealth.totalBufferedAudioMs >= afterHealth.targets.highMs
                    publishBufferHealth(afterHealth, resolved, curRs, if (pausedByHighWatermark) "PAUSED_FULL" else "IDLE")
                    schedulerWakeSignal.receive()
                } else {
                    delay(10L)
                }
            }
        }
    }

    internal fun computePrebufferTargets(
        fromQueueIndex: Int,
        readingSettings: ReadingSettingsRecord,
        resolved: VoiceResolutionResult.Ready? = null,
        speed: Float = _state.value.speed,
        pitch: Float = _state.value.pitch
    ): List<Int> {
        if (!readingSettings.backgroundSynthesisEnabled || fromQueueIndex >= queue.size) return emptyList()
        if (!readingSettings.preloadNextSentence && !readingSettings.preloadNextParagraph) return emptyList()

        val targets = resolveAdaptiveBufferTargets(readingSettings)
        val st = _state.value
        var bufferedMs = if (st.isPlaying && st.durationMs > 0L) {
            (st.durationMs - st.positionMs).coerceAtLeast(0L)
        } else 0L
        val indices = mutableListOf<Int>()
        val maxScan = minOf(queue.size, fromQueueIndex + 36)

        for (idx in fromQueueIndex until maxScan) {
            val item = queue[idx]
            val key = resolved?.let { wavCache.cacheKey(it.model.id, it.speakerId, speed, pitch, 0, item.spokenText) }
            val mem = key?.let { preparedPcmMap[it] }
            val segDurMs = mem?.durationMs ?: (item.spokenText.length * 65L).coerceIn(900L, 18_000L)
            indices += idx
            bufferedMs += segDurMs

            val minCountForSimpleMode = if (!readingSettings.preloadNextParagraph) {
                if (ewmaRtf > 0.72 || sessionUnderrunCounter.get() > 0) 6 else 4
            } else 1
            if (bufferedMs >= targets.highMs && indices.size >= minCountForSimpleMode) {
                break
            }
        }
        return indices
    }

    /**
     * Phase 6: Optional Chapter Audio Export (continuous single WAV file).
     * Uses the exact active narrator, voice model, speaker, pronunciation rules, speed, pitch,
     * volume, and configured Paragraph Transition Delay without blocking active playback UI.
     */
    suspend fun exportChapterAudioWav(
        book: BookRecord,
        chapterTitle: String,
        chapterIndex: Int,
        paragraphs: List<ParagraphRecord>,
        outputFile: File,
        narratorId: String? = null,
        speedOverride: Float? = null,
        pitchOverride: Float? = null,
        onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val readingSettings = repository.getSettings()
            val speechSettings = repository.getSpeechSettings()
            val activeNarrator = narratorId ?: readingSettings.defaultNarratorId
            val bookPref = repository.getBookVoicePreference(book.id)
            val resolved = resolveVoiceConfiguration(
                bookId = book.id,
                narratorId = activeNarrator,
                language = book.language,
                overrideModelId = null,
                bookPref = bookPref
            )
            val ready = (resolved as? VoiceResolutionResult.Ready)
                ?: error((resolved as VoiceResolutionResult.Unavailable).reason)
            val modelsDir = readingSettings.customModelDir?.takeIf { it.isNotBlank() } ?: storagePaths.defaultModelsDir
            val files = getCachedOrInspectFiles(ready.model, modelsDir)
                ?: error("Model '${ready.model.name}' files are missing.")

            val activeSpeed = speedOverride ?: resolveVoiceRateConfig(activeNarrator, book.language, speechSettings, ready.model.id).first
            val activePitch = pitchOverride ?: resolveVoiceRateConfig(activeNarrator, book.language, speechSettings, ready.model.id).second
            val paraDelayMs = speechSettings.paragraphPauseMs.coerceIn(0, 3000)
            val vol = speechSettings.playbackVolume.coerceIn(0f, 1.0f)

            val dictionaries = repository.getAllPronunciationDictionaries()
            val entries = repository.getAllPronunciationEntries()
            val customRules = parseCustomRules(speechSettings.customReadingRulesJson)
            val effectiveParagraphs = applyHtmlHeadingSlice(book, paragraphs, speechSettings)
            val items = buildSentenceSlice(
                book = book,
                chapterTitle = chapterTitle,
                chapterIndex = chapterIndex,
                effectiveParagraphs = effectiveParagraphs,
                speechSettings = speechSettings,
                activeModelId = ready.model.id,
                dictionaries = dictionaries,
                entries = entries,
                customRules = customRules,
                includeChapterAnnouncement = true,
                markChapterEndOnLast = true,
                startingQueueIndex = 0
            )
            require(items.isNotEmpty()) { "Chapter has no readable sentences to export." }

            val config = buildLaunchConfig(ready.model, files, ready.language, readingSettings.ttsThreads)
            val engineKey = "${ready.model.id}|${ready.language}|${readingSettings.ttsThreads}"
            var sampleRate = 22050
            var totalDataBytes = 0L

            outputFile.parentFile?.mkdirs()
            val tmpOut = File(outputFile.parentFile, "${outputFile.name}.tmp")
            BufferedOutputStream(FileOutputStream(tmpOut), 64 * 1024).use { out ->
                // Placeholder 44-byte RIFF/WAVE header (patched cleanly after streaming all PCM frames)
                out.write(ByteArray(44))
                items.forEachIndexed { idx, q ->
                    currentCoroutineContext().ensureActive()
                    val audio = synthMutex.withLock {
                        if (speechEngine.loadedModelId != ready.model.id || loadedEngineKey != engineKey) {
                            speechEngine.loadModel(config).getOrElse { throw it }
                            loadedEngineKey = engineKey
                        }
                        speechEngine.synthesize(q.spokenText, ready.speakerId, activeSpeed).getOrElse { throw it }
                    }
                    sampleRate = audio.sampleRate.coerceAtLeast(8000)
                    val trailingMs = if (q.isParagraphEnd && !q.isChapterEnd) paraDelayMs else 0
                    val processed = AudioDspProcessor.process(
                        samples = audio.samples,
                        sampleRate = sampleRate,
                        pitch = activePitch,
                        volume = vol,
                        trailingSilenceMs = trailingMs
                    )
                    val pcm = AudioWavCache.floatToPcm16LeBytes(processed)
                    out.write(pcm)
                    totalDataBytes += pcm.size.toLong()
                    onProgress(idx + 1, items.size)
                }
            }

            // Patch RIFF header sizes cleanly
            RandomAccessFile(tmpOut, "rw").use { raf ->
                val totalDataLen = (totalDataBytes + 36L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                val byteRate = sampleRate * 2
                val hdr = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                hdr.put("RIFF".toByteArray(Charsets.US_ASCII))
                hdr.putInt(totalDataLen)
                hdr.put("WAVE".toByteArray(Charsets.US_ASCII))
                hdr.put("fmt ".toByteArray(Charsets.US_ASCII))
                hdr.putInt(16)
                hdr.putShort(1.toShort())
                hdr.putShort(1.toShort())
                hdr.putInt(sampleRate)
                hdr.putInt(byteRate)
                hdr.putShort(2.toShort())
                hdr.putShort(16.toShort())
                hdr.put("data".toByteArray(Charsets.US_ASCII))
                hdr.putInt(totalDataBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                raf.seek(0L)
                raf.write(hdr.array())
            }
            if (outputFile.exists()) outputFile.delete()
            check(tmpOut.renameTo(outputFile)) { "Failed to finalize chapter audio export: ${outputFile.name}" }
            outputFile
        }
    }

    private suspend fun handleCurrentSentenceCompleted() {
        lastSegmentEndedNano = TtsPipelineDiagnostics.nowNano()
        val gen = playbackGeneration.get()
        val epoch = synthesisEpoch.get()
        val st = _state.value
        val repeatCfg = cachedRepeatConfig
        val currentItem = queue.getOrNull(st.currentQueueIndex)

        if (st.repeatSentence || repeatCfg.repeatEachSentence) {
            val maxRepeats = repeatCfg.sentenceRepeatCount
            if (maxRepeats == 0 || sentenceRepeatDone + 1 < maxRepeats) {
                sentenceRepeatDone++
                synthesizeAndPlayQueueIndex(st.currentQueueIndex, gen, epoch)
                return
            }
        }
        sentenceRepeatDone = 0

        if (repeatCfg.repeatEachParagraph && currentItem?.isParagraphEnd == true) {
            val maxPRepeats = repeatCfg.paragraphRepeatCount
            if (maxPRepeats == 0 || paragraphRepeatDone + 1 < maxPRepeats) {
                paragraphRepeatDone++
                val paraStartIdx = queue.indexOfFirst {
                    it.chapterIndex == currentItem.chapterIndex && it.paragraphIndex == currentItem.paragraphIndex
                }.coerceAtLeast(0)
                synthesizeAndPlayQueueIndex(paraStartIdx, gen, epoch)
                return
            }
            paragraphRepeatDone = 0
        }

        val next = st.currentQueueIndex + 1
        if (next < queue.size) {
            synthesizeAndPlayQueueIndex(next, gen, epoch)
        } else {
            handleEndOfChapter(gen, epoch)
        }
    }

    private suspend fun handleEndOfChapter(gen: Long, epoch: Long) {
        val book = currentBook ?: return
        val st = _state.value
        val repeatCfg = cachedRepeatConfig
        val sleepCfg = cachedSleepConfig

        if (sleepCfg.enabled && sleepCfg.pauseAtChapterEnd) {
            _state.value = _state.value.copy(
                playbackState = PlaybackLifecycleState.PAUSED,
                isPlaying = false,
                isSynthesizing = false
            )
            return
        }

        if (repeatCfg.repeatMode == RepeatMode.CURRENT_CHAPTER) {
            synthesizeAndPlayQueueIndex(0, gen, epoch)
            return
        }

        val nextChapter = st.chapterIndex + 1
        if (st.autoNextChapter && nextChapter < book.totalChapters && onChapterFinishedCallback != null) {
            onChapterFinishedCallback?.invoke(book, nextChapter)
            return
        }

        when (repeatCfg.repeatMode) {
            RepeatMode.CURRENT_DOCUMENT -> {
                val maxDocs = repeatCfg.documentRepeatCount
                if (maxDocs == 0 || documentRepeatDone + 1 < maxDocs) {
                    documentRepeatDone++
                    onChapterFinishedCallback?.invoke(book, 0)
                } else {
                    stop()
                }
            }
            RepeatMode.PLAYLIST -> {
                onPlaylistAdvanceCallback?.invoke(book.id, repeatCfg.shufflePlaylist)
            }
            else -> {
                stop()
            }
        }
    }

    private suspend fun handleExternalMediaCommand(cmd: ExternalMediaCommand) {
        val speechSettings = repository.getSpeechSettings()
        when (cmd) {
            ExternalMediaCommand.PLAY_PAUSE -> {
                when (speechSettings.playPauseBehavior) {
                    PlayPauseBehavior.TOGGLE -> togglePlayPause()
                    PlayPauseBehavior.PAUSE_ONLY -> pause()
                    PlayPauseBehavior.PLAY_FROM_VISIBLE -> {
                        if (_state.value.isPlaying) pause() else resume()
                    }
                }
            }
            ExternalMediaCommand.NEXT -> {
                if (speechSettings.headsetBookmarkAction) {
                    val book = currentBook ?: return
                    val st = _state.value
                    onHeadsetBookmarkCallback?.invoke(book, st.chapterIndex, st.paragraphIndex, st.sentenceIndex)
                } else if (speechSettings.reversePrevNext) {
                    previousSentence()
                } else {
                    nextSentence()
                }
            }
            ExternalMediaCommand.PREVIOUS -> {
                if (speechSettings.reversePrevNext) nextSentence() else previousSentence()
            }
            ExternalMediaCommand.STOP -> stop()
            ExternalMediaCommand.BOOKMARK -> {
                val book = currentBook ?: return
                val st = _state.value
                onHeadsetBookmarkCallback?.invoke(book, st.chapterIndex, st.paragraphIndex, st.sentenceIndex)
            }
            ExternalMediaCommand.HEADSET_CONNECTED -> {
                if (speechSettings.startOnHeadsetConnect && _state.value.isActive && !_state.value.isPlaying) {
                    resume()
                }
            }
            ExternalMediaCommand.HEADSET_DISCONNECTED -> {
                if (speechSettings.stopOnHeadsetDisconnect && _state.value.isPlaying) {
                    pause()
                }
            }
        }
    }

    private fun applyCacheLimit(settings: ReadingSettingsRecord) {
        val targetMb = if (settings.lowMemoryMode) {
            minOf(settings.maxAudioCacheMb, 24)
        } else {
            settings.maxAudioCacheMb
        }
        maxInMemoryPcmBytes = if (settings.lowMemoryMode) {
            12L * 1024L * 1024L
        } else {
            32L * 1024L * 1024L
        }
        wavCache.setMaxSizeMb(targetMb)
    }

    private fun applyAudioPolicy(
        speechSettings: SpeechSettingsRecord,
        readingSettings: ReadingSettingsRecord = ReadingSettingsRecord()
    ) {
        audioPlayer.configurePlaybackPolicy(
            AudioPlaybackPolicy(
                streamMode = speechSettings.audioOutputStream,
                handleAudioFocus = speechSettings.audioFocusEnabled,
                backgroundMusicBehavior = speechSettings.backgroundMusicBehavior,
                pauseForNavAndAlerts = speechSettings.pauseForNavAndAlerts,
                interruptionDelayMs = speechSettings.interruptionDelayMs,
                audioDuckingEnabled = speechSettings.audioDuckingEnabled,
                notificationVolumeDuckPercent = speechSettings.notificationVolumeDuckPercent,
                resumeAfterInterruption = speechSettings.resumeAfterInterruption,
                musicDucking = speechSettings.musicDucking,
                mediaStyleNotification = readingSettings.mediaStyleNotification
            )
        )
        audioPlayer.setVolume(speechSettings.playbackVolume)
        speechSettings.preferredOutputDevice?.let { audioPlayer.selectOutputDevice(it) }
    }

    private suspend fun resolveVoiceRateConfig(
        narratorId: String,
        language: String,
        speechSettings: SpeechSettingsRecord,
        explicitModelId: String? = null
    ): Pair<Float, Float> {
        if (!speechSettings.rememberSpeedAndPitch) {
            return speechSettings.speechSpeed to speechSettings.speechPitch
        }
        val profile = repository.getVoiceProfile(narratorId)
        val modelId = explicitModelId ?: if (language == "hi") profile?.hindiModelId else profile?.englishModelId
        val cfgId = when (speechSettings.settingsScope) {
            SettingsScope.GLOBAL -> "global"
            SettingsScope.PER_LANGUAGE -> "lang:$language"
            SettingsScope.PER_VOICE -> "voice:${modelId ?: narratorId}:$language"
        }
        val saved = repository.getVoiceConfiguration(cfgId)
        return if (saved != null) {
            saved.speed to saved.pitch
        } else {
            (profile?.speed ?: speechSettings.speechSpeed) to (profile?.pitch ?: speechSettings.speechPitch)
        }
    }

    private suspend fun persistVoiceSpeedPitch(speed: Float, pitch: Float) {
        val speechSettings = repository.getSpeechSettings()
        if (!speechSettings.rememberSpeedAndPitch) return
        val st = _state.value
        val cfgId = when (speechSettings.settingsScope) {
            SettingsScope.GLOBAL -> "global"
            SettingsScope.PER_LANGUAGE -> "lang:${st.language}"
            SettingsScope.PER_VOICE -> "voice:${st.activeModelId ?: st.narratorId}:${st.language}"
        }
        val now = System.currentTimeMillis()
        repository.saveVoiceConfiguration(
            VoiceConfigurationRecord(
                id = cfgId,
                language = st.language,
                modelId = st.activeModelId ?: st.narratorId,
                speakerId = st.activeSpeakerId,
                speed = speed,
                pitch = pitch,
                volume = st.volume,
                updatedAt = now
            )
        )
    }

    private fun parseCustomRules(jsonStr: String): List<CustomReadingRule> {
        return runCatching { json.decodeFromString<List<CustomReadingRule>>(jsonStr) }
            .getOrDefault(emptyList())
    }
}
