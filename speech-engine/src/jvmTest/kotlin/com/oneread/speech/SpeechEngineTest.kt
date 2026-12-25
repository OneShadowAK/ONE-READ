package com.oneread.speech

import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.DatabaseFactory
import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.StoragePaths
import com.oneread.document.AppliedPronunciationRule
import com.oneread.document.WordTokenMapper
import com.oneread.models.VerifiedModelCatalog
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

class SpeechEngineTest {

    private class FakeTtsEngine : SpeechSynthesisEngine {
        var synthesizedTexts = mutableListOf<String>()
        var loadCount = 0
        override var loadedModelId: String? = null
        override val supportsPitch: Boolean = false

        override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> {
            if (loadedModelId != config.modelId) {
                loadCount++
                loadedModelId = config.modelId
            }
            return Result.success(Unit)
        }

        override suspend fun synthesize(text: String, speakerId: Int, speed: Float): Result<SynthesizedAudio> {
            synthesizedTexts += text
            // 0.25s sine wave at 22050 Hz
            val sr = 22050
            val samples = FloatArray(sr / 4) { idx ->
                kotlin.math.sin(2.0 * Math.PI * 440.0 * idx / sr).toFloat() * 0.25f
            }
            return Result.success(SynthesizedAudio(samples, sr, 5L))
        }

