package com.oneread.speech

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.DatabaseFactory
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.StoragePaths
import com.oneread.document.PinyinTestCorpus
import com.oneread.models.ModelDownloadManager
import com.oneread.models.ModelFileInspector
import com.oneread.models.VerifiedModelCatalog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Properties
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine

/**
 * Phase A + E + G Latency Diagnostic & Benchmark Suite using locally installed Sherpa-ONNX models.
 * Run with: ./gradlew --no-daemon --max-workers=2 :speech-engine:jvmTest --rerun-tasks -DrunLatencyDiag=true --tests "*TtsLatencyDiagnosticTest"
 */
class TtsLatencyDiagnosticTest {

    private val cachedModelsDir: String?
        get() {
            val tmpModels = File("/tmp/oneread-expanded-eval/models")
            if (tmpModels.exists()) return tmpModels.absolutePath
            val xdgModels = File(System.getProperty("user.home"), ".local/share/one-read/models")
            if (xdgModels.exists()) return xdgModels.absolutePath
            return null
        }

    @Test
    fun `Phase G full end-to-end diagnostic across all 7 voice families`() = runBlocking {
        assumeTrue(
            "Skipping live latency diagnostic unless -DrunLatencyDiag=true",
            System.getProperty("runLatencyDiag") == "true"
        )
        val srcModelsRoot = cachedModelsDir
        assumeTrue("Cached models directory missing on disk", srcModelsRoot != null)

        val modelsDir = File(srcModelsRoot!!)
        val diagRoot = File(System.getProperty("java.io.tmpdir"), "oneread-latency-diag").apply {
            deleteRecursively()
            mkdirs()
        }
        val outFile = File(diagRoot, "phase_g_results.txt")
        val results = mutableListOf<String>()

        val targets = listOf(
            Triple("vits-piper-en_US-lessac-medium-int8", 0, "en"),
            Triple("vits-piper-en_US-joe-medium-int8", 0, "en"),
            Triple("matcha-icefall-en_US-ljspeech", 0, "en"),
            Triple("sherpa-onnx-supertonic-3-tts-int8-2026-05-11", 0, "en"),
            Triple("kitten-nano-en-v0_8-int8", 1, "en"),
            Triple("kokoro-int8-en-v0_19", 0, "en"),
            Triple("vits-piper-hi_IN-priyamvada-medium-int8", 0, "hi")
        )

        val fmt = AudioFormat(22050f, 16, 1, true, false)
        val hasMixer = AudioSystem.isLineSupported(DataLine.Info(SourceDataLine::class.java, fmt))
        results += "HOST_SOURCEDATALINE_AVAILABLE=$hasMixer"

        // Realistic 200-paragraph novel chapter with 20 dictionary rules to verify incremental queue prep & lookahead
        val enParagraphs = (0 until 200).map { pIdx ->
            val text = when (pIdx % 3) {
                0 -> "Mist drifted over the bridge. Qin Ming watched the lantern fade."
                1 -> "Quietly, Elena stepped forward onto the wet stone quay and listened."
                else -> "Midnight bells echoed across the harbor. The iron gate swung open."
            }
            ParagraphRecord(
                id = "p_$pIdx",
                bookId = "book1",
                chapterId = "ch0",
                paragraphIndex = pIdx,
                globalIndex = pIdx,
                kind = ParagraphKind.BODY,
                text = text
            )
        }
        val hiParagraphs = (0 until 200).map { pIdx ->
            ParagraphRecord(
                id = "hp_$pIdx",
                bookId = "book_hi",
                chapterId = "ch0",
                paragraphIndex = pIdx,
                globalIndex = pIdx,
                kind = ParagraphKind.BODY,
                text = "सवेरे की रोशनी घाटी में फैल रही थी। शांत नदी के किनारे पथिक धीरे चल रहे थे।"
            )
        }

        for ((modelId, speakerId, lang) in targets) {
            if (!File(modelsDir, modelId).exists()) {
                results += "SKIP $modelId"
                continue
            }

            // 1. Measure Cold Start (Fresh controller, no prewarm, cold disk/model)
            val coldDb = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(coldDb)
            val coldRepo = OneReadRepository(DatabaseFactory.createDatabase(coldDb))
            val coldPaths = makePaths(File(diagRoot, "cold_$modelId"), modelsDir.absolutePath)
            seedRepo(coldRepo, coldPaths, modelId, speakerId, lang)
            val coldPlayer = if (hasMixer) LinuxJvmAudioPlayer().apply { setVolume(0.0f) } else FallbackTimedPlayer()
            TtsPipelineDiagnostics.reset()
            System.gc()
            val rssBefore = readProcessRssMb()
            val coldController = AudiobookPlaybackController(coldRepo, coldPaths, PlatformSpeechEngine(), coldPlayer)
            val book = makeBook(lang)
            val paragraphs = if (lang == "hi") hiParagraphs else enParagraphs
            coldController.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val coldDeadline = System.currentTimeMillis() + 60_000L
            while (System.currentTimeMillis() < coldDeadline) {
                if (TtsPipelineDiagnostics.snapshot.value.lastFirstAudioLatencyMs != null) break
                delay(20L)
            }
            val coldSnap = TtsPipelineDiagnostics.snapshot.value
            val coldFirstAudio = coldSnap.lastFirstAudioLatencyMs ?: -1L
            coldController.stop()
            coldController.release()
            coldDb.close()

            // 2. Measure Warm Start (prewarmSelectedVoice -> short warm-up -> Play across 6 consecutive sentences / 3 paragraphs)
            val warmDb = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(warmDb)
            val warmRepo = OneReadRepository(DatabaseFactory.createDatabase(warmDb))
            val warmPaths = makePaths(File(diagRoot, "warm_$modelId"), modelsDir.absolutePath)
            seedRepo(warmRepo, warmPaths, modelId, speakerId, lang)
            val warmPlayer = if (hasMixer) LinuxJvmAudioPlayer().apply { setVolume(0.0f) } else FallbackTimedPlayer()
            TtsPipelineDiagnostics.reset()
            val warmController = AudiobookPlaybackController(warmRepo, warmPaths, PlatformSpeechEngine(), warmPlayer)

            // Wait for background prewarm to finish reaching EngineInitStatus.READY
            warmController.prewarmSelectedVoice(languageOverride = lang, bookId = book.id)
            val prewarmDeadline = System.currentTimeMillis() + 30_000L
            while (System.currentTimeMillis() < prewarmDeadline) {
                if (TtsPipelineDiagnostics.snapshot.value.engineInitStatus == EngineInitStatus.READY) break
                delay(25L)
            }

            // Fresh chapter play on prewarmed engine
            warmController.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val runDeadline = System.currentTimeMillis() + 90_000L
            while (System.currentTimeMillis() < runDeadline) {
                val st = warmController.state.value
                if (st.currentQueueIndex >= 5 && st.playbackState == PlaybackLifecycleState.PLAYING) {
                    delay(150L)
                    break
                }
                if (st.playbackState == PlaybackLifecycleState.ERROR) break
                delay(40L)
            }

            val rssPeak = readProcessRssMb()
            val events = TtsPipelineDiagnostics.recentEvents()
            val snap = TtsPipelineDiagnostics.snapshot.value
            val segStarts = events.filter { it.eventType == "SEGMENT_PLAY_START" }
            val gaps = segStarts.mapNotNull { it.interSegmentGapMs }
            val avgGap = if (gaps.isEmpty()) 0.0 else gaps.average()
            val synthTimes = events.filter { it.totalSynthesisMs > 0L }.map { it.totalSynthesisMs }
            val avgSentSynth = if (synthTimes.isEmpty()) 0.0 else synthTimes.average()
            val totalAudioDur = events.sumOf { it.audioDurationMs }
            val avgAudioDur = if (events.isEmpty()) 0.0 else totalAudioDur.toDouble() / events.size
            val rtfSamples = events.map { it.rtf }.filter { it > 0.0 }
            val meanRtf = if (rtfSamples.isEmpty()) 0.0 else rtfSamples.average()

            warmController.stop()
            warmController.release()
            warmDb.close()

            val summary = buildString {
                appendLine("=== MODEL: $modelId (sid=$speakerId, lang=$lang) ===")
                appendLine("  coldFirstAudio=${coldFirstAudio}ms (load=${coldSnap.lastModelLoadMs ?: "-"}ms, qPrep=${coldSnap.lastQueuePrepMs ?: "-"}ms, firstSynth=${coldSnap.lastSynthesisDurationMs ?: "-"}ms)")
                appendLine("  warmInit=${snap.lastInitDurationMs ?: "-"}ms (load=${snap.lastModelLoadMs ?: "-"}ms, warmup=${snap.lastWarmupMs ?: "-"}ms)")
                appendLine("  warmFirstAudio=${snap.lastFirstAudioLatencyMs ?: "-"}ms (200-para qPrep=${snap.lastQueuePrepMs ?: "-"}ms)")
                appendLine("  avgSentSynth=${"%.1f".format(avgSentSynth)}ms | avgParaSynthEst(2sent)=${"%.1f".format(avgSentSynth * 2.0)}ms | avgAudioDur=${"%.1f".format(avgAudioDur)}ms | meanRTF=${"%.3f".format(meanRtf)}")
                appendLine("  rssDelta=${"%.1f".format(rssPeak - rssBefore)}MB | underruns=${snap.bufferUnderrunCount} | aheadHits=${snap.cacheHits} misses=${snap.cacheMisses} | avgGap=${"%.1f".format(avgGap)}ms | gaps=$gaps | lineOpens=${snap.playerOpenCount} reuses=${snap.playerReuseCount}")
                events.forEach { appendLine("    ${it.toLogLine()}") }
            }
            results += summary
            outFile.writeText(results.joinToString("\n"))
            println(summary)
        }

        outFile.writeText(results.joinToString("\n"))
    }

