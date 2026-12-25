package com.oneread.speech

import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.VoiceGender
import kotlinx.serialization.Serializable

@Serializable
data class SystemTtsEngineInfo(
    val packageName: String,
    val displayName: String,
    val isSystemDefault: Boolean = false
)

@Serializable
data class SystemTtsVoiceInfo(
    val id: String,
    val name: String,
    val enginePackage: String,
    val engineName: String,
    val language: String,
    val localeTag: String,
    val gender: VoiceGender? = null,
    val requiresNetwork: Boolean? = null,
    val quality: Int = 0,
    val isInstalled: Boolean = true,
    val priorityTier: Int = 6
) {
    val offlineLabel: String
        get() = when (requiresNetwork) {
            false -> if (isInstalled) "Offline" else "Offline (Install Required)"
            true -> "Network"
            null -> "Availability Unknown"
        }

    val genderLabel: String?
        get() = when (gender) {
            VoiceGender.MALE -> "Male"
            VoiceGender.FEMALE -> "Female"
            VoiceGender.MULTI -> "Multi"
            null -> null
        }
}

data class SystemTtsInitResult(
    val success: Boolean,
    val initDurationMs: Long,
    val enginePackage: String?,
    val engineName: String?,
    val resolvedVoice: SystemTtsVoiceInfo? = null,
    val engines: List<SystemTtsEngineInfo> = emptyList(),
    val voices: List<SystemTtsVoiceInfo> = emptyList(),
    val supportsRangeCallbacks: Boolean = true,
    val errorMessage: String? = null
)

interface SystemTtsCallback {
    fun onStart(utteranceId: String, monoMs: Long)
    fun onDone(utteranceId: String, monoMs: Long)
    fun onError(utteranceId: String, errorCode: Int?, errorMessage: String?, monoMs: Long)
    fun onStop(utteranceId: String, interrupted: Boolean, monoMs: Long)
    fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int, monoMs: Long)
    fun onAudioFocusLost(transientPause: Boolean) {}
    fun onEngineDisconnected(reason: String) {}
}

/**
 * Platform-independent abstraction over Android's native TextToSpeech engine lifecycle,
 * voice discovery, and QUEUE_ADD sequential utterance scheduling.
 */
interface SystemTtsBackend {
    val isSupportedOnPlatform: Boolean
    val isInitialized: Boolean
    val currentEnginePackage: String?
    val currentEngineName: String?
    val currentVoice: SystemTtsVoiceInfo?
    val supportsRangeCallbacks: Boolean

    suspend fun initialize(
        preferredEnginePackage: String? = null,
        preferredVoiceId: String? = null,
        preferredLocaleTag: String? = null
    ): SystemTtsInitResult

    suspend fun refreshEnginesAndVoices(
        preferredEnginePackage: String? = currentEnginePackage
    ): SystemTtsInitResult

    suspend fun selectVoice(
        enginePackage: String?,
        voiceId: String?,
        preferredLocaleTag: String? = null
    ): Result<SystemTtsVoiceInfo>

    fun setCallback(callback: SystemTtsCallback?)

    fun setSpeechRate(rate: Float)

    fun setPitch(pitch: Float)

    fun configureAudioAttributes(
        streamMode: AudioOutputStreamMode,
        handleAudioFocus: Boolean
    )

    fun requestAudioFocus(): Boolean

    fun abandonAudioFocus()

    fun maxSpeechInputLength(): Int

    fun speak(
        text: String,
        queueModeAdd: Boolean,
        utteranceId: String,
        volume: Float
    ): Boolean

    fun playSilence(
        durationMs: Long,
        queueModeAdd: Boolean,
        utteranceId: String
    ): Boolean

    fun stop(): Boolean

    fun shutdown()
}

object SystemTtsVoicePrioritizer {

    /**
     * Dynamically classifies and sorts discovered system TTS voices:
     * 1. `en-us-x-tpd-local` (when installed offline)
     * 2. `en-us-x-tpc-local` (when installed offline)
     * 3. Samsung offline English male voices (when reliably signaled)
     * 4. Other installed offline English voices
     * 5. Other installed offline voices (non-English)
     * 6. Network / not-yet-installed voices
     */
    fun classifyPriorityTier(voice: SystemTtsVoiceInfo): Int {
        val idLower = voice.id.lowercase()
        val nameLower = voice.name.lowercase()
        val engLower = voice.enginePackage.lowercase()
        val engNameLower = voice.engineName.lowercase()
        val isEnglish = voice.language.equals("en", ignoreCase = true) ||
            voice.localeTag.lowercase().startsWith("en")
        val isOfflineReady = voice.requiresNetwork == false && voice.isInstalled
        val isSamsung = engLower.contains("samsung") || engNameLower.contains("samsung")

        if (isOfflineReady && (idLower == "en-us-x-tpd-local" || nameLower == "en-us-x-tpd-local")) {
            return 1
        }
        if (isOfflineReady && (idLower == "en-us-x-tpc-local" || nameLower == "en-us-x-tpc-local")) {
            return 2
        }
        if (isOfflineReady && isEnglish && isSamsung && voice.gender == VoiceGender.MALE) {
            return 3
        }
        if (isOfflineReady && isEnglish) {
            return 4
        }
        if (isOfflineReady) {
            return 5
        }
        return 6
    }

    fun sortAndPrioritize(voices: List<SystemTtsVoiceInfo>): List<SystemTtsVoiceInfo> {
        return voices
            .map { v -> v.copy(priorityTier = classifyPriorityTier(v)) }
            .sortedWith(
                compareBy<SystemTtsVoiceInfo>(
                    { it.priorityTier },
                    { !it.isInstalled },
                    { it.requiresNetwork != false },
                    { -(it.quality) },
                    { it.localeTag },
                    { it.name.lowercase() }
                )
            )
    }

    fun pickPreferredVoice(
        voices: List<SystemTtsVoiceInfo>,
        preferredVoiceId: String? = null,
        preferredLocaleTag: String? = null,
        fallbackLanguage: String = "en"
    ): SystemTtsVoiceInfo? {
        if (voices.isEmpty()) return null
        val sorted = sortAndPrioritize(voices)

        if (!preferredVoiceId.isNullOrBlank()) {
            sorted.firstOrNull {
                it.id.equals(preferredVoiceId, ignoreCase = true) ||
                    it.name.equals(preferredVoiceId, ignoreCase = true)
            }?.let { return it }
        }

        val normLocale = preferredLocaleTag?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
        val langPrefix = fallbackLanguage.trim().lowercase().substringBefore('-').substringBefore('_').ifBlank { "en" }

        // If user specifically prefers English (or default), honor priority tiers 1..4 first
        if (langPrefix == "en") {
            sorted.firstOrNull {
                it.priorityTier <= 4 &&
                    (normLocale == null || it.localeTag.lowercase() == normLocale || it.language.equals("en", ignoreCase = true))
            }?.let { return it }
        } else {
            sorted.firstOrNull {
                it.isInstalled &&
                    it.requiresNetwork != true &&
                    it.language.equals(langPrefix, ignoreCase = true)
            }?.let { return it }
        }

        return sorted.firstOrNull { it.isInstalled && it.language.equals(langPrefix, ignoreCase = true) }
            ?: sorted.firstOrNull { it.isInstalled }
            ?: sorted.firstOrNull()
    }
}
