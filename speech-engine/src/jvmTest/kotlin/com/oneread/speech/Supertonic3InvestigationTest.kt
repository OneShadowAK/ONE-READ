package com.oneread.speech

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsCallback
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.DatabaseFactory
import com.oneread.database.ModelInstallStatus
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.document.PronunciationPipeline
import com.oneread.models.ModelDownloadManager
import com.oneread.models.VerifiedModelCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * Controlled Supertonic 3 CPU thread + worker pool comparative benchmark on Linux (Arch).
 * Run with: ./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest --rerun-tasks -DrunSupertonicMatrix=true --tests "*Supertonic3InvestigationTest"
 */
class Supertonic3InvestigationTest {

    private val modelDir = File(System.getProperty("user.home"), ".local/share/one-read/models/sherpa-onnx-supertonic-3-tts-int8-2026-05-11")

    private fun readRssMb(): Double = runCatching {
        val line = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") } ?: return 0.0
        line.replace(Regex("[^0-9]"), "").toDouble() / 1024.0
    }.getOrDefault(0.0)

    private fun createSupertonicInstance(numThreads: Int, provider: String = "cpu"): Pair<OfflineTts, Long> {
        val t0 = System.nanoTime()
        val stCfg = OfflineTtsSupertonicModelConfig.builder()
            .setDurationPredictor(File(modelDir, "duration_predictor.int8.onnx").absolutePath)
            .setTextEncoder(File(modelDir, "text_encoder.int8.onnx").absolutePath)
            .setVectorEstimator(File(modelDir, "vector_estimator.int8.onnx").absolutePath)
            .setVocoder(File(modelDir, "vocoder.int8.onnx").absolutePath)
            .setTtsJson(File(modelDir, "tts.json").absolutePath)
            .setUnicodeIndexer(File(modelDir, "unicode_indexer.bin").absolutePath)
            .setVoiceStyle(File(modelDir, "voice.bin").absolutePath)
            .build()
        val modelCfg = OfflineTtsModelConfig.builder()
            .setSupertonic(stCfg)
            .setNumThreads(numThreads)
            .setDebug(false)
            .setProvider(provider)
            .build()
        val ttsCfg = OfflineTtsConfig.builder()
            .setModel(modelCfg)
            .setMaxNumSentences(1)
            .build()
        val tts = OfflineTts(ttsCfg)
        val loadMs = (System.nanoTime() - t0) / 1_000_000L
        return tts to loadMs
    }