    private fun makePaths(root: File, modelsDirPath: String): StoragePaths = object : StoragePaths {
        override val dataDir = root.apply { mkdirs() }.absolutePath
        override val cacheDir = root.absolutePath
        override val databasePath = File(root, "ctrl.db").absolutePath
        override val booksDir = root.absolutePath
        override val coversDir = root.absolutePath
        override val defaultModelsDir = modelsDirPath
        override val audioCacheDir = File(root, "audio_cache").apply { mkdirs() }.absolutePath
        override val backupsDir = root.absolutePath
        override val fontsDir = root.absolutePath
        override fun ensureDirectories() {}
    }

    private suspend fun seedRepo(
        repo: OneReadRepository,
        paths: StoragePaths,
        modelId: String,
        speakerId: Int,
        lang: String
    ) {
        ModelDownloadManager(repo, paths).syncCatalogAndVerifyInstalled()
        VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }
        val base = repo.getVoiceProfiles().first { it.id == "female" }
        repo.saveVoiceProfile(
            if (lang == "hi") base.copy(hindiModelId = modelId, hindiSpeakerId = speakerId)
            else base.copy(englishModelId = modelId, englishSpeakerId = speakerId)
        )
        // Guarantee mute/minimal sentence pauses so hardware gap measurements are pure pipeline latency
        val sp = repo.getSpeechSettings()
        repo.saveSpeechSettings(sp.copy(sentencePauseMs = 0, paragraphPauseMs = 0, chapterPauseMs = 0, playbackVolume = 0.0f))

