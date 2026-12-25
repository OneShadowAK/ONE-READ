package com.oneread.models

import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import java.io.File
import java.security.MessageDigest

data class ResolvedModelFiles(
    val rootDir: File,
    val onnxModelFile: File,
    val tokensFile: File,
    val dataDir: File?,
    val voicesFile: File? = null,
    val lexiconPaths: String? = null,
    val dictDir: File? = null,
    val vocoderFile: File? = null,
    val ruleFstsPaths: String? = null,
    // Supertonic 3 paths
    val supertonicDurationPredictorFile: File? = null,
    val supertonicTextEncoderFile: File? = null,
    val supertonicVectorEstimatorFile: File? = null,
    val supertonicTtsJsonFile: File? = null,
    val supertonicUnicodeIndexerFile: File? = null,
    val supertonicVoiceStyleFile: File? = null,
    // ZipVoice experimental paths
    val zipvoiceEncoderFile: File? = null,
    val zipvoiceDecoderFile: File? = null,
    // PocketTTS experimental paths
    val pocketLmFlowFile: File? = null,
    val pocketLmMainFile: File? = null,
    val pocketEncoderFile: File? = null,
    val pocketDecoderFile: File? = null,
    val pocketTextConditionerFile: File? = null,
    val pocketVocabJsonFile: File? = null,
    val pocketTokenScoresJsonFile: File? = null
)

data class ModelVerificationResult(
    val isValid: Boolean,
    val status: ModelInstallStatus,
    val resolvedFiles: ResolvedModelFiles? = null,
    val missingFiles: List<String> = emptyList(),
    val missingDependencyIds: List<String> = emptyList(),
    val message: String? = null
)

object ModelFileInspector {

    fun inspectInstalledModel(
        model: ModelRegistryRecord,
        modelsBaseDir: String
    ): ModelVerificationResult {
        val partFile = partialArchiveFile(model.id, modelsBaseDir)
        val targetDir = model.installDir?.let(::File) ?: File(modelsBaseDir, model.id)

        if (!targetDir.exists() || !targetDir.isDirectory) {
            return if (partFile.exists() && partFile.length() > 0L) {
                ModelVerificationResult(
                    isValid = false,
                    status = ModelInstallStatus.PAUSED,
                    missingFiles = listOf(model.id),
                    message = "Partial archive present (${partFile.length() / (1024 * 1024)} MB downloaded)."
                )
            } else {
                ModelVerificationResult(
                    isValid = false,
                    status = ModelInstallStatus.NOT_INSTALLED,
                    missingFiles = listOf(model.id),
                    message = "Model directory does not exist."
                )
            }
        }

        return inspectDirectory(
            modelId = model.id,
            engineType = model.engineType,
            targetDir = targetDir,
            dependencies = VerifiedModelCatalog.findSpec(model.id)?.dependencies.orEmpty()
        )
    }

    /**
     * Inspects any extracted directory (staging or installed) against all engine-required files
     * and manifest-declared dependencies (e.g., Matcha vocos-22khz-univ.onnx).
     */
    fun inspectDirectory(
        modelId: String,
        engineType: ModelEngineType,
        targetDir: File,
        dependencies: List<ModelDependencySpec> = emptyList(),
        requireExternalDependencies: Boolean = true
    ): ModelVerificationResult {
        val (resolved, missing, missingDeps) = resolveFilesDetailed(engineType, targetDir, dependencies, requireExternalDependencies)
        return if (resolved == null || missing.isNotEmpty() || missingDeps.isNotEmpty()) {
            val detail = missing.joinToString(", ").ifBlank { "required files missing" }
            ModelVerificationResult(
                isValid = false,
                status = ModelInstallStatus.INCOMPLETE,
                missingFiles = missing,
                missingDependencyIds = missingDeps,
                message = "Missing required files for $modelId: $detail"
            )
        } else {
            ModelVerificationResult(
                isValid = true,
                status = ModelInstallStatus.READY,
                resolvedFiles = resolved,
                message = "Verified all model components and dependencies on disk."
            )
        }
    }

    fun resolveFiles(engineType: ModelEngineType, rootDir: File): ResolvedModelFiles? {
        return resolveFilesDetailed(engineType, rootDir, emptyList()).first
    }