    private fun buildSampleSentences(): List<String> {
        val book = BookRecord("b-st3", "h", "Supertonic Benchmark", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
        val paragraphs = (0 until 10).map { pIdx ->
            val txt = when (pIdx % 3) {
                0 -> "Morning mist drifted over the harbor. Lanterns glowed faintly near the wet stone pier."
                1 -> "Elena opened her worn leather notebook softly while the cold mountain wind carried pine needles down the cobblestone lane."
                else -> "Midnight bells echoed beyond the northern gate as tired travelers paused beneath silver moonlight."
            }
            ParagraphRecord("p$pIdx", book.id, "ch0", pIdx, pIdx, ParagraphKind.BODY, txt)
        }
        val settings = SpeechSettingsRecord()
        return paragraphs.flatMap { p ->
            PronunciationPipeline.prepareParagraphSentences(
                paragraph = p,
                bookId = book.id,
                bookLanguage = "en",
                activeModelId = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11",
                settings = settings,
                dictionaries = emptyList(),
                entries = emptyList()
            ).map { it.spokenText }
        }
    }

    @Test
    fun `measure Supertonic 3 CPU thread scaling and multi-worker scaling on host`() = runBlocking {
        assumeTrue(
            "Run with -DrunSupertonicMatrix=true",
            System.getProperty("runSupertonicMatrix") == "true" && modelDir.exists()
        )
        val sentences = buildSampleSentences()
        val osBean = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean
        val results = mutableListOf<String>()
        results += "HOST_CORES=${Runtime.getRuntime().availableProcessors()} SENTENCES=${sentences.size}"

        // 1. Thread sweep (1, 2, 3, 4 threads) on 1 worker
        for (threads in listOf(1, 2, 3, 4)) {
            System.gc()
            val rssBefore = readRssMb()
            val (tts, loadMs) = createSupertonicInstance(threads)
            val noopCb = OfflineTtsCallback { 1 }
            // Warmup
            tts.generateWithConfigAndCallback(
                "Hi.",
                GenerationConfig().apply { setSid(0); setSpeed(1.0f); setNumSteps(6); setExtra(mapOf("lang" to "en")) },
                noopCb
            )
            val cpuBefore = osBean.processCpuTime
            val wallStart = System.nanoTime()
            var totalAudioMs = 0L
            for (text in sentences) {
                val g = tts.generateWithConfigAndCallback(
                    text,
                    GenerationConfig().apply { setSid(0); setSpeed(1.0f); setNumSteps(6); setExtra(mapOf("lang" to "en")) },
                    noopCb
                )
                val durMs = (g.samples.size.toLong() * 1000L) / g.sampleRate.coerceAtLeast(1)
                totalAudioMs += durMs
            }
            val wallMs = (System.nanoTime() - wallStart) / 1_000_000L
            val cpuDeltaMs = (osBean.processCpuTime - cpuBefore) / 1_000_000L
            val rssAfter = readRssMb()
            val effRtf = wallMs.toDouble() / totalAudioMs.coerceAtLeast(1L).toDouble()
            val cpuUtilPct = (cpuDeltaMs.toDouble() / wallMs.coerceAtLeast(1L).toDouble()) * 100.0
            tts.release()
            val line = "THREADS_SWEEP threads=$threads workers=1 | load=${loadMs}ms wall=${wallMs}ms audio=${totalAudioMs}ms rtf=${"%.3f".format(effRtf)} rssDelta=${"%.1f".format(rssAfter - rssBefore)}MB rssNow=${"%.1f".format(rssAfter)}MB cpuEquiv=${"%.1f".format(cpuUtilPct)}%"
            println(line)
            results += line
        }

        // 2. Worker concurrency sweep (1, 2, 3 workers at 2 threads each)
        for (workers in listOf(1, 2, 3)) {
            System.gc()
            val rssBefore = readRssMb()
            val instances = (0 until workers).map { createSupertonicInstance(numThreads = 2) }
            val loadMs = instances.sumOf { it.second }
            instances.forEach { (tts, _) ->
                tts.generateWithConfigAndCallback(
                    "Hi.",
                    GenerationConfig().apply { setSid(0); setSpeed(1.0f); setNumSteps(6); setExtra(mapOf("lang" to "en")) },
                    OfflineTtsCallback { 1 }
                )
            }
            val cpuBefore = osBean.processCpuTime
            val wallStart = System.nanoTime()
            val nextIdx = AtomicInteger(0)
            val totalAudioMs = coroutineScope {
                instances.map { (tts, _) ->
                    async(Dispatchers.Default) {
                        val workerCb = OfflineTtsCallback { 1 }
                        var localAudio = 0L
                        while (true) {
                            val idx = nextIdx.getAndIncrement()
                            if (idx >= sentences.size) break
                            val g = tts.generateWithConfigAndCallback(
                                sentences[idx],
                                GenerationConfig().apply { setSid(0); setSpeed(1.0f); setNumSteps(6); setExtra(mapOf("lang" to "en")) },
                                workerCb
                            )
                            localAudio += (g.samples.size.toLong() * 1000L) / g.sampleRate.coerceAtLeast(1)
                        }
                        localAudio
                    }
                }.awaitAll().sum()
            }
            val wallMs = (System.nanoTime() - wallStart) / 1_000_000L
            val cpuDeltaMs = (osBean.processCpuTime - cpuBefore) / 1_000_000L
            val rssAfter = readRssMb()
            val aggRtf = wallMs.toDouble() / totalAudioMs.coerceAtLeast(1L).toDouble()
            val cpuUtilPct = (cpuDeltaMs.toDouble() / wallMs.coerceAtLeast(1L).toDouble()) * 100.0
            instances.forEach { it.first.release() }
            val line = "WORKER_SWEEP threads=2 workers=$workers | loadSum=${loadMs}ms wall=${wallMs}ms audio=${totalAudioMs}ms aggRtf=${"%.3f".format(aggRtf)} rssDelta=${"%.1f".format(rssAfter - rssBefore)}MB rssNow=${"%.1f".format(rssAfter)}MB cpuEquiv=${"%.1f".format(cpuUtilPct)}%"
            println(line)
            results += line
        }

        val outFile = File(System.getProperty("java.io.tmpdir"), "supertonic3_matrix.txt")
        outFile.writeText(results.joinToString("\n"))
    }

    @Test
    fun `end-to-end 200-paragraph Supertonic 3 continuous playback benchmark verifies separated buffer health`() = runBlocking {
        assumeTrue(
            "Run with -DrunSupertonicMatrix=true",
            System.getProperty("runSupertonicMatrix") == "true" && modelDir.exists()
        )
        val hasMixer = runCatching {
            val fmt = AudioFormat(44100f, 16, 1, true, false)
            AudioSystem.isLineSupported(DataLine.Info(SourceDataLine::class.java, fmt))
        }.getOrDefault(false)
        assumeTrue("Linux host audio mixer required", hasMixer)

        val rootDir = java.nio.file.Files.createTempDirectory("st3-200p-").toFile()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        OneReadDatabase.Schema.create(driver)
        val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
        val paths = object : StoragePaths {
            override val dataDir = rootDir.absolutePath
            override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
            override val databasePath = File(rootDir, "db.sqlite").absolutePath
            override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
            override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
            override val defaultModelsDir = modelDir.parentFile.absolutePath
            override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
            override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
            override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
            override fun ensureDirectories() {}
        }
        try {
            val modelId = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
            ModelDownloadManager(repo, paths).syncCatalogAndVerifyInstalled()
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }
            val female = repo.getVoiceProfile("female")!!
            repo.saveVoiceProfile(female.copy(englishModelId = modelId, englishSpeakerId = 0))
            repo.saveSpeechSettings(SpeechSettingsRecord(sentencePauseMs = 0, paragraphPauseMs = 0, chapterPauseMs = 0, playbackVolume = 0.0f))

            val player = LinuxJvmAudioPlayer().apply { setVolume(0.0f) }
            val controller = AudiobookPlaybackController(repo, paths, PlatformSpeechEngine(), player)
            val book = BookRecord("b-st3-200", "h-st3", "Supertonic 200P", language = "en", format = BookFormat.TXT, totalChapters = 2, addedAt = 1L)
            val paragraphs = (0 until 200).map { p ->
                val txt = when (p % 3) {
                    0 -> "Morning mist drifted over the harbor. Lanterns glowed faintly near the stone pier."
                    1 -> "Elena opened her leather notebook while wind carried pine needles down the quiet lane."
                    else -> "Midnight bells echoed beyond the northern gate. Travelers paused in silver moonlight."
                }
                ParagraphRecord("st_$p", book.id, "ch0", p, p, ParagraphKind.BODY, txt)
            }

            // Prewarm once (measured separately), then run continuous playback across 8 segments (3+ paragraphs)
            TtsPipelineDiagnostics.reset()
            controller.prewarmSelectedVoice(languageOverride = "en", bookId = book.id)
            val prewarmDeadline = System.currentTimeMillis() + 30_000L
            while (TtsPipelineDiagnostics.snapshot.value.engineInitStatus != EngineInitStatus.READY &&
                System.currentTimeMillis() < prewarmDeadline
            ) {
                delay(25L)
            }
            val warmInitMs = TtsPipelineDiagnostics.snapshot.value.lastInitDurationMs ?: -1L
            TtsPipelineDiagnostics.reset()

            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val runDeadline = System.currentTimeMillis() + 45_000L
            while (System.currentTimeMillis() < runDeadline) {
                val st = controller.state.value
                val snap = TtsPipelineDiagnostics.snapshot.value
                if (st.currentQueueIndex >= 6 && snap.totalBufferedAudioMs >= 10_000L) {
                    delay(200L)
                    break
                }
                delay(40L)
            }
            val finalSnap = TtsPipelineDiagnostics.snapshot.value
            val startEvents = TtsPipelineDiagnostics.recentEvents().filter { it.eventType == "SEGMENT_PLAY_START" }
            val gaps = startEvents.mapNotNull { it.unintendedGapMs }
            val reportLine = "ST3_200P_LINUX warmInit=${warmInitMs}ms firstAudio=${finalSnap.lastFirstAudioLatencyMs}ms " +
                "pending=${finalSnap.pendingSynthesisJobs} ready=${finalSnap.readyToPlaySegments} " +
                "completed=${finalSnap.completedAudioSegments} bufAudioMs=${finalSnap.totalBufferedAudioMs} " +
                "starved=${finalSnap.queueStarvationEvents} hwUnderruns=${finalSnap.audioUnderruns} " +
                "threads=${finalSnap.configuredThreads} workers=${finalSnap.activeSynthesisWorkers} gaps=$gaps rss=${finalSnap.peakRssMb}MB"
            println(reportLine)
            assertTrue("Expected zero starvation events on Linux Supertonic 3 (got ${finalSnap.queueStarvationEvents})", finalSnap.queueStarvationEvents == 0L)
            assertTrue("Expected healthy ready audio duration >= 8000ms (got ${finalSnap.totalBufferedAudioMs}ms)", finalSnap.totalBufferedAudioMs >= 8_000L)
            assertTrue("Expected gapless transitions <= 20ms (gaps=$gaps)", gaps.all { it <= 20L })
            controller.stop()
            controller.release()
        } finally {
            driver.close()
            rootDir.deleteRecursively()
        }
    }
}