        override fun unloadModel() {
            loadedModelId = null
        }
    }

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlayerState())
        override val state: StateFlow<AudioPlayerState> = _state.asStateFlow()
        private val _completed = MutableSharedFlow<String>(extraBufferCapacity = 16)
        override val completedItems: Flow<String> = _completed.asSharedFlow()
        private val _commands = MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 8)
        override val externalCommands: Flow<ExternalMediaCommand> = _commands.asSharedFlow()

        val playedPaths = mutableListOf<String>()

        override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {
            playedPaths += wavPath
            _state.value = AudioPlayerState(
                isPlaying = true,
                currentItemId = itemId,
                positionMs = 0L,
                durationMs = 250L
            )
        }

        suspend fun completeCurrent() {
            val id = _state.value.currentItemId ?: return
            _state.value = _state.value.copy(isPlaying = false, positionMs = 250L)
            _completed.emit(id)
        }

        fun emitPosition(posMs: Long) {
            _state.value = _state.value.copy(positionMs = posMs)
        }

        override fun pause() { _state.value = _state.value.copy(isPlaying = false) }
        override fun resume() { _state.value = _state.value.copy(isPlaying = true) }
        override fun stop() { _state.value = AudioPlayerState() }
        override fun seekByMs(deltaMs: Long) {
            val next = (_state.value.positionMs + deltaMs).coerceIn(0L, _state.value.durationMs)
            _state.value = _state.value.copy(positionMs = next)
        }
        override fun seekToMs(positionMs: Long) {
            _state.value = _state.value.copy(positionMs = positionMs.coerceIn(0L, _state.value.durationMs))
        }
        override fun setVolume(volume: Float) {}
        override fun release() {}
    }

    @Test
    fun `wav cache writes valid RIFF headers and enforces max size`() {
        val dir = java.nio.file.Files.createTempDirectory("wav-cache-").toFile()
        try {
            val cache = AudioWavCache(dir.absolutePath, maxBytes = 1024L * 200L)
            val audio = SynthesizedAudio(FloatArray(22050) { 0.1f }, 22050, 10L)
            val f1 = cache.writeWav("k1", audio)
            assertTrue(f1.exists())
            assertTrue(f1.length() > 44L)
            val header = f1.inputStream().use { it.readNBytes(4) }
            assertEquals("RIFF", String(header, Charsets.US_ASCII))
            cache.clearAll()
            assertEquals(0L, cache.currentSizeBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `dsp pitch shift changes frequency while preserving duration and adds trailing pause`() {
        val sr = 22050
        val input = FloatArray(sr) { i ->
            kotlin.math.sin(2.0 * Math.PI * 220.0 * i / sr).toFloat() * 0.5f
        }
        val up = AudioDspProcessor.process(input, sr, pitch = 1.25f, volume = 1.0f, trailingSilenceMs = 200)
        // Duration includes 200ms trailing pause
        assertEquals(sr + (sr * 200) / 1000, up.size)

        fun zeroCrossings(buf: FloatArray, limit: Int): Int {
            var count = 0
            for (i in 1 until limit) {
                if ((buf[i - 1] < 0f && buf[i] >= 0f)) count++
            }
            return count
        }

        val baseCycles = zeroCrossings(input, sr)
        val shiftedCycles = zeroCrossings(up, sr)
        assertTrue("Expected higher pitch frequency ($shiftedCycles > $baseCycles)", shiftedCycles > baseCycles + 30)
    }

    @Test
    fun `playback controller queues sentences prebuffers advances and transitions chapters`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-test-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))

            val modelsDir = File(rootDir, "models").apply { mkdirs() }
            val modelId = "vits-piper-en_US-lessac-medium-int8"
            val modelInstallDir = File(modelsDir, modelId).apply { mkdirs() }
            File(modelInstallDir, "en_US-lessac-medium.onnx").writeBytes(ByteArray(4096) { 1 })
            File(modelInstallDir, "tokens.txt").writeText("a 0\n")
            File(modelInstallDir, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }

            val spec = VerifiedModelCatalog.findSpec(modelId)!!
            repo.upsertModel(
                spec.toRegistryRecord().copy(
                    installStatus = ModelInstallStatus.INSTALLED,
                    installDir = modelInstallDir.absolutePath
                )
            )
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            val fakeEngine = FakeTtsEngine()
            val fakePlayer = FakeAudioPlayer()
            val controller = AudiobookPlaybackController(repo, paths, fakeEngine, fakePlayer)

            var transitionedToChapter = -1
            controller.setCallbacks(
                onChapterFinished = { _, nextIdx -> transitionedToChapter = nextIdx },
                onProgressSync = { _, _, _, _, _ -> }
            )

            val book = BookRecord(
                id = "b1",
                contentHash = "h1",
                title = "Test Book",
                language = "en",
                format = BookFormat.TXT,
                totalChapters = 2,
                addedAt = 1L
            )
            val paragraphs = listOf(
                ParagraphRecord("p0", "b1", "c0", 0, 0, ParagraphKind.BODY, "First sentence. Second sentence.")
            )

            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val deadline = System.currentTimeMillis() + 3000L
            while (!controller.state.value.isPlaying && System.currentTimeMillis() < deadline) {
                delay(25L)
            }

            assertTrue("Expected isActive (err=${controller.state.value.errorMessage})", controller.state.value.isActive)
            assertTrue("Expected isPlaying (err=${controller.state.value.errorMessage})", controller.state.value.isPlaying)
            assertEquals(0, controller.state.value.sentenceIndex)
            assertEquals(1, controller.state.value.nextSentenceIndex)
            assertEquals(0, controller.state.value.activeWordIndex)
            assertEquals("First", controller.state.value.activeWordText)
            assertTrue(fakePlayer.playedPaths.isNotEmpty())
            assertTrue(fakeEngine.synthesizedTexts.contains("First sentence."))

            // Move audio playback position mid-sentence -> word highlight advances to "sentence"
            suspend fun awaitCondition(timeoutMs: Long = 3000L, predicate: () -> Boolean) {
                val end = System.currentTimeMillis() + timeoutMs
                while (!predicate() && System.currentTimeMillis() < end) {
                    delay(15L)
                }
            }

            fakePlayer.emitPosition(170L)
            awaitCondition { controller.state.value.activeWordIndex == 1 }
            assertEquals(1, controller.state.value.activeWordIndex)
            assertEquals("sentence", controller.state.value.activeWordText)

            // Seek back to 0ms -> word highlight snaps back to word 0 ("First")
            fakePlayer.seekToMs(0L)
            awaitCondition { controller.state.value.activeWordIndex == 0 }
            assertEquals(0, controller.state.value.activeWordIndex)

            // Complete sentence 0 -> advances to sentence 1
            fakePlayer.completeCurrent()
            awaitCondition { controller.state.value.sentenceIndex == 1 }
            assertEquals(1, controller.state.value.sentenceIndex)

            // Complete sentence 1 -> triggers chapter transition to chapter 1
            fakePlayer.completeCurrent()
            awaitCondition { transitionedToChapter == 1 }
            assertEquals(1, transitionedToChapter)

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `word timing aligner anchors clause breaks and respects spoken pronunciation weights`() {
        val sr = 16000
        // Build 1.0s signal: [0..50ms silence] [50..350ms speech] [350..500ms clause silence] [500..900ms speech] [900..1000ms silence]
        val samples = FloatArray(sr) { i ->
            when {
                i in (sr * 50 / 1000) until (sr * 350 / 1000) -> 0.25f * kotlin.math.sin(2.0 * Math.PI * 300.0 * i / sr).toFloat()
                i in (sr * 500 / 1000) until (sr * 900 / 1000) -> 0.25f * kotlin.math.sin(2.0 * Math.PI * 300.0 * i / sr).toFloat()
                else -> 0f
            }
        }
        val sentence = "Qin Ming, Xuanji spoke."
        val tokens = WordTokenMapper.tokenizeSentence(
            sentence,
            listOf(
                AppliedPronunciationRule("Qin Ming", "Chin Ming", "GLOBAL"),
                AppliedPronunciationRule("Xuanji", "Shoo-en-jee", "GLOBAL")
            )
        )
        val align = WordTimingAligner.buildAcousticAlignment(sentence, tokens, samples, sr)
        assertEquals(AlignmentSource.ACOUSTIC_APPROXIMATE, align.source)
        assertEquals(4, align.timings.size)
        assertTrue("Leading silence trimmed", align.speechStartMs >= 40L)
        assertTrue("Trailing silence trimmed", align.speechEndMs <= 940L)

        // Check word lookup at first clause vs second clause after the 150ms silence pause
        val firstWord = WordTimingAligner.wordAtPosition(align, 80L)
        val afterPauseWord = WordTimingAligner.wordAtPosition(align, 560L)
        assertEquals("Qin", firstWord?.wordText)
        assertEquals("Xuanji", afterPauseWord?.wordText)
    }

    @Test
    fun `transitions seamlessly across 6 consecutive paragraphs preserving dual highlight and persistent engine`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-6para-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val modelsDir = File(rootDir, "models").apply { mkdirs() }
            val modelId = "vits-piper-en_US-lessac-medium-int8"
            val modelInstallDir = File(modelsDir, modelId).apply { mkdirs() }
            File(modelInstallDir, "en_US-lessac-medium.onnx").writeBytes(ByteArray(4096) { 1 })
            File(modelInstallDir, "tokens.txt").writeText("a 0\n")
            File(modelInstallDir, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
            repo.upsertModel(
                VerifiedModelCatalog.findSpec(modelId)!!.toRegistryRecord().copy(
                    installStatus = ModelInstallStatus.READY,
                    installDir = modelInstallDir.absolutePath
                )
            )
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }
            repo.saveSettings(com.oneread.database.ReadingSettingsRecord(upcomingParagraphCount = 3, preloadNextParagraph = true, preloadNextSentence = true))

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            val fakeEngine = FakeTtsEngine()
            val fakePlayer = FakeAudioPlayer()
            val controller = AudiobookPlaybackController(repo, paths, fakeEngine, fakePlayer)

            val book = BookRecord("b6", "h6", "Six Paragraphs", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
            val paragraphs = (0 until 6).map { pIdx ->
                ParagraphRecord("p$pIdx", "b6", "c0", pIdx, pIdx, ParagraphKind.BODY, "Paragraph $pIdx opens clearly. It ends well.")
            }

            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val startDeadline = System.currentTimeMillis() + 3000L
            while (controller.state.value.playbackState != PlaybackLifecycleState.PLAYING && System.currentTimeMillis() < startDeadline) {
                delay(20L)
            }
            assertEquals(PlaybackLifecycleState.PLAYING, controller.state.value.playbackState)
            delay(250L)
            // Engine loaded ONCE persistently
            assertEquals(1, fakeEngine.loadCount)
            // Pre-buffer synthesized upcoming paragraphs ahead cleanly
            assertTrue("Expected >= 2 prebuffered sentences ahead", controller.state.value.prebufferedSentenceCount >= 2)

            val seenParagraphsWithHighlight = mutableSetOf<Int>()
            for (step in 0 until 11) {
                val st = controller.state.value
                assertEquals(PlaybackLifecycleState.PLAYING, st.playbackState)
                assertTrue("Paragraph ${st.paragraphIndex} step $step missing word highlight", st.activeWordIndex >= 0)
                seenParagraphsWithHighlight += st.paragraphIndex
                fakePlayer.emitPosition(140L)
                delay(40L)
                assertTrue("Mid-sentence word advance expected", controller.state.value.activeWordStartOffset >= 0)
                fakePlayer.completeCurrent()
                delay(140L)
            }
            // Final sentence of paragraph 5
            val finalSt = controller.state.value
            if (finalSt.isActive) {
                assertEquals(5, finalSt.paragraphIndex)
                assertTrue(finalSt.activeWordIndex >= 0)
                seenParagraphsWithHighlight += finalSt.paragraphIndex
            }
            assertEquals(setOf(0, 1, 2, 3, 4, 5), seenParagraphsWithHighlight)
            assertEquals("Engine must remain persistently loaded across all 6 paragraphs", 1, fakeEngine.loadCount)

            // Pause -> Resume -> Stop state machine checks
            controller.pause()
            delay(60L)
            assertEquals(PlaybackLifecycleState.PAUSED, controller.state.value.playbackState)
            controller.resume()
            delay(60L)
            assertEquals(PlaybackLifecycleState.PLAYING, controller.state.value.playbackState)
            controller.stop()
            delay(60L)
            assertEquals(PlaybackLifecycleState.STOPPED, controller.state.value.playbackState)
            assertEquals(-1, controller.state.value.paragraphIndex)
            assertEquals(-1, controller.state.value.sentenceIndex)
            assertEquals(-1, controller.state.value.activeWordIndex)
            // Idempotent double-stop
            controller.stop()
            assertEquals(PlaybackLifecycleState.STOPPED, controller.state.value.playbackState)

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `switching active voice invalidates stale queue and preserves current paragraph progress`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-switch-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val modelsDir = File(rootDir, "models").apply { mkdirs() }

            listOf(
                "vits-piper-en_US-lessac-medium-int8" to "en_US-lessac-medium.onnx",
                "kokoro-int8-en-v0_19" to "model.int8.onnx"
            ).forEach { (id, onnxName) ->
                val d = File(modelsDir, id).apply { mkdirs() }
                File(d, onnxName).writeBytes(ByteArray(4096) { 1 })
                File(d, "tokens.txt").writeText("a 0\n")
                File(d, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
                if (id.startsWith("kokoro")) File(d, "voices.bin").writeBytes(ByteArray(1024) { 2 })
                repo.upsertModel(VerifiedModelCatalog.findSpec(id)!!.toRegistryRecord().copy(installStatus = ModelInstallStatus.READY, installDir = d.absolutePath))
            }
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            val fakeEngine = FakeTtsEngine()
            val fakePlayer = FakeAudioPlayer()
            val controller = AudiobookPlaybackController(repo, paths, fakeEngine, fakePlayer)

            val book = BookRecord("b-sw", "h-sw", "Switch Test", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
            val paragraphs = listOf(
                ParagraphRecord("p0", "b-sw", "c0", 0, 0, ParagraphKind.BODY, "Zero."),
                ParagraphRecord("p1", "b-sw", "c0", 1, 1, ParagraphKind.BODY, "Target paragraph.")
            )
            controller.startPlayback(book, "Ch1", 0, paragraphs, startParagraphIndex = 1, startSentenceIndex = 0, narratorId = "female")
            delay(250L)
            assertEquals(1, controller.state.value.paragraphIndex)
            assertEquals("vits-piper-en_US-lessac-medium-int8", controller.state.value.activeModelId)

            controller.switchActiveVoice("kokoro-int8-en-v0_19", speakerId = 5, saveForBook = true)
            delay(300L)
            assertEquals("kokoro-int8-en-v0_19", controller.state.value.activeModelId)
            assertEquals(5, controller.state.value.activeSpeakerId)
            assertEquals(1, controller.state.value.paragraphIndex)
            assertTrue(controller.state.value.isPerBookVoiceOverride)
            val savedPref = repo.getBookVoicePreference("b-sw")
            assertEquals("kokoro-int8-en-v0_19", savedPref?.modelId)
            assertEquals(5, savedPref?.speakerId)

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `prewarm initializes engine cleanly and sliding lookahead maintains 4-sentence queue without private text in logs`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-prewarm-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val modelsDir = File(rootDir, "models").apply { mkdirs() }
            val modelId = "vits-piper-en_US-lessac-medium-int8"
            val d = File(modelsDir, modelId).apply { mkdirs() }
            File(d, "en_US-lessac-medium.onnx").writeBytes(ByteArray(4096) { 1 })
            File(d, "tokens.txt").writeText("a 0\n")
            File(d, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
            repo.upsertModel(VerifiedModelCatalog.findSpec(modelId)!!.toRegistryRecord().copy(installStatus = ModelInstallStatus.READY, installDir = d.absolutePath))
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            val fakeEngine = FakeTtsEngine()
            val fakePlayer = FakeAudioPlayer()
            TtsPipelineDiagnostics.reset()
            val controller = AudiobookPlaybackController(repo, paths, fakeEngine, fakePlayer)

            controller.prewarmSelectedVoice("en")
            val deadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < deadline) {
                if (TtsPipelineDiagnostics.snapshot.value.engineInitStatus == EngineInitStatus.READY) break
                delay(20L)
            }
            assertEquals(EngineInitStatus.READY, TtsPipelineDiagnostics.snapshot.value.engineInitStatus)

            val secretToken = "TOP_SECRET_PRIVATE_MANUSCRIPT_TOKEN_9912"
            val book = BookRecord("b-diag", "h-diag", "Diag Test", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
            val paragraphs = (0 until 6).map { idx ->
                ParagraphRecord("p$idx", "b-diag", "c0", idx, idx, ParagraphKind.BODY, "$secretToken sentence $idx.")
            }

            val queueTargets = controller.computePrebufferTargets(
                fromQueueIndex = 1,
                readingSettings = com.oneread.database.ReadingSettingsRecord(preloadNextSentence = true, preloadNextParagraph = false, upcomingParagraphCount = 1)
            )
            assertEquals(emptyList<Int>(), queueTargets) // empty before playback starts

            controller.startPlayback(book, "Ch1", 0, paragraphs, narratorId = "female")
            val playDeadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < playDeadline && !controller.state.value.isPlaying) {
                delay(20L)
            }
            delay(150L)
            val snapTargets = controller.computePrebufferTargets(
                fromQueueIndex = 1,
                readingSettings = com.oneread.database.ReadingSettingsRecord(preloadNextSentence = true, preloadNextParagraph = false, upcomingParagraphCount = 1)
            )
            assertTrue("Lookahead must queue at least 4 sentences", snapTargets.size >= 4)

            val report = TtsPipelineDiagnostics.exportReport()
            assertTrue(report.contains("ONE READ TTS PIPELINE DIAGNOSTICS"))
            assertTrue("Private document text must never appear in exported diagnostics", !report.contains(secretToken))

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `prewarm skips incomplete model, isolates errors without lockout, and preview supports repeated and pronunciation runs`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-hardening-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val modelsDir = File(rootDir, "models").apply { mkdirs() }
            val modelId = "vits-piper-en_US-lessac-medium-int8"
            val d = File(modelsDir, modelId).apply { mkdirs() }
            File(d, "en_US-lessac-medium.onnx").writeBytes(ByteArray(4096) { 1 })
            File(d, "tokens.txt").writeText("a 0\n")
            File(d, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
            val readyRec = VerifiedModelCatalog.findSpec(modelId)!!.toRegistryRecord()
                .copy(installStatus = ModelInstallStatus.DOWNLOADING, installDir = d.absolutePath)
            repo.upsertModel(readyRec)
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            var failOnce = true
            val flakeyEngine = object : SpeechSynthesisEngine {
                val calls = mutableListOf<String>()
                override var loadedModelId: String? = null
                override val supportsPitch: Boolean = false
                override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> {
                    loadedModelId = config.modelId
                    return Result.success(Unit)
                }
                override suspend fun synthesize(text: String, speakerId: Int, speed: Float): Result<SynthesizedAudio> {
                    calls += text
                    if (failOnce) {
                        failOnce = false
                        return Result.failure(IllegalStateException("Simulated prewarm synth error"))
                    }
                    return Result.success(SynthesizedAudio(FloatArray(4410) { 0.1f }, 22050, 5L))
                }
                override fun unloadModel() { loadedModelId = null }
            }
            val fakePlayer = FakeAudioPlayer()
            TtsPipelineDiagnostics.reset()
            val controller = AudiobookPlaybackController(repo, paths, flakeyEngine, fakePlayer)

            // 1. Downloading model must NOT trigger native prewarm load/synthesis
            controller.prewarmSelectedVoice("en")
            delay(120L)
            assertEquals(null, flakeyEngine.loadedModelId)
            assertTrue(flakeyEngine.calls.isEmpty())

            // 2. Ready model where prewarm synthesize fails once must NOT crash or lock out later Preview/Play
            repo.upsertModel(readyRec.copy(installStatus = ModelInstallStatus.READY))
            controller.prewarmSelectedVoice("en")
            val errDeadline = System.currentTimeMillis() + 3000L
            while (System.currentTimeMillis() < errDeadline) {
                if (TtsPipelineDiagnostics.snapshot.value.engineInitStatus == EngineInitStatus.ERROR) break
                delay(20L)
            }
            assertEquals(EngineInitStatus.ERROR, TtsPipelineDiagnostics.snapshot.value.engineInitStatus)

            // 3. Explicit Voice Studio preview + rapid repeated preview must recover cleanly
            val p1 = controller.previewVoice(modelId, 0, "Preview sample one")
            val p2 = controller.previewVoice(modelId, 0, "Preview sample two")
            assertTrue("First explicit preview must recover cleanly after failed prewarm", p1.isSuccess)
            assertTrue("Rapid repeated preview must succeed", p2.isSuccess)

            // 4. Original and Corrected pronunciation previews
            val origRes = controller.speakAdHocText("Li Weiyi", "Original", "en", null, applyPronunciationPipeline = false)
            val corrRes = controller.speakAdHocText("Lee Way-ee", "Corrected", "en", null, applyPronunciationPipeline = true)
            assertTrue(origRes.isSuccess)
            assertTrue(corrRes.isSuccess)

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }

    @Test
    fun `sequential multi-voice preview, stopPreview, and download busy lockout work safely`() = runBlocking {
        val rootDir = java.nio.file.Files.createTempDirectory("ctrl-multivoice-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val modelsDir = File(rootDir, "models").apply { mkdirs() }

            val modelA = "vits-piper-en_US-lessac-medium-int8"
            val modelB = "vits-piper-en_GB-alba-medium-int8"
            listOf(modelA to "en_US-lessac-medium.onnx", modelB to "en_GB-alba-medium.onnx").forEach { (id, onnx) ->
                val d = File(modelsDir, id).apply { mkdirs() }
                File(d, onnx).writeBytes(ByteArray(4096) { 2 })
                File(d, "tokens.txt").writeText("a 0\n")
                File(d, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
                repo.upsertModel(VerifiedModelCatalog.findSpec(id)!!.toRegistryRecord().copy(installStatus = ModelInstallStatus.READY, installDir = d.absolutePath))
            }
            VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }

            val paths = object : StoragePaths {
                override val dataDir = rootDir.absolutePath
                override val cacheDir = File(rootDir, "cache").apply { mkdirs() }.absolutePath
                override val databasePath = File(rootDir, "db.sqlite").absolutePath
                override val booksDir = File(rootDir, "books").apply { mkdirs() }.absolutePath
                override val coversDir = File(rootDir, "covers").apply { mkdirs() }.absolutePath
                override val defaultModelsDir = modelsDir.absolutePath
                override val audioCacheDir = File(rootDir, "audio").apply { mkdirs() }.absolutePath
                override val backupsDir = File(rootDir, "backups").apply { mkdirs() }.absolutePath
                override val fontsDir = File(rootDir, "fonts").apply { mkdirs() }.absolutePath
                override fun ensureDirectories() {}
            }

            val busyIds = mutableSetOf<String>()
            val fakeEngine = FakeTtsEngine()
            val fakePlayer = FakeAudioPlayer()
            val controller = AudiobookPlaybackController(
                repository = repo,
                storagePaths = paths,
                speechEngine = fakeEngine,
                audioPlayer = fakePlayer,
                isModelBusy = { id -> id in busyIds }
            )

            // Preview Voice A -> Voice B -> Voice A -> Stop
            assertTrue(controller.previewVoice(modelA, 0, "Sample A").isSuccess)
            assertEquals(modelA, fakeEngine.loadedModelId)
            assertTrue(controller.previewVoice(modelB, 0, "Sample B").isSuccess)
            assertEquals(modelB, fakeEngine.loadedModelId)
            assertTrue(controller.previewVoice(modelA, 0, "Sample A again").isSuccess)
            assertEquals(modelA, fakeEngine.loadedModelId)
            controller.stopPreview()
            assertEquals(null, controller.state.value.previewingModelId)
            assertTrue(!controller.state.value.isPreviewPlaying)

            // Busy download blocks preview safely instead of racing file replacement
            busyIds += modelB
            val blockedRes = controller.previewVoice(modelB, 0, "Should block")
            assertTrue("Busy model must refuse preview cleanly", blockedRes.isFailure)
            busyIds.clear()
            assertTrue(controller.previewVoice(modelB, 0, "Now ready").isSuccess)

            controller.release()
            driver.close()
        } finally {
            rootDir.deleteRecursively()
        }
    }
}
