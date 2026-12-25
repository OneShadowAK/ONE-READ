package com.oneread.speech

import com.oneread.database.ModelEngineType

data class TtsModelLaunchConfig(
    val modelId: String,
    val engineType: ModelEngineType,
    val onnxModelPath: String,
    val tokensPath: String,
    val dataDirPath: String? = null,
    val voicesPath: String? = null,
    val lexiconPath: String? = null,
    val dictDirPath: String? = null,
    val vocoderPath: String? = null,
    val ruleFstsPaths: String? = null,
    // Supertonic 3 paths
    val supertonicDurationPredictorPath: String? = null,
    val supertonicTextEncoderPath: String? = null,
    val supertonicVectorEstimatorPath: String? = null,
    val supertonicTtsJsonPath: String? = null,
    val supertonicUnicodeIndexerPath: String? = null,
    val supertonicVoiceStylePath: String? = null,
    // Experimental ZipVoice / Pocket paths
    val encoderPath: String? = null,
    val decoderPath: String? = null,
    val pocketLmFlowPath: String? = null,
    val pocketLmMainPath: String? = null,
    val pocketTextConditionerPath: String? = null,
    val pocketVocabJsonPath: String? = null,
    val pocketTokenScoresJsonPath: String? = null,
    val referenceAudioPath: String? = null,
    val referenceText: String? = null,
    val language: String = "en",
    val numThreads: Int = 2
)

class SynthesizedAudio(
    val samples: FloatArray,
    val sampleRate: Int,
    val synthesisTimeMs: Long,
    val firstCallbackMs: Long = synthesisTimeMs,
    val callbackCount: Int = 1,
    val callbackChunkSizes: List<Int> = emptyList()
) {
    val durationMs: Long
        get() = if (sampleRate <= 0) 0L else (samples.size.toLong() * 1000L) / sampleRate
}

enum class EngineLifecycleState {
    UNINITIALIZED,
    INITIALIZING,
    READY,
    SYNTHESIZING,
    STOPPING,
    ERROR
}

/**
 * Engine-agnostic offline neural TTS interface.
 */
interface SpeechSynthesisEngine {
    val loadedModelId: String?
    val supportsPitch: Boolean
    val lifecycleState: EngineLifecycleState get() = EngineLifecycleState.UNINITIALIZED

    suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit>
    suspend fun synthesize(text: String, speakerId: Int, speed: Float): Result<SynthesizedAudio>
    fun unloadModel()
}

expect class PlatformSpeechEngine() : SpeechSynthesisEngine
