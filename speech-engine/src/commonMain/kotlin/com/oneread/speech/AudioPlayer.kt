package com.oneread.speech

import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.BackgroundMusicBehavior
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class PlaybackMetadata(
    val bookId: String,
    val bookTitle: String,
    val chapterTitle: String,
    val narratorLabel: String,
    val coverPath: String? = null
)

data class AudioPlaybackPolicy(
    val streamMode: AudioOutputStreamMode = AudioOutputStreamMode.MEDIA,
    val handleAudioFocus: Boolean = true,
    val backgroundMusicBehavior: BackgroundMusicBehavior = BackgroundMusicBehavior.PAUSE_OTHERS,
    val pauseForNavAndAlerts: Boolean = true,
    val interruptionDelayMs: Int = 300,
    val audioDuckingEnabled: Boolean = true,
    val notificationVolumeDuckPercent: Int = 30,
    val resumeAfterInterruption: Boolean = true,
    val musicDucking: Boolean = true,
    val mediaStyleNotification: Boolean = true
)

enum class SegmentTransitionKind {
    NONE,
    SENTENCE,
    PARAGRAPH,
    CHAPTER
}

data class TransitionPauses(
    val paragraphDelayMs: Int = 0,
    val chapterDelayMs: Int = 0
)

data class AudioPlayerState(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val currentItemId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1.0f,
    val errorMessage: String? = null
)

interface AudioPlayer {
    val state: StateFlow<AudioPlayerState>
    val completedItems: Flow<String>
    val externalCommands: Flow<ExternalMediaCommand>

    val supportsDirectPcm: Boolean get() = false
    val supportsGaplessQueue: Boolean get() = false

    suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata)

    suspend fun playPcm(
        itemId: String,
        pcm16Bytes: ByteArray,
        sampleRate: Int,
        channels: Int = 1,
        metadata: PlaybackMetadata,
        trailingTransition: SegmentTransitionKind = SegmentTransitionKind.NONE
    ) {}

    suspend fun enqueueNext(
        itemId: String,
        wavPath: String? = null,
        pcm16Bytes: ByteArray? = null,
        sampleRate: Int = 22050,
        channels: Int = 1,
        metadata: PlaybackMetadata,
        trailingTransition: SegmentTransitionKind = SegmentTransitionKind.NONE
    ) {}

    fun updateTransitionPauses(pauses: TransitionPauses) {}

    fun isItemActiveOrQueued(itemId: String): Boolean = state.value.currentItemId == itemId

    /** Total hardware + pending queued audio duration in milliseconds on this player instance. */
    fun bufferedAudioDurationMs(): Long = 0L

    /** Hardware/device audio underrun counter delta or cumulative total (API 24+ AudioTrack). */
    fun hardwareUnderrunCount(): Long = 0L

    /** Syncs playback session metadata/notification state when spoken directly by platform TTS. */
    fun syncExternalSessionMetadata(
        isPlaying: Boolean,
        hasActiveItem: Boolean,
        itemId: String,
        title: String,
        artist: String,
        album: String,
        coverPath: String? = null
    ) {}

    fun pause()
    fun resume()
    fun stop()
    fun seekByMs(deltaMs: Long)
    fun seekToMs(positionMs: Long)
    fun setVolume(volume: Float)
    fun configureAudioFocusAndStream(
        streamMode: AudioOutputStreamMode,
        handleAudioFocus: Boolean
    ) {}
    fun configurePlaybackPolicy(policy: AudioPlaybackPolicy) {
        configureAudioFocusAndStream(policy.streamMode, policy.handleAudioFocus)
    }
    fun listOutputDevices(): List<String> = emptyList()
    fun selectOutputDevice(deviceName: String?) {}
    fun release()
}

enum class ExternalMediaCommand {
    PLAY_PAUSE, NEXT, PREVIOUS, STOP, BOOKMARK, HEADSET_CONNECTED, HEADSET_DISCONNECTED
}
