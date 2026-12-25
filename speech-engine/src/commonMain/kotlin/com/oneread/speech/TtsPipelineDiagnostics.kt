package com.oneread.speech

import com.oneread.database.SpeechProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

enum class EngineInitStatus {
    NOT_INITIALIZED,
    INITIALIZING,
    WARMING_UP,
    READY,
    ERROR
}

data class TtsSegmentTraceEvent(
    val timestampEpochMs: Long,
    val monotonicMs: Long,
    val eventType: String,
    val modelId: String,
    val speakerId: Int,
    val generationId: Long,
    val segmentId: String = "",
    val chapterIndex: Int = 0,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val sentenceLengthChars: Int,
    val cacheHit: Boolean,
    val synthesizedBeforePrevEnded: Boolean,
    val queueDepth: Int,
    val readySentenceCount: Int,
    val bufferUnderrun: Boolean,
    val enqueueTimestampMs: Long = 0L,
    val synthStartTimestampMs: Long? = null,
    val synthCompleteTimestampMs: Long? = null,
    val playbackStartTimestampMs: Long? = null,
    val playbackCompleteTimestampMs: Long? = null,
    val queueDepthAtSynthStart: Int = 0,
    val readyAudioDurationAtPlayStartMs: Long = 0L,
    val missedPlaybackDeadline: Boolean = false,
    val inspectFilesMs: Long = 0L,
    val modelLoadMs: Long = 0L,
    val textNormalizationMs: Long = 0L,
    val pronunciationDictMs: Long = 0L,
    val queuePrepMs: Long = 0L,
    val engineWaitMs: Long = 0L,
    val queueWaitMs: Long = 0L,
    val nativeSynthStartOffsetMs: Long = 0L,
    val firstCallbackMs: Long = 0L,
    val callbackCount: Int = 0,
    val totalSynthesisMs: Long = 0L,
    val audioConversionResampleMs: Long = 0L,
    val audioBufferingMs: Long = 0L,
    val audioEnqueueMs: Long = 0L,
    val playerStartMs: Long = 0L,
    val interSegmentGapMs: Long? = null,
    val configuredPauseMs: Int = 0,
    val unintendedGapMs: Long? = null,
    val naturalTrailingSilenceMs: Long = 0L,
    val underrunDurationMs: Long = 0L,
    val playbackEndMonotonicMs: Long? = null,
    val audioDurationMs: Long = 0L,
    val rtf: Double = 0.0,
    val configuredThreads: Int = 0,
    val workerCount: Int = 1,
    val note: String = ""
) {
    fun toLogLine(): String {
        val gap = interSegmentGapMs?.let { "${it}ms" } ?: "-"
        val uGap = unintendedGapMs?.let { "${it}ms" } ?: "-"
        val seg = segmentId.ifBlank { "c=$chapterIndex:p=$paragraphIndex:s=$sentenceIndex" }
        val ss = synthStartTimestampMs?.let { "${it}ms" } ?: "-"
        val sc = synthCompleteTimestampMs?.let { "${it}ms" } ?: "-"
        val ps = playbackStartTimestampMs?.let { "${it}ms" } ?: "-"
        val pc = playbackCompleteTimestampMs?.let { "${it}ms" } ?: "-"
        return "t=${monotonicMs}ms [$eventType] gen=$generationId seg=$seg model=$modelId sid=$speakerId thr=$configuredThreads w=$workerCount " +
            "c=$chapterIndex p=$paragraphIndex s=$sentenceIndex chars=$sentenceLengthChars " +
            "hit=$cacheHit ahead=$synthesizedBeforePrevEnded missed=$missedPlaybackDeadline underrun=$bufferUnderrun(dur=${underrunDurationMs}ms) " +
            "qDepth=$queueDepth qAtSynth=$queueDepthAtSynthStart ready=$readySentenceCount readyBuf=${readyAudioDurationAtPlayStartMs}ms | " +
            "ts(enq=${enqueueTimestampMs}ms sStart=$ss sEnd=$sc pStart=$ps pEnd=$pc) | " +
            "inspect=${inspectFilesMs}ms load=${modelLoadMs}ms norm=${textNormalizationMs}ms " +
            "dict=${pronunciationDictMs}ms qPrep=${queuePrepMs}ms engWait=${engineWaitMs}ms qWait=${queueWaitMs}ms " +
            "firstCb=${firstCallbackMs}ms(cbs=$callbackCount) synth=${totalSynthesisMs}ms dspConv=${audioConversionResampleMs}ms " +
            "buf=${audioBufferingMs}ms enq=${audioEnqueueMs}ms playStart=${playerStartMs}ms " +
            "gap=$gap cfgPause=${configuredPauseMs}ms pipeGap=$uGap natSil=${naturalTrailingSilenceMs}ms audio=${audioDurationMs}ms rtf=${"%.3f".format(rtf)}" +
            if (note.isNotBlank()) " | $note" else ""
    }
}

