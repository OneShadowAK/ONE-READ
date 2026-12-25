package com.oneread

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.oneread.backup.BackupManager
import com.oneread.database.AspectRatioPreset
import com.oneread.database.BookFormat
import com.oneread.database.BookmarkRecord
import com.oneread.database.CollectionRecord
import com.oneread.database.DatabaseFactory
import com.oneread.database.NoteRecord
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.ReadingProgressRecord
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.RepeatConfigurationRecord
import com.oneread.database.RepeatMode
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.document.UnifiedDocumentEngine
import com.oneread.editor.DocumentEditorService
import com.oneread.editor.EditorCreateKind
import com.oneread.library.ImportResult
import com.oneread.library.LibraryService
import com.oneread.reader.ReadingEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

class SharedCoreTest {

    private fun testPaths(root: File) = object : StoragePaths {
        override val dataDir = root.absolutePath
        override val cacheDir = File(root, "cache").apply { mkdirs() }.absolutePath
        override val databasePath = File(root, "db.sqlite").absolutePath
        override val booksDir = File(root, "books").apply { mkdirs() }.absolutePath
        override val coversDir = File(root, "covers").apply { mkdirs() }.absolutePath
        override val defaultModelsDir = File(root, "models").apply { mkdirs() }.absolutePath
        override val audioCacheDir = File(root, "audio").apply { mkdirs() }.absolutePath
        override val backupsDir = File(root, "backups").apply { mkdirs() }.absolutePath
        override val fontsDir = File(root, "fonts").apply { mkdirs() }.absolutePath
        override fun ensureDirectories() {}
    }

    @Test
    fun `pagination slices paragraphs deterministically and supports two-page spreads`() {
        val paragraphs = (0 until 20).map { i ->
            ParagraphRecord(
                id = "p$i",
                bookId = "b1",
                chapterId = "c0",
                paragraphIndex = i,
                globalIndex = i,
                kind = ParagraphKind.BODY,
                text = "Paragraph $i has enough words to occupy multiple lines in a compact reading viewport for testing pagination."
            )
        }
        val settings = ReadingSettingsRecord(fontSizeSp = 20f, lineHeightMultiplier = 1.6f)
        val pages = ReadingEngine.paginate(paragraphs, viewportWidthDp = 420f, viewportHeightDp = 520f, settings = settings)
        assertTrue(pages.size > 2)
        assertEquals(20, pages.sumOf { it.paragraphs.size })

        val pageForP10 = ReadingEngine.findPageForParagraph(pages, 10)
        assertTrue(pages[pageForP10].paragraphs.any { it.paragraphIndex == 10 })

        val spreads = ReadingEngine.toSpreads(pages, twoPageMode = true)
        assertEquals((pages.size + 1) / 2, spreads.size)

        val ratio16x9 = ReadingEngine.resolveViewportDimensions(
            1200f, 800f, settings.copy(aspectRatioPreset = AspectRatioPreset.RATIO_9_16)
        )
        assertTrue(ratio16x9.widthDp < ratio16x9.heightDp)
    }

