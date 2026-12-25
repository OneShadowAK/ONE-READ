package com.oneread.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * Native Desktop JVM audio player using a persistent javax.sound.sampled.SourceDataLine
 * (routes through PipeWire / PulseAudio / ALSA on Linux and WASAPI/DirectSound on Windows).
 *
 * Keeps the hardware line open across consecutive segments with matching PCM format and feeds
 * queued segments seamlessly for zero-gap transitions and sample-accurate word highlighting.
 */
typealias DesktopJvmAudioPlayer = LinuxJvmAudioPlayer

class LinuxJvmAudioPlayer : AudioPlayer {

    private data class QueuedPcmSegment(
        val itemId: String,
        val pcmBytes: ByteArray,
        val sampleRate: Int,
        val channels: Int,
        val frameSize: Int,
        val frameCount: Long,
        val durationMs: Long,
        val trailingTransition: SegmentTransitionKind = SegmentTransitionKind.NONE
    )

    private data class AudibleSegmentWindow(
        val itemId: String,
        val startFrame: Long,
        val endFrame: Long,
        val sampleRate: Int,
        val durationMs: Long
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AudioPlayerState())
    override val state: StateFlow<AudioPlayerState> = _state.asStateFlow()

    private val _completedItems = MutableSharedFlow<String>(extraBufferCapacity = 32)
    override val completedItems: Flow<String> = _completedItems.asSharedFlow()