data class TtsDiagnosticsSnapshot(
    val selectedModelId: String? = null,
    val selectedSpeakerId: Int = 0,
    val selectedSpeakerName: String? = null,
    val engineInitStatus: EngineInitStatus = EngineInitStatus.NOT_INITIALIZED,
    val lifecycleState: EngineLifecycleState = EngineLifecycleState.UNINITIALIZED,
    val playbackState: String = "IDLE",
    val previewState: String = "IDLE",
    val previewModelId: String? = null,
    val currentAbi: String = System.getProperty("os.arch") ?: "unknown",
    val modelValidationSummary: String? = null,
    val lastFailedOperation: String? = null,
    val lastExceptionSummary: String? = null,
    val lastInitDurationMs: Long? = null,
    val lastModelLoadMs: Long? = null,
    val lastWarmupMs: Long? = null,
    val lastFirstAudioLatencyMs: Long? = null,
    val lastSynthesisDurationMs: Long? = null,
    val avgSynthesisDurationMs: Long? = null,
    val lastCallbackCount: Int? = null,
    val lastAudioDurationMs: Long? = null,
    val lastRtf: Double? = null,
    val lastTextNormMs: Long? = null,
    val lastDictMs: Long? = null,
    val lastQueuePrepMs: Long? = null,
    val lastDspConvMs: Long? = null,
    val lastBufferMs: Long? = null,
    val lastPlayerStartMs: Long? = null,
    val lastInterSegmentGapMs: Long? = null,
    val queueDepth: Int = 0,
    val readySentenceCount: Int = 0,
    // Strictly separated pipeline queue metrics (never mix pending text with completed audio)
    val pendingSynthesisJobs: Int = 0,
    val currentlySynthesizingJobs: Int = 0,
    val completedAudioSegments: Int = 0,
    val readyToPlaySegments: Int = 0,
    val currentlyPlayingSegments: Int = 0,
    val totalBufferedAudioMs: Long = 0L,
    val targetBufferLowMs: Long = 12_000L,
    val targetBufferHighMs: Long = 18_000L,
    val targetBufferMaxMs: Long = 25_000L,
    val queueStarvationEvents: Long = 0L,
    val audioUnderruns: Long = 0L,
    val audioConsumptionRateMsPerSec: Long = 1_000L,
    val schedulerState: String = "IDLE",
    val configuredThreads: Int = 2,
    val activeSynthesisWorkers: Int = 1,
    val cacheHits: Long = 0L,
    val cacheMisses: Long = 0L,
    val bufferUnderrunCount: Long = 0L,
    val totalUnderrunDurationMs: Long = 0L,
    val synthesizedAheadCount: Long = 0L,
    val synthesizedLateCount: Long = 0L,
    val playerOpenCount: Long = 0L,
    val playerReuseCount: Long = 0L,
    val recentEventsCount: Int = 0,
    val peakRssMb: Double? = null,
    val isSlowerThanRealtime: Boolean = false,
    val performanceWarning: String? = null,
    // Android System TTS diagnostics & provider separation
    val activeSpeechProvider: SpeechProvider = SpeechProvider.SHERPA_ONNX,
    val systemTtsSupported: Boolean = false,
    val systemTtsEnginePackage: String? = null,
    val systemTtsEngineName: String? = null,
    val systemTtsVoiceId: String? = null,
    val systemTtsVoiceName: String? = null,
    val systemTtsLocale: String? = null,
    val systemTtsOfflineClass: String? = null,
    val systemTtsInitDurationMs: Long? = null,
    val systemTtsFirstSubmitMs: Long? = null,
    val systemTtsFirstStartMs: Long? = null,
    val systemTtsFirstCompleteMs: Long? = null,
    val systemTtsRangeCallbacksSupported: Boolean = false,
    val systemTtsRangeCallbacksObserved: Boolean = false,
    val systemTtsQueueDepth: Int = 0,
    val systemTtsErrorCount: Long = 0L,
    val systemTtsFlushCount: Long = 0L,
    val systemTtsInterruptionCount: Long = 0L,
    val systemTtsAvgInterUtteranceGapMs: Long? = null,
    val systemTtsMedianInterUtteranceGapMs: Long? = null,
    val systemTtsP95InterUtteranceGapMs: Long? = null,
    val systemTtsMaxInterUtteranceGapMs: Long? = null,
    val systemTtsAvgEngineSynthLatencyMs: Long? = null,
    val systemTtsArtificialParaDelayMsTotal: Long = 0L,
    val systemTtsSampleCount: Int = 0
) {
    val cacheHitRate: Float
        get() {
            val total = cacheHits + cacheMisses
            return if (total <= 0L) 0f else cacheHits.toFloat() / total.toFloat()
        }
}

