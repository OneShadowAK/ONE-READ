package com.oneread.models

import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.VoiceProfileRecord

sealed class VoiceResolutionResult {
    data class Ready(
        val profile: VoiceProfileRecord,
        val model: ModelRegistryRecord,
        val speakerId: Int,
        val language: String
    ) : VoiceResolutionResult()

    data class Unavailable(
        val narratorName: String,
        val language: String,
        val expectedModelId: String?,
        val expectedModelName: String?,
        val reason: String
    ) : VoiceResolutionResult()
}

/**
 * Resolves a narrator profile + language combination strictly without silent voice/language fallback.
 */
object VoiceProfileResolver {

    fun resolve(
        profile: VoiceProfileRecord?,
        language: String,
        modelsById: Map<String, ModelRegistryRecord>,
        verifyFiles: (ModelRegistryRecord) -> Boolean
    ): VoiceResolutionResult {
        val normLang = normalizeLanguage(language)
        if (profile == null) {
            return VoiceResolutionResult.Unavailable(
                narratorName = "Unknown",
                language = normLang,
                expectedModelId = null,
                expectedModelName = null,
                reason = "Voice profile is not configured."
            )
        }

        val targetModelId = when (normLang) {
            "hi" -> profile.hindiModelId
            else -> profile.englishModelId
        }
        val targetSpeakerId = when (normLang) {
            "hi" -> profile.hindiSpeakerId
            else -> profile.englishSpeakerId
        }

        if (targetModelId.isNullOrBlank()) {
            return VoiceResolutionResult.Unavailable(
                narratorName = profile.displayName,
                language = normLang,
                expectedModelId = null,
                expectedModelName = null,
                reason = "No model is assigned to ${profile.displayName} for language '$normLang'."
            )
        }

        val model = modelsById[targetModelId]
        val spec = VerifiedModelCatalog.findSpec(targetModelId)
        if (model == null) {
            return VoiceResolutionResult.Unavailable(
                narratorName = profile.displayName,
                language = normLang,
                expectedModelId = targetModelId,
                expectedModelName = spec?.name,
                reason = "Assigned voice model '$targetModelId' is missing from the local registry."
            )
        }

        // Guard against misconfigured cross-language binding (e.g., Kokoro English bound to Hindi)
        val supportsTargetLang = spec?.supportsLanguage(normLang) ?: (model.language == normLang)
        if (!supportsTargetLang) {
            return VoiceResolutionResult.Unavailable(
                narratorName = profile.displayName,
                language = normLang,
                expectedModelId = model.id,
                expectedModelName = model.name,
                reason = "Model '${model.name}' only supports '${model.language}', not '$normLang'."
            )
        }

        if (!model.installStatus.isReady || !verifyFiles(model)) {
            val statusMsg = when (model.installStatus) {
                ModelInstallStatus.QUEUED -> "Model '${model.name}' is queued for download."
                ModelInstallStatus.DOWNLOADING -> "Model '${model.name}' is currently downloading."
                ModelInstallStatus.VERIFYING,
                ModelInstallStatus.EXTRACTING,
                ModelInstallStatus.INSTALLING -> "Model '${model.name}' is installing (${model.activeStageDetail ?: model.installStatus.name.lowercase()})."
                ModelInstallStatus.PAUSED -> "Model '${model.name}' download is paused. Resume in Voice Studio."
                ModelInstallStatus.INCOMPLETE -> {
                    val missing = model.missingDependencies?.takeIf { it.isNotBlank() }?.let { " Missing: $it." }.orEmpty()
                    "Model '${model.name}' has incomplete or missing files.$missing Repair in Voice Studio."
                }
                ModelInstallStatus.ERROR -> "Model '${model.name}' failed: ${model.errorMessage ?: "unknown error"}."
                else -> "Model '${model.name}' is not installed. Download it in Voice Studio to enable ${profile.displayName} ($normLang)."
            }
            return VoiceResolutionResult.Unavailable(
                narratorName = profile.displayName,
                language = normLang,
                expectedModelId = model.id,
                expectedModelName = model.name,
                reason = statusMsg
            )
        }

        val safeSpeakerId = validateSpeakerId(model, targetSpeakerId)
        return VoiceResolutionResult.Ready(
            profile = profile,
            model = model,
            speakerId = safeSpeakerId,
            language = normLang
        )
    }

    private fun validateSpeakerId(model: ModelRegistryRecord, requestedSid: Int): Int {
        if (model.engineType == ModelEngineType.KOKORO) {
            return if (requestedSid in VerifiedModelCatalog.kokoroEnglishSpeakers.keys) {
                requestedSid
            } else {
                model.speakerId
            }
        }
        return requestedSid.coerceAtLeast(0)
    }

    fun normalizeLanguage(lang: String): String {
        val clean = lang.trim().lowercase()
        return when {
            clean.startsWith("hi") -> "hi"
            else -> "en"
        }
    }
}
