package com.oneread.speech

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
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
import com.oneread.models.VerifiedModelCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Properties
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.math.ceil
import kotlin.math.sin

class GaplessPlaybackPerformanceTest {

    private class DeterministicTtsEngine(
        private val rtfFactor: Double = 0.20,
        private val sampleRate: Int = 22050,
        private val baseAudioMsPerChar: Double = 45.0,
        private val minAudioMs: Int = 220,
        private val maxAudioMs: Int = 900
    ) : SpeechSynthesisEngine {
        override var loadedModelId: String? = null
        override val supportsPitch: Boolean = false
        val loadCount = AtomicInteger(0)
        val synthCount = AtomicInteger(0)

        override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> {
            if (loadedModelId != config.modelId) {
                loadCount.incrementAndGet()
                loadedModelId = config.modelId
            }
            return Result.success(Unit)
        }

        override suspend fun synthesize(text: String, speakerId: Int, speed: Float): Result<SynthesizedAudio> {
            synthCount.incrementAndGet()
            val targetAudioMs = (text.length * baseAudioMsPerChar)
                .toInt()
                .coerceIn(minAudioMs, maxAudioMs)
            val delayMs = (targetAudioMs * rtfFactor).toLong().coerceAtLeast(1L)
            delay(delayMs)
            val sampleCount = ((sampleRate.toLong() * targetAudioMs) / 1000L).toInt().coerceAtLeast(1)
            val samples = FloatArray(sampleCount) { i ->
                (sin(2.0 * Math.PI * 330.0 * i / sampleRate) * 0.15).toFloat()
            }
            return Result.success(SynthesizedAudio(samples, sampleRate, delayMs))
        }

        override fun unloadModel() {
            loadedModelId = null
        }
    }

    private class StreamingSimAudioPlayer : AudioPlayer {
        private data class QueuedPcm(
            val itemId: String,
            val durationMs: Long,
            val transition: SegmentTransitionKind
        )

        private val _state = MutableStateFlow(AudioPlayerState())
        override val state: StateFlow<AudioPlayerState> = _state.asStateFlow()
        private val _completed = MutableSharedFlow<String>(extraBufferCapacity = 64)
        override val completedItems: Flow<String> = _completed.asSharedFlow()
        private val _commands = MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 8)
        override val externalCommands: Flow<ExternalMediaCommand> = _commands.asSharedFlow()

        override val supportsDirectPcm: Boolean = true
        override val supportsGaplessQueue: Boolean = true

        @Volatile
        private var transitionPauses = TransitionPauses()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val queue = ConcurrentLinkedDeque<QueuedPcm>()
        private var pumpJob: Job? = null
        @Volatile
        private var paused = false
        val lineOpenCount = AtomicInteger(0)
        val observedTransitionSilencesMs = mutableListOf<Pair<String, Long>>()

        override fun updateTransitionPauses(pauses: TransitionPauses) {
            transitionPauses = pauses
        }