        repo.savePronunciationDictionary(
            PronunciationDictionaryRecord("d1", "Real Dict", scope = PronunciationScope.GLOBAL, isEnabled = true, createdAt = 1L, updatedAt = 1L)
        )
        PinyinTestCorpus.starterTemplates.take(20).forEachIndexed { idx, (orig, repl) ->
            repo.savePronunciationEntry(
                PronunciationEntryRecord(
                    id = "e_$idx",
                    dictionaryId = "d1",
                    originalText = orig,
                    spokenPronunciation = repl,
                    language = "en",
                    scope = PronunciationScope.GLOBAL,
                    matchMode = PronunciationMatchMode.WHOLE_WORD,
                    createdAt = 1L,
                    updatedAt = 1L
                )
            )
        }
    }

    private fun makeBook(lang: String) = BookRecord(
        id = if (lang == "hi") "book_hi" else "book1",
        contentHash = "h",
        title = "Diag Book",
        author = "Author",
        language = lang,
        format = BookFormat.EPUB,
        totalParagraphs = 200,
        addedAt = 1L
    )

    private class FallbackTimedPlayer : AudioPlayer {
        private val _state = kotlinx.coroutines.flow.MutableStateFlow(AudioPlayerState())
        override val state = _state
        private val _completed = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 32)
        override val completedItems = _completed
        private val _cmds = kotlinx.coroutines.flow.MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 8)
        override val externalCommands = _cmds
        override val supportsDirectPcm = true
        override val supportsGaplessQueue = true
        private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        private val q = java.util.concurrent.ConcurrentLinkedDeque<Pair<String, Long>>()
        private var job: kotlinx.coroutines.Job? = null

        override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {
            val dur = ((File(wavPath).length() - 44L).coerceAtLeast(0L) * 1000L) / 44100L
            startLoop(itemId, dur)
        }

        override suspend fun playPcm(
            itemId: String,
            pcm16Bytes: ByteArray,
            sampleRate: Int,
            channels: Int,
            metadata: PlaybackMetadata,
            trailingTransition: SegmentTransitionKind
        ) {
            if (_state.value.currentItemId == itemId && _state.value.isPlaying) return
            val dur = (pcm16Bytes.size.toLong() * 1000L) / (sampleRate * 2 * channels)
            startLoop(itemId, dur)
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
            val dur = if (pcm16Bytes != null) (pcm16Bytes.size.toLong() * 1000L) / (sampleRate * 2 * channels) else 1500L
            q.addLast(itemId to dur)
        }

        private fun startLoop(itemId: String, dur: Long) {
            job?.cancel()
            q.clear()
            q.addLast(itemId to dur)
            job = scope.launch {
                while (q.isNotEmpty()) {
                    val (curId, curDur) = q.pollFirst()!!
                    _state.value = AudioPlayerState(isPlaying = true, currentItemId = curId, durationMs = curDur, positionMs = 0L)
                    delay(curDur.coerceIn(50L, 4000L))
                    _completed.emit(curId)
                }
            }
        }

        override fun pause() {}
        override fun resume() {}
        override fun stop() { job?.cancel(); q.clear() }
        override fun seekByMs(deltaMs: Long) {}
        override fun seekToMs(positionMs: Long) {}
        override fun setVolume(volume: Float) {}
        override fun release() { job?.cancel() }
    }

    private fun readProcessRssMb(): Double {
        return runCatching {
            val status = File("/proc/self/status").readText()
            val line = status.lineSequence().firstOrNull { it.startsWith("VmRSS:") } ?: return 0.0
            line.replace(Regex("[^0-9]"), "").toDouble() / 1024.0
        }.getOrDefault(0.0)
    }
}