object TtsPipelineDiagnostics {
    private val processOriginNano = System.nanoTime()
    private const val MAX_EVENTS = 300

    private val _snapshot = MutableStateFlow(TtsDiagnosticsSnapshot())
    val snapshot: StateFlow<TtsDiagnosticsSnapshot> = _snapshot.asStateFlow()

    private val events = ConcurrentLinkedDeque<TtsSegmentTraceEvent>()
    private val eventCount = AtomicInteger(0)
    private val cacheHits = AtomicLong(0L)
    private val cacheMisses = AtomicLong(0L)
    private val underruns = AtomicLong(0L)
    private val starvationEvents = AtomicLong(0L)
    private val hwUnderruns = AtomicLong(0L)
    private val totalUnderrunMs = AtomicLong(0L)
    private val aheadCount = AtomicLong(0L)
    private val lateCount = AtomicLong(0L)
    private val playerOpens = AtomicLong(0L)
    private val playerReuses = AtomicLong(0L)
    private val totalSynthSamples = AtomicLong(0L)
    private val totalSynthDurationAccumMs = AtomicLong(0L)
    private val sysGapSamplesMs = ConcurrentLinkedDeque<Long>()
    private val sysSynthLatenciesMs = ConcurrentLinkedDeque<Long>()
    private val sysErrorCounter = AtomicLong(0L)
    private val sysFlushCounter = AtomicLong(0L)
    private val sysInterruptCounter = AtomicLong(0L)
    private val sysParaDelayTotalMs = AtomicLong(0L)
    @Volatile
    private var peakRssMbObserved: Double = 0.0

    fun nowNano(): Long = System.nanoTime()

    fun sinceNanoMs(startNano: Long): Long = ((System.nanoTime() - startNano) / 1_000_000L).coerceAtLeast(0L)

    fun monotonicMs(): Long = (System.nanoTime() - processOriginNano) / 1_000_000L

    fun setEnvironmentInfo(abi: String, validationSummary: String? = null) {
        _snapshot.update { cur ->
            cur.copy(
                currentAbi = abi.ifBlank { cur.currentAbi },
                modelValidationSummary = validationSummary ?: cur.modelValidationSummary
            )
        }
    }

    fun recordLifecycleState(state: EngineLifecycleState) {
        _snapshot.update { it.copy(lifecycleState = state) }
    }

    fun recordPreviewState(state: String, modelId: String? = null) {
        _snapshot.update { it.copy(previewState = state, previewModelId = modelId) }
    }

    fun recordFailure(operation: String, error: Throwable?) {
        val summary = if (error == null) {
            "Unknown error"
        } else {
            val cls = error::class.simpleName ?: "Throwable"
            val msg = error.message?.take(220).orEmpty()
            if (msg.isNotBlank()) "$cls: $msg" else cls
        }
        _snapshot.update {
            it.copy(
                lastFailedOperation = operation,
                lastExceptionSummary = summary
            )
        }
    }

    fun recordSynthesisStats(callbackCount: Int, synthDurationMs: Long, firstCallbackMs: Long) {
        _snapshot.update {
            it.copy(
                lastCallbackCount = callbackCount,
                lastSynthesisDurationMs = synthDurationMs,
                lastFirstAudioLatencyMs = firstCallbackMs
            )
        }
    }

    fun recordEngineStatus(
        modelId: String?,
        speakerId: Int,
        speakerName: String?,
        status: EngineInitStatus,
        initDurationMs: Long? = null,
        loadMs: Long? = null,
        warmupMs: Long? = null
    ) {
        _snapshot.update { cur ->
            cur.copy(
                selectedModelId = modelId ?: cur.selectedModelId,
                selectedSpeakerId = speakerId,
                selectedSpeakerName = speakerName ?: cur.selectedSpeakerName,
                engineInitStatus = status,
                lastInitDurationMs = initDurationMs ?: cur.lastInitDurationMs,
                lastModelLoadMs = loadMs ?: cur.lastModelLoadMs,
                lastWarmupMs = warmupMs ?: cur.lastWarmupMs
            )
        }
    }