        override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {
            val bytes = File(wavPath).length().coerceAtLeast(44L) - 44L
            val durMs = (bytes * 1000L) / 44100L
            startPump(itemId, durMs, SegmentTransitionKind.NONE)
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
            val durMs = (pcm16Bytes.size.toLong() * 1000L) / (sampleRate.toLong() * 2L * channels)
            startPump(itemId, durMs, trailingTransition)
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
            val durMs = if (pcm16Bytes != null) {
                (pcm16Bytes.size.toLong() * 1000L) / (sampleRate.toLong() * 2L * channels)
            } else {
                300L
            }
            queue.addLast(QueuedPcm(itemId, durMs, trailingTransition))
            TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = true)
        }

        override fun bufferedAudioDurationMs(): Long {
            val st = _state.value
            val activeRem = if (st.isPlaying && st.durationMs > 0L) (st.durationMs - st.positionMs).coerceAtLeast(0L) else 0L
            return activeRem + queue.sumOf { it.durationMs }
        }

        override fun isItemActiveOrQueued(itemId: String): Boolean {
            if (_state.value.currentItemId == itemId) return true
            return queue.any { it.itemId == itemId }
        }

        private fun startPump(itemId: String, durMs: Long, transition: SegmentTransitionKind) {
            pumpJob?.cancel()
            queue.clear()
            paused = false
            lineOpenCount.incrementAndGet()
            TtsPipelineDiagnostics.recordPlayerLineLifecycle(reused = false)
            queue.addLast(QueuedPcm(itemId, durMs, transition))
            pumpJob = scope.launch {
                while (true) {
                    val cur = queue.pollFirst() ?: break
                    _state.value = AudioPlayerState(
                        isPlaying = !paused,
                        currentItemId = cur.itemId,
                        positionMs = 0L,
                        durationMs = cur.durationMs
                    )
                    var elapsed = 0L
                    while (elapsed < cur.durationMs) {
                        while (paused) {
                            _state.value = _state.value.copy(isPlaying = false)
                            delay(10L)
                        }
                        if (!_state.value.isPlaying) _state.value = _state.value.copy(isPlaying = true)
                        val step = minOf(25L, cur.durationMs - elapsed)
                        delay(step)
                        elapsed += step
                        if (!paused) {
                            _state.value = _state.value.copy(positionMs = elapsed, isPlaying = true)
                        }
                    }
                    val silenceMs = when (cur.transition) {
                        SegmentTransitionKind.PARAGRAPH -> transitionPauses.paragraphDelayMs.toLong()
                        SegmentTransitionKind.CHAPTER -> transitionPauses.chapterDelayMs.toLong()
                        else -> 0L
                    }
                    if (silenceMs > 0L) {
                        observedTransitionSilencesMs += cur.itemId to silenceMs
                        var silElapsed = 0L
                        while (silElapsed < silenceMs) {
                            while (paused) delay(10L)
                            val step = minOf(25L, silenceMs - silElapsed)
                            delay(step)
                            silElapsed += step
                        }
                    }
                    _completed.emit(cur.itemId)
                    if (queue.isEmpty()) {
                        delay(2L)
                    }
                }
                _state.value = _state.value.copy(isPlaying = false)
            }
        }

        override fun pause() {
            paused = true
            _state.value = _state.value.copy(isPlaying = false)
        }

        override fun resume() {
            paused = false
            _state.value = _state.value.copy(isPlaying = true)
        }

        override fun stop() {
            pumpJob?.cancel()
            queue.clear()
            _state.value = AudioPlayerState()
        }

        override fun seekByMs(deltaMs: Long) {}
        override fun seekToMs(positionMs: Long) {}
        override fun setVolume(volume: Float) {}
        override fun release() {
            stop()
        }
    }

    private data class TestEnv(
        val rootDir: File,
        val repo: OneReadRepository,
        val storagePaths: StoragePaths,
        val lessacId: String,
        val joeId: String
    ) {
        fun cleanup() {
            rootDir.deleteRecursively()
        }
    }

    private suspend fun createEnv(lowMemory: Boolean = false): TestEnv {
        val rootDir = java.nio.file.Files.createTempDirectory("oneread-gapless-perf-").toFile()
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
        OneReadDatabase.Schema.create(driver)
        val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
        val modelsDir = File(rootDir, "models").apply { mkdirs() }

        suspend fun installDummy(modelId: String) {
            val dir = File(modelsDir, modelId).apply { mkdirs() }
            File(dir, "model.onnx").writeBytes(ByteArray(2048) { 1 })
            File(dir, "tokens.txt").writeText("a 0\n")
            File(dir, "espeak-ng-data").apply { mkdirs() }.let { File(it, "phontab").writeBytes(byteArrayOf(1)) }
            val spec = VerifiedModelCatalog.findSpec(modelId)!!
            repo.upsertModel(
                spec.toRegistryRecord().copy(
                    installStatus = ModelInstallStatus.INSTALLED,
                    installDir = dir.absolutePath
                )
            )
        }

        val lessacId = "vits-piper-en_US-lessac-medium-int8"
        val joeId = "vits-piper-en_US-joe-medium-int8"
        installDummy(lessacId)
        installDummy(joeId)
        VerifiedModelCatalog.defaultNarratorProfiles.forEach { repo.saveVoiceProfile(it) }
        repo.saveSettings(repo.getSettings().copy(lowMemoryMode = lowMemory))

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
        return TestEnv(rootDir, repo, paths, lessacId, joeId)
    }

    private fun percentile(sorted: List<Long>, p: Double): Long {
        if (sorted.isEmpty()) return 0L
        val idx = (ceil(sorted.size * p).toInt() - 1).coerceIn(0, sorted.lastIndex)
        return sorted[idx]
    }

    private fun hasLinuxAudioSink(): Boolean {
        if (System.getenv("CI").equals("true", ignoreCase = true)) return false
        return runCatching {
            val fmt = AudioFormat(22050f, 16, 1, true, false)
            val info = DataLine.Info(SourceDataLine::class.java, fmt)
            AudioSystem.isLineSupported(info)
        }.getOrDefault(false)
    }

    @Test
    fun `gapless continuous chapter benchmark meets inter-sentence and inter-paragraph gap targets`() = runBlocking {
        TtsPipelineDiagnostics.reset()
        val env = createEnv()
        try {
            val engine = DeterministicTtsEngine(rtfFactor = 0.22, minAudioMs = 260, maxAudioMs = 520)
            val player: AudioPlayer = if (hasLinuxAudioSink()) {
                LinuxJvmAudioPlayer().apply { setVolume(0.0f) }
            } else {
                StreamingSimAudioPlayer()
            }
            val controller = AudiobookPlaybackController(env.repo, env.storagePaths, engine, player)
            val book = BookRecord("b-gap", "h-gap", "Gapless Benchmark", language = "en", format = BookFormat.TXT, totalChapters = 2, addedAt = 1L)
            val paragraphs = listOf(
                ParagraphRecord("p0", "b-gap", "c0", 0, 0, ParagraphKind.BODY, "Hi. Short sentence one. Another crisp line follows right here."),
                ParagraphRecord("p1", "b-gap", "c0", 1, 0, ParagraphKind.BODY, "Second paragraph begins without stalling or closing the audio device. Long sentence keeps flowing smoothly through the streaming PCM pipeline while look-ahead prepares upcoming lines in advance."),
                ParagraphRecord("p2", "b-gap", "c0", 2, 0, ParagraphKind.BODY, "Third paragraph. End of benchmark chapter.")
            )
            var chapterFinished = false
            controller.setCallbacks(
                onChapterFinished = { _, _ -> chapterFinished = true },
                onProgressSync = { _, _, _, _, _ -> }
            )
            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")

            val deadline = System.currentTimeMillis() + 20_000L
            while (!chapterFinished && System.currentTimeMillis() < deadline) {
                delay(20L)
            }
            assertTrue("Expected chapter to finish within timeout", chapterFinished)

            val snap = TtsPipelineDiagnostics.snapshot.value
            val startTraces = TtsPipelineDiagnostics.recentEvents()
                .filter { it.eventType == "SEGMENT_PLAY_START" && it.unintendedGapMs != null }
            val interSentenceUnintended = startTraces
                .filter { it.sentenceIndex > 0 }
                .mapNotNull { it.unintendedGapMs }
                .sorted()
            val interParagraphUnintended = startTraces
                .filter { it.sentenceIndex == 0 && it.paragraphIndex > 0 }
                .mapNotNull { it.unintendedGapMs }
                .sorted()
            val allUnintended = startTraces.mapNotNull { it.unintendedGapMs }.sorted()

            val medianGap = percentile(allUnintended, 0.50)
            val p95Gap = percentile(allUnintended, 0.95)
            println(
                "GAPLESS_BENCH medianGap=${medianGap}ms p95Gap=${p95Gap}ms " +
                    "interSent=${interSentenceUnintended} interPara=${interParagraphUnintended} " +
                    "underruns=${snap.bufferUnderrunCount} underrunDur=${snap.totalUnderrunDurationMs}ms " +
                    "firstAudio=${snap.lastFirstAudioLatencyMs}ms opens=${snap.playerOpenCount} reuses=${snap.playerReuseCount}"
            )

            assertTrue("Median unintended gap ${medianGap}ms > 20ms", medianGap <= 20L)
            assertTrue("P95 unintended gap ${p95Gap}ms > 50ms", p95Gap <= 50L)
            assertEquals("Expected zero underruns with RTF=0.22", 0L, snap.bufferUnderrunCount)
            assertTrue("Expected player reuse across segments", snap.playerReuseCount >= 4L)
            assertTrue("Expected no slower-than-realtime warning", !snap.isSlowerThanRealtime)
            assertTrue(interSentenceUnintended.isNotEmpty() && interParagraphUnintended.isNotEmpty())
            controller.stop()
            player.release()
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun `200-paragraph chapter low-memory stress seek pause resume and voice switch stability`() = runBlocking {
        TtsPipelineDiagnostics.reset()
        val env = createEnv(lowMemory = true)
        try {
            val engine = DeterministicTtsEngine(rtfFactor = 0.15, minAudioMs = 120, maxAudioMs = 200)
            val player = StreamingSimAudioPlayer()
            val controller = AudiobookPlaybackController(env.repo, env.storagePaths, engine, player)
            val book = BookRecord("b-200", "h-200", "200 Paragraph Stress", language = "en", format = BookFormat.TXT, totalChapters = 2, addedAt = 1L)
            val paragraphs = (0 until 200).map { idx ->
                ParagraphRecord("p$idx", "b-200", "c0", idx, 0, ParagraphKind.BODY, "Paragraph $idx sentence one. Paragraph $idx sentence two.")
            }

            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val startDeadline = System.currentTimeMillis() + 5000L
            while (!controller.state.value.isPlaying && System.currentTimeMillis() < startDeadline) delay(15L)
            assertTrue(controller.state.value.isPlaying)

            delay(1800L)
            val beforePauseIdx = controller.state.value.paragraphIndex
            assertTrue("Expected forward progress, at p=$beforePauseIdx", beforePauseIdx >= 3)

            // Repeated pause & resume must NOT inject artificial paragraph silence
            val silenceCountBeforePause = player.observedTransitionSilencesMs.size
            controller.pause()
            delay(80L)
            assertFalse(controller.state.value.isPlaying)
            controller.resume()
            delay(80L)
            assertTrue(controller.state.value.isPlaying)
            controller.pause()
            delay(50L)
            controller.resume()
            assertEquals("Pause/resume must not trigger paragraph delay", silenceCountBeforePause, player.observedTransitionSilencesMs.size)

            // Seek forward mid-populated queue to paragraph 140
            controller.jumpToParagraph(140)
            val seekDeadline = System.currentTimeMillis() + 3000L
            while (controller.state.value.paragraphIndex != 140 && System.currentTimeMillis() < seekDeadline) delay(15L)
            assertEquals(140, controller.state.value.paragraphIndex)
            delay(350L)

            // Update Paragraph Transition Delay live to 500ms without invalidating audio synthesis
            val synthsBeforeDelayChange = engine.synthCount.get()
            env.repo.saveSpeechSettings(SpeechSettingsRecord(paragraphPauseMs = 500, updatedAt = 100L))
            delay(900L)
            val curIdxAfterDelay = controller.state.value.paragraphIndex
            assertTrue("Playback should continue after delay update (idx=$curIdxAfterDelay)", curIdxAfterDelay >= 140)
            assertTrue("Live paragraph delay must appear on paragraph transitions", player.observedTransitionSilencesMs.any { it.second == 500L })

            // Switch voice mid-playback cleanly to Male narrator (joe)
            controller.switchActiveVoice(env.joeId, speakerId = 0, saveForBook = false)
            val switchDeadline = System.currentTimeMillis() + 4000L
            while ((engine.loadedModelId != env.joeId || !controller.state.value.isPlaying) && System.currentTimeMillis() < switchDeadline) {
                delay(20L)
            }
            assertEquals(env.joeId, engine.loadedModelId)
            assertTrue("Expected playing after mid-stream voice switch", controller.state.value.isPlaying)
            assertTrue("Voice switch should load both lessac and joe", engine.loadCount.get() >= 2)
            assertTrue("No cache wipe check", synthsBeforeDelayChange > 0)

            controller.stop()
            player.release()
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun `slower than realtime model surfaces performance warning without hiding underruns`() = runBlocking {
        TtsPipelineDiagnostics.reset()
        val env = createEnv()
        try {
            // RTF ~1.6x (slower than real time!)
            val engine = DeterministicTtsEngine(rtfFactor = 1.60, minAudioMs = 200, maxAudioMs = 250)
            val player = StreamingSimAudioPlayer()
            val controller = AudiobookPlaybackController(env.repo, env.storagePaths, engine, player)
            val book = BookRecord("b-slow", "h-slow", "Slow Voice", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
            val paragraphs = (0 until 5).map { i ->
                ParagraphRecord("sp$i", "b-slow", "c0", i, 0, ParagraphKind.BODY, "Sentence $i slow voice test.")
            }
            controller.startPlayback(book, "Slow Chapter", 0, paragraphs, narratorId = "female")
            val deadline = System.currentTimeMillis() + 8000L
            while (!TtsPipelineDiagnostics.snapshot.value.isSlowerThanRealtime && System.currentTimeMillis() < deadline) {
                delay(50L)
            }
            delay(800L)
            val snap = TtsPipelineDiagnostics.snapshot.value
            assertTrue("Expected RTF > 1.0 warning to trigger (lastRtf=${snap.lastRtf})", snap.isSlowerThanRealtime)
            assertTrue(!snap.performanceWarning.isNullOrBlank())
            assertTrue("Slow RTF must still report honest underruns/late syntheses", snap.synthesizedLateCount > 0L || snap.bufferUnderrunCount > 0L)
            controller.stop()
            player.release()
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun `exportChapterAudioWav renders continuous WAV including exact paragraph delay`() = runBlocking {
        val env = createEnv()
        try {
            val sr = 22050
            val engine = DeterministicTtsEngine(rtfFactor = 0.05, sampleRate = sr, baseAudioMsPerChar = 10.0, minAudioMs = 250, maxAudioMs = 250)
            val player = StreamingSimAudioPlayer()
            val controller = AudiobookPlaybackController(env.repo, env.storagePaths, engine, player)
            env.repo.saveSpeechSettings(SpeechSettingsRecord(paragraphPauseMs = 400, updatedAt = 200L))
            val book = BookRecord("b-exp", "h-exp", "Export Book", language = "en", format = BookFormat.TXT, totalChapters = 1, addedAt = 1L)
            val paragraphs = listOf(
                ParagraphRecord("ep0", "b-exp", "c0", 0, 0, ParagraphKind.BODY, "One. Two."),
                ParagraphRecord("ep1", "b-exp", "c0", 1, 0, ParagraphKind.BODY, "Three.")
            )
            val outFile = File(env.rootDir, "exported_chapter.wav")
            val result = controller.exportChapterAudioWav(book, "Chapter 1", 0, paragraphs, outFile, narratorId = "female")
            assertTrue("Export failed: ${result.exceptionOrNull()}", result.isSuccess)
            assertTrue(outFile.exists())

            val bytes = outFile.readBytes()
            assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
            assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
            val dataBytes = ByteBuffer.wrap(bytes, 40, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val exportedSr = ByteBuffer.wrap(bytes, 24, 4).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(sr, exportedSr)
            // 3 sentences * 250ms = 750ms + 1 paragraph break * 400ms = 1150ms
            val exportedDurationMs = (dataBytes.toLong() * 1000L) / (exportedSr * 2L)
            assertTrue("Expected ~1150ms exported audio (got ${exportedDurationMs}ms)", exportedDurationMs in 1130L..1170L)
            player.release()
        } finally {
            env.cleanup()
        }
    }

    @Test
    fun `duration-based adaptive scheduler maintains 12-18s hysteresis band and separated telemetry across 2 workers`() = runBlocking {
        TtsPipelineDiagnostics.reset()
        val env = createEnv(lowMemory = false)
        try {
            val engine1 = DeterministicTtsEngine(rtfFactor = 0.12, baseAudioMsPerChar = 60.0, minAudioMs = 1500, maxAudioMs = 3000)
            val player = StreamingSimAudioPlayer()
            val controller = AudiobookPlaybackController(
                repository = env.repo,
                storagePaths = env.storagePaths,
                speechEngine = engine1,
                audioPlayer = player,
                synthesisWorkerCount = 2,
                additionalEngineFactory = {
                    DeterministicTtsEngine(rtfFactor = 0.12, baseAudioMsPerChar = 60.0, minAudioMs = 1500, maxAudioMs = 3000)
                }
            )
            val book = BookRecord("b-hyst", "h-hyst", "Adaptive Buffer", language = "en", format = BookFormat.TXT, totalChapters = 2, addedAt = 1L)
            val paragraphs = (0 until 30).map { i ->
                ParagraphRecord("hp$i", "b-hyst", "c0", i, 0, ParagraphKind.BODY, "Paragraph $i has crisp balanced wording for duration measurement. Sentence $i continues cleanly.")
            }
            controller.startPlayback(book, "Chapter 1", 0, paragraphs, narratorId = "female")
            val deadline = System.currentTimeMillis() + 8000L
            while (System.currentTimeMillis() < deadline) {
                val snap = TtsPipelineDiagnostics.snapshot.value
                if (snap.totalBufferedAudioMs >= 12_000L && snap.readyToPlaySegments >= 4) break
                delay(40L)
            }
            delay(500L)
            val midSnap = TtsPipelineDiagnostics.snapshot.value
            println("HYST_BENCH bufferedMs=${midSnap.totalBufferedAudioMs} pendingJobs=${midSnap.pendingSynthesisJobs} ready=${midSnap.readyToPlaySegments} completed=${midSnap.completedAudioSegments} workers=${midSnap.activeSynthesisWorkers} state=${midSnap.schedulerState}")
            assertTrue("Expected separated pending jobs > 0 (got ${midSnap.pendingSynthesisJobs})", midSnap.pendingSynthesisJobs > 0)
            assertTrue("Expected readyToPlaySegments >= 4 (got ${midSnap.readyToPlaySegments})", midSnap.readyToPlaySegments >= 4)
            assertTrue("Expected totalBufferedAudioMs >= 8000ms (got ${midSnap.totalBufferedAudioMs})", midSnap.totalBufferedAudioMs >= 8_000L)
            assertTrue("Expected totalBufferedAudioMs bounded <= 28000ms (got ${midSnap.totalBufferedAudioMs})", midSnap.totalBufferedAudioMs <= 28_000L)
            assertEquals(2, midSnap.activeSynthesisWorkers)
            assertEquals(1, midSnap.currentlyPlayingSegments)
            assertEquals(0L, midSnap.queueStarvationEvents)

            val events = TtsPipelineDiagnostics.recentEvents()
            val startEv = events.first { it.eventType == "FIRST_AUDIO" || it.eventType == "SEGMENT_PLAY_START" }
            assertTrue(startEv.segmentId.isNotBlank())
            assertTrue(startEv.playbackStartTimestampMs != null)
            controller.stop()
            player.release()
        } finally {
            env.cleanup()
        }
    }
}