    fun resolveFilesDetailed(
        engineType: ModelEngineType,
        rootDir: File,
        dependencies: List<ModelDependencySpec>,
        requireExternalDependencies: Boolean = true
    ): Triple<ResolvedModelFiles?, List<String>, List<String>> {
        if (!rootDir.exists() || !rootDir.isDirectory) {
            return Triple(null, listOf("model root directory"), dependencies.map { it.id })
        }

        val allFiles = rootDir.walkTopDown().maxDepth(4).filter { it.isFile }.toList()
        val allDirs = rootDir.walkTopDown().maxDepth(4).filter { it.isDirectory }.toList()
        val missing = mutableListOf<String>()
        val missingDeps = mutableListOf<String>()

        fun findByExactName(name: String): File? =
            allFiles.firstOrNull { it.name.equals(name, ignoreCase = true) && it.length() > 0L }

        fun findByRegex(pattern: String): File? {
            val regex = Regex(pattern, RegexOption.IGNORE_CASE)
            return allFiles.firstOrNull { regex.matches(it.name) && it.length() > 0L }
        }

        val dataDir = allDirs.firstOrNull { it.name == "espeak-ng-data" && (it.listFiles()?.isNotEmpty() == true) }
        val dictDir = allDirs.firstOrNull { it.name == "dict" && (it.listFiles()?.isNotEmpty() == true) }
        val tokens = findByExactName("tokens.txt")

        // Verify explicit dependencies on disk (and size minimum check where exact size known)
        if (requireExternalDependencies) {
            for (dep in dependencies.filter { it.required && !it.isArchive }) {
                val found = findByExactName(dep.fileName)
                if (found == null || (dep.sizeBytes > 0L && found.length() != dep.sizeBytes)) {
                    missing += dep.fileName
                    missingDeps += dep.id
                }
            }
        }

        val lexicons = allFiles.filter {
            val n = it.name.lowercase()
            n == "lexicon.txt" || n.startsWith("lexicon-") && n.endsWith(".txt")
        }.sortedBy { it.name }
        val lexiconPaths = lexicons.takeIf { it.isNotEmpty() }?.joinToString(",") { it.absolutePath }

        val fsts = allFiles.filter { it.extension.equals("fst", ignoreCase = true) }.sortedBy { it.name }
        val ruleFstsPaths = fsts.takeIf { it.isNotEmpty() }?.joinToString(",") { it.absolutePath }

        return when (engineType) {
            ModelEngineType.SUPERTONIC -> {
                val dp = findByRegex("""duration_predictor.*\.onnx""")
                val te = findByRegex("""text_encoder.*\.onnx""")
                val ve = findByRegex("""vector_estimator.*\.onnx""")
                val voc = findByRegex("""vocoder.*\.onnx""")
                val ttsJson = findByExactName("tts.json")
                val unicodeIdx = findByExactName("unicode_indexer.bin")
                val voiceStyle = findByExactName("voice.bin")

                if (dp == null) missing += "duration_predictor.int8.onnx"
                if (te == null) missing += "text_encoder.int8.onnx"
                if (ve == null) missing += "vector_estimator.int8.onnx"
                if (voc == null) missing += "vocoder.int8.onnx"
                if (ttsJson == null) missing += "tts.json"
                if (unicodeIdx == null) missing += "unicode_indexer.bin"
                if (voiceStyle == null) missing += "voice.bin"

                if (missing.isNotEmpty() || dp == null || te == null || ve == null || voc == null ||
                    ttsJson == null || unicodeIdx == null || voiceStyle == null
                ) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = ve,
                            tokensFile = ttsJson,
                            dataDir = dataDir,
                            vocoderFile = voc,
                            supertonicDurationPredictorFile = dp,
                            supertonicTextEncoderFile = te,
                            supertonicVectorEstimatorFile = ve,
                            supertonicTtsJsonFile = ttsJson,
                            supertonicUnicodeIndexerFile = unicodeIdx,
                            supertonicVoiceStyleFile = voiceStyle
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }

            ModelEngineType.ZIPVOICE -> {
                val enc = findByRegex("""encoder.*\.onnx""")
                val dec = findByRegex("""decoder.*\.onnx""")
                val voc = findByRegex("""vocos.*24khz.*\.onnx|vocoder.*\.onnx""")
                if (enc == null) missing += "encoder.int8.onnx"
                if (dec == null) missing += "decoder.int8.onnx"
                if (requireExternalDependencies && voc == null) {
                    missing += "vocos_24khz.onnx"
                    if ("vocos-24khz" !in missingDeps) missingDeps += "vocos-24khz"
                }
                if (tokens == null) missing += "tokens.txt"
                if (lexiconPaths == null) missing += "lexicon.txt"
                if (dataDir == null) missing += "espeak-ng-data"

                if (missing.isNotEmpty() || enc == null || dec == null || (requireExternalDependencies && voc == null) || tokens == null) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = enc,
                            tokensFile = tokens,
                            dataDir = dataDir,
                            lexiconPaths = lexiconPaths,
                            vocoderFile = voc,
                            zipvoiceEncoderFile = enc,
                            zipvoiceDecoderFile = dec
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }

            ModelEngineType.POCKET -> {
                val lmFlow = findByRegex("""lm_flow.*\.onnx""")
                val lmMain = findByRegex("""lm_main.*\.onnx""")
                val enc = findByRegex("""encoder.*\.onnx""")
                val dec = findByRegex("""decoder.*\.onnx""")
                val cond = findByRegex("""text_conditioner.*\.onnx""")
                val vocabJson = findByExactName("vocab.json")
                val scoresJson = findByExactName("token_scores.json")

                if (lmFlow == null) missing += "lm_flow.int8.onnx"
                if (lmMain == null) missing += "lm_main.int8.onnx"
                if (enc == null) missing += "encoder.onnx"
                if (dec == null) missing += "decoder.int8.onnx"
                if (cond == null) missing += "text_conditioner.onnx"
                if (vocabJson == null) missing += "vocab.json"
                if (scoresJson == null) missing += "token_scores.json"

                if (missing.isNotEmpty() || lmFlow == null || lmMain == null || enc == null ||
                    dec == null || cond == null || vocabJson == null || scoresJson == null
                ) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = lmMain,
                            tokensFile = vocabJson,
                            dataDir = dataDir,
                            pocketLmFlowFile = lmFlow,
                            pocketLmMainFile = lmMain,
                            pocketEncoderFile = enc,
                            pocketDecoderFile = dec,
                            pocketTextConditionerFile = cond,
                            pocketVocabJsonFile = vocabJson,
                            pocketTokenScoresJsonFile = scoresJson
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }

            ModelEngineType.MATCHA -> {
                val vocoder = allFiles.firstOrNull {
                    it.extension.equals("onnx", ignoreCase = true) && (
                        it.name.contains("vocos", ignoreCase = true) ||
                            it.name.contains("hifigan", ignoreCase = true) ||
                            it.name.contains("vocoder", ignoreCase = true)
                        ) && it.length() > 1_000_000L
                }
                val acoustic = allFiles.firstOrNull {
                    it.extension.equals("onnx", ignoreCase = true) &&
                        it != vocoder &&
                        it.length() > 1_000L
                }
                if (acoustic == null) missing += "acoustic model (.onnx)"
                if (requireExternalDependencies && vocoder == null) {
                    missing += "Matcha vocoder ONNX (vocos-22khz-univ.onnx)"
                    if (dependencies.isNotEmpty() && missingDeps.isEmpty()) {
                        missingDeps += dependencies.first().id
                    }
                }
                if (tokens == null) missing += "tokens.txt"
                if (dataDir == null && lexiconPaths == null && dictDir == null) {
                    missing += "espeak-ng-data or lexicon.txt"
                }

                if (missing.isNotEmpty() || acoustic == null || (requireExternalDependencies && vocoder == null) || tokens == null) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = acoustic,
                            tokensFile = tokens,
                            dataDir = dataDir,
                            lexiconPaths = lexiconPaths,
                            dictDir = dictDir,
                            vocoderFile = vocoder,
                            ruleFstsPaths = ruleFstsPaths
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }

            ModelEngineType.KOKORO,
            ModelEngineType.KITTEN -> {
                val onnx = allFiles.firstOrNull { it.extension.equals("onnx", ignoreCase = true) && it.length() > 1_000L }
                val voices = findByExactName("voices.bin")
                if (onnx == null) missing += "model (.onnx)"
                if (tokens == null) missing += "tokens.txt"
                if (voices == null) missing += "voices.bin"
                if (dataDir == null) missing += "espeak-ng-data"

                if (missing.isNotEmpty() || onnx == null || tokens == null || voices == null || dataDir == null) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = onnx,
                            tokensFile = tokens,
                            dataDir = dataDir,
                            voicesFile = voices,
                            lexiconPaths = lexiconPaths,
                            dictDir = dictDir,
                            ruleFstsPaths = ruleFstsPaths
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }

            ModelEngineType.VITS_PIPER -> {
                val onnx = allFiles.firstOrNull { it.extension.equals("onnx", ignoreCase = true) && it.length() > 1_000L }
                if (onnx == null) missing += "model (.onnx)"
                if (tokens == null) missing += "tokens.txt"
                if (dataDir == null && lexiconPaths == null) missing += "espeak-ng-data"

                if (missing.isNotEmpty() || onnx == null || tokens == null || (dataDir == null && lexiconPaths == null)) {
                    Triple(null, missing.distinct(), missingDeps.distinct())
                } else {
                    Triple(
                        ResolvedModelFiles(
                            rootDir = rootDir,
                            onnxModelFile = onnx,
                            tokensFile = tokens,
                            dataDir = dataDir,
                            lexiconPaths = lexiconPaths,
                            dictDir = dictDir,
                            ruleFstsPaths = ruleFstsPaths
                        ),
                        emptyList(),
                        emptyList()
                    )
                }
            }
        }
    }

    fun partialArchiveFile(modelId: String, modelsBaseDir: String): File =
        File(modelsBaseDir, ".staging/$modelId/archive.tar.bz2.part")

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