    fun updatePlaybackContext(
        playbackState: String,
        modelId: String?,
        speakerId: Int,
        speakerName: String?,
        queueDepth: Int,
        readySentenceCount: Int
    ) {
        _snapshot.update { cur ->
            cur.copy(
                playbackState = playbackState,
                selectedModelId = modelId ?: cur.selectedModelId,
                selectedSpeakerId = speakerId,
                selectedSpeakerName = speakerName ?: cur.selectedSpeakerName,
                queueDepth = queueDepth,
                readySentenceCount = readySentenceCount,
                readyToPlaySegments = readySentenceCount
            )
        }
    }

    fun updateBufferHealth(
        pendingSynthesisJobs: Int,
        currentlySynthesizingJobs: Int,
        completedAudioSegments: Int,
        readyToPlaySegments: Int,
        currentlyPlayingSegments: Int,
        totalBufferedAudioMs: Long,
        targetBufferLowMs: Long,
        targetBufferHighMs: Long,
        targetBufferMaxMs: Long,
        schedulerState: String,
        audioConsumptionRateMsPerSec: Long,
        configuredThreads: Int,
        activeSynthesisWorkers: Int
    ) {
        val rss = sampleRssMb()
        _snapshot.update { cur ->
            cur.copy(
                pendingSynthesisJobs = pendingSynthesisJobs,
                currentlySynthesizingJobs = currentlySynthesizingJobs,
                completedAudioSegments = completedAudioSegments,
                readyToPlaySegments = readyToPlaySegments,
                readySentenceCount = readyToPlaySegments,
                currentlyPlayingSegments = currentlyPlayingSegments,
                totalBufferedAudioMs = totalBufferedAudioMs,
                targetBufferLowMs = targetBufferLowMs,
                targetBufferHighMs = targetBufferHighMs,
                targetBufferMaxMs = targetBufferMaxMs,
                schedulerState = schedulerState,
                audioConsumptionRateMsPerSec = audioConsumptionRateMsPerSec,
                configuredThreads = configuredThreads,
                activeSynthesisWorkers = activeSynthesisWorkers,
                audioUnderruns = hwUnderruns.get(),
                queueStarvationEvents = starvationEvents.get(),
                peakRssMb = rss ?: cur.peakRssMb
            )
        }
    }

    fun recordHardwareAudioUnderruns(cumulativeCount: Long) {
        val prev = hwUnderruns.get()
        if (cumulativeCount > prev) {
            hwUnderruns.set(cumulativeCount)
            _snapshot.update { it.copy(audioUnderruns = cumulativeCount) }
        }
    }

    fun markSegmentPlaybackCompleted(segmentId: String, playbackCompleteMs: Long) {
        if (segmentId.isBlank()) return
        val iter = events.descendingIterator()
        while (iter.hasNext()) {
            val ev = iter.next()
            if (ev.segmentId == segmentId && (ev.eventType == "SEGMENT_PLAY_START" || ev.eventType == "FIRST_AUDIO")) {
                // Record lightweight completion marker in event history without blocking lock
                events.addLast(
                    ev.copy(
                        monotonicMs = playbackCompleteMs,
                        eventType = "SEGMENT_PLAY_END",
                        playbackCompleteTimestampMs = playbackCompleteMs,
                        playbackEndMonotonicMs = playbackCompleteMs,
                        bufferUnderrun = false,
                        underrunDurationMs = 0L,
                        interSegmentGapMs = null,
                        unintendedGapMs = null,
                        note = "dur=${ev.audioDurationMs}ms"
                    )
                )
                trimEventsLocked()
                _snapshot.update { it.copy(recentEventsCount = eventCount.get()) }
                break
            }
        }
    }

    fun recordPerformanceWarning(slowerThanRealtime: Boolean, warning: String?) {
        _snapshot.update {
            it.copy(
                isSlowerThanRealtime = slowerThanRealtime,
                performanceWarning = warning
            )
        }
    }

    fun recordPlayerLineLifecycle(reused: Boolean) {
        val opens = if (reused) playerOpens.get() else playerOpens.incrementAndGet()
        val reuses = if (reused) playerReuses.incrementAndGet() else playerReuses.get()
        _snapshot.update { it.copy(playerOpenCount = opens, playerReuseCount = reuses) }
    }

