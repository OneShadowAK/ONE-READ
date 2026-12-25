package com.oneread.speech

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes as AndroidAudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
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
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared Android Media3 Player owner bridging ONE READ's persistent streaming AudioTrack
 * output with MediaSessionService (lockscreen controls, notification, headset/Bluetooth buttons).
 */
@OptIn(UnstableApi::class)
object AndroidMedia3PlayerHolder {

    internal data class SessionSnapshot(
        val hasActiveItem: Boolean = false,
        val playWhenReady: Boolean = false,
        val playbackState: Int = Player.STATE_IDLE,
        val isBuffering: Boolean = false,
        val itemId: String = "oneread_idle",
        val title: String = "ONE READ",
        val artist: String = "Offline Narrator",
        val album: String = "Audiobook",
        val coverPath: String? = null,
        val positionMs: Long = 0L,
        val durationMs: Long = 0L,
        val volume: Float = 1.0f,
        val audioAttributes: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var sessionPlayer: OneReadSessionPlayer? = null

    @Volatile
    private var currentSnapshot = SessionSnapshot()

    @Volatile
    internal var controlDelegate: SessionControlDelegate? = null

    val externalCommands = MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 16)

    var onServiceStartRequested: (() -> Unit)? = null

    internal interface SessionControlDelegate {
        fun onSessionPlayPause(playWhenReady: Boolean)
        fun onSessionStop()
        fun onSessionSeekTo(positionMs: Long)
    }

    fun getOrCreatePlayer(context: Context): Player {
        val existing = sessionPlayer
        if (existing != null) return existing
        synchronized(this) {
            sessionPlayer?.let { return it }
            val created = OneReadSessionPlayer()
            sessionPlayer = created
            return created
        }
    }

