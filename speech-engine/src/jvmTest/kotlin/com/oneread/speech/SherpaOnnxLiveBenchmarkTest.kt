package com.oneread.speech

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.oneread.database.DatabaseFactory
import com.oneread.database.ModelInstallStatus
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.document.PinyinTestCorpus
import com.oneread.document.PronunciationPipeline
import com.oneread.models.ModelDownloadManager
import com.oneread.models.ModelFileInspector
import com.oneread.models.VerifiedModelCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Properties
import kotlin.math.sqrt

/**
 * Live Sherpa-ONNX integration and modest-hardware benchmark test.
 * Run explicitly with: ./gradlew :speech-engine:jvmTest -DrunTtsBenchmark=true --tests "*SherpaOnnxLiveBenchmarkTest"
 */
class SherpaOnnxLiveBenchmarkTest {

    @Test
    fun `downloads verifies loads and benchmarks all 4 default English and Hindi models`() = runBlocking {
        assumeTrue(
            "Skipping live network TTS benchmark unless -DrunTtsBenchmark=true",
            System.getProperty("runTtsBenchmark") == "true"
        )

        val benchRoot = File(System.getProperty("java.io.tmpdir"), "oneread-tts-bench").apply { mkdirs() }
        val modelsDir = File(benchRoot, "models").apply { mkdirs() }
        val audioDir = File(benchRoot, "audio").apply { mkdirs() }

        val paths = object : StoragePaths {
            override val dataDir = benchRoot.absolutePath
            override val cacheDir = benchRoot.absolutePath
            override val databasePath = File(benchRoot, "bench.db").absolutePath
            override val booksDir = File(benchRoot, "books").apply { mkdirs() }.absolutePath
            override val coversDir = File(benchRoot, "covers").apply { mkdirs() }.absolutePath
            override val defaultModelsDir = modelsDir.absolutePath
            override val audioCacheDir = audioDir.absolutePath
            override val backupsDir = File(benchRoot, "backups").apply { mkdirs() }.absolutePath
            override val fontsDir = File(benchRoot, "fonts").apply { mkdirs() }.absolutePath
            override fun ensureDirectories() {}
        }

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        OneReadDatabase.Schema.create(driver)
        val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
        val downloadManager = ModelDownloadManager(repo, paths)
        downloadManager.syncCatalogAndVerifyInstalled()

        val targetIds = listOf(
            "vits-piper-en_US-lessac-medium-int8" to "Hello from ONE READ. Read your way, listen naturally with offline neural speech.",
            "vits-piper-en_US-ryan-medium-int8" to "Chapter one begins quietly at dawn as the river carries mist across the valley.",
            "vits-piper-hi_IN-priyamvada-medium-int8" to "नमस्ते। वन रीड में आपका स्वागत है। अपनी तरह पढ़ें, स्वाभाविक रूप से सुनें।",
            "vits-piper-hi_IN-pratham-medium-int8" to "पहला अध्याय सवेरे की शांत रोशनी के साथ आरंभ होता है।"
        )

        val engine = PlatformSpeechEngine()
        val wavCache = AudioWavCache(audioDir.absolutePath)
        val reportLines = mutableListOf<String>()

        for ((modelId, sampleText) in targetIds) {
            val current = repo.getModelById(modelId)!!
            if (!current.installStatus.isReady) {
                downloadManager.startOrResumeDownload(modelId)
                val deadline = System.currentTimeMillis() + 300_000L
                while (System.currentTimeMillis() < deadline) {
                    val m = repo.getModelById(modelId)!!
                    if (m.installStatus.isReady) break
                    if (m.installStatus == ModelInstallStatus.ERROR) {
                        throw AssertionError("Download failed for $modelId: ${m.errorMessage}")
                    }
                    delay(500L)
                }
            }

            val installed = repo.getModelById(modelId)!!
            assertTrue("Model $modelId should be installed", installed.installStatus.isReady)

            val inspect = ModelFileInspector.inspectInstalledModel(installed, modelsDir.absolutePath)
            assertTrue("Model $modelId files valid", inspect.isValid)
            val files = inspect.resolvedFiles!!

            val rt = Runtime.getRuntime()
            System.gc()
            val memBeforeMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)
            val rssBeforeMb = readProcessRssMb()

            val loadStart = System.nanoTime()
            val loadRes = engine.loadModel(
                TtsModelLaunchConfig(
                    modelId = modelId,
                    engineType = installed.engineType,
                    onnxModelPath = files.onnxModelFile.absolutePath,
                    tokensPath = files.tokensFile.absolutePath,
                    dataDirPath = files.dataDir?.absolutePath,
                    voicesPath = files.voicesFile?.absolutePath,
                    lexiconPath = files.lexiconPaths,
                    dictDirPath = files.dictDir?.absolutePath,
                    vocoderPath = files.vocoderFile?.absolutePath,
                    ruleFstsPaths = files.ruleFstsPaths,
                    language = installed.language,
                    numThreads = 2
                )
            )
            val loadMs = (System.nanoTime() - loadStart) / 1_000_000L
            assertTrue("Load succeeded for $modelId: ${loadRes.exceptionOrNull()}", loadRes.isSuccess)

            // First-audio synthesis
            val synthRes = engine.synthesize(sampleText, installed.speakerId, 1.0f)
            assertTrue("Synthesis succeeded for $modelId: ${synthRes.exceptionOrNull()}", synthRes.isSuccess)
            val audio = synthRes.getOrThrow()
            assertTrue("Non-empty audio samples for $modelId", audio.samples.isNotEmpty())
            assertTrue("Valid sampleRate for $modelId", audio.sampleRate >= 16000)

            val rms = sqrt(audio.samples.map { it * it.toDouble() }.average())
            assertTrue("Non-silent audio (RMS=$rms) for $modelId", rms > 0.005)

            val wavFile = wavCache.writeWav("bench_$modelId", audio)
            assertTrue(wavFile.exists() && wavFile.length() > 44L)

            val rtf = if (audio.durationMs > 0L) audio.synthesisTimeMs.toDouble() / audio.durationMs.toDouble() else 0.0

            // Stability check: 5 consecutive sentences
            var totalBatchSynthMs = 0L
            var totalBatchAudioMs = 0L
            repeat(5) { idx ->
                val batchRes = engine.synthesize("$sampleText (${idx + 1})", installed.speakerId, 1.0f).getOrThrow()
                totalBatchSynthMs += batchRes.synthesisTimeMs
                totalBatchAudioMs += batchRes.durationMs
            }
            val batchRtf = if (totalBatchAudioMs > 0L) totalBatchSynthMs.toDouble() / totalBatchAudioMs.toDouble() else 0.0
            val rssAfterMb = readProcessRssMb()
            val memAfterMb = (rt.totalMemory() - rt.freeMemory()) / (1024.0 * 1024.0)

            engine.unloadModel()

            val line = "$modelId | load=${loadMs}ms | firstSynth=${audio.synthesisTimeMs}ms | audioDur=${audio.durationMs}ms | sr=${audio.sampleRate}Hz | RTF=${"%.3f".format(rtf)} | batchRTF=${"%.3f".format(batchRtf)} | RMS=${"%.4f".format(rms)} | rssDelta=${"%.1f".format(rssAfterMb - rssBeforeMb)}MB | jvmHeapDelta=${"%.1f".format(memAfterMb - memBeforeMb)}MB"
            println("BENCHMARK: $line")
            reportLines += line
            assertTrue("Real-time factor must be < 1.0 (was $rtf)", rtf < 1.0)
        }