    fun recordEvent(event: TtsSegmentTraceEvent) {
        if (event.totalSynthesisMs > 0L) {
            totalSynthSamples.incrementAndGet()
            totalSynthDurationAccumMs.addAndGet(event.totalSynthesisMs)
        }
        if (event.eventType == "SEGMENT_PLAY_START") {
            if (event.cacheHit) cacheHits.incrementAndGet() else cacheMisses.incrementAndGet()
            if (event.bufferUnderrun) {
                underruns.incrementAndGet()
                starvationEvents.incrementAndGet()
                totalUnderrunMs.addAndGet(event.underrunDurationMs.coerceAtLeast(0L))
            }
            if (event.synthesizedBeforePrevEnded) aheadCount.incrementAndGet() else lateCount.incrementAndGet()
        } else if (event.bufferUnderrun) {
            underruns.incrementAndGet()
            starvationEvents.incrementAndGet()
            totalUnderrunMs.addAndGet(event.underrunDurationMs.coerceAtLeast(0L))
        }

        events.addLast(event)
        val size = trimEventsLocked()
        val avgSynth = totalSynthSamples.get().let { n ->
            if (n > 0L) totalSynthDurationAccumMs.get() / n else null
        }

        _snapshot.update { cur ->
            cur.copy(
                selectedModelId = event.modelId.ifBlank { cur.selectedModelId },
                selectedSpeakerId = event.speakerId,
                lastFirstAudioLatencyMs = if (event.eventType == "FIRST_AUDIO") event.audioBufferingMs + event.totalSynthesisMs + event.modelLoadMs + event.queuePrepMs else cur.lastFirstAudioLatencyMs,
                lastSynthesisDurationMs = if (event.totalSynthesisMs > 0L) event.totalSynthesisMs else cur.lastSynthesisDurationMs,
                avgSynthesisDurationMs = avgSynth ?: cur.avgSynthesisDurationMs,
                lastAudioDurationMs = if (event.audioDurationMs > 0L) event.audioDurationMs else cur.lastAudioDurationMs,
                lastRtf = if (event.rtf > 0.0) event.rtf else cur.lastRtf,
                lastTextNormMs = if (event.textNormalizationMs > 0L) event.textNormalizationMs else cur.lastTextNormMs,
                lastDictMs = if (event.pronunciationDictMs > 0L) event.pronunciationDictMs else cur.lastDictMs,
                lastQueuePrepMs = if (event.queuePrepMs > 0L) event.queuePrepMs else cur.lastQueuePrepMs,
                lastDspConvMs = if (event.audioConversionResampleMs > 0L) event.audioConversionResampleMs else cur.lastDspConvMs,
                lastBufferMs = if (event.audioBufferingMs > 0L) event.audioBufferingMs else cur.lastBufferMs,
                lastPlayerStartMs = if (event.playerStartMs > 0L) event.playerStartMs else cur.lastPlayerStartMs,
                lastInterSegmentGapMs = event.interSegmentGapMs ?: cur.lastInterSegmentGapMs,
                queueDepth = event.queueDepth,
                readySentenceCount = event.readySentenceCount,
                readyToPlaySegments = event.readySentenceCount,
                totalBufferedAudioMs = event.readyAudioDurationAtPlayStartMs.takeIf { it > 0L } ?: cur.totalBufferedAudioMs,
                configuredThreads = if (event.configuredThreads > 0) event.configuredThreads else cur.configuredThreads,
                activeSynthesisWorkers = event.workerCount,
                cacheHits = cacheHits.get(),
                cacheMisses = cacheMisses.get(),
                bufferUnderrunCount = underruns.get(),
                queueStarvationEvents = starvationEvents.get(),
                audioUnderruns = hwUnderruns.get(),
                totalUnderrunDurationMs = totalUnderrunMs.get(),
                synthesizedAheadCount = aheadCount.get(),
                synthesizedLateCount = lateCount.get(),
                recentEventsCount = size
            )
        }
    }

    private fun trimEventsLocked(): Int {
        var size = eventCount.incrementAndGet()
        while (size > MAX_EVENTS) {
            if (events.pollFirst() != null) {
                size = eventCount.decrementAndGet()
            } else {
                break
            }
        }
        return size
    }

    private fun sampleRssMb(): Double? = runCatching {
        val status = java.io.File("/proc/self/status")
        if (!status.canRead()) return@runCatching null
        val line = status.useLines { lines -> lines.firstOrNull { it.startsWith("VmRSS:") } } ?: return@runCatching null
        val mb = line.replace(Regex("[^0-9]"), "").toDoubleOrNull()?.div(1024.0) ?: return@runCatching null
        if (mb > peakRssMbObserved) peakRssMbObserved = mb
        peakRssMbObserved
    }.getOrNull()