    private val _externalCommands = MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 8)
    override val externalCommands: Flow<ExternalMediaCommand> = _externalCommands.asSharedFlow()

    override val supportsDirectPcm: Boolean = true
    override val supportsGaplessQueue: Boolean = true

    private val lineLock = Any()
    private var persistentLine: SourceDataLine? = null
    private var openFormat: AudioFormat? = null
    private var openMixerName: String? = null

    private var writerJob: Job? = null
    private val playerEpoch = AtomicLong(0L)
    private val isPausedFlag = AtomicBoolean(false)

    private val pendingSegments = ConcurrentLinkedDeque<QueuedPcmSegment>()
    private val audibleWindows = ConcurrentLinkedDeque<AudibleSegmentWindow>()

    @Volatile
    private var activeSegment: QueuedPcmSegment? = null

    private val writeByteCursor = AtomicInteger(0)

    @Volatile
    private var currentVolume: Float = 1.0f

    @Volatile
    private var selectedMixerName: String? = null

    @Volatile
    private var transitionPauses = TransitionPauses()

    override fun updateTransitionPauses(pauses: TransitionPauses) {
        transitionPauses = pauses
    }

    override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {
        val file = File(wavPath)
        if (!file.exists() || file.length() <= 44L) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Audio file missing or empty: $wavPath"
            )
            return
        }
        val parsed = AudioWavCache.parseWavFile(file)
        if (parsed == null) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Unsupported or corrupted WAV file: $wavPath"
            )
            return
        }
        playPcm(
            itemId = itemId,
            pcm16Bytes = parsed.pcmBytes,
            sampleRate = parsed.sampleRate,
            channels = parsed.channels,
            metadata = metadata,
            trailingTransition = SegmentTransitionKind.NONE
        )
    }

    override suspend fun playPcm(
        itemId: String,
        pcm16Bytes: ByteArray,
        sampleRate: Int,
        channels: Int,
        metadata: PlaybackMetadata,
        trailingTransition: SegmentTransitionKind
    ) {
        if (pcm16Bytes.isEmpty() || sampleRate <= 0) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Empty PCM audio buffer for $itemId"
            )
            return
        }

        // If continuous queued writer has already transitioned seamlessly to this item, keep playing!
        val currentAudible = audibleWindows.peekFirst()
        if (currentAudible?.itemId == itemId && writerJob?.isActive == true && !isPausedFlag.get()) {
            _state.value = _state.value.copy(
                isPlaying = true,
                isBuffering = false,
                currentItemId = itemId,
                durationMs = currentAudible.durationMs
            )
            return
        }

        val safeChannels = channels.coerceAtLeast(1)
        val frameSize = safeChannels * 2
        val frameCount = (pcm16Bytes.size / frameSize).toLong().coerceAtLeast(1L)
        val durationMs = (frameCount * 1000L) / sampleRate

        val segment = QueuedPcmSegment(
            itemId = itemId,
            pcmBytes = pcm16Bytes,
            sampleRate = sampleRate,
            channels = safeChannels,
            frameSize = frameSize,
            frameCount = frameCount,
            durationMs = durationMs,
            trailingTransition = trailingTransition
        )

        val epoch = playerEpoch.incrementAndGet()
        writerJob?.cancel()
        writerJob = null
        pendingSegments.clear()
        audibleWindows.clear()
        activeSegment = segment
        writeByteCursor.set(0)
        isPausedFlag.set(false)

        val line = obtainOrReuseLine(sampleRate, safeChannels)
        if (line == null) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Audio output device unavailable."
            )
            return
        }

        synchronized(lineLock) {
            runCatching {
                line.flush()
                applyLineVolume(line, currentVolume)
                line.start()
            }
        }

        val originHwFrame = runCatching { line.longFramePosition }.getOrDefault(0L)
        audibleWindows.addLast(
            AudibleSegmentWindow(
                itemId = itemId,
                startFrame = 0L,
                endFrame = frameCount,
                sampleRate = sampleRate,
                durationMs = durationMs
            )
        )

        _state.value = AudioPlayerState(
            isPlaying = true,
            isBuffering = false,
            currentItemId = itemId,
            positionMs = 0L,
            durationMs = durationMs,
            volume = currentVolume
        )

        startContinuousWriterLoop(line, originHwFrame, epoch)
    }

    override suspend fun enqueueNext(
        itemId: String,
        wavPath: String?,
        pcm16Bytes: ByteArray?,
        sampleRate: Int,
        channels: Int,
        metadata: PlaybackMetadata,
        trailingTransition: SegmentTransitionKind
    ) {
        if (isItemActiveOrQueued(itemId)) return
        val bytes = when {
            pcm16Bytes != null && pcm16Bytes.isNotEmpty() -> pcm16Bytes
            !wavPath.isNullOrBlank() -> AudioWavCache.parseWavFile(File(wavPath))?.pcmBytes ?: return
            else -> return
        }
        val safeChannels = channels.coerceAtLeast(1)
        val frameSize = safeChannels * 2
        val frameCount = (bytes.size / frameSize).toLong().coerceAtLeast(1L)
        val durationMs = (frameCount * 1000L) / sampleRate
        pendingSegments.addLast(
            QueuedPcmSegment(
                itemId = itemId,
                pcmBytes = bytes,
                sampleRate = sampleRate,
                channels = safeChannels,
                frameSize = frameSize,
                frameCount = frameCount,
                durationMs = durationMs,
                trailingTransition = trailingTransition
            )
        )
    }

    override fun isItemActiveOrQueued(itemId: String): Boolean {
        if (activeSegment?.itemId == itemId) return true
        if (audibleWindows.any { it.itemId == itemId }) return true
        if (pendingSegments.any { it.itemId == itemId }) return true
        return false
    }

    override fun bufferedAudioDurationMs(): Long {
        val activeRem = _state.value.let { st ->
            if (st.isPlaying && st.durationMs > 0L) (st.durationMs - st.positionMs).coerceAtLeast(0L) else 0L
        }
        val queuedMs = pendingSegments.sumOf { it.durationMs }
        return activeRem + queuedMs
    }

    private fun startContinuousWriterLoop(
        initialLine: SourceDataLine,
        initialOriginHwFrame: Long,
        epoch: Long
    ) {
        writerJob = scope.launch {
            var line = initialLine
            var originHwFrame = initialOriginHwFrame
            var totalSubmittedFrames = 0L
            var curSeg = activeSegment ?: return@launch
            var curCursor = writeByteCursor.get()
            var lastKnownHwFrame = initialOriginHwFrame
            var hwStuckCounter = 0

            try {
                val chunkBytes = 2048
                val silenceZeros = ByteArray(2048)
                while (isActive && playerEpoch.get() == epoch) {
                    if (isPausedFlag.get()) {
                        emitProgressAndCompletions(line, originHwFrame, totalSubmittedFrames, epoch, allowFallbackEstimate = false)
                        delay(20L)
                        continue
                    }

                    // Write next chunk from current segment if remaining
                    if (curCursor < curSeg.pcmBytes.size) {
                        val len = minOf(chunkBytes, curSeg.pcmBytes.size - curCursor)
                        val written = line.write(curSeg.pcmBytes, curCursor, len)
                        if (written > 0) {
                            curCursor += written
                            writeByteCursor.set(curCursor)
                            totalSubmittedFrames += (written / curSeg.frameSize).toLong()
                        }
                    } else {
                        // Finished submitting curSeg: check if another compatible segment is queued
                        val nextSeg = pendingSegments.pollFirst()
                        if (nextSeg != null) {
                            if (nextSeg.sampleRate != curSeg.sampleRate || nextSeg.channels != curSeg.channels) {
                                // Drain cleanly before switching format
                                waitUntilHardwareReaches(line, originHwFrame + totalSubmittedFrames, epoch)
                                emitCompletionsUpTo(Long.MAX_VALUE, epoch)
                                val newLine = obtainOrReuseLine(nextSeg.sampleRate, nextSeg.channels) ?: break
                                synchronized(lineLock) {
                                    runCatching {
                                        newLine.flush()
                                        applyLineVolume(newLine, currentVolume)
                                        newLine.start()
                                    }
                                }
                                line = newLine
                                originHwFrame = runCatching { line.longFramePosition }.getOrDefault(0L)
                                totalSubmittedFrames = 0L
                            } else {
                                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = true)
                                // Write dynamic transition silence frames directly to the open hardware line (never double-added)
                                val pauseMs = when (curSeg.trailingTransition) {
                                    SegmentTransitionKind.PARAGRAPH -> transitionPauses.paragraphDelayMs
                                    SegmentTransitionKind.CHAPTER -> transitionPauses.chapterDelayMs
                                    else -> 0
                                }.coerceIn(0, 5000)
                                if (pauseMs > 0) {
                                    var remainingSilenceBytes = ((curSeg.sampleRate.toLong() * pauseMs / 1000L) * curSeg.frameSize).toInt()
                                    remainingSilenceBytes -= (remainingSilenceBytes % curSeg.frameSize)
                                    while (remainingSilenceBytes > 0 && isActive && playerEpoch.get() == epoch) {
                                        if (isPausedFlag.get()) {
                                            delay(20L)
                                            continue
                                        }
                                        val n = minOf(silenceZeros.size, remainingSilenceBytes)
                                        val written = line.write(silenceZeros, 0, n)
                                        if (written > 0) {
                                            remainingSilenceBytes -= written
                                            totalSubmittedFrames += (written / curSeg.frameSize).toLong()
                                        }
                                        val hwSilence = runCatching { line.longFramePosition }.getOrDefault(lastKnownHwFrame)
                                        val audSilence = (hwSilence - originHwFrame).coerceAtLeast(0L)
                                        emitCompletionsUpTo(audSilence, epoch)
                                        updateActiveWindowState(audSilence, isPaused = false)
                                    }
                                }
                            }
                            if (!isActive || playerEpoch.get() != epoch) break
                            val nextStartFrame = totalSubmittedFrames
                            val nextEndFrame = nextStartFrame + nextSeg.frameCount
                            audibleWindows.addLast(
                                AudibleSegmentWindow(
                                    itemId = nextSeg.itemId,
                                    startFrame = nextStartFrame,
                                    endFrame = nextEndFrame,
                                    sampleRate = nextSeg.sampleRate,
                                    durationMs = nextSeg.durationMs
                                )
                            )
                            curSeg = nextSeg
                            activeSegment = nextSeg
                            curCursor = 0
                            writeByteCursor.set(0)
                            continue
                        } else {
                            // No next queued yet: monitor hardware cursor until active segment finishes audibly (or a new queued segment arrives!)
                            val hwNow = runCatching { line.longFramePosition }.getOrDefault(lastKnownHwFrame)
                            if (hwNow == lastKnownHwFrame) hwStuckCounter++ else hwStuckCounter = 0
                            lastKnownHwFrame = hwNow

                            val audibleFrames = if (hwStuckCounter < 10) {
                                (hwNow - originHwFrame).coerceAtLeast(0L)
                            } else {
                                val bufferedFrames = ((line.bufferSize - line.available()).coerceAtLeast(0) / curSeg.frameSize).toLong()
                                (totalSubmittedFrames - bufferedFrames).coerceAtLeast(0L)
                            }

                            emitCompletionsUpTo(audibleFrames, epoch)
                            updateActiveWindowState(audibleFrames, isPaused = false)

                            val lastWindow = audibleWindows.peekLast()
                            if (lastWindow == null && pendingSegments.isEmpty()) {
                                // Drain gently only if pipeline isn't handing off another queued segment immediately
                                if (!isPausedFlag.get()) {
                                    line.drain()
                                }
                                emitCompletionsUpTo(Long.MAX_VALUE, epoch)
                                break
                            }
                            // Re-check queue frequently while tail buffer plays out
                            delay(12L)
                            continue
                        }
                    }

                    // Periodic position & boundary emission while writing chunks
                    val hwNow = runCatching { line.longFramePosition }.getOrDefault(lastKnownHwFrame)
                    if (hwNow == lastKnownHwFrame) hwStuckCounter++ else hwStuckCounter = 0
                    lastKnownHwFrame = hwNow
                    val audibleFrames = if (hwStuckCounter < 10) {
                        (hwNow - originHwFrame).coerceAtLeast(0L)
                    } else {
                        val bufferedFrames = ((line.bufferSize - line.available()).coerceAtLeast(0) / curSeg.frameSize).toLong()
                        (totalSubmittedFrames - bufferedFrames).coerceAtLeast(0L)
                    }
                    emitCompletionsUpTo(audibleFrames, epoch)
                    updateActiveWindowState(audibleFrames, isPaused = false)
                }
            } catch (e: Exception) {
                if (isActive && playerEpoch.get() == epoch) {
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        errorMessage = "Audio output error: ${e.message}"
                    )
                }
            }
        }
    }

    private suspend fun emitProgressAndCompletions(
        line: SourceDataLine,
        originHwFrame: Long,
        totalSubmittedFrames: Long,
        epoch: Long,
        allowFallbackEstimate: Boolean
    ) {
        val hwNow = runCatching { line.longFramePosition }.getOrDefault(originHwFrame)
        val audibleFrames = if (!allowFallbackEstimate) {
            (hwNow - originHwFrame).coerceAtLeast(0L)
        } else {
            val buffered = ((line.bufferSize - line.available()).coerceAtLeast(0) / 2).toLong()
            maxOf((hwNow - originHwFrame), (totalSubmittedFrames - buffered)).coerceAtLeast(0L)
        }
        emitCompletionsUpTo(audibleFrames, epoch)
        updateActiveWindowState(audibleFrames, isPaused = isPausedFlag.get())
    }

    private suspend fun waitUntilHardwareReaches(line: SourceDataLine, targetHwFrame: Long, epoch: Long) {
        while (playerEpoch.get() == epoch && !isPausedFlag.get()) {
            val pos = runCatching { line.longFramePosition }.getOrDefault(targetHwFrame)
            if (pos >= targetHwFrame || (line.bufferSize - line.available()) <= 0) break
            delay(10L)
        }
    }

    private fun emitCompletionsUpTo(audibleFrames: Long, epoch: Long) {
        if (playerEpoch.get() != epoch) return
        while (true) {
            val head = audibleWindows.peekFirst() ?: break
            if (audibleFrames >= head.endFrame) {
                audibleWindows.pollFirst()
                _completedItems.tryEmit(head.itemId)
            } else {
                break
            }
        }
    }

    private fun updateActiveWindowState(audibleFrames: Long, isPaused: Boolean) {
        val active = audibleWindows.peekFirst() ?: return
        val localFrames = (audibleFrames - active.startFrame).coerceIn(0L, active.endFrame - active.startFrame)
        val posMs = ((localFrames * 1000L) / active.sampleRate).coerceIn(0L, active.durationMs)
        _state.value = _state.value.copy(
            isPlaying = !isPaused,
            currentItemId = active.itemId,
            positionMs = posMs,
            durationMs = active.durationMs,
            volume = currentVolume
        )
    }

    private fun obtainOrReuseLine(sampleRate: Int, channels: Int): SourceDataLine? {
        synchronized(lineLock) {
            val desiredFormat = AudioFormat(sampleRate.toFloat(), 16, channels, true, false)
            val existing = persistentLine
            val existingFmt = openFormat
            if (existing != null && existing.isOpen && existingFmt != null &&
                existingFmt.sampleRate == desiredFormat.sampleRate &&
                existingFmt.channels == desiredFormat.channels &&
                openMixerName == selectedMixerName
            ) {
                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = true)
                return existing
            }

            runCatching {
                existing?.stop()
                existing?.flush()
                existing?.close()
            }
            persistentLine = null
            openFormat = null
            openMixerName = null

            return runCatching {
                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = false)
                val info = DataLine.Info(SourceDataLine::class.java, desiredFormat)
                val mixer = selectedMixerName?.let { name ->
                    AudioSystem.getMixerInfo().firstOrNull { it.name == name }?.let { AudioSystem.getMixer(it) }
                }
                val newLine = if (mixer != null && mixer.isLineSupported(info)) {
                    mixer.getLine(info) as SourceDataLine
                } else {
                    AudioSystem.getLine(info) as SourceDataLine
                }
                val desiredBufferBytes = ((sampleRate * channels * 2 * 2) / 5)
                    .coerceAtLeast(16384)
                    .let { b -> b - (b % (channels * 2)) }
                runCatching { newLine.open(desiredFormat, desiredBufferBytes) }
                    .onFailure { newLine.open(desiredFormat) }
                persistentLine = newLine
                openFormat = desiredFormat
                openMixerName = selectedMixerName
                newLine
            }.getOrNull()
        }
    }

    override fun pause() {
        isPausedFlag.set(true)
        synchronized(lineLock) {
            runCatching { persistentLine?.stop() }
        }
        _state.value = _state.value.copy(isPlaying = false)
    }

    override fun resume() {
        val seg = activeSegment ?: audibleWindows.peekFirst()?.let { null }
        if (activeSegment == null && audibleWindows.isEmpty()) return
        synchronized(lineLock) {
            runCatching { persistentLine?.start() }
        }
        isPausedFlag.set(false)
        _state.value = _state.value.copy(isPlaying = true)
    }

    override fun stop() {
        stopInternal(closeHardwareLine = false)
    }

    override fun seekByMs(deltaMs: Long) {
        val target = (_state.value.positionMs + deltaMs).coerceIn(0L, _state.value.durationMs)
        seekToMs(target)
    }

    override fun seekToMs(positionMs: Long) {
        val seg = activeSegment ?: return
        if (seg.pcmBytes.isEmpty()) return
        val byteRate = seg.sampleRate * seg.frameSize
        val clampedMs = positionMs.coerceIn(0L, seg.durationMs)
        val rawByte = ((clampedMs * byteRate) / 1000L).toInt()
        val alignedByte = (rawByte / seg.frameSize) * seg.frameSize
        val safeCursor = alignedByte.coerceIn(0, seg.pcmBytes.size)
        val epoch = playerEpoch.incrementAndGet()
        writerJob?.cancel()
        pendingSegments.clear()
        audibleWindows.clear()
        writeByteCursor.set(safeCursor)

        val line = obtainOrReuseLine(seg.sampleRate, seg.channels) ?: return
        synchronized(lineLock) {
            runCatching {
                line.flush()
                if (!isPausedFlag.get()) line.start()
            }
        }
        val remainingFrames = ((seg.pcmBytes.size - safeCursor) / seg.frameSize).toLong().coerceAtLeast(1L)
        val originFrame = runCatching { line.longFramePosition }.getOrDefault(0L)
        val seekOffsetFrames = (safeCursor / seg.frameSize).toLong()
        audibleWindows.addLast(
            AudibleSegmentWindow(
                itemId = seg.itemId,
                startFrame = -seekOffsetFrames,
                endFrame = remainingFrames,
                sampleRate = seg.sampleRate,
                durationMs = seg.durationMs
            )
        )
        _state.value = _state.value.copy(positionMs = clampedMs)
        startContinuousWriterLoop(line, originFrame, epoch)
    }

    override fun setVolume(volume: Float) {
        currentVolume = volume.coerceIn(0f, 1.0f)
        synchronized(lineLock) {
            persistentLine?.let { applyLineVolume(it, currentVolume) }
        }
        _state.value = _state.value.copy(volume = currentVolume)
    }

    override fun listOutputDevices(): List<String> {
        return runCatching {
            AudioSystem.getMixerInfo().filter { mi ->
                runCatching {
                    val m = AudioSystem.getMixer(mi)
                    m.sourceLineInfo.any { it.lineClass == SourceDataLine::class.java }
                }.getOrDefault(false)
            }.map { it.name }
        }.getOrDefault(emptyList())
    }

    override fun selectOutputDevice(deviceName: String?) {
        val next = deviceName?.takeIf { it.isNotBlank() }
        if (next != selectedMixerName) {
            selectedMixerName = next
            synchronized(lineLock) {
                runCatching {
                    persistentLine?.stop()
                    persistentLine?.flush()
                    persistentLine?.close()
                }
                persistentLine = null
                openFormat = null
                openMixerName = null
            }
        }
    }

    private fun applyLineVolume(line: SourceDataLine, vol: Float) {
        runCatching {
            if (line.isControlSupported(javax.sound.sampled.FloatControl.Type.MASTER_GAIN)) {
                val gain = line.getControl(javax.sound.sampled.FloatControl.Type.MASTER_GAIN) as javax.sound.sampled.FloatControl
                val db = if (vol <= 0.001f) gain.minimum else (20.0 * kotlin.math.log10(vol.toDouble())).toFloat()
                    .coerceIn(gain.minimum, gain.maximum)
                gain.value = db
            }
        }
    }

    override fun release() {
        stopInternal(closeHardwareLine = true)
        scope.cancel()
    }

    private fun stopInternal(closeHardwareLine: Boolean) {
        playerEpoch.incrementAndGet()
        writerJob?.cancel()
        writerJob = null
        pendingSegments.clear()
        audibleWindows.clear()
        activeSegment = null
        isPausedFlag.set(false)
        writeByteCursor.set(0)
        synchronized(lineLock) {
            runCatching {
                persistentLine?.stop()
                persistentLine?.flush()
                if (closeHardwareLine) {
                    persistentLine?.close()
                    persistentLine = null
                    openFormat = null
                    openMixerName = null
                }
            }
        }
        _state.value = AudioPlayerState(volume = currentVolume)
    }

}