        File(benchRoot, "benchmark_results.txt").writeText(reportLines.joinToString("\n"))
        driver.close()
    }

    @Test
    fun `downloads tests and compares Piper Kokoro and Kitten models on Chinese Pinyin corpus`() = runBlocking {
        assumeTrue(
            "Skipping live multi-family Pinyin audio test unless -DrunPinyinAudioTest=true",
            System.getProperty("runPinyinAudioTest") == "true"
        )

        val benchRoot = File(System.getProperty("java.io.tmpdir"), "oneread-pinyin-bench").apply { mkdirs() }
        val modelsDir = File(benchRoot, "models").apply { mkdirs() }
        val audioDir = File(benchRoot, "audio").apply { mkdirs() }
        val paths = object : StoragePaths {
            override val dataDir = benchRoot.absolutePath
            override val cacheDir = benchRoot.absolutePath
            override val databasePath = File(benchRoot, "pinyin_bench.db").absolutePath
            override val booksDir = File(benchRoot, "books").apply { mkdirs() }.absolutePath
            override val coversDir = File(benchRoot, "covers").apply { mkdirs() }.absolutePath
            override val defaultModelsDir = modelsDir.absolutePath
            override val audioCacheDir = audioDir.absolutePath
            override val backupsDir = File(benchRoot, "backups").apply { mkdirs() }.absolutePath
            override val fontsDir = File(benchRoot, "fonts").apply { mkdirs() }.absolutePath
            override fun ensureDirectories() {}
        }

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        OneReadDatabase.Schema.create(driver)
        val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
        val downloadManager = ModelDownloadManager(repo, paths)
        downloadManager.syncCatalogAndVerifyInstalled()

        val dict = PronunciationDictionaryRecord("d1", "Pinyin Starter", scope = PronunciationScope.GLOBAL, isEnabled = true, createdAt = 1L, updatedAt = 1L)
        val entries = PinyinTestCorpus.starterTemplates.mapIndexed { idx, (orig, spoken) ->
            PronunciationEntryRecord(
                id = "e_$idx",
                dictionaryId = "d1",
                originalText = orig,
                spokenPronunciation = spoken,
                language = "en",
                scope = PronunciationScope.GLOBAL,
                matchMode = PronunciationMatchMode.WHOLE_WORD,
                createdAt = 1L,
                updatedAt = 1L
            )
        }
        val speechSettings = SpeechSettingsRecord()
        val corpusItems = PinyinTestCorpus.defaultItems

        // Models + speakerIds across Piper, Kitten, and Kokoro Bilingual ZH+EN
        val targets = listOf(
            "vits-piper-en_US-lessac-medium-int8" to 0,
            "vits-piper-en_US-joe-medium-int8" to 0,
            "kitten-nano-en-v0_8-int8" to 1,
            "kokoro-int8-multi-lang-v1_1" to 0,
            "kokoro-int8-multi-lang-v1_1" to 3
        )

        val engine = PlatformSpeechEngine()
        val wavCache = AudioWavCache(audioDir.absolutePath)
        val report = mutableListOf<String>()

        for ((modelId, speakerId) in targets) {
            val current = repo.getModelById(modelId)!!
            if (!current.installStatus.isReady) {
                downloadManager.startOrResumeDownload(modelId)
                val deadline = System.currentTimeMillis() + 600_000L
                while (System.currentTimeMillis() < deadline) {
                    val m = repo.getModelById(modelId)!!
                    if (m.installStatus.isReady) break
                    if (m.installStatus == ModelInstallStatus.ERROR) {
                        throw AssertionError("Download failed for $modelId: ${m.errorMessage}")
                    }
                    delay(500L)
                }
            }
            val installed = repo.getModelById(modelId)!!
            assertTrue("Model $modelId installed", installed.installStatus.isReady)
            val inspect = ModelFileInspector.inspectInstalledModel(installed, modelsDir.absolutePath)
            assertTrue("Model $modelId valid: ${inspect.message}", inspect.isValid)
            val files = inspect.resolvedFiles!!

            val loadStart = System.nanoTime()
            val loadRes = engine.loadModel(
                TtsModelLaunchConfig(
                    modelId = modelId,
                    engineType = installed.engineType,
                    onnxModelPath = files.onnxModelFile.absolutePath,
                    tokensPath = files.tokensFile.absolutePath,
                    dataDirPath = files.dataDir?.absolutePath,
                    voicesPath = files.voicesFile?.absolutePath,
                    lexiconPath = files.lexiconPaths,
                    dictDirPath = files.dictDir?.absolutePath,
                    vocoderPath = files.vocoderFile?.absolutePath,
                    ruleFstsPaths = files.ruleFstsPaths,
                    language = installed.language,
                    numThreads = 2
                )
            )
            val loadMs = (System.nanoTime() - loadStart) / 1_000_000L
            assertTrue("Loaded $modelId: ${loadRes.exceptionOrNull()}", loadRes.isSuccess)

            var totalSynthMs = 0L
            var totalDurMs = 0L
            for ((idx, item) in corpusItems.withIndex()) {
                // Compare raw vs dictionary-transformed synthesis on item 0 and full corpus with dictionary
                if (idx == 0) {
                    val rawAudio = engine.synthesize(item.text, speakerId, 1.0f).getOrThrow()
                    val rawWav = wavCache.writeWav("pinyin_raw_${modelId}_s$speakerId", rawAudio)
                    assertTrue(rawWav.exists() && rawWav.length() > 44L)
                }
                val transformed = PronunciationPipeline.transformText(
                    originalText = item.text,
                    bookId = null,
                    fallbackLanguage = "en",
                    activeModelId = modelId,
                    settings = speechSettings,
                    dictionaries = listOf(dict),
                    entries = entries
                )
                val audio = engine.synthesize(transformed.spokenText, speakerId, 1.0f).getOrThrow()
                val pitched = if (idx == 0) {
                    val shifted = AudioDspProcessor.process(audio.samples, audio.sampleRate, pitch = 1.12f, volume = 1.0f, trailingSilenceMs = 150)
                    assertTrue(shifted.size > audio.samples.size)
                    shifted
                } else audio.samples
                val rms = sqrt(pitched.map { it * it.toDouble() }.average())
                assertTrue("Audible synthesis for $modelId s=$speakerId item=${item.id} (RMS=$rms)", rms > 0.005)
                val wav = wavCache.writeWav("pinyin_corr_${modelId}_s${speakerId}_${item.id}", audio)
                assertTrue(wav.exists() && wav.length() > 44L)
                totalSynthMs += audio.synthesisTimeMs
                totalDurMs += audio.durationMs
            }

            engine.unloadModel()
            val rtf = if (totalDurMs > 0L) totalSynthMs.toDouble() / totalDurMs.toDouble() else 0.0
            val rssMb = readProcessRssMb()
            val summary = "$modelId (sid=$speakerId, ${installed.engineType}) | load=${loadMs}ms | totalSynth=${totalSynthMs}ms | totalAudio=${totalDurMs}ms | corpusRTF=${"%.3f".format(rtf)} | rss=${"%.1f".format(rssMb)}MB"
            println("PINYIN_COMPARE: $summary")
            report += summary
            // Piper & Kitten must beat real-time (< 1.0x); heavy transformer Kokoro Multi-Lang is benchmarked honestly (< 5.0x)
            val maxRtf = if (installed.engineType == com.oneread.database.ModelEngineType.KOKORO) 5.0 else 1.0
            assertTrue("Expected RTF < $maxRtf for $modelId (was $rtf)", rtf < maxRtf)
        }

        File(benchRoot, "pinyin_comparison.txt").writeText(report.joinToString("\n"))
        driver.close()
    }

    @Test
    fun `evaluates expanded v1_13_8 catalogue with standardized 8-part corpus`() = runBlocking {
        assumeTrue(
            "Skipping live 8-part expanded voice evaluation unless -DrunExpandedVoiceEval=true",
            System.getProperty("runExpandedVoiceEval") == "true"
        )

        val evalRoot = File(System.getProperty("java.io.tmpdir"), "oneread-expanded-eval").apply { mkdirs() }
        val modelsDir = File(evalRoot, "models").apply { mkdirs() }
        val audioDir = File(evalRoot, "audio").apply { mkdirs() }
        val paths = object : StoragePaths {
            override val dataDir = evalRoot.absolutePath
            override val cacheDir = evalRoot.absolutePath
            override val databasePath = File(evalRoot, "expanded_eval.db").absolutePath
            override val booksDir = File(evalRoot, "books").apply { mkdirs() }.absolutePath
            override val coversDir = File(evalRoot, "covers").apply { mkdirs() }.absolutePath
            override val defaultModelsDir = modelsDir.absolutePath
            override val audioCacheDir = audioDir.absolutePath
            override val backupsDir = File(evalRoot, "backups").apply { mkdirs() }.absolutePath
            override val fontsDir = File(evalRoot, "fonts").apply { mkdirs() }.absolutePath
            override fun ensureDirectories() {}
        }

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        OneReadDatabase.Schema.create(driver)
        val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
        val downloadManager = ModelDownloadManager(repo, paths)
        downloadManager.syncCatalogAndVerifyInstalled()

        data class EvalTarget(
            val modelId: String,
            val speakerId: Int,
            val language: String,
            val label: String
        )

        val targets = listOf(
            EvalTarget("vits-piper-en_US-lessac-medium-int8", 0, "en", "Piper US Lessac (F)"),
            EvalTarget("vits-piper-en_US-joe-medium-int8", 0, "en", "Piper US Joe (M)"),
            EvalTarget("vits-piper-en_GB-alan-medium-int8", 0, "en", "Piper UK Alan (M)"),
            EvalTarget("matcha-icefall-en_US-ljspeech", 0, "en", "Matcha LJSpeech + Vocos"),
            EvalTarget("kokoro-int8-en-v0_19", 0, "en", "Kokoro EN v0.19 (af)"),
            EvalTarget("kitten-nano-en-v0_8-int8", 1, "en", "Kitten Nano v0.8 (voice-2-f)"),
            EvalTarget("sherpa-onnx-supertonic-3-tts-int8-2026-05-11", 0, "en", "Supertonic 3 Int8 (EN sid=0)"),
            EvalTarget("vits-piper-hi_IN-priyamvada-medium-int8", 0, "hi", "Piper HI Priyamvada (F)"),
            EvalTarget("vits-piper-hi_IN-pratham-medium-int8", 0, "hi", "Piper HI Pratham (M)"),
            EvalTarget("sherpa-onnx-supertonic-3-tts-int8-2026-05-11", 0, "hi", "Supertonic 3 Int8 (HI sid=0)")
        )

        val englishProse = "The morning train pulled out of the valley station as fog lifted over the silver river."
        val dialogueSample = "\"Wait for me!\" Elena called out, catching her breath. \"Did you truly think I would stay behind?\""
        val longFormPassage = "For three winters the observatory stood silent above the pine ridge. Only the wind disturbed its brass instruments, carrying dust across handwritten star charts and forgotten margins filled with careful ink notes."
        val punctuationNumbers = "On March 14, 2026, Dr. A. K. Sharma paid \$149.50 (15% off) at 08:30 a.m. — item #42 & notes."
        val multilingualPinyin = "Qin Ming looked quietly at Li Weiyi in Beijing, while Xuanzang carried manuscripts along the Silk Road."
        val hindiProse = "नमस्ते। वन रीड में आपका स्वागत है। सुबह की शांति में यह पुस्तक स्वाभाविक रूप से पढ़ी जा रही है।"
        val fiveParagraphs = listOf(
            "Paragraph one opens on a quiet street beside the harbor.",
            "Paragraph two follows the lantern light along the wet cobblestones.",
            "Paragraph three pauses as the clock tower strikes midnight across the bay.",
            "Paragraph four turns the heavy brass key in the library door.",
            "Paragraph five settles into warmth surrounded by thousands of bound pages."
        )

        val engine = PlatformSpeechEngine()
        val wavCache = AudioWavCache(audioDir.absolutePath)
        val report = mutableListOf<String>()

        for (target in targets) {
            val current = repo.getModelById(target.modelId)
                ?: throw AssertionError("Catalog missing ${target.modelId}")
            val dlStart = System.currentTimeMillis()
            if (!current.installStatus.isReady) {
                downloadManager.startOrResumeDownload(target.modelId)
                val deadline = System.currentTimeMillis() + 600_000L
                while (System.currentTimeMillis() < deadline) {
                    val m = repo.getModelById(target.modelId)!!
                    if (m.installStatus.isReady) break
                    if (m.installStatus == ModelInstallStatus.ERROR || m.installStatus == ModelInstallStatus.INCOMPLETE) {
                        throw AssertionError("Install failed (${m.installStatus}) for ${target.modelId}: ${m.errorMessage} missing=${m.missingDependencies}")
                    }
                    delay(500L)
                }
            }
            val dlMs = System.currentTimeMillis() - dlStart

            val installed = repo.getModelById(target.modelId)!!
            assertTrue("Model ${target.modelId} should be READY (was ${installed.installStatus})", installed.installStatus.isReady)

            val inspect = ModelFileInspector.inspectInstalledModel(installed, modelsDir.absolutePath)
            assertTrue("Model ${target.modelId} valid: ${inspect.message}", inspect.isValid)
            val files = inspect.resolvedFiles!!
            val diskMb = files.rootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() } / (1024.0 * 1024.0)

            System.gc()
            val rssBefore = readProcessRssMb()
            val loadStart = System.nanoTime()
            val loadRes = engine.loadModel(
                TtsModelLaunchConfig(
                    modelId = target.modelId,
                    engineType = installed.engineType,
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
                    encoderPath = (files.zipvoiceEncoderFile ?: files.pocketEncoderFile)?.absolutePath,
                    decoderPath = (files.zipvoiceDecoderFile ?: files.pocketDecoderFile)?.absolutePath,
                    language = target.language,
                    numThreads = 2
                )
            )
            val loadMs = (System.nanoTime() - loadStart) / 1_000_000L
            assertTrue("Loaded ${target.label}: ${loadRes.exceptionOrNull()}", loadRes.isSuccess)

            val corpus = if (target.language == "hi") {
                listOf(
                    "hi_prose" to hindiProse,
                    "hi_dialogue" to "\"क्या आप तैयार हैं?\" उसने मुस्कराते हुए पूछा।",
                    "hi_long" to "तीन सर्दियों तक वह पुस्तकालय पहाड़ी के ऊपर शांत खड़ा रहा। केवल हवा उसकी पुरानी किताबों के पन्नों को धीरे-धीरे पलटती थी।",
                    "hi_nums" to "दिनांक 14 मार्च 2026 को सुबह 8:30 बजे बैठक आरंभ हुई।"
                )
            } else {
                listOf(
                    "en_prose" to englishProse,
                    "en_dialogue" to dialogueSample,
                    "en_long" to longFormPassage,
                    "en_punct_nums" to punctuationNumbers,
                    "en_pinyin" to multilingualPinyin
                )
            }

            var firstLatencyMs = 0L
            var sumSynthMs = 0L
            var sumAudioMs = 0L
            var sampleRate = 0
            val partStats = mutableListOf<String>()
            for ((idx, pair) in corpus.withIndex()) {
                val (partName, text) = pair
                val audio = engine.synthesize(text, target.speakerId, 1.0f).getOrThrow()
                if (idx == 0) firstLatencyMs = audio.synthesisTimeMs
                sampleRate = audio.sampleRate
                val rms = sqrt(audio.samples.map { it * it.toDouble() }.average())
                assertTrue("Non-silent RMS=$rms on ${target.label}:$partName", rms > 0.005)
                assertTrue("Valid sampleRate >= 16000 on ${target.label}", audio.sampleRate >= 16000)
                val rtf = if (audio.durationMs > 0L) audio.synthesisTimeMs.toDouble() / audio.durationMs.toDouble() else 0.0
                sumSynthMs += audio.synthesisTimeMs
                sumAudioMs += audio.durationMs
                partStats += "$partName(RTF=${"%.3f".format(rtf)},rms=${"%.3f".format(rms)})"
                if (idx == 0) {
                    val wav = wavCache.writeWav("eval_${target.modelId}_${target.language}_s${target.speakerId}", audio)
                    assertTrue(wav.exists() && wav.length() > 44L)
                }
            }

            // Part 7: Speed variations (0.85x, 1.25x, 1.5x)
            val speedText = if (target.language == "hi") hindiProse else englishProse
            val speedResults = listOf(0.85f, 1.25f, 1.5f).map { spd ->
                val a = engine.synthesize(speedText, target.speakerId, spd).getOrThrow()
                assertTrue("Speed $spd non-empty for ${target.label}", a.samples.isNotEmpty() && a.durationMs > 100L)
                "${spd}x=${a.durationMs}ms"
            }

            // Part 8: 5-paragraph consecutive sequential continuity
            var seqSynthMs = 0L
            var seqAudioMs = 0L
            for (pIdx in fiveParagraphs.indices) {
                val paraText = if (target.language == "hi") "$hindiProse (${pIdx + 1})" else fiveParagraphs[pIdx]
                val a = engine.synthesize(paraText, target.speakerId, 1.0f).getOrThrow()
                assertTrue("Paragraph $pIdx non-empty", a.samples.isNotEmpty())
                seqSynthMs += a.synthesisTimeMs
                seqAudioMs += a.durationMs
            }

            val rssAfter = readProcessRssMb()
            engine.unloadModel()

            val overallRtf = if (sumAudioMs > 0L) sumSynthMs.toDouble() / sumAudioMs.toDouble() else 0.0
            val seqRtf = if (seqAudioMs > 0L) seqSynthMs.toDouble() / seqAudioMs.toDouble() else 0.0
            val summary = "${target.label} [${installed.engineType}] | disk=${"%.1f".format(diskMb)}MB | dl=${dlMs}ms | load=${loadMs}ms | rssDelta=${"%.1f".format(rssAfter - rssBefore)}MB | sr=${sampleRate}Hz | first=${firstLatencyMs}ms | overallRTF=${"%.3f".format(overallRtf)} | 5paraRTF=${"%.3f".format(seqRtf)} | speeds=[${speedResults.joinToString(",")}] | parts=[${partStats.joinToString("; ")}]"
            println("EVAL8: $summary")
            report += summary
        }

        File(evalRoot, "eval_8part_results.txt").writeText(report.joinToString("\n"))
        driver.close()
    }

    private fun readProcessRssMb(): Double {
        return runCatching {
            val status = File("/proc/self/status").readText()
            val line = status.lineSequence().firstOrNull { it.startsWith("VmRSS:") } ?: return 0.0
            val kb = line.replace(Regex("[^0-9]"), "").toDouble()
            kb / 1024.0
        }.getOrDefault(0.0)
    }
}