    internal fun updateSessionState(transform: (SessionSnapshot) -> SessionSnapshot) {
        val prev = currentSnapshot
        val next = transform(prev)
        currentSnapshot = next
        val player = sessionPlayer ?: return
        val shouldInvalidate = prev.hasActiveItem != next.hasActiveItem ||
            prev.playWhenReady != next.playWhenReady ||
            prev.playbackState != next.playbackState ||
            prev.itemId != next.itemId ||
            prev.title != next.title ||
            prev.artist != next.artist ||
            prev.audioAttributes != next.audioAttributes
        if (shouldInvalidate) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                player.notifyStateChanged()
            } else {
                mainHandler.post { player.notifyStateChanged() }
            }
        }
    }

    fun configureAudioBehavior(
        usage: Int,
        @Suppress("UNUSED_PARAMETER") handleAudioFocus: Boolean
    ) {
        val attrs = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        updateSessionState { it.copy(audioAttributes = attrs) }
    }

    fun releasePlayer() {
        synchronized(this) {
            val p = sessionPlayer
            sessionPlayer = null
            if (p != null) {
                mainHandler.post { runCatching { p.release() } }
            }
        }
    }

    private class OneReadSessionPlayer : SimpleBasePlayer(Looper.getMainLooper()) {

        fun notifyStateChanged() {
            runCatching { invalidateState() }
        }

        override fun getState(): State {
            val snap = currentSnapshot
            val commands = Player.Commands.Builder()
                .addAll(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_PREPARE,
                    Player.COMMAND_STOP,
                    Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_TIMELINE,
                    Player.COMMAND_SET_VOLUME
                )
                .build()

            val builder = State.Builder()
                .setAvailableCommands(commands)
                .setPlayWhenReady(snap.playWhenReady, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackState(snap.playbackState)
                .setAudioAttributes(snap.audioAttributes)
                .setVolume(snap.volume)

            if (snap.hasActiveItem) {
                val metaBuilder = MediaMetadata.Builder()
                    .setTitle(snap.title)
                    .setArtist(snap.artist)
                    .setAlbumTitle(snap.album)
                snap.coverPath?.let { path ->
                    val f = File(path)
                    if (f.exists()) metaBuilder.setArtworkUri(Uri.fromFile(f))
                }
                val meta = metaBuilder.build()
                val mediaItem = MediaItem.Builder()
                    .setMediaId(snap.itemId)
                    .setMediaMetadata(meta)
                    .build()
                val itemData = MediaItemData.Builder(snap.itemId)
                    .setMediaItem(mediaItem)
                    .setMediaMetadata(meta)
                    .setDurationUs((snap.durationMs.coerceAtLeast(0L)) * 1000L)
                    .setIsSeekable(snap.durationMs > 0L)
                    .build()
                builder
                    .setPlaylist(listOf(itemData))
                    .setCurrentMediaItemIndex(0)
                    .setContentPositionMs(PositionSupplier.getConstant(snap.positionMs.coerceAtLeast(0L)))
            } else {
                builder.setPlaylist(emptyList())
            }
            return builder.build()
        }

        override fun handlePrepare(): ListenableFuture<*> = Futures.immediateVoidFuture()

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            val delegate = controlDelegate
            if (delegate != null) {
                delegate.onSessionPlayPause(playWhenReady)
            } else {
                externalCommands.tryEmit(ExternalMediaCommand.PLAY_PAUSE)
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleStop(): ListenableFuture<*> {
            val delegate = controlDelegate
            if (delegate != null) {
                delegate.onSessionStop()
            } else {
                externalCommands.tryEmit(ExternalMediaCommand.STOP)
            }
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            controlDelegate?.onSessionSeekTo(positionMs)
            return Futures.immediateVoidFuture()
        }

        override fun handleRelease(): ListenableFuture<*> = Futures.immediateVoidFuture()
    }
}

/**
 * Persistent streaming Android AudioTrack PCM output player backed by a bounded producer-consumer
 * queue and integrated with Android AudioFocus, becoming-noisy handling, and Media3 MediaSession.
 *
 * Eliminates per-sentence WAV writes, MediaItem reconfiguration, and ExoPlayer sink teardown so
 * consecutive sentences and paragraphs flow seamlessly through one open hardware AudioTrack.
 */
@OptIn(UnstableApi::class)
class AndroidMedia3AudioPlayer(
    private val context: Context
) : AudioPlayer {

    private data class QueuedPcmSegment(
        val itemId: String,
        val pcmBytes: ByteArray,
        val sampleRate: Int,
        val channels: Int,
        val frameSize: Int,
        val frameCount: Long,
        val durationMs: Long,
        val metadata: PlaybackMetadata,
        val trailingTransition: SegmentTransitionKind = SegmentTransitionKind.NONE
    )

    private data class AudibleSegmentWindow(
        val itemId: String,
        val startFrame: Long,
        val endFrame: Long,
        val sampleRate: Int,
        val durationMs: Long,
        val metadata: PlaybackMetadata
    )

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(AudioPlayerState())
    override val state: StateFlow<AudioPlayerState> = _state.asStateFlow()

    private val _completedItems = MutableSharedFlow<String>(extraBufferCapacity = 32)
    override val completedItems: Flow<String> = _completedItems.asSharedFlow()

    override val externalCommands: Flow<ExternalMediaCommand> =
        AndroidMedia3PlayerHolder.externalCommands.asSharedFlow()

    override val supportsDirectPcm: Boolean = true
    override val supportsGaplessQueue: Boolean = true

    private val trackLock = Any()
    private var persistentTrack: AudioTrack? = null
    private var openSampleRate: Int = 0
    private var openChannels: Int = 0
    private var openUsage: Int = AndroidAudioAttributes.USAGE_MEDIA
    private var preferredDevice: AudioDeviceInfo? = null

    private var writerJob: Job? = null
    private var interruptionPauseJob: Job? = null
    private val playerEpoch = AtomicLong(0L)
    private val isPausedFlag = AtomicBoolean(false)

    private val pendingSegments = ConcurrentLinkedDeque<QueuedPcmSegment>()
    private val audibleWindows = ConcurrentLinkedDeque<AudibleSegmentWindow>()

    @Volatile
    private var activeSegment: QueuedPcmSegment? = null

    private val writeByteCursor = AtomicInteger(0)

    @Volatile
    private var baseVolume: Float = 1.0f

    @Volatile
    private var effectiveVolume: Float = 1.0f

    @Volatile
    private var pausedByInterruption: Boolean = false

    @Volatile
    private var serviceRequestedThisSession: Boolean = false
    @Volatile
    private var externalSessionActive: Boolean = false

    @Volatile
    private var activePolicy: AudioPlaybackPolicy = AudioPlaybackPolicy()

    @Volatile
    private var transitionPauses = TransitionPauses()

    private val noisyReceiverRegistered = AtomicBoolean(false)
    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.HEADSET_DISCONNECTED)
                if (_state.value.isPlaying) {
                    pause()
                }
            }
        }
    }

    private val audioManager: AudioManager? by lazy {
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }

    private var focusRequest: AudioFocusRequest? = null
    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (activePolicy.pauseForNavAndAlerts && _state.value.isPlaying) {
                    interruptionPauseJob?.cancel()
                    interruptionPauseJob = scope.launch {
                        val delayMs = activePolicy.interruptionDelayMs.coerceIn(0, 2000).toLong()
                        if (delayMs > 0L) delay(delayMs)
                        if (_state.value.isPlaying) {
                            pausedByInterruption = true
                            pause()
                        }
                    }
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (activePolicy.audioDuckingEnabled && activePolicy.musicDucking) {
                    val duckScale = (activePolicy.notificationVolumeDuckPercent.coerceIn(10, 100) / 100f)
                    applyTrackVolume((baseVolume * duckScale).coerceIn(0.05f, 1.0f))
                } else if (activePolicy.pauseForNavAndAlerts && _state.value.isPlaying) {
                    pausedByInterruption = true
                    pause()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                interruptionPauseJob?.cancel()
                applyTrackVolume(baseVolume)
                if (pausedByInterruption && activePolicy.resumeAfterInterruption) {
                    pausedByInterruption = false
                    resume()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                interruptionPauseJob?.cancel()
                pausedByInterruption = false
                if (_state.value.isPlaying) {
                    pause()
                }
            }
        }
    }

    init {
        AndroidMedia3PlayerHolder.controlDelegate = object : AndroidMedia3PlayerHolder.SessionControlDelegate {
            override fun onSessionPlayPause(playWhenReady: Boolean) {
                if (externalSessionActive) {
                    AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.PLAY_PAUSE)
                } else {
                    if (playWhenReady) resume() else pause()
                }
            }

            override fun onSessionStop() {
                AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.STOP)
                if (!externalSessionActive) {
                    stop()
                }
            }

            override fun onSessionSeekTo(positionMs: Long) {
                if (!externalSessionActive) {
                    seekToMs(positionMs)
                }
            }
        }
    }

    override fun updateTransitionPauses(pauses: TransitionPauses) {
        transitionPauses = pauses
    }

    override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {
        val file = File(wavPath)
        val parsed = AudioWavCache.parseWavFile(file)
        if (parsed == null) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Audio file missing or invalid: $wavPath"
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
        externalSessionActive = false

        // Fast path: continuous writer already transitioned seamlessly to this queued item in hardware.
        val currentAudible = audibleWindows.peekFirst()
        if (currentAudible?.itemId == itemId && writerJob?.isActive == true && !isPausedFlag.get()) {
            _state.value = _state.value.copy(
                isPlaying = true,
                isBuffering = false,
                currentItemId = itemId,
                durationMs = currentAudible.durationMs,
                volume = baseVolume
            )
            syncMediaSession(
                metadata = metadata,
                itemId = itemId,
                playWhenReady = true,
                playbackState = Player.STATE_READY,
                positionMs = _state.value.positionMs,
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
            metadata = metadata,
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
        pausedByInterruption = false

        val isTransientPreview = metadata.bookId == "preview" || metadata.bookId == "adhoc"
        syncMediaSession(
            metadata = metadata,
            itemId = itemId,
            playWhenReady = !isTransientPreview,
            playbackState = if (isTransientPreview) Player.STATE_IDLE else Player.STATE_READY,
            positionMs = 0L,
            durationMs = durationMs
        )
        if (!isTransientPreview && activePolicy.mediaStyleNotification && !serviceRequestedThisSession) {
            serviceRequestedThisSession = true
            AndroidMedia3PlayerHolder.onServiceStartRequested?.invoke()
        }

        registerNoisyReceiverIfNeeded()
        requestAppAudioFocusIfEnabled()

        val track = obtainOrReuseTrack(sampleRate, safeChannels)
        if (track == null) {
            _state.value = AudioPlayerState(
                isPlaying = false,
                currentItemId = itemId,
                errorMessage = "Android AudioTrack output unavailable."
            )
            return
        }

        synchronized(trackLock) {
            runCatching {
                track.pause()
                track.flush()
                applyTrackVolumeLocked(track, baseVolume)
                track.play()
            }
        }

        val originHwFrame = readPlaybackHeadFrames(track, resetWrap = true)
        audibleWindows.addLast(
            AudibleSegmentWindow(
                itemId = itemId,
                startFrame = 0L,
                endFrame = frameCount,
                sampleRate = sampleRate,
                durationMs = durationMs,
                metadata = metadata
            )
        )

        _state.value = AudioPlayerState(
            isPlaying = true,
            isBuffering = false,
            currentItemId = itemId,
            positionMs = 0L,
            durationMs = durationMs,
            volume = baseVolume
        )

        startContinuousWriterLoop(track, originHwFrame, epoch)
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
        val bytes: ByteArray
        val sr: Int
        val ch: Int
        if (pcm16Bytes != null && pcm16Bytes.isNotEmpty()) {
            bytes = pcm16Bytes
            sr = sampleRate
            ch = channels
        } else if (!wavPath.isNullOrBlank()) {
            val parsed = AudioWavCache.parseWavFile(File(wavPath)) ?: return
            bytes = parsed.pcmBytes
            sr = parsed.sampleRate
            ch = parsed.channels
        } else {
            return
        }
        val safeChannels = ch.coerceAtLeast(1)
        val frameSize = safeChannels * 2
        val frameCount = (bytes.size / frameSize).toLong().coerceAtLeast(1L)
        val durationMs = (frameCount * 1000L) / sr
        pendingSegments.addLast(
            QueuedPcmSegment(
                itemId = itemId,
                pcmBytes = bytes,
                sampleRate = sr,
                channels = safeChannels,
                frameSize = frameSize,
                frameCount = frameCount,
                durationMs = durationMs,
                metadata = metadata,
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

    override fun hardwareUnderrunCount(): Long {
        return synchronized(trackLock) {
            runCatching { persistentTrack?.underrunCount?.toLong() ?: 0L }.getOrDefault(0L)
        }
    }

    private var lastRawHead = 0L
    private var wrapHeadOffset = 0L

    private fun readPlaybackHeadFrames(track: AudioTrack, resetWrap: Boolean = false): Long {
        if (resetWrap) {
            lastRawHead = 0L
            wrapHeadOffset = 0L
        }
        val raw = runCatching { track.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(lastRawHead)
        if (!resetWrap && raw < lastRawHead && (lastRawHead - raw) > 0x80000000L) {
            wrapHeadOffset += 0x100000000L
        }
        lastRawHead = raw
        return wrapHeadOffset + raw
    }

    private fun startContinuousWriterLoop(
        initialTrack: AudioTrack,
        initialOriginHwFrame: Long,
        epoch: Long
    ) {
        writerJob = scope.launch {
            var track = initialTrack
            var originHwFrame = initialOriginHwFrame
            var totalSubmittedFrames = 0L
            var curSeg = activeSegment ?: return@launch
            var curCursor = writeByteCursor.get()
            var lastKnownHwFrame = initialOriginHwFrame
            var hwStuckCounter = 0

            try {
                runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
                val chunkBytes = if (curSeg.sampleRate >= 44100) 4096 else 2048
                val silenceZeros = ByteArray(chunkBytes)
                while (isActive && playerEpoch.get() == epoch) {
                    val trackUnderruns = runCatching { track.underrunCount.toLong() }.getOrDefault(0L)
                    if (trackUnderruns > 0L) {
                        TtsPipelineDiagnostics.recordHardwareAudioUnderruns(trackUnderruns)
                    }
                    if (isPausedFlag.get()) {
                        val hwNow = readPlaybackHeadFrames(track)
                        val audibleFrames = (hwNow - originHwFrame).coerceAtLeast(0L)
                        emitCompletionsUpTo(audibleFrames, epoch)
                        updateActiveWindowState(audibleFrames, isPaused = true)
                        delay(20L)
                        continue
                    }

                    if (curCursor < curSeg.pcmBytes.size) {
                        val len = minOf(chunkBytes, curSeg.pcmBytes.size - curCursor)
                        val written = track.write(curSeg.pcmBytes, curCursor, len, AudioTrack.WRITE_BLOCKING)
                        if (written > 0) {
                            curCursor += written
                            writeByteCursor.set(curCursor)
                            totalSubmittedFrames += (written / curSeg.frameSize).toLong()
                        } else if (written < 0) {
                            throw IllegalStateException("AudioTrack write failed ($written)")
                        } else {
                            delay(8L)
                        }
                    } else {
                        val nextSeg = pendingSegments.pollFirst()
                        if (nextSeg != null) {
                            if (nextSeg.sampleRate != curSeg.sampleRate || nextSeg.channels != curSeg.channels) {
                                waitUntilHardwareReaches(track, originHwFrame + totalSubmittedFrames, epoch)
                                emitCompletionsUpTo(Long.MAX_VALUE, epoch)
                                val newTrack = obtainOrReuseTrack(nextSeg.sampleRate, nextSeg.channels) ?: break
                                synchronized(trackLock) {
                                    runCatching {
                                        newTrack.pause()
                                        newTrack.flush()
                                        applyTrackVolumeLocked(newTrack, effectiveVolume)
                                        newTrack.play()
                                    }
                                }
                                track = newTrack
                                originHwFrame = readPlaybackHeadFrames(track, resetWrap = true)
                                totalSubmittedFrames = 0L
                                lastKnownHwFrame = originHwFrame
                                hwStuckCounter = 0
                            } else {
                                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = true)
                                // Dynamic paragraph / chapter pause injected purely as clean silence frames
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
                                        val w = track.write(silenceZeros, 0, n, AudioTrack.WRITE_BLOCKING)
                                        if (w > 0) {
                                            remainingSilenceBytes -= w
                                            totalSubmittedFrames += (w / curSeg.frameSize).toLong()
                                        } else {
                                            delay(8L)
                                        }
                                        val hwSilence = readPlaybackHeadFrames(track)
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
                                    durationMs = nextSeg.durationMs,
                                    metadata = nextSeg.metadata
                                )
                            )
                            curSeg = nextSeg
                            activeSegment = nextSeg
                            curCursor = 0
                            writeByteCursor.set(0)
                            continue
                        } else {
                            val hwNow = readPlaybackHeadFrames(track)
                            if (hwNow == lastKnownHwFrame) hwStuckCounter++ else hwStuckCounter = 0
                            lastKnownHwFrame = hwNow

                            val audibleFrames = (hwNow - originHwFrame).coerceAtLeast(0L)
                            emitCompletionsUpTo(audibleFrames, epoch)
                            updateActiveWindowState(audibleFrames, isPaused = false)

                            val lastWindow = audibleWindows.peekLast()
                            if ((lastWindow == null && pendingSegments.isEmpty()) ||
                                (audibleFrames >= totalSubmittedFrames && pendingSegments.isEmpty()) ||
                                (hwStuckCounter > 80 && pendingSegments.isEmpty())
                            ) {
                                waitUntilHardwareReaches(track, totalSubmittedFrames + originHwFrame, epoch)
                                emitCompletionsUpTo(Long.MAX_VALUE, epoch)
                                _state.value = _state.value.copy(isPlaying = false, isBuffering = false)
                                break
                            }
                            delay(10L)
                            continue
                        }
                    }

                    val hwNow = readPlaybackHeadFrames(track)
                    if (hwNow == lastKnownHwFrame) hwStuckCounter++ else hwStuckCounter = 0
                    lastKnownHwFrame = hwNow
                    val audibleFrames = (hwNow - originHwFrame).coerceAtLeast(0L)
                    emitCompletionsUpTo(audibleFrames, epoch)
                    updateActiveWindowState(audibleFrames, isPaused = false)
                }
            } catch (e: Exception) {
                if (isActive && playerEpoch.get() == epoch) {
                    _state.value = _state.value.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "Audio output error: ${e.message}"
                    )
                }
            }
        }
    }

    private suspend fun waitUntilHardwareReaches(track: AudioTrack, targetHwFrame: Long, epoch: Long) {
        var unchanged = 0
        var prev = -1L
        while (playerEpoch.get() == epoch && !isPausedFlag.get()) {
            val pos = readPlaybackHeadFrames(track)
            if (pos >= targetHwFrame) break
            if (pos == prev) unchanged++ else unchanged = 0
            prev = pos
            if (unchanged > 30) break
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
            isBuffering = false,
            currentItemId = active.itemId,
            positionMs = posMs,
            durationMs = active.durationMs,
            volume = baseVolume
        )
        val isTransient = active.metadata.bookId == "preview" || active.metadata.bookId == "adhoc"
        if (!isTransient) {
            syncMediaSession(
                metadata = active.metadata,
                itemId = active.itemId,
                playWhenReady = !isPaused,
                playbackState = Player.STATE_READY,
                positionMs = posMs,
                durationMs = active.durationMs
            )
        }
    }

    private fun obtainOrReuseTrack(sampleRate: Int, channels: Int): AudioTrack? {
        synchronized(trackLock) {
            val desiredUsage = mapStreamUsage(activePolicy.streamMode)
            val existing = persistentTrack
            if (existing != null &&
                existing.state == AudioTrack.STATE_INITIALIZED &&
                openSampleRate == sampleRate &&
                openChannels == channels &&
                openUsage == desiredUsage
            ) {
                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = true)
                return existing
            }

            runCatching {
                existing?.pause()
                existing?.flush()
                existing?.release()
            }
            persistentTrack = null

            return runCatching {
                TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = false)
                val channelMask = if (channels <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val frameSize = channels * 2
                val minBuf = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
                    .coerceAtLeast(frameSize * 1024)
                val targetBuf = maxOf(minBuf * 4, sampleRate * frameSize)
                    .let { b -> b - (b % frameSize) }

                val attrs = AndroidAudioAttributes.Builder()
                    .setUsage(desiredUsage)
                    .setContentType(AndroidAudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val format = AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .setEncoding(encoding)
                    .build()

                val track = AudioTrack.Builder()
                    .setAudioAttributes(attrs)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(targetBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (Build.VERSION.SDK_INT >= 28 && preferredDevice != null) {
                    track.preferredDevice = preferredDevice
                }
                persistentTrack = track
                openSampleRate = sampleRate
                openChannels = channels
                openUsage = desiredUsage
                track
            }.getOrNull()
        }
    }

    override fun pause() {
        isPausedFlag.set(true)
        synchronized(trackLock) {
            runCatching { persistentTrack?.pause() }
        }
        _state.value = _state.value.copy(isPlaying = false)
        AndroidMedia3PlayerHolder.updateSessionState { snap ->
            if (snap.hasActiveItem) snap.copy(playWhenReady = false) else snap
        }
    }

    override fun resume() {
        if (activeSegment == null && audibleWindows.isEmpty()) return
        pausedByInterruption = false
        val currentMeta = audibleWindows.peekFirst()?.metadata ?: activeSegment?.metadata
        val isTransient = currentMeta?.bookId == "preview" || currentMeta?.bookId == "adhoc"
        if (!isTransient) {
            AndroidMedia3PlayerHolder.updateSessionState { snap ->
                snap.copy(hasActiveItem = true, playWhenReady = true, playbackState = Player.STATE_READY)
            }
            if (activePolicy.mediaStyleNotification && !serviceRequestedThisSession) {
                serviceRequestedThisSession = true
                AndroidMedia3PlayerHolder.onServiceStartRequested?.invoke()
            }
        }
        requestAppAudioFocusIfEnabled()
        synchronized(trackLock) {
            runCatching {
                persistentTrack?.let {
                    applyTrackVolumeLocked(it, baseVolume)
                    it.play()
                }
            }
        }
        isPausedFlag.set(false)
        _state.value = _state.value.copy(isPlaying = true)
    }

    override fun stop() {
        stopInternal(closeTrack = false)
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

        val track = obtainOrReuseTrack(seg.sampleRate, seg.channels) ?: return
        synchronized(trackLock) {
            runCatching {
                track.pause()
                track.flush()
                if (!isPausedFlag.get()) track.play()
            }
        }
        val remainingFrames = ((seg.pcmBytes.size - safeCursor) / seg.frameSize).toLong().coerceAtLeast(1L)
        val originFrame = readPlaybackHeadFrames(track, resetWrap = true)
        val seekOffsetFrames = (safeCursor / seg.frameSize).toLong()
        audibleWindows.addLast(
            AudibleSegmentWindow(
                itemId = seg.itemId,
                startFrame = -seekOffsetFrames,
                endFrame = remainingFrames,
                sampleRate = seg.sampleRate,
                durationMs = seg.durationMs,
                metadata = seg.metadata
            )
        )
        _state.value = _state.value.copy(positionMs = clampedMs)
        startContinuousWriterLoop(track, originFrame, epoch)
    }

    override fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1.0f)
        baseVolume = clamped
        applyTrackVolume(clamped)
        _state.value = _state.value.copy(volume = clamped)
    }

    private fun applyTrackVolume(vol: Float) {
        effectiveVolume = vol.coerceIn(0f, 1.0f)
        synchronized(trackLock) {
            persistentTrack?.let { applyTrackVolumeLocked(it, effectiveVolume) }
        }
    }

    private fun applyTrackVolumeLocked(track: AudioTrack, vol: Float) {
        effectiveVolume = vol.coerceIn(0f, 1.0f)
        runCatching { track.setVolume(effectiveVolume) }
    }

    override fun configurePlaybackPolicy(policy: AudioPlaybackPolicy) {
        activePolicy = policy
        val usage = when (policy.streamMode) {
            com.oneread.database.AudioOutputStreamMode.MEDIA -> C.USAGE_MEDIA
            com.oneread.database.AudioOutputStreamMode.ACCESSIBILITY -> C.USAGE_ASSISTANCE_ACCESSIBILITY
            com.oneread.database.AudioOutputStreamMode.NOTIFICATION -> C.USAGE_NOTIFICATION
        }
        AndroidMedia3PlayerHolder.configureAudioBehavior(usage, policy.handleAudioFocus)
    }

    private fun mapStreamUsage(mode: com.oneread.database.AudioOutputStreamMode): Int = when (mode) {
        com.oneread.database.AudioOutputStreamMode.MEDIA -> AndroidAudioAttributes.USAGE_MEDIA
        com.oneread.database.AudioOutputStreamMode.ACCESSIBILITY -> AndroidAudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY
        com.oneread.database.AudioOutputStreamMode.NOTIFICATION -> AndroidAudioAttributes.USAGE_NOTIFICATION
    }

    private fun requestAppAudioFocusIfEnabled() {
        val policy = activePolicy
        val am = audioManager ?: return
        if (!policy.handleAudioFocus || policy.backgroundMusicBehavior == com.oneread.database.BackgroundMusicBehavior.MIX) {
            return
        }
        val gain = when (policy.backgroundMusicBehavior) {
            com.oneread.database.BackgroundMusicBehavior.DUCK_OTHERS -> AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
            com.oneread.database.BackgroundMusicBehavior.PAUSE_OTHERS -> AudioManager.AUDIOFOCUS_GAIN
            com.oneread.database.BackgroundMusicBehavior.MIX -> return
        }
        val attrs = AndroidAudioAttributes.Builder()
            .setUsage(mapStreamUsage(policy.streamMode))
            .setContentType(AndroidAudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(true)
            .setWillPauseWhenDucked(!policy.audioDuckingEnabled)
            .setOnAudioFocusChangeListener(focusChangeListener)
            .build()
        focusRequest = req
        am.requestAudioFocus(req)
    }

    private fun abandonAppAudioFocus() {
        val am = audioManager ?: return
        focusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
        focusRequest = null
    }

    private fun registerNoisyReceiverIfNeeded() {
        if (noisyReceiverRegistered.compareAndSet(false, true)) {
            runCatching {
                appContext.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            }.onFailure {
                noisyReceiverRegistered.set(false)
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        if (noisyReceiverRegistered.compareAndSet(true, false)) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
        }
    }

    override fun syncExternalSessionMetadata(
        isPlaying: Boolean,
        hasActiveItem: Boolean,
        itemId: String,
        title: String,
        artist: String,
        album: String,
        coverPath: String?
    ) {
        externalSessionActive = hasActiveItem
        if (hasActiveItem && isPlaying && !serviceRequestedThisSession) {
            serviceRequestedThisSession = true
            AndroidMedia3PlayerHolder.onServiceStartRequested?.invoke()
        } else if (!hasActiveItem) {
            serviceRequestedThisSession = false
        }
        AndroidMedia3PlayerHolder.updateSessionState { snap ->
            snap.copy(
                hasActiveItem = hasActiveItem,
                playWhenReady = isPlaying && hasActiveItem,
                playbackState = if (hasActiveItem) Player.STATE_READY else Player.STATE_IDLE,
                itemId = itemId,
                title = album.ifBlank { "Audiobook" },
                artist = artist,
                album = title,
                coverPath = coverPath,
                positionMs = 0L,
                durationMs = 0L,
                volume = baseVolume
            )
        }
    }

    private fun syncMediaSession(
        metadata: PlaybackMetadata,
        itemId: String,
        playWhenReady: Boolean,
        playbackState: Int,
        positionMs: Long,
        durationMs: Long
    ) {
        AndroidMedia3PlayerHolder.updateSessionState { snap ->
            snap.copy(
                hasActiveItem = (playbackState != Player.STATE_IDLE),
                playWhenReady = playWhenReady,
                playbackState = playbackState,
                itemId = itemId,
                title = metadata.chapterTitle,
                artist = metadata.narratorLabel,
                album = metadata.bookTitle,
                coverPath = metadata.coverPath,
                positionMs = positionMs,
                durationMs = durationMs,
                volume = baseVolume
            )
        }
    }

    override fun listOutputDevices(): List<String> {
        val am = audioManager ?: return emptyList()
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .mapNotNull { dev ->
                val label = dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Audio Output #${dev.id}"
                "$label (${dev.id})"
            }
            .distinct()
    }

    override fun selectOutputDevice(deviceName: String?) {
        if (Build.VERSION.SDK_INT < 28) return
        val am = audioManager ?: return
        val target = if (deviceName.isNullOrBlank()) {
            null
        } else {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { dev ->
                val label = "${dev.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Audio Output #${dev.id}"} (${dev.id})"
                label == deviceName
            }
        }
        preferredDevice = target
        synchronized(trackLock) {
            runCatching { persistentTrack?.preferredDevice = target }
        }
    }

    override fun release() {
        unregisterNoisyReceiver()
        stopInternal(closeTrack = true)
        AndroidMedia3PlayerHolder.controlDelegate = null
        scope.cancel()
    }

    private fun stopInternal(closeTrack: Boolean) {
        interruptionPauseJob?.cancel()
        pausedByInterruption = false
        playerEpoch.incrementAndGet()
        writerJob?.cancel()
        writerJob = null
        pendingSegments.clear()
        audibleWindows.clear()
        activeSegment = null
        isPausedFlag.set(false)
        serviceRequestedThisSession = false
        writeByteCursor.set(0)
        abandonAppAudioFocus()
        synchronized(trackLock) {
            runCatching {
                persistentTrack?.pause()
                persistentTrack?.flush()
                if (closeTrack) {
                    persistentTrack?.release()
                    persistentTrack = null
                    openSampleRate = 0
                    openChannels = 0
                }
            }
        }
        AndroidMedia3PlayerHolder.updateSessionState { snap ->
            snap.copy(
                hasActiveItem = false,
                playWhenReady = false,
                playbackState = Player.STATE_IDLE,
                positionMs = 0L,
                durationMs = 0L
            )
        }
        _state.value = AudioPlayerState(volume = baseVolume)
    }
}