    fun updateFirstAudioLatency(totalMs: Long) {
        _snapshot.update { it.copy(lastFirstAudioLatencyMs = totalMs) }
    }

    fun setActiveSpeechProvider(provider: SpeechProvider, systemTtsSupported: Boolean) {
        _snapshot.update {
            it.copy(
                activeSpeechProvider = provider,
                systemTtsSupported = systemTtsSupported
            )
        }
    }

    fun recordSystemTtsProfile(
        enginePackage: String?,
        engineName: String?,
        voiceId: String?,
        voiceName: String?,
        locale: String?,
        offlineClass: String?,
        initDurationMs: Long? = null,
        rangeSupported: Boolean? = null
    ) {
        _snapshot.update { cur ->
            cur.copy(
                systemTtsEnginePackage = enginePackage ?: cur.systemTtsEnginePackage,
                systemTtsEngineName = engineName ?: cur.systemTtsEngineName,
                systemTtsVoiceId = voiceId ?: cur.systemTtsVoiceId,
                systemTtsVoiceName = voiceName ?: cur.systemTtsVoiceName,
                systemTtsLocale = locale ?: cur.systemTtsLocale,
                systemTtsOfflineClass = offlineClass ?: cur.systemTtsOfflineClass,
                systemTtsInitDurationMs = initDurationMs ?: cur.systemTtsInitDurationMs,
                systemTtsRangeCallbacksSupported = rangeSupported ?: cur.systemTtsRangeCallbacksSupported
            )
        }
    }

    fun resetSystemTtsSessionMetrics() {
        sysGapSamplesMs.clear()
        sysSynthLatenciesMs.clear()
        sysParaDelayTotalMs.set(0L)
        _snapshot.update {
            it.copy(
                systemTtsFirstSubmitMs = null,
                systemTtsFirstStartMs = null,
                systemTtsFirstCompleteMs = null,
                systemTtsRangeCallbacksObserved = false,
                systemTtsQueueDepth = 0,
                systemTtsAvgInterUtteranceGapMs = null,
                systemTtsMedianInterUtteranceGapMs = null,
                systemTtsP95InterUtteranceGapMs = null,
                systemTtsMaxInterUtteranceGapMs = null,
                systemTtsAvgEngineSynthLatencyMs = null,
                systemTtsArtificialParaDelayMsTotal = 0L,
                systemTtsSampleCount = 0
            )
        }
    }

    fun recordSystemTtsFirstTimestamps(
        firstSubmitMs: Long? = null,
        firstStartMs: Long? = null,
        firstCompleteMs: Long? = null
    ) {
        _snapshot.update { cur ->
            cur.copy(
                systemTtsFirstSubmitMs = firstSubmitMs ?: cur.systemTtsFirstSubmitMs,
                systemTtsFirstStartMs = firstStartMs ?: cur.systemTtsFirstStartMs,
                systemTtsFirstCompleteMs = firstCompleteMs ?: cur.systemTtsFirstCompleteMs
            )
        }
    }

    fun recordSystemTtsRangeObserved() {
        if (!_snapshot.value.systemTtsRangeCallbacksObserved) {
            _snapshot.update { it.copy(systemTtsRangeCallbacksObserved = true) }
        }
    }

    fun recordSystemTtsQueueDepth(depth: Int) {
        _snapshot.update { it.copy(systemTtsQueueDepth = depth.coerceAtLeast(0)) }
    }

    fun recordSystemTtsFlush(isInterruption: Boolean = false) {
        val flushes = sysFlushCounter.incrementAndGet()
        val interrupts = if (isInterruption) sysInterruptCounter.incrementAndGet() else sysInterruptCounter.get()
        _snapshot.update {
            it.copy(
                systemTtsFlushCount = flushes,
                systemTtsInterruptionCount = interrupts
            )
        }
    }

    fun recordSystemTtsError(operation: String, errorMessage: String) {
        val errs = sysErrorCounter.incrementAndGet()
        _snapshot.update {
            it.copy(
                systemTtsErrorCount = errs,
                lastFailedOperation = operation,
                lastExceptionSummary = errorMessage
            )
        }
    }

