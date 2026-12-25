package com.oneread.database

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

class OneReadRepositoryTest {

    private fun createInMemoryRepo(): Pair<JdbcSqliteDriver, OneReadRepository> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply {
            put("foreign_keys", "true")
        })
        OneReadDatabase.Schema.create(driver)
        val db = DatabaseFactory.createDatabase(driver)
        return driver to OneReadRepository(db)
    }

    @Test
    fun `persists book chapters paragraphs and progress across reopen`() = runBlocking {
        val tempDb = File.createTempFile("oneread-test-", ".db")
        tempDb.delete()
        try {
            val factory = DatabaseDriverFactory()
            val driver1 = factory.createDriver(tempDb.absolutePath)
            val repo1 = OneReadRepository(DatabaseFactory.createDatabase(driver1))

            val book = BookRecord(
                id = "book-1",
                contentHash = "hash-abc",
                title = "Gitanjali",
                author = "Rabindranath Tagore",
                language = "hi",
                format = BookFormat.EPUB,
                totalChapters = 1,
                totalParagraphs = 2,
                totalWords = 12,
                addedAt = 1000L
            )
            val chapter = ChapterRecord(
                id = "ch-1",
                bookId = "book-1",
                chapterIndex = 0,
                title = "Chapter 1",
                paragraphCount = 2,
                wordCount = 12,
                isLoaded = true
            )
            val paragraphs = listOf(
                ParagraphRecord("p-1", "book-1", "ch-1", 0, 0, ParagraphKind.HEADING_1, "गीतांजलि"),
                ParagraphRecord("p-2", "book-1", "ch-1", 1, 1, ParagraphKind.BODY, "प्रथम अध्याय का पाठ।")
            )
            repo1.saveBookWithChapters(book, listOf(chapter), mapOf("ch-1" to paragraphs))
            repo1.saveProgress(
                ReadingProgressRecord(
                    bookId = "book-1",
                    chapterIndex = 0,
                    paragraphIndex = 1,
                    sentenceIndex = 0,
                    progressFraction = 0.5f,
                    readingMode = ReadingMode.PAGINATED,
                    updatedAt = 2000L
                )
            )
            repo1.saveSettings(ReadingSettingsRecord(fontSizeSp = 22f, defaultLanguage = "hi", updatedAt = 2000L))
            driver1.close()

            val driver2 = factory.createDriver(tempDb.absolutePath)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(driver2))
            val loadedBook = repo2.getBookById("book-1")
            assertNotNull(loadedBook)
            assertEquals("Gitanjali", loadedBook?.title)
            val loadedParagraphs = repo2.getParagraphsForChapter("ch-1")
            assertEquals(2, loadedParagraphs.size)
            assertEquals("गीतांजलि", loadedParagraphs[0].text)
            val progress = repo2.getProgressForBook("book-1")
            assertEquals(1, progress?.paragraphIndex)
            assertEquals(ReadingMode.PAGINATED, progress?.readingMode)
            val settings = repo2.getSettings()
            assertEquals(22f, settings.fontSizeSp)
            assertEquals("hi", settings.defaultLanguage)
            driver2.close()
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun `cascade deletes chapters bookmarks notes when book deleted`() = runBlocking {
        val (driver, repo) = createInMemoryRepo()
        val book = BookRecord(
            id = "b-del",
            contentHash = "h-del",
            title = "Temp",
            format = BookFormat.TXT,
            addedAt = 1L
        )
        repo.saveBookWithChapters(
            book,
            listOf(ChapterRecord("c-del", "b-del", 0, "Ch1")),
            emptyMap()
        )
        repo.saveBookmark(BookmarkRecord("bm-1", "b-del", 0, 0, 0, "Spot", "Hello", 10L))
        repo.saveNote(NoteRecord("n-1", "b-del", 0, 0, "Hello", "My note", "DEFAULT", 10L, 10L))

        repo.deleteBookEntry("b-del")
        assertNull(repo.getBookById("b-del"))
        assertTrue(repo.getChaptersForBook("b-del").isEmpty())
        assertTrue(repo.getAllBookmarks().isEmpty())
        assertTrue(repo.getAllNotes().isEmpty())
        driver.close()
    }

    @Test
    fun `migrates v1 sqlite database to v2 preserving existing data and supporting new tables`() = runBlocking {
        val tempDb = File.createTempFile("oneread-v1-mig-", ".db")
        tempDb.delete()
        try {
            // 1. Create authentic v1 schema database with PRAGMA user_version = 0 (like initial v1 install)
            val v1Driver = JdbcSqliteDriver("jdbc:sqlite:${tempDb.absolutePath}", Properties())
            v1Driver.execute(null, "CREATE TABLE Book (id TEXT NOT NULL PRIMARY KEY, content_hash TEXT NOT NULL, title TEXT NOT NULL, author TEXT, language TEXT NOT NULL DEFAULT 'en', format TEXT NOT NULL, source_uri TEXT, local_copy_path TEXT, cover_path TEXT, total_chapters INTEGER NOT NULL DEFAULT 0, total_paragraphs INTEGER NOT NULL DEFAULT 0, total_words INTEGER NOT NULL DEFAULT 0, reading_time_seconds INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL, last_opened_at INTEGER, is_favorite INTEGER NOT NULL DEFAULT 0, is_missing_source INTEGER NOT NULL DEFAULT 0)", 0)
            v1Driver.execute(null, "CREATE TABLE ModelRegistry (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, engine_type TEXT NOT NULL, language TEXT NOT NULL, gender TEXT NOT NULL, speaker_name TEXT NOT NULL, speaker_id INTEGER NOT NULL DEFAULT 0, size_bytes INTEGER NOT NULL, sha256 TEXT, download_url TEXT NOT NULL, license_id TEXT NOT NULL, license_url TEXT NOT NULL, install_status TEXT NOT NULL DEFAULT 'NOT_INSTALLED', downloaded_bytes INTEGER NOT NULL DEFAULT 0, install_dir TEXT, error_message TEXT, verified_at INTEGER)", 0)
            v1Driver.execute(null, "CREATE TABLE ReadingSettings (id TEXT NOT NULL PRIMARY KEY, theme_mode TEXT NOT NULL DEFAULT 'DARK', reading_mode TEXT NOT NULL DEFAULT 'CONTINUOUS', aspect_ratio_preset TEXT NOT NULL DEFAULT 'CUSTOM', two_page_desktop INTEGER NOT NULL DEFAULT 1, font_family TEXT NOT NULL DEFAULT 'SERIF', font_size_sp REAL NOT NULL DEFAULT 19.0, font_weight INTEGER NOT NULL DEFAULT 400, line_height_multiplier REAL NOT NULL DEFAULT 1.6, paragraph_spacing_dp REAL NOT NULL DEFAULT 14.0, letter_spacing_sp REAL NOT NULL DEFAULT 0.0, text_alignment TEXT NOT NULL DEFAULT 'START', first_line_indent_dp REAL NOT NULL DEFAULT 0.0, reader_bg_color INTEGER NOT NULL DEFAULT 0, reader_text_color INTEGER NOT NULL DEFAULT 0, reading_width_dp INTEGER NOT NULL DEFAULT 720, horizontal_margin_dp INTEGER NOT NULL DEFAULT 24, vertical_margin_dp INTEGER NOT NULL DEFAULT 24, keep_screen_awake INTEGER NOT NULL DEFAULT 1, auto_scroll_enabled INTEGER NOT NULL DEFAULT 0, auto_scroll_speed REAL NOT NULL DEFAULT 1.0, fullscreen_mode INTEGER NOT NULL DEFAULT 0, library_view_mode TEXT NOT NULL DEFAULT 'GRID', default_narrator_id TEXT NOT NULL DEFAULT 'female', default_language TEXT NOT NULL DEFAULT 'en', default_speech_speed REAL NOT NULL DEFAULT 1.0, sleep_timer_default_minutes INTEGER NOT NULL DEFAULT 30, auto_next_chapter INTEGER NOT NULL DEFAULT 1, tts_threads INTEGER NOT NULL DEFAULT 2, unload_unused_models INTEGER NOT NULL DEFAULT 1, max_audio_cache_mb INTEGER NOT NULL DEFAULT 64, custom_model_dir TEXT, updated_at INTEGER NOT NULL)", 0)
            v1Driver.execute(null, "INSERT INTO Book(id, content_hash, title, format, added_at) VALUES ('v1-book', 'v1-hash', 'Legacy Book', 'EPUB', 100)", 0)
            v1Driver.execute(null, "INSERT INTO ReadingSettings(id, theme_mode, updated_at) VALUES ('default', 'SEPIA', 100)", 0)
            v1Driver.close()

            // 2. Open with v2 DatabaseDriverFactory -> must run 1.sqm migration automatically
            val factory = DatabaseDriverFactory()
            val v2Driver = factory.createDriver(tempDb.absolutePath)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(v2Driver))

            assertEquals("Legacy Book", repo.getBookById("v1-book")?.title)
            assertEquals(ThemeMode.SEPIA, repo.getSettings().themeMode)

            // 3. Persist v2 + v3 dual-layer highlight entities
            repo.saveSpeechSettings(
                SpeechSettingsRecord(
                    sentencePauseMs = 260,
                    paragraphPauseMs = 600,
                    speechPitch = 1.08f,
                    highlightSentenceEnabled = true,
                    highlightSpokenWords = true,
                    highlightNextSentenceInAdvance = true,
                    sentenceHighlightColor = 0xFFE6B570,
                    wordHighlightColor = 0xFF8AB4B2,
                    sentenceHighlightOpacity = 0.25f,
                    wordHighlightOpacity = 0.55f,
                    highlightCornerRadiusDp = 10f,
                    highlightTextContrast = 0.9f,
                    highlightAnimationEnabled = false,
                    updatedAt = 500L
                )
            )
            repo.saveRepeatConfiguration(RepeatConfigurationRecord(repeatMode = RepeatMode.CURRENT_CHAPTER, sentenceRepeatCount = 3, updatedAt = 500L))
            repo.saveSleepTimerConfiguration(SleepTimerConfigurationRecord(enabled = true, durationMinutes = 45, updatedAt = 500L))
            repo.saveVoiceFavorite(VoiceFavoriteRecord("fav-1", "vits-piper-en_US-lessac-medium-int8", 0, "en", "Lessac", "Favorite", 500L))

            val dict = PronunciationDictionaryRecord("dict-1", "Cultivation Terms", "Pinyin overrides", PronunciationScope.GLOBAL, null, true, 500L, 500L)
            repo.savePronunciationDictionary(dict)
            repo.savePronunciationEntry(PronunciationEntryRecord("pe-1", dict.id, "Qin Ming", "Chin Ming", "en", null, PronunciationScope.GLOBAL, null, PronunciationMatchMode.PHRASE, false, 100, true, 500L, 500L))

            val edDoc = EditorDocumentRecord("ed-1", "My Novel", "Author", "en", null, "ec-1", 500L, 500L)
            val edCh = EditorChapterRecord("ec-1", "ed-1", 0, "Chapter 1", "Qin Ming entered the hall.", 5, 26, 500L)
            repo.saveEditorDocumentWithChapters(edDoc, listOf(edCh))
            repo.saveTextDraft(TextDraftRecord("dr-1", "ed-1", "My Novel", "Author", "{}", 0, 10, true, 500L))
            v2Driver.close()

            // 4. Reopen and verify persistence
            val reopenDriver = factory.createDriver(tempDb.absolutePath)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(reopenDriver))
            assertEquals(260, repo2.getSpeechSettings().sentencePauseMs)
            assertEquals(1.08f, repo2.getSpeechSettings().speechPitch)
            assertEquals(0xFFE6B570L, repo2.getSpeechSettings().sentenceHighlightColor)
            assertEquals(0xFF8AB4B2L, repo2.getSpeechSettings().wordHighlightColor)
            assertEquals(10f, repo2.getSpeechSettings().highlightCornerRadiusDp)
            assertTrue(repo2.getSpeechSettings().highlightNextSentenceInAdvance)
            assertEquals(RepeatMode.CURRENT_CHAPTER, repo2.getRepeatConfiguration().repeatMode)
            assertEquals(45, repo2.getSleepTimerConfiguration().durationMinutes)
            assertEquals(1, repo2.getAllVoiceFavorites().size)
            assertEquals("Chin Ming", repo2.getAllPronunciationEntries().first().spokenPronunciation)
            assertEquals("My Novel", repo2.getEditorDocumentById("ed-1")?.title)
            assertEquals("Qin Ming entered the hall.", repo2.getEditorChapters("ed-1").first().contentMarkdown)
            assertEquals(10, repo2.getLatestDraftForDocument("ed-1")?.cursorOffset)
            reopenDriver.close()
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun `migrates v3 sqlite database to v4 adding pre-synthesis settings and per-book voice preference`() = runBlocking {
        val tempDb = File.createTempFile("oneread-v3-mig-", ".db")
        tempDb.delete()
        try {
            val v3Driver = JdbcSqliteDriver("jdbc:sqlite:${tempDb.absolutePath}", Properties())
            v3Driver.execute(null, "CREATE TABLE Book (id TEXT NOT NULL PRIMARY KEY, content_hash TEXT NOT NULL, title TEXT NOT NULL, author TEXT, language TEXT NOT NULL DEFAULT 'en', format TEXT NOT NULL, source_uri TEXT, local_copy_path TEXT, cover_path TEXT, total_chapters INTEGER NOT NULL DEFAULT 0, total_paragraphs INTEGER NOT NULL DEFAULT 0, total_words INTEGER NOT NULL DEFAULT 0, reading_time_seconds INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL, last_opened_at INTEGER, is_favorite INTEGER NOT NULL DEFAULT 0, is_missing_source INTEGER NOT NULL DEFAULT 0)", 0)
            v3Driver.execute(null, "CREATE TABLE ReadingSettings (id TEXT NOT NULL PRIMARY KEY, theme_mode TEXT NOT NULL DEFAULT 'DARK', reading_mode TEXT NOT NULL DEFAULT 'CONTINUOUS', aspect_ratio_preset TEXT NOT NULL DEFAULT 'CUSTOM', two_page_desktop INTEGER NOT NULL DEFAULT 1, font_family TEXT NOT NULL DEFAULT 'SERIF', font_size_sp REAL NOT NULL DEFAULT 19.0, font_weight INTEGER NOT NULL DEFAULT 400, line_height_multiplier REAL NOT NULL DEFAULT 1.6, paragraph_spacing_dp REAL NOT NULL DEFAULT 14.0, letter_spacing_sp REAL NOT NULL DEFAULT 0.0, text_alignment TEXT NOT NULL DEFAULT 'START', first_line_indent_dp REAL NOT NULL DEFAULT 0.0, reader_bg_color INTEGER NOT NULL DEFAULT 0, reader_text_color INTEGER NOT NULL DEFAULT 0, reading_width_dp INTEGER NOT NULL DEFAULT 720, horizontal_margin_dp INTEGER NOT NULL DEFAULT 24, vertical_margin_dp INTEGER NOT NULL DEFAULT 24, keep_screen_awake INTEGER NOT NULL DEFAULT 1, auto_scroll_enabled INTEGER NOT NULL DEFAULT 0, auto_scroll_speed REAL NOT NULL DEFAULT 1.0, fullscreen_mode INTEGER NOT NULL DEFAULT 0, library_view_mode TEXT NOT NULL DEFAULT 'GRID', default_narrator_id TEXT NOT NULL DEFAULT 'female', default_language TEXT NOT NULL DEFAULT 'en', default_speech_speed REAL NOT NULL DEFAULT 1.0, sleep_timer_default_minutes INTEGER NOT NULL DEFAULT 30, auto_next_chapter INTEGER NOT NULL DEFAULT 1, tts_threads INTEGER NOT NULL DEFAULT 2, unload_unused_models INTEGER NOT NULL DEFAULT 1, max_audio_cache_mb INTEGER NOT NULL DEFAULT 64, custom_model_dir TEXT, updated_at INTEGER NOT NULL, reader_accent_color INTEGER NOT NULL DEFAULT 0, sentence_centering INTEGER NOT NULL DEFAULT 0, simple_controls INTEGER NOT NULL DEFAULT 0, media_style_notification INTEGER NOT NULL DEFAULT 1, custom_font_path TEXT, bold_reading_mode INTEGER NOT NULL DEFAULT 0, hyphenation_enabled INTEGER NOT NULL DEFAULT 0, preserve_original_styles INTEGER NOT NULL DEFAULT 1)", 0)
            v3Driver.execute(null, "CREATE TABLE SpeechSettings (id TEXT NOT NULL PRIMARY KEY, highlight_sentence_enabled INTEGER NOT NULL DEFAULT 1, sentence_pause_ms INTEGER NOT NULL DEFAULT 180, paragraph_pause_ms INTEGER NOT NULL DEFAULT 420, chapter_pause_ms INTEGER NOT NULL DEFAULT 900)", 0)
            v3Driver.execute(null, "CREATE TABLE ModelRegistry (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, engine_type TEXT NOT NULL, language TEXT NOT NULL, gender TEXT NOT NULL, speaker_name TEXT NOT NULL, speaker_id INTEGER NOT NULL DEFAULT 0, size_bytes INTEGER NOT NULL, sha256 TEXT, download_url TEXT NOT NULL, license_id TEXT NOT NULL, license_url TEXT NOT NULL, install_status TEXT NOT NULL DEFAULT 'NOT_INSTALLED', downloaded_bytes INTEGER NOT NULL DEFAULT 0, install_dir TEXT, error_message TEXT, verified_at INTEGER)", 0)
            v3Driver.execute(null, "INSERT INTO Book(id, content_hash, title, format, added_at) VALUES ('v3-book', 'v3-hash', 'Existing Book', 'TXT', 100)", 0)
            v3Driver.execute(null, "INSERT INTO ReadingSettings(id, theme_mode, updated_at) VALUES ('default', 'AZURE', 100)", 0)
            v3Driver.close()

            val factory = DatabaseDriverFactory()
            val v4Driver = factory.createDriver(tempDb.absolutePath)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(v4Driver))

            val settings = repo.getSettings()
            assertEquals(ThemeMode.AZURE, settings.themeMode)
            assertTrue(settings.preloadNextParagraph)
            assertEquals(2, settings.upcomingParagraphCount)
            assertEquals(1, settings.modelDownloadConcurrency)

            repo.saveSettings(settings.copy(upcomingParagraphCount = 4, lowMemoryMode = true, modelDownloadConcurrency = 2, showExperimentalModels = true))
            repo.saveBookVoicePreference(BookVoicePreferenceRecord("v3-book", "kokoro-int8-en-v0_19", 5, "en", 1234L))
            v4Driver.close()

            val reopened = factory.createDriver(tempDb.absolutePath)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(reopened))
            val s2 = repo2.getSettings()
            assertEquals(4, s2.upcomingParagraphCount)
            assertTrue(s2.lowMemoryMode)
            assertEquals(2, s2.modelDownloadConcurrency)
            assertTrue(s2.showExperimentalModels)
            val pref = repo2.getBookVoicePreference("v3-book")
            assertEquals("kokoro-int8-en-v0_19", pref?.modelId)
            assertEquals(5, pref?.speakerId)
            reopened.close()
        } finally {
            tempDb.delete()
        }
    }

    @Test
    fun `migrates v6 sqlite database to v7 adding auto-update preferences`() = runBlocking {
        val tempDb = File.createTempFile("oneread-v6-mig-", ".db")
        tempDb.delete()
        try {
            val v6Driver = JdbcSqliteDriver("jdbc:sqlite:${tempDb.absolutePath}", Properties())
            v6Driver.execute(null, "CREATE TABLE Book (id TEXT NOT NULL PRIMARY KEY, content_hash TEXT NOT NULL, title TEXT NOT NULL, author TEXT, language TEXT NOT NULL DEFAULT 'en', format TEXT NOT NULL, source_uri TEXT, local_copy_path TEXT, cover_path TEXT, total_chapters INTEGER NOT NULL DEFAULT 0, total_paragraphs INTEGER NOT NULL DEFAULT 0, total_words INTEGER NOT NULL DEFAULT 0, reading_time_seconds INTEGER NOT NULL DEFAULT 0, added_at INTEGER NOT NULL, last_opened_at INTEGER, is_favorite INTEGER NOT NULL DEFAULT 0, is_missing_source INTEGER NOT NULL DEFAULT 0)", 0)
            v6Driver.execute(null, "CREATE TABLE ReadingSettings (id TEXT NOT NULL PRIMARY KEY, theme_mode TEXT NOT NULL DEFAULT 'DARK', reading_mode TEXT NOT NULL DEFAULT 'CONTINUOUS', aspect_ratio_preset TEXT NOT NULL DEFAULT 'CUSTOM', two_page_desktop INTEGER NOT NULL DEFAULT 1, font_family TEXT NOT NULL DEFAULT 'SERIF', font_size_sp REAL NOT NULL DEFAULT 19.0, font_weight INTEGER NOT NULL DEFAULT 400, line_height_multiplier REAL NOT NULL DEFAULT 1.6, paragraph_spacing_dp REAL NOT NULL DEFAULT 14.0, letter_spacing_sp REAL NOT NULL DEFAULT 0.0, text_alignment TEXT NOT NULL DEFAULT 'START', first_line_indent_dp REAL NOT NULL DEFAULT 0.0, reader_bg_color INTEGER NOT NULL DEFAULT 0, reader_text_color INTEGER NOT NULL DEFAULT 0, reading_width_dp INTEGER NOT NULL DEFAULT 720, horizontal_margin_dp INTEGER NOT NULL DEFAULT 24, vertical_margin_dp INTEGER NOT NULL DEFAULT 24, keep_screen_awake INTEGER NOT NULL DEFAULT 1, auto_scroll_enabled INTEGER NOT NULL DEFAULT 0, auto_scroll_speed REAL NOT NULL DEFAULT 1.0, fullscreen_mode INTEGER NOT NULL DEFAULT 0, library_view_mode TEXT NOT NULL DEFAULT 'GRID', default_narrator_id TEXT NOT NULL DEFAULT 'female', default_language TEXT NOT NULL DEFAULT 'en', default_speech_speed REAL NOT NULL DEFAULT 1.0, sleep_timer_default_minutes INTEGER NOT NULL DEFAULT 30, auto_next_chapter INTEGER NOT NULL DEFAULT 1, tts_threads INTEGER NOT NULL DEFAULT 2, unload_unused_models INTEGER NOT NULL DEFAULT 1, max_audio_cache_mb INTEGER NOT NULL DEFAULT 64, custom_model_dir TEXT, updated_at INTEGER NOT NULL, reader_accent_color INTEGER NOT NULL DEFAULT 0, sentence_centering INTEGER NOT NULL DEFAULT 0, simple_controls INTEGER NOT NULL DEFAULT 0, media_style_notification INTEGER NOT NULL DEFAULT 1, custom_font_path TEXT, bold_reading_mode INTEGER NOT NULL DEFAULT 0, hyphenation_enabled INTEGER NOT NULL DEFAULT 0, preserve_original_styles INTEGER NOT NULL DEFAULT 1, preload_next_sentence INTEGER NOT NULL DEFAULT 1, preload_next_paragraph INTEGER NOT NULL DEFAULT 1, upcoming_paragraph_count INTEGER NOT NULL DEFAULT 2, low_memory_mode INTEGER NOT NULL DEFAULT 0, background_synthesis_enabled INTEGER NOT NULL DEFAULT 1, model_download_concurrency INTEGER NOT NULL DEFAULT 1, show_experimental_models INTEGER NOT NULL DEFAULT 0)", 0)
            v6Driver.execute(null, "CREATE TABLE SpeechSettings (id TEXT NOT NULL PRIMARY KEY, speech_provider TEXT NOT NULL DEFAULT 'SHERPA_ONNX', continuous_narration_mode INTEGER NOT NULL DEFAULT 1, highlight_sentence_enabled INTEGER NOT NULL DEFAULT 1)", 0)
            v6Driver.execute(null, "INSERT INTO Book(id, content_hash, title, format, added_at) VALUES ('v6-book', 'v6-hash', 'Preserved Novel', 'EPUB', 100)", 0)
            v6Driver.execute(null, "INSERT INTO ReadingSettings(id, theme_mode, updated_at) VALUES ('default', 'SAGE', 100)", 0)
            v6Driver.execute(null, "PRAGMA user_version = 6", 0)
            v6Driver.close()

            val factory = DatabaseDriverFactory()
            val v7Driver = factory.createDriver(tempDb.absolutePath)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(v7Driver))

            assertEquals("Preserved Novel", repo.getBookById("v6-book")?.title)
            val s = repo.getSettings()
            assertEquals(ThemeMode.SAGE, s.themeMode)
            assertTrue(s.autoCheckUpdates)
            assertEquals("STABLE", s.updateChannel)
            assertNull(s.dismissedUpdateVersion)
            assertEquals(0L, s.lastUpdateCheckMs)

            repo.saveSettings(
                s.copy(
                    autoCheckUpdates = false,
                    updateChannel = "BETA",
                    dismissedUpdateVersion = "1.0.1",
                    lastUpdateCheckMs = 9999L
                )
            )
            v7Driver.close()

            val reopened = factory.createDriver(tempDb.absolutePath)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(reopened))
            val s2 = repo2.getSettings()
            assertEquals(false, s2.autoCheckUpdates)
            assertEquals("BETA", s2.updateChannel)
            assertEquals("1.0.1", s2.dismissedUpdateVersion)
            assertEquals(9999L, s2.lastUpdateCheckMs)
            reopened.close()
        } finally {
            tempDb.delete()
        }
    }
}