    @Test
    fun `library deletes entry without touching original external source file`() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("lib-test-").toFile()
        val externalDir = java.nio.file.Files.createTempDirectory("ext-src-").toFile()
        try {
            val sourceDoc = File(externalDir, "original.txt")
            sourceDoc.writeText("Important user book.\n\nSecond paragraph.", Charsets.UTF_8)

            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val lib = LibraryService(repo, testPaths(root), UnifiedDocumentEngine())

            val res = lib.importDocument(sourceDoc.absolutePath) as ImportResult.Imported
            assertFalse(res.wasDuplicate)
            assertTrue(File(res.book.localCopyPath!!).exists())

            lib.deleteLibraryEntry(res.book.id)
            assertTrue("Original user source file must NOT be deleted", sourceDoc.exists())
            assertEquals(0, repo.getAllBooks().size)
            driver.close()
        } finally {
            root.deleteRecursively()
            externalDir.deleteRecursively()
        }
    }

    @Test
    fun `orbackup exports and restores across clean database with and without documents`() = runBlocking {
        val sourceRoot = java.nio.file.Files.createTempDirectory("bk-src-").toFile()
        val targetRoot = java.nio.file.Files.createTempDirectory("bk-dst-").toFile()
        try {
            val docFile = File(sourceRoot, "sample.md")
            docFile.writeText("# Test Title\n\nSome bilingual पाठ content।", Charsets.UTF_8)

            val driver1 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver1)
            val repo1 = OneReadRepository(DatabaseFactory.createDatabase(driver1))
            val paths1 = testPaths(sourceRoot)
            val lib1 = LibraryService(repo1, paths1, UnifiedDocumentEngine())
            val imported = (lib1.importDocument(docFile.absolutePath) as ImportResult.Imported).book

            repo1.saveProgress(ReadingProgressRecord(imported.id, 0, 1, 0, progressFraction = 0.75f, updatedAt = 5000L))
            repo1.saveBookmark(BookmarkRecord("bm1", imported.id, 0, 1, 0, "Key spot", "Some bilingual", 5000L))
            repo1.saveNote(NoteRecord("n1", imported.id, 0, 1, "Some bilingual", "Great line", "AMBER", 5000L, 5000L))
            val col = CollectionRecord("col1", "Philosophy", "", 5000L)
            repo1.saveCollection(col)
            repo1.addBookToCollection(imported.id, col.id, 5000L)

            val backupMgr1 = BackupManager(repo1, paths1)
            val archiveWithDocs = File(sourceRoot, "with_docs.orbackup")
            val archiveMetaOnly = File(sourceRoot, "meta_only.orbackup")
            assertTrue(backupMgr1.exportBackup(archiveWithDocs.absolutePath, includeDocuments = true, includeModels = false, "Linux").isSuccess)
            assertTrue(backupMgr1.exportBackup(archiveMetaOnly.absolutePath, includeDocuments = false, includeModels = false, "Linux").isSuccess)

            // Restore metadata-only onto clean Android-like DB -> must report missing original file
            val driver2 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver2)
            val repo2 = OneReadRepository(DatabaseFactory.createDatabase(driver2))
            val paths2 = testPaths(targetRoot)
            val backupMgr2 = BackupManager(repo2, paths2)

            val previewMeta = backupMgr2.inspectBackup(archiveMetaOnly.absolutePath).getOrThrow()
            assertEquals(1, previewMeta.newBooks.size)
            assertEquals(1, previewMeta.booksNeedingOriginalFile.size)

            val restoreMeta = backupMgr2.restoreBackup(archiveMetaOnly.absolutePath).getOrThrow()
            assertEquals(1, restoreMeta.restoredBooksCount)
            assertEquals(1, restoreMeta.booksNeedingOriginalFile.size)
            assertTrue(repo2.getBookById(imported.id)!!.isMissingSource)
            assertEquals(0.75f, repo2.getProgressForBook(imported.id)!!.progressFraction)
            assertEquals(1, repo2.getAllBookmarks().size)
            assertEquals(1, repo2.getAllNotes().size)

            // Now restore archive WITH documents -> relinks missing source automatically
            val restoreDocs = backupMgr2.restoreBackup(archiveWithDocs.absolutePath).getOrThrow()
            assertEquals(1, restoreDocs.updatedDuplicatesCount)
            val relinked = repo2.getBookById(imported.id)!!
            assertFalse(relinked.isMissingSource)
            assertTrue(File(relinked.localCopyPath!!).exists())

            driver1.close()
            driver2.close()
        } finally {
            sourceRoot.deleteRecursively()
            targetRoot.deleteRecursively()
        }
    }

    @Test
    fun `document editor autosaves drafts splits merges chapters and saves preserving reading progress`() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("ed-test-").toFile()
        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val paths = testPaths(root)
            val editor = DocumentEditorService(repo, paths)

            // Create pasted text document & edit
            val bundle = editor.createDocument(
                kind = EditorCreateKind.PASTE_TEXT,
                pastedText = "Paragraph one.\n\nParagraph two.\n\nParagraph three.",
                titleHint = "Cultivation Draft"
            )
            assertEquals(1, bundle.chapters.size)

            // Save autosave draft snapshot & confirm recovery
            editor.saveDraftSnapshot(bundle.document, bundle.chapters, cursorChapterIndex = 0, cursorOffset = 0)
            val recovered = editor.loadDocument(bundle.document.id)!!
            assertTrue(recovered.recoverableDraft != null)

            // Split chapter cleanly into 2 chapters, move paragraph, merge back
            val split = editor.splitChapterAtOffset(bundle.chapters, 0, "Paragraph one.\n\n".length)
            assertEquals(2, split.size)
            val movedPara = editor.moveParagraphBetweenChapters(split, 1, 0, 0)
            assertTrue(movedPara[0].contentMarkdown.contains("Paragraph two."))

            // Save to Library and set reading progress
            val savedBook = editor.saveToLibrary(bundle.document, split)
            repo.saveProgress(
                ReadingProgressRecord(
                    bookId = savedBook.id,
                    chapterIndex = 1,
                    paragraphIndex = 0,
                    sentenceIndex = 0,
                    progressFraction = 0.8f,
                    updatedAt = 9000L
                )
            )

            // Reload edited doc & drop 2nd chapter, saving while clamping reading progress safely
            val reopened = editor.loadDocument(bundle.document.id)!!
            editor.saveToLibrary(reopened.document, reopened.chapters.dropLast(1))
            val clampedProgress = repo.getProgressForBook(savedBook.id)!!
            assertEquals(0, clampedProgress.chapterIndex)

            // Merge helper check
            val mergedBack = editor.mergeWithNextChapter(split, 0)
            assertEquals(1, mergedBack.size)

            driver.close()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `orbackup v2 exports and restores speech settings pronunciation rules and editor docs`() = runBlocking {
        val root1 = java.nio.file.Files.createTempDirectory("bk2-src-").toFile()
        val root2 = java.nio.file.Files.createTempDirectory("bk2-dst-").toFile()
        try {
            val d1 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(d1)
            val r1 = OneReadRepository(DatabaseFactory.createDatabase(d1))
            r1.saveSpeechSettings(SpeechSettingsRecord(sentencePauseMs = 360, shakeGestureToggle = true))
            r1.saveRepeatConfiguration(RepeatConfigurationRecord(repeatMode = RepeatMode.CURRENT_DOCUMENT, documentRepeatCount = 3))
            r1.savePronunciationDictionary(
                PronunciationDictionaryRecord(
                    id = "dict-1",
                    name = "Wuxia Dict",
                    scope = PronunciationScope.GLOBAL,
                    isEnabled = true,
                    createdAt = 100L,
                    updatedAt = 100L
                )
            )
            r1.savePronunciationEntry(
                PronunciationEntryRecord(
                    id = "pe-1",
                    dictionaryId = "dict-1",
                    originalText = "Qin Ming",
                    spokenPronunciation = "Chin Ming",
                    language = "en",
                    scope = PronunciationScope.GLOBAL,
                    matchMode = PronunciationMatchMode.WHOLE_WORD,
                    createdAt = 100L,
                    updatedAt = 100L
                )
            )
            val editor1 = DocumentEditorService(r1, testPaths(root1))
            editor1.createDocument(EditorCreateKind.NEW_ARTICLE, titleHint = "Portable Essay")

            val archive = File(root1, "v2_export.orbackup")
            val bm1 = BackupManager(r1, testPaths(root1))
            assertTrue(bm1.exportBackup(archive.absolutePath, includeDocuments = true, includeModels = false, "Linux").isSuccess)

            val d2 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(d2)
            val r2 = OneReadRepository(DatabaseFactory.createDatabase(d2))
            val bm2 = BackupManager(r2, testPaths(root2))
            val preview = bm2.inspectBackup(archive.absolutePath).getOrThrow()
            assertEquals(1, preview.manifest.pronunciationEntries.size)
            assertEquals(1, preview.manifest.editorDocuments.size)

            bm2.restoreBackup(archive.absolutePath, restoreSettings = true, restoreVoiceProfiles = true).getOrThrow()
            assertEquals(360, r2.getSpeechSettings().sentencePauseMs)
            assertTrue(r2.getSpeechSettings().shakeGestureToggle)
            assertEquals(RepeatMode.CURRENT_DOCUMENT, r2.getRepeatConfiguration().repeatMode)
            assertEquals("Chin Ming", r2.getAllPronunciationEntries().first().spokenPronunciation)
            assertEquals("Portable Essay", r2.getAllEditorDocuments().first().title)

            d1.close()
            d2.close()
        } finally {
            root1.deleteRecursively()
            root2.deleteRecursively()
        }
    }

    @Test
    fun `orbackup v3 restores book voice preferences and html nav and ad filters strip boilerplate`() = runBlocking {
        val root1 = java.nio.file.Files.createTempDirectory("bk3-src-").toFile()
        val root2 = java.nio.file.Files.createTempDirectory("bk3-dst-").toFile()
        try {
            val d1 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(d1)
            val r1 = OneReadRepository(DatabaseFactory.createDatabase(d1))

            val htmlFile = File(root1, "article.html")
            htmlFile.writeText(
                """
                <html><body>
                  <nav>Menu | Home | Next</nav>
                  <div class="advertisement">Buy Now</div>
                  <article>
                    <h1>Chapter One</h1>
                    <p>Qin Ming stepped onto the marble terrace.</p>
                  </article>
                </body></html>
                """.trimIndent(),
                Charsets.UTF_8
            )
            val lib1 = LibraryService(r1, testPaths(root1), UnifiedDocumentEngine())
            val imported = lib1.importDocument(htmlFile.absolutePath) as ImportResult.Imported
            val loadedParagraphs = r1.getParagraphsForChapter("${imported.book.id}_ch_0")
            assertFalse(loadedParagraphs.any { it.text.contains("Buy Now") || it.text.contains("Menu |") })
            assertTrue(loadedParagraphs.any { it.text.contains("Qin Ming stepped") })

            r1.saveSettings(ReadingSettingsRecord(upcomingParagraphCount = 4, lowMemoryMode = true, modelDownloadConcurrency = 2))
            r1.saveBookVoicePreference(
                com.oneread.database.BookVoicePreferenceRecord(
                    bookId = imported.book.id,
                    modelId = "kokoro-int8-en-v0_19",
                    speakerId = 7,
                    language = "en",
                    updatedAt = 999L
                )
            )
            val archive = File(root1, "v3_export.orbackup")
            val bm1 = BackupManager(r1, testPaths(root1))
            assertTrue(bm1.exportBackup(archive.absolutePath, includeDocuments = true, includeModels = false, "Windows").isSuccess)

            val d2 = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(d2)
            val r2 = OneReadRepository(DatabaseFactory.createDatabase(d2))
            val bm2 = BackupManager(r2, testPaths(root2))
            val summary = bm2.restoreBackup(archive.absolutePath, restoreSettings = true, restoreVoiceProfiles = true).getOrThrow()
            assertEquals(1, summary.restoredBooksCount)
            assertEquals(4, r2.getSettings().upcomingParagraphCount)
            assertTrue(r2.getSettings().lowMemoryMode)
            val pref2 = r2.getBookVoicePreference(imported.book.id)!!
            assertEquals("kokoro-int8-en-v0_19", pref2.modelId)
            assertEquals(7, pref2.speakerId)

            d1.close()
            d2.close()
        } finally {
            root1.deleteRecursively()
            root2.deleteRecursively()
        }
    }
}