    fun recordSystemTtsTimingSample(
        engineSynthLatencyMs: Long?,
        interUtteranceGapMs: Long?,
        artificialParagraphDelayMs: Long = 0L
    ) {
        if (engineSynthLatencyMs != null && engineSynthLatencyMs >= 0L) {
            sysSynthLatenciesMs.addLast(engineSynthLatencyMs)
            while (sysSynthLatenciesMs.size > 400) sysSynthLatenciesMs.pollFirst()
        }
        if (interUtteranceGapMs != null && interUtteranceGapMs >= 0L) {
            sysGapSamplesMs.addLast(interUtteranceGapMs)
            while (sysGapSamplesMs.size > 400) sysGapSamplesMs.pollFirst()
        }
        if (artificialParagraphDelayMs > 0L) {
            sysParaDelayTotalMs.addAndGet(artificialParagraphDelayMs)
        }

        val gaps = sysGapSamplesMs.toList().sorted()
        val latList = sysSynthLatenciesMs.toList()
        val avgGap = if (gaps.isNotEmpty()) gaps.sum() / gaps.size else null
        val medGap = if (gaps.isNotEmpty()) gaps[gaps.size / 2] else null
        val p95Gap = if (gaps.isNotEmpty()) gaps[((gaps.size - 1) * 95) / 100] else null
        val maxGap = gaps.lastOrNull()
        val avgLat = if (latList.isNotEmpty()) latList.sum() / latList.size else null

        _snapshot.update { cur ->
            cur.copy(
                systemTtsAvgInterUtteranceGapMs = avgGap ?: cur.systemTtsAvgInterUtteranceGapMs,
                systemTtsMedianInterUtteranceGapMs = medGap ?: cur.systemTtsMedianInterUtteranceGapMs,
                systemTtsP95InterUtteranceGapMs = p95Gap ?: cur.systemTtsP95InterUtteranceGapMs,
                systemTtsMaxInterUtteranceGapMs = maxGap ?: cur.systemTtsMaxInterUtteranceGapMs,
                systemTtsAvgEngineSynthLatencyMs = avgLat ?: cur.systemTtsAvgEngineSynthLatencyMs,
                systemTtsArtificialParaDelayMsTotal = sysParaDelayTotalMs.get(),
                systemTtsSampleCount = gaps.size
            )
        }
    }

    fun recentEvents(): List<TtsSegmentTraceEvent> = events.toList()

    fun reset() {
        val currentAbi = _snapshot.value.currentAbi
        val currentValidation = _snapshot.value.modelValidationSummary
        val currentProvider = _snapshot.value.activeSpeechProvider
        val sysSupported = _snapshot.value.systemTtsSupported
        events.clear()
        eventCount.set(0)
        cacheHits.set(0L)
        cacheMisses.set(0L)
        underruns.set(0L)
        starvationEvents.set(0L)
        hwUnderruns.set(0L)
        totalUnderrunMs.set(0L)
        aheadCount.set(0L)
        lateCount.set(0L)
        playerOpens.set(0L)
        playerReuses.set(0L)
        totalSynthSamples.set(0L)
        totalSynthDurationAccumMs.set(0L)
        sysGapSamplesMs.clear()
        sysSynthLatenciesMs.clear()
        sysErrorCounter.set(0L)
        sysFlushCounter.set(0L)
        sysInterruptCounter.set(0L)
        sysParaDelayTotalMs.set(0L)
        peakRssMbObserved = 0.0
        _snapshot.value = TtsDiagnosticsSnapshot(
            currentAbi = currentAbi,
            modelValidationSummary = currentValidation,
            activeSpeechProvider = currentProvider,
            systemTtsSupported = sysSupported
        )
    }

