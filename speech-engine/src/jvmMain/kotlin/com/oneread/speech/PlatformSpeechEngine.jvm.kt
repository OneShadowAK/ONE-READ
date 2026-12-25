package com.oneread.speech

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsCallback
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

actual class PlatformSpeechEngine actual constructor() : SpeechSynthesisEngine {

    private val ttsMutex = Mutex()
    private val nativeLock = Any()
    @Volatile
    private var currentTts: OfflineTts? = null
    @Volatile
    private var currentConfig: TtsModelLaunchConfig? = null

    override val loadedModelId: String?
        get() = currentConfig?.modelId

    override val supportsPitch: Boolean = true // Real WSOLA pitch shift applied in AudioDspProcessor

    override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> = withContext(Dispatchers.Default) {
        ttsMutex.withLock {
            val existing = currentConfig
            if (currentTts != null &&
                existing?.modelId == config.modelId &&
                existing.numThreads == config.numThreads &&
                existing.onnxModelPath == config.onnxModelPath &&
                existing.vocoderPath == config.vocoderPath
            ) {
                if (config.engineType == ModelEngineType.SUPERTONIC || existing.language == config.language) {
                    currentConfig = config
                    return@withLock Result.success(Unit)
                }
            }

            runCatching {
                synchronized(nativeLock) {
                    val old = currentTts
                    currentTts = null
                    currentConfig = null
                    old?.release()
                }

                val modelBuilder = OfflineTtsModelConfig.builder()
                    .setNumThreads(config.numThreads.coerceIn(1, 8))
                    .setDebug(false)
                    .setProvider("cpu")

                when (config.engineType) {
                    ModelEngineType.VITS_PIPER -> {
                        val vits = OfflineTtsVitsModelConfig.builder()
                            .setModel(config.onnxModelPath)
                            .setTokens(config.tokensPath)
                            .apply {
                                if (!config.dataDirPath.isNullOrBlank()) setDataDir(config.dataDirPath)
                                if (!config.lexiconPath.isNullOrBlank()) setLexicon(config.lexiconPath)
                                if (!config.dictDirPath.isNullOrBlank()) setDictDir(config.dictDirPath)
                            }
                            .build()
                        modelBuilder.setVits(vits)
                    }

                    ModelEngineType.KOKORO -> {
                        val kokoro = OfflineTtsKokoroModelConfig.builder()
                            .setModel(config.onnxModelPath)
                            .setTokens(config.tokensPath)
                            .setVoices(config.voicesPath ?: error("Kokoro voices.bin path is required"))
                            .setLang(config.language)
                            .apply {
                                if (!config.dataDirPath.isNullOrBlank()) setDataDir(config.dataDirPath)
                                if (!config.lexiconPath.isNullOrBlank()) setLexicon(config.lexiconPath)
                                if (!config.dictDirPath.isNullOrBlank()) setDictDir(config.dictDirPath)
                            }
                            .build()
                        modelBuilder.setKokoro(kokoro)
                    }

                    ModelEngineType.KITTEN -> {
                        val kitten = OfflineTtsKittenModelConfig.builder()
                            .setModel(config.onnxModelPath)
                            .setTokens(config.tokensPath)
                            .setVoices(config.voicesPath ?: error("Kitten voices.bin path is required"))
                            .apply {
                                if (!config.dataDirPath.isNullOrBlank()) setDataDir(config.dataDirPath)
                            }
                            .build()
                        modelBuilder.setKitten(kitten)
                    }

                    ModelEngineType.MATCHA -> {
                        val matcha = OfflineTtsMatchaModelConfig.builder()
                            .setAcousticModel(config.onnxModelPath)
                            .setVocoder(config.vocoderPath ?: error("Matcha vocoder ONNX file is missing"))
                            .setTokens(config.tokensPath)
                            .apply {
                                if (!config.dataDirPath.isNullOrBlank()) setDataDir(config.dataDirPath)
                                if (!config.lexiconPath.isNullOrBlank()) setLexicon(config.lexiconPath)
                                if (!config.dictDirPath.isNullOrBlank()) setDictDir(config.dictDirPath)
                            }
                            .build()
                        modelBuilder.setMatcha(matcha)
                    }

                    ModelEngineType.SUPERTONIC -> {
                        val supertonic = OfflineTtsSupertonicModelConfig.builder()
                            .setDurationPredictor(config.supertonicDurationPredictorPath ?: error("Supertonic duration_predictor missing"))
                            .setTextEncoder(config.supertonicTextEncoderPath ?: error("Supertonic text_encoder missing"))
                            .setVectorEstimator(config.supertonicVectorEstimatorPath ?: error("Supertonic vector_estimator missing"))
                            .setVocoder(config.vocoderPath ?: error("Supertonic vocoder missing"))
                            .setTtsJson(config.supertonicTtsJsonPath ?: error("Supertonic tts.json missing"))
                            .setUnicodeIndexer(config.supertonicUnicodeIndexerPath ?: error("Supertonic unicode_indexer.bin missing"))
                            .setVoiceStyle(config.supertonicVoiceStylePath ?: error("Supertonic voice.bin missing"))
                            .build()
                        modelBuilder.setSupertonic(supertonic)
                    }

                    ModelEngineType.ZIPVOICE -> {
                        val zipvoice = OfflineTtsZipVoiceModelConfig.builder()
                            .setEncoder(config.encoderPath ?: error("ZipVoice encoder missing"))
                            .setDecoder(config.decoderPath ?: error("ZipVoice decoder missing"))
                            .setVocoder(config.vocoderPath ?: error("ZipVoice vocos_24khz.onnx vocoder missing"))
                            .setTokens(config.tokensPath)
                            .setLexicon(config.lexiconPath ?: error("ZipVoice lexicon missing"))
                            .apply {
                                if (!config.dataDirPath.isNullOrBlank()) setDataDir(config.dataDirPath)
                            }
                            .build()
                        modelBuilder.setZipvoice(zipvoice)
                    }

                    ModelEngineType.POCKET -> {
                        val pocket = OfflineTtsPocketModelConfig.builder()
                            .setLmFlow(config.pocketLmFlowPath ?: error("PocketTTS lm_flow missing"))
                            .setLmMain(config.pocketLmMainPath ?: error("PocketTTS lm_main missing"))
                            .setEncoder(config.encoderPath ?: error("PocketTTS encoder missing"))
                            .setDecoder(config.decoderPath ?: error("PocketTTS decoder missing"))
                            .setTextConditioner(config.pocketTextConditionerPath ?: error("PocketTTS text_conditioner missing"))
                            .setVocabJson(config.pocketVocabJsonPath ?: error("PocketTTS vocab.json missing"))
                            .setTokenScoresJson(config.pocketTokenScoresJsonPath ?: error("PocketTTS token_scores.json missing"))
                            .build()
                        modelBuilder.setPocket(pocket)
                    }
                }

                TtsPipelineDiagnostics.recordEngineStatus(
                    modelId = config.modelId,
                    speakerId = 0,
                    speakerName = null,
                    status = EngineInitStatus.INITIALIZING
                )
                val loadStartNano = TtsPipelineDiagnostics.nowNano()
                val ttsConfigBuilder = OfflineTtsConfig.builder()
                    .setModel(modelBuilder.build())
                    .setMaxNumSentences(1)
                if (!config.ruleFstsPaths.isNullOrBlank()) {
                    ttsConfigBuilder.setRuleFsts(config.ruleFstsPaths)
                }

                currentTts = OfflineTts(ttsConfigBuilder.build())
                currentConfig = config
                TtsPipelineDiagnostics.recordEngineStatus(
                    modelId = config.modelId,
                    speakerId = 0,
                    speakerName = null,
                    status = EngineInitStatus.READY,
                    loadMs = TtsPipelineDiagnostics.sinceNanoMs(loadStartNano)
                )
            }
        }
    }

    override suspend fun synthesize(
        text: String,
        speakerId: Int,
        speed: Float
    ): Result<SynthesizedAudio> = withContext(Dispatchers.Default) {
        ttsMutex.withLock {
            runCatching {
                synchronized(nativeLock) {
                    val tts = currentTts ?: return@withLock Result.failure(
                        IllegalStateException("No TTS model is currently loaded.")
                    )
                    val cfg = currentConfig ?: return@withLock Result.failure(
                        IllegalStateException("TTS configuration is missing.")
                    )
                    val cleanText = text.trim()
                    if (cleanText.isEmpty()) {
                        return@withLock Result.failure(IllegalArgumentException("Cannot synthesize empty text."))
                    }
                    val safeSpeed = speed.coerceIn(0.5f, 2.2f)
                    val t0 = System.nanoTime()
                    var firstCbMs = -1L
                    var cbCount = 0
                    val chunkSizes = mutableListOf<Int>()
                    val cb = OfflineTtsCallback { samples ->
                        cbCount++
                        if (firstCbMs < 0L) {
                            firstCbMs = (System.nanoTime() - t0) / 1_000_000L
                        }
                        if (chunkSizes.size < 32) {
                            chunkSizes += samples.size
                        }
                        1
                    }
                    val generated = when (cfg.engineType) {
                        ModelEngineType.SUPERTONIC -> {
                            val langCode = when {
                                cfg.language.startsWith("hi", ignoreCase = true) -> "hi"
                                cfg.language.startsWith("en", ignoreCase = true) -> "en"
                                else -> "na"
                            }
                            val genConfig = GenerationConfig().apply {
                                setSid(speakerId.coerceIn(0, 9))
                                setSpeed(safeSpeed)
                                setNumSteps(6)
                                setExtra(mapOf("lang" to langCode))
                            }
                            tts.generateWithConfigAndCallback(cleanText, genConfig, cb)
                        }
                        ModelEngineType.ZIPVOICE -> {
                            val ref = ReferencePromptLoader.loadDefaultOrError(cfg)
                            val genConfig = GenerationConfig().apply {
                                setSid(speakerId)
                                setSpeed(safeSpeed)
                                setNumSteps(4)
                                setReferenceAudio(ref.samples)
                                setReferenceSampleRate(ref.sampleRate)
                                setReferenceText(ref.transcript)
                            }
                            tts.generateWithConfigAndCallback(cleanText, genConfig, cb)
                        }
                        ModelEngineType.POCKET -> {
                            val ref = ReferencePromptLoader.loadDefaultOrError(cfg)
                            val genConfig = GenerationConfig().apply {
                                setSid(speakerId)
                                setSpeed(safeSpeed)
                                setNumSteps(2)
                                setReferenceAudio(ref.samples)
                                setReferenceSampleRate(ref.sampleRate)
                            }
                            tts.generateWithConfigAndCallback(cleanText, genConfig, cb)
                        }
                        else -> tts.generateWithCallback(cleanText, speakerId, safeSpeed, cb)
                    }
                    val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
                    val samples = generated.samples ?: FloatArray(0)
                    val sr = generated.sampleRate.takeIf { it > 0 } ?: tts.sampleRate
                    SynthesizedAudio(
                        samples = samples,
                        sampleRate = sr,
                        synthesisTimeMs = elapsedMs,
                        firstCallbackMs = if (firstCbMs >= 0L) firstCbMs else elapsedMs,
                        callbackCount = cbCount,
                        callbackChunkSizes = chunkSizes
                    )
                }
            }
        }
    }

    override fun unloadModel() {
        synchronized(nativeLock) {
            val toRelease = currentTts
            currentTts = null
            currentConfig = null
            toRelease?.release()
        }
    }
}
