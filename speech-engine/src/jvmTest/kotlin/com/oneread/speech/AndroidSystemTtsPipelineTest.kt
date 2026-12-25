package com.oneread.speech

import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.DatabaseDriverFactory
import com.oneread.database.DatabaseFactory
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.SpeechProvider
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.database.VoiceGender
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class AndroidSystemTtsPipelineTest {

    private class FakeAudioPlayer : AudioPlayer {
        private val _state = MutableStateFlow(AudioPlayerState())
        override val state: StateFlow<AudioPlayerState> = _state.asStateFlow()
        private val _completed = MutableSharedFlow<String>(extraBufferCapacity = 16)
        override val completedItems: Flow<String> = _completed.asSharedFlow()
        private val _commands = MutableSharedFlow<ExternalMediaCommand>(extraBufferCapacity = 8)
        override val externalCommands: Flow<ExternalMediaCommand> = _commands.asSharedFlow()

        val mediaSessionHistory = CopyOnWriteArrayList<Pair<Boolean, String>>()

        override suspend fun playFile(itemId: String, wavPath: String, metadata: PlaybackMetadata) {}
        override fun pause() {}
        override fun resume() {}
        override fun stop() {}
        override fun seekByMs(deltaMs: Long) {}
        override fun seekToMs(positionMs: Long) {}
        override fun setVolume(volume: Float) {}
        override fun release() {}

        override fun syncExternalSessionMetadata(
            isPlaying: Boolean,
            hasActiveItem: Boolean,
            itemId: String,
            title: String,
            artist: String,
            album: String,
            coverPath: String?
        ) {
            mediaSessionHistory += isPlaying to "$itemId:$artist"
        }
    }

    private class NoLoadSherpaEngine : SpeechSynthesisEngine {
        var loadCalls = 0
        var synthCalls = 0
        override var loadedModelId: String? = null
        override val supportsPitch: Boolean = false

        override suspend fun loadModel(config: TtsModelLaunchConfig): Result<Unit> {
            loadCalls++
            loadedModelId = config.modelId
            return Result.success(Unit)
        }

        override suspend fun synthesize(text: String, speakerId: Int, speed: Float): Result<SynthesizedAudio> {
            synthCalls++
            return Result.success(SynthesizedAudio(FloatArray(2205), 22050, 1L))
        }

        override fun unloadModel() {
            loadedModelId = null
        }
    }

    private data class RecordedSpeakCall(
        val text: String,
        val queueModeAdd: Boolean,
        val utteranceId: String,
        val volume: Float,
        val isSilence: Boolean = false,
        val silenceMs: Long = 0L
    )

    private class FakeSystemTtsBackend(
        private val discoveredVoices: List<SystemTtsVoiceInfo> = defaultTestVoices(),
        private val maxLength: Int = 3200,
        private val rangeSupported: Boolean = true
    ) : SystemTtsBackend {
        override val isSupportedOnPlatform: Boolean = true
        override var isInitialized: Boolean = false
            private set
        override var currentEnginePackage: String? = null
            private set
        override var currentEngineName: String? = null
            private set
        override var currentVoice: SystemTtsVoiceInfo? = null
            private set
        override val supportsRangeCallbacks: Boolean
            get() = rangeSupported

        var initCount = 0
        var stopCount = 0
        var shutdownCount = 0
        var focusRequestCount = 0
        var focusAbandonCount = 0
        var lastRate = 1.0f
        var lastPitch = 1.0f
        var failNextSpeakCount = 0

        val recordedCalls = CopyOnWriteArrayList<RecordedSpeakCall>()
        val pendingQueue = CopyOnWriteArrayList<RecordedSpeakCall>()
        var registeredCallback: SystemTtsCallback? = null

        override suspend fun initialize(
            preferredEnginePackage: String?,
            preferredVoiceId: String?,
            preferredLocaleTag: String?
        ): SystemTtsInitResult {
            initCount++
            isInitialized = true
            val engPkg = preferredEnginePackage?.takeIf { it.isNotBlank() } ?: "com.google.android.tts"
            val engName = if (engPkg.contains("samsung", ignoreCase = true)) "Samsung TTS" else "Google Speech Services"
            val voicesForEng = discoveredVoices.filter { v ->
                preferredEnginePackage.isNullOrBlank() || v.enginePackage == engPkg
            }.ifEmpty { discoveredVoices }
            val resolved = SystemTtsVoicePrioritizer.pickPreferredVoice(
                voices = voicesForEng,
                preferredVoiceId = preferredVoiceId,
                preferredLocaleTag = preferredLocaleTag,
                fallbackLanguage = "en"
            )
            currentEnginePackage = resolved?.enginePackage ?: engPkg
            currentEngineName = resolved?.engineName ?: engName
            currentVoice = resolved
            return SystemTtsInitResult(
                success = true,
                initDurationMs = 18L,
                enginePackage = currentEnginePackage,
                engineName = currentEngineName,
                resolvedVoice = resolved,
                engines = listOf(
                    SystemTtsEngineInfo("com.google.android.tts", "Google Speech Services", isSystemDefault = true),
                    SystemTtsEngineInfo("com.samsung.SMT", "Samsung TTS", isSystemDefault = false)
                ),
                voices = SystemTtsVoicePrioritizer.sortAndPrioritize(discoveredVoices),
                supportsRangeCallbacks = rangeSupported
            )
        }

        override suspend fun refreshEnginesAndVoices(preferredEnginePackage: String?): SystemTtsInitResult {
            return initialize(preferredEnginePackage, currentVoice?.id, currentVoice?.localeTag)
        }

        override suspend fun selectVoice(
            enginePackage: String?,
            voiceId: String?,
            preferredLocaleTag: String?
        ): Result<SystemTtsVoiceInfo> {
            if (!isInitialized) {
                initialize(enginePackage, voiceId, preferredLocaleTag)
            }
            val match = SystemTtsVoicePrioritizer.pickPreferredVoice(
                voices = discoveredVoices.filter { v -> enginePackage.isNullOrBlank() || v.enginePackage == enginePackage }.ifEmpty { discoveredVoices },
                preferredVoiceId = voiceId,
                preferredLocaleTag = preferredLocaleTag,
                fallbackLanguage = "en"
            ) ?: return Result.failure(IllegalStateException("Voice $voiceId unavailable"))
            currentEnginePackage = match.enginePackage
            currentEngineName = match.engineName
            currentVoice = match
            return Result.success(match)
        }

        override fun setCallback(callback: SystemTtsCallback?) {
            this.registeredCallback = callback
        }

        override fun setSpeechRate(rate: Float) { lastRate = rate }
        override fun setPitch(pitch: Float) { lastPitch = pitch }
        override fun configureAudioAttributes(streamMode: AudioOutputStreamMode, handleAudioFocus: Boolean) {}
        override fun requestAudioFocus(): Boolean { focusRequestCount++; return true }
        override fun abandonAudioFocus() { focusAbandonCount++ }
        override fun maxSpeechInputLength(): Int = maxLength

        override fun speak(text: String, queueModeAdd: Boolean, utteranceId: String, volume: Float): Boolean {
            if (failNextSpeakCount > 0) {
                failNextSpeakCount--
                return false
            }
            if (!queueModeAdd) {
                pendingQueue.clear()
            }
            val call = RecordedSpeakCall(text, queueModeAdd, utteranceId, volume)
            recordedCalls += call
            pendingQueue += call
            return true
        }

        override fun playSilence(durationMs: Long, queueModeAdd: Boolean, utteranceId: String): Boolean {
            if (!queueModeAdd) {
                pendingQueue.clear()
            }
            val call = RecordedSpeakCall("", queueModeAdd, utteranceId, 0f, isSilence = true, silenceMs = durationMs)
            recordedCalls += call
            pendingQueue += call
            return true
        }

        override fun stop(): Boolean {
            stopCount++
            pendingQueue.clear()
            return true
        }

        override fun shutdown() {
            shutdownCount++
            isInitialized = false
            pendingQueue.clear()
        }

        fun driveNextUtterance(emitRangeWord: Boolean = rangeSupported, monoStepMs: Long = 10L): RecordedSpeakCall? {
            val head = pendingQueue.firstOrNull() ?: return null
            pendingQueue.remove(head)
            val t0 = TtsPipelineDiagnostics.monotonicMs()
            registeredCallback?.onStart(head.utteranceId, t0)
            if (!head.isSilence && emitRangeWord && head.text.isNotBlank()) {
                val firstSpace = head.text.indexOf(' ').let { if (it > 0) it else head.text.length }
                registeredCallback?.onRangeStart(head.utteranceId, 0, firstSpace, 0, t0 + 1)
                val nextWordStart = if (firstSpace + 1 < head.text.length) firstSpace + 1 else -1
                if (nextWordStart >= 0) {
                    val nextEnd = head.text.indexOf(' ', nextWordStart).let { if (it > nextWordStart) it else head.text.length }
                    registeredCallback?.onRangeStart(head.utteranceId, nextWordStart, nextEnd, 1, t0 + 2)
                }
            }
            registeredCallback?.onDone(head.utteranceId, t0 + monoStepMs)
            return head
        }
    }

    private fun testStoragePaths(dir: File): StoragePaths = object : StoragePaths {
        override val dataDir: String = dir.absolutePath
        override val cacheDir: String = File(dir, "cache").absolutePath
        override val databasePath: String = File(dir, "test.db").absolutePath
        override val booksDir: String = File(dir, "books").absolutePath
        override val coversDir: String = File(dir, "covers").absolutePath
        override val defaultModelsDir: String = File(dir, "models").absolutePath
        override val audioCacheDir: String = File(dir, "audio_cache").absolutePath
        override val backupsDir: String = File(dir, "backups").absolutePath
        override val fontsDir: String = File(dir, "fonts").absolutePath
        override fun ensureDirectories() {
            listOf(dataDir, cacheDir, booksDir, coversDir, defaultModelsDir, audioCacheDir, backupsDir, fontsDir)
                .forEach { File(it).mkdirs() }
        }
    }

    private fun createTempEnv(): Pair<File, OneReadRepository> {
        val dir = File("/tmp/oneread_systts_${System.nanoTime()}").apply { mkdirs() }
        val dbFile = File(dir, "test.db")
        val driver = DatabaseDriverFactory().createDriver(dbFile.absolutePath)
        val db = DatabaseFactory.createDatabase(driver)
        return dir to OneReadRepository(db)
    }

    private fun testBook() = BookRecord(
        id = "book_systts_1",
        contentHash = "hash1",
        title = "Chronicles of Offline Speech",
        author = "Test Author",
        language = "en",
        format = BookFormat.TXT,
        totalChapters = 2,
        totalParagraphs = 4,
        totalWords = 48,
        addedAt = 1000L
    )

    private fun testParagraphs(chapterIdx: Int = 0): List<ParagraphRecord> = listOf(
        ParagraphRecord(
            id = "p_${chapterIdx}_0",
            bookId = "book_systts_1",
            chapterId = "ch_$chapterIdx",
            paragraphIndex = 0,
            globalIndex = 0,
            kind = ParagraphKind.BODY,
            text = "First sentence in chapter ${chapterIdx + 1}. Second sentence continues smoothly."
        ),
        ParagraphRecord(
            id = "p_${chapterIdx}_1",
            bookId = "book_systts_1",
            chapterId = "ch_$chapterIdx",
            paragraphIndex = 1,
            globalIndex = 1,
            kind = ParagraphKind.BODY,
            text = "Third paragraph opens cleanly. Fourth sentence completes chapter."
        )
    )

    @Test
    fun voiceDiscoveryPrioritizesReferenceOfflineVoicesAndHandlesMissingTargets() {
        val raw = listOf(
            SystemTtsVoiceInfo("en-us-x-sfg-network", "Network Voice", "com.google.android.tts", "Google", "en", "en-US", null, true, 500, true),
            SystemTtsVoiceInfo("en-us-x-tpc-local", "TPC Local", "com.google.android.tts", "Google", "en", "en-US", null, false, 400, true),
            SystemTtsVoiceInfo("samsung-en-us-male", "Samsung En Male", "com.samsung.SMT", "Samsung TTS", "en", "en-US", VoiceGender.MALE, false, 300, true),
            SystemTtsVoiceInfo("en-us-x-tpd-local", "TPD Local", "com.google.android.tts", "Google", "en", "en-US", null, false, 400, true),
            SystemTtsVoiceInfo("en-gb-other-local", "Other UK Local", "com.google.android.tts", "Google", "en", "en-GB", null, false, 350, true)
        )
        val sorted = SystemTtsVoicePrioritizer.sortAndPrioritize(raw)
        assertEquals("en-us-x-tpd-local", sorted[0].id)
        assertEquals(1, sorted[0].priorityTier)
        assertEquals("en-us-x-tpc-local", sorted[1].id)
        assertEquals(2, sorted[1].priorityTier)
        assertEquals("samsung-en-us-male", sorted[2].id)
        assertEquals(3, sorted[2].priorityTier)
        assertEquals("en-gb-other-local", sorted[3].id)
        assertEquals(4, sorted[3].priorityTier)
        assertEquals("en-us-x-sfg-network", sorted[4].id)
        assertEquals(6, sorted[4].priorityTier)

        // When reference Google voices are NOT installed, falls back cleanly without failing
        val fallbackOnly = listOf(raw[0], raw[2], raw[4])
        val picked = SystemTtsVoicePrioritizer.pickPreferredVoice(fallbackOnly, preferredVoiceId = "missing-id", fallbackLanguage = "en")
        assertEquals("samsung-en-us-male", picked?.id)
    }

    @Test
    fun initializationReusesPersistentEngineAndPersistsSelectedVoiceAcrossRestart() = runBlocking {
        val (dir, repo) = createTempEnv()
        val backend = FakeSystemTtsBackend()
        val sherpa = NoLoadSherpaEngine()
        val player = FakeAudioPlayer()
        val ctrl = AudiobookPlaybackController(
            repository = repo,
            storagePaths = testStoragePaths(dir),
            speechEngine = sherpa,
            audioPlayer = player,
            systemTtsBackend = backend
        )
        try {
            ctrl.selectSystemTtsVoice(
                enginePackage = "com.google.android.tts",
                voiceId = "en-us-x-tpd-local",
                localeTag = "en-US",
                voiceName = "TPD Local",
                activateProvider = true
            )
            delay(80L)
            val saved = repo.getSpeechSettings()
            assertEquals(SpeechProvider.ANDROID_SYSTEM_TTS, saved.speechProvider)
            assertEquals("com.google.android.tts", saved.systemTtsEnginePackage)
            assertEquals("en-us-x-tpd-local", saved.systemTtsVoiceId)

            // Simulate app restart via fresh DB connection
            val driver2 = DatabaseDriverFactory().createDriver(File(dir, "test.db").absolutePath)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(driver2))
            val reloaded = repo2.getSpeechSettings()
            assertEquals(SpeechProvider.ANDROID_SYSTEM_TTS, reloaded.speechProvider)
            assertEquals("en-us-x-tpd-local", reloaded.systemTtsVoiceId)
            assertEquals("TPD Local", reloaded.systemTtsVoiceName)

            val initBefore = backend.initCount
            ctrl.startPlayback(testBook(), "Chapter 1", 0, testParagraphs(0))
            delay(80L)
            assertEquals(initBefore, backend.initCount) // Reuses persistent instance, no reinit!
            assertEquals(0, sherpa.loadCalls) // Never loads Sherpa model!
        } finally {
            ctrl.release()
            dir.deleteRecursively()
        }
    }

    @Test
    fun sequentialQueueSubmissionUniqueIdsParagraphDelayAndRangeHighlighting() = runBlocking {
        val (dir, repo) = createTempEnv()
        val backend = FakeSystemTtsBackend()
        val sherpa = NoLoadSherpaEngine()
        val player = FakeAudioPlayer()
        val ctrl = AudiobookPlaybackController(
            repository = repo,
            storagePaths = testStoragePaths(dir),
            speechEngine = sherpa,
            audioPlayer = player,
            systemTtsBackend = backend
        )
        try {
            repo.saveSpeechSettings(
                SpeechSettingsRecord(
                    speechProvider = SpeechProvider.ANDROID_SYSTEM_TTS,
                    systemTtsEnginePackage = "com.google.android.tts",
                    systemTtsVoiceId = "en-us-x-tpd-local",
                    paragraphPauseMs = 600,
                    sentencePauseMs = 0
                )
            )
            TtsPipelineDiagnostics.reset()
            ctrl.startPlayback(testBook(), "Chapter 1", 0, testParagraphs(0))
            delay(100L)

            // Lookahead submitted 4 spoken items cleanly; check unique IDs & QUEUE_ADD after first utterance
            assertTrue(backend.recordedCalls.count { !it.isSilence } in 3..4)
            assertFalse(backend.recordedCalls.first().queueModeAdd)
            assertTrue(backend.recordedCalls.drop(1).all { it.queueModeAdd })

            val silences = backend.recordedCalls.filter { it.isSilence }
            // Exactly 1 silence utterance between paragraph 0 -> paragraph 1, ZERO between sentence 0 -> sentence 1!
            assertEquals(1, silences.size)
            assertEquals(600L, silences.first().silenceMs)

            val ids = backend.recordedCalls.map { it.utteranceId }
            assertEquals(ids.size, ids.toSet().size) // All utterance IDs unique

            // Drive utterance 1 with onRangeStart -> verifies exact highlighting sync
            val spoken1 = backend.driveNextUtterance(emitRangeWord = true)
            assertNotNull(spoken1)
            delay(40L)
            assertEquals(AlignmentSource.EXACT_TIMESTAMPS, ctrl.state.value.alignmentSource)
            assertTrue(ctrl.state.value.activeWordText.isNotBlank())

            // Drive remaining items (sentence 2 -> paragraph silence -> sentence 3 -> sentence 4)
            while (backend.pendingQueue.isNotEmpty()) {
                backend.driveNextUtterance(emitRangeWord = true)
                delay(20L)
            }
            val diag = TtsPipelineDiagnostics.snapshot.value
            assertEquals(600L, diag.systemTtsArtificialParaDelayMsTotal)
            assertTrue(diag.systemTtsRangeCallbacksObserved)
            assertEquals(SpeechProvider.ANDROID_SYSTEM_TTS, diag.activeSpeechProvider)
        } finally {
            ctrl.release()
            dir.deleteRecursively()
        }
    }

    @Test
    fun longTextSplittingRespectsLimitAndPreservesOffsets() {
        val words = (1..80).joinToString(" ") { "word$it" } + ". " + (81..160).joinToString(" ") { "term$it" } + "."
        val chunks = SystemTtsQueueManager.splitForSpeechLength(words, maxLength = 220)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.text.length <= 220 })
        assertEquals(words, chunks.joinToString("") { it.text })
        chunks.zipWithNext().forEach { (a, b) ->
            assertEquals(a.endOffsetInSpoken, b.startOffsetInSpoken)
        }
    }

    @Test
    fun cancellationSeekRapidSkipPauseResumeAndChapterChangeFlushObsoleteQueue() = runBlocking {
        val (dir, repo) = createTempEnv()
        val backend = FakeSystemTtsBackend(rangeSupported = false)
        val sherpa = NoLoadSherpaEngine()
        val player = FakeAudioPlayer()
        val ctrl = AudiobookPlaybackController(
            repository = repo,
            storagePaths = testStoragePaths(dir),
            speechEngine = sherpa,
            audioPlayer = player,
            systemTtsBackend = backend
        )
        try {
            repo.saveSpeechSettings(
                SpeechSettingsRecord(
                    speechProvider = SpeechProvider.ANDROID_SYSTEM_TTS,
                    systemTtsEnginePackage = "com.google.android.tts",
                    systemTtsVoiceId = "en-us-x-tpd-local"
                )
            )
            ctrl.startPlayback(testBook(), "Chapter 1", 0, testParagraphs(0))
            delay(80L)
            val staleCall = backend.recordedCalls.first()

            // Rapid skip x2 -> must advance cleanly & flush old pending queue
            ctrl.nextSentence(1)
            ctrl.nextSentence(1)
            delay(80L)
            assertEquals(2, ctrl.state.value.currentQueueIndex)

            // Inject late callback from flushed stale utterance -> must be ignored without corrupting index
            backend.registeredCallback?.onDone(staleCall.utteranceId, TtsPipelineDiagnostics.monotonicMs())
            delay(30L)
            assertEquals(2, ctrl.state.value.currentQueueIndex)

            // Pause keeps TTS initialized cleanly while stopping audio
            val stopsBeforePause = backend.stopCount
            ctrl.pause()
            delay(40L)
            assertEquals(PlaybackLifecycleState.PAUSED, ctrl.state.value.playbackState)
            assertTrue(backend.stopCount > stopsBeforePause)
            assertEquals(0, backend.shutdownCount)

            // Resume restarts cleanly from current queue index without reinit
            val initBeforeResume = backend.initCount
            ctrl.resume()
            delay(80L)
            assertEquals(PlaybackLifecycleState.PLAYING, ctrl.state.value.playbackState)
            assertEquals(initBeforeResume, backend.initCount)

            // Chapter change flushes obsolete speech cleanly & submits new chapter sentences
            ctrl.startPlayback(testBook(), "Chapter 2", 1, testParagraphs(1), isChapterTransition = true)
            delay(80L)
            assertEquals(1, ctrl.state.value.chapterIndex)
            assertTrue(backend.pendingQueue.any { it.text.contains("chapter 2") })

            // Voice switching flushes and updates active voice without loading Sherpa
            ctrl.selectSystemTtsVoice("com.samsung.SMT", "samsung-en-us-male", "en-US", "Samsung Male", activateProvider = true)
            delay(80L)
            assertEquals("samsung-en-us-male", backend.currentVoice?.id)
            assertEquals(0, sherpa.loadCalls)
        } finally {
            ctrl.release()
            dir.deleteRecursively()
        }
    }

    @Test
    fun errorRecoveryReinitializesAndVoicePreviewStopsPreviousWithoutTouchingSherpa() = runBlocking {
        val (dir, repo) = createTempEnv()
        val backend = FakeSystemTtsBackend()
        val sherpa = NoLoadSherpaEngine()
        val player = FakeAudioPlayer()
        val ctrl = AudiobookPlaybackController(
            repository = repo,
            storagePaths = testStoragePaths(dir),
            speechEngine = sherpa,
            audioPlayer = player,
            systemTtsBackend = backend
        )
        try {
            repo.saveSpeechSettings(
                SpeechSettingsRecord(
                    speechProvider = SpeechProvider.ANDROID_SYSTEM_TTS,
                    systemTtsEnginePackage = "com.google.android.tts",
                    systemTtsVoiceId = "en-us-x-tpd-local"
                )
            )
            // Preview two voices rapidly: must stop previous preview and never touch Sherpa
            val p1 = ctrl.previewSystemTtsVoice("com.google.android.tts", "en-us-x-tpd-local", "en-US", "First test preview.")
            val p2 = ctrl.previewSystemTtsVoice("com.google.android.tts", "en-us-x-tpc-local", "en-US", "Second test preview.")
            assertTrue(p1.isSuccess && p2.isSuccess)
            assertEquals(0, sherpa.loadCalls)
            ctrl.stopPreview()

            // Start playback & simulate recoverable ERROR_SERVICE on utterance 0
            TtsPipelineDiagnostics.reset()
            ctrl.startPlayback(testBook(), "Chapter 1", 0, testParagraphs(0))
            val waitStart = System.currentTimeMillis()
            while (backend.pendingQueue.isEmpty() && System.currentTimeMillis() - waitStart < 3_000L) {
                delay(15L)
            }
            assertTrue("Expected queued utterance before simulating error", backend.pendingQueue.isNotEmpty())
            val initBeforeError = backend.initCount
            val firstUtt = backend.pendingQueue.first()
            backend.registeredCallback?.onError(firstUtt.utteranceId, -1, "ERROR_SERVICE", TtsPipelineDiagnostics.monotonicMs())
            val waitRecover = System.currentTimeMillis()
            while (backend.initCount <= initBeforeError && System.currentTimeMillis() - waitRecover < 3_000L) {
                delay(15L)
            }
            assertTrue(backend.initCount > initBeforeError) // Recovered via clean reinit
            assertTrue(ctrl.state.value.isActive)
            assertEquals(1L, TtsPipelineDiagnostics.snapshot.value.systemTtsErrorCount)
        } finally {
            ctrl.release()
            dir.deleteRecursively()
        }
    }

    companion object {
        private fun defaultTestVoices() = listOf(
            SystemTtsVoiceInfo("en-us-x-tpd-local", "TPD Local (US)", "com.google.android.tts", "Google Speech Services", "en", "en-US", null, false, 400, true),
            SystemTtsVoiceInfo("en-us-x-tpc-local", "TPC Local (US)", "com.google.android.tts", "Google Speech Services", "en", "en-US", null, false, 400, true),
            SystemTtsVoiceInfo("samsung-en-us-male", "Samsung Male (US)", "com.samsung.SMT", "Samsung TTS", "en", "en-US", VoiceGender.MALE, false, 300, true),
            SystemTtsVoiceInfo("en-us-x-sfg-network", "SFG Network (US)", "com.google.android.tts", "Google Speech Services", "en", "en-US", null, true, 500, true)
        )
    }
}