    fun exportReport(): String {
        val s = _snapshot.value
        val sb = StringBuilder()
        sb.appendLine("=== ONE READ TTS PIPELINE DIAGNOSTICS ===")
        sb.appendLine("Provider: ${s.activeSpeechProvider.name} (SystemTTS supported=${s.systemTtsSupported}) | ABI: ${s.currentAbi} | ModelValidation: ${s.modelValidationSummary ?: "not checked"}")
        sb.appendLine("Model: ${s.selectedModelId ?: "none"} (speaker=${s.selectedSpeakerId} ${s.selectedSpeakerName.orEmpty()}) | threads=${s.configuredThreads} workers=${s.activeSynthesisWorkers}")
        sb.appendLine(
            "SystemTTS: engine=${s.systemTtsEngineName ?: "-"} (${s.systemTtsEnginePackage ?: "-"}) | voice=${s.systemTtsVoiceName ?: "-"} (${s.systemTtsVoiceId ?: "-"}) " +
                "locale=${s.systemTtsLocale ?: "-"} offlineClass=${s.systemTtsOfflineClass ?: "-"} init=${s.systemTtsInitDurationMs ?: "-"}ms " +
                "first(sub=${s.systemTtsFirstSubmitMs ?: "-"} start=${s.systemTtsFirstStartMs ?: "-"} done=${s.systemTtsFirstCompleteMs ?: "-"}) " +
                "rangeSupported=${s.systemTtsRangeCallbacksSupported} rangeObserved=${s.systemTtsRangeCallbacksObserved} " +
                "qDepth=${s.systemTtsQueueDepth} errs=${s.systemTtsErrorCount} flushes=${s.systemTtsFlushCount} interrupts=${s.systemTtsInterruptionCount}"
        )
        sb.appendLine(
            "SystemTTSGaps(ms): n=${s.systemTtsSampleCount} avg=${s.systemTtsAvgInterUtteranceGapMs ?: "-"} med=${s.systemTtsMedianInterUtteranceGapMs ?: "-"} " +
                "p95=${s.systemTtsP95InterUtteranceGapMs ?: "-"} max=${s.systemTtsMaxInterUtteranceGapMs ?: "-"} | " +
                "avgEngineSynthLat=${s.systemTtsAvgEngineSynthLatencyMs ?: "-"}ms artificialParaDelayTotal=${s.systemTtsArtificialParaDelayMsTotal}ms"
        )
        sb.appendLine("EngineInitStatus: ${s.engineInitStatus} | LifecycleState: ${s.lifecycleState} | PlaybackState: ${s.playbackState} | PreviewState: ${s.previewState} (${s.previewModelId ?: "-"})")
        if (!s.lastFailedOperation.isNullOrBlank() || !s.lastExceptionSummary.isNullOrBlank()) {
            sb.appendLine("LastFailure: op=${s.lastFailedOperation ?: "-"} | error=${s.lastExceptionSummary ?: "-"}")
        }
        sb.appendLine(
            "Latencies(ms): firstAudio=${s.lastFirstAudioLatencyMs ?: "-"} init=${s.lastInitDurationMs ?: "-"} " +
                "load=${s.lastModelLoadMs ?: "-"} warmup=${s.lastWarmupMs ?: "-"} qPrep=${s.lastQueuePrepMs ?: "-"} " +
                "lastSynth=${s.lastSynthesisDurationMs ?: "-"} avgSynth=${s.avgSynthesisDurationMs ?: "-"} cbs=${s.lastCallbackCount ?: "-"} " +
                "dspConv=${s.lastDspConvMs ?: "-"} buf=${s.lastBufferMs ?: "-"} playStart=${s.lastPlayerStartMs ?: "-"} gap=${s.lastInterSegmentGapMs ?: "-"}"
        )
        sb.appendLine(
            "SeparatedQueue: pendingTextJobs=${s.pendingSynthesisJobs} synthesizingNow=${s.currentlySynthesizingJobs} " +
                "completedAudioSegs=${s.completedAudioSegments} readyToPlaySegs=${s.readyToPlaySegments} playingNow=${s.currentlyPlayingSegments} " +
                "bufferedAudioMs=${s.totalBufferedAudioMs} targets=${s.targetBufferLowMs}-${s.targetBufferHighMs}ms(max=${s.targetBufferMaxMs}ms) " +
                "scheduler=${s.schedulerState} consumptionRate=${s.audioConsumptionRateMsPerSec}ms/s"
        )
        sb.appendLine(
            "Audio/RTF: lastDur=${s.lastAudioDurationMs ?: "-"}ms rtf=${s.lastRtf?.let { "%.3f".format(it) } ?: "-"} | " +
                "cacheHits=${s.cacheHits} misses=${s.cacheMisses} hitRate=${"%.1f".format(s.cacheHitRate * 100f)}% | " +
                "starvations=${s.queueStarvationEvents} hwAudioUnderruns=${s.audioUnderruns} underruns=${s.bufferUnderrunCount} underrunDur=${s.totalUnderrunDurationMs}ms " +
                "ahead=${s.synthesizedAheadCount} late=${s.synthesizedLateCount} | " +
                "lineOpens=${s.playerOpenCount} lineReuses=${s.playerReuseCount} peakRss=${s.peakRssMb?.let { "%.1fMB".format(it) } ?: "-"}"
        )
        if (s.isSlowerThanRealtime && !s.performanceWarning.isNullOrBlank()) {
            sb.appendLine("PerformanceWarning: ${s.performanceWarning}")
        }
        sb.appendLine("--- Privacy-Safe Event Trace (no private document text) ---")
        for (ev in events) {
            sb.appendLine(ev.toLogLine())
        }
        return sb.toString()
    }
}
