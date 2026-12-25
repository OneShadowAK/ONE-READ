package com.oneread.library

import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.ChapterRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphRecord
import com.oneread.database.StoragePaths
import com.oneread.document.FormatDetector
import com.oneread.document.ParsedDocument
import com.oneread.document.UnifiedDocumentEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

sealed class ImportResult {
    data class Imported(val book: BookRecord, val wasDuplicate: Boolean = false) : ImportResult()
    data class Relinked(val book: BookRecord) : ImportResult()
}

class LibraryService(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths,
    private val documentEngine: UnifiedDocumentEngine
) {
    suspend fun importDocument(
        localPath: String,
        sourceUri: String? = null,
        titleHint: String? = null,
        mimeType: String? = null
    ): ImportResult = withContext(Dispatchers.IO) {
        storagePaths.ensureDirectories()
        val speechSettings = repository.getSpeechSettings()
        val sourceFile = File(localPath)
        val format = FormatDetector.detectFromPath(titleHint ?: sourceFile.name, mimeType)
        val parsed = documentEngine.parseFile(
            filePath = localPath,
            formatHint = format,
            titleHint = titleHint,
            ignoreUnwantedHtml = speechSettings.ignoreUnwantedHtml,
            ignoreNavAndAds = speechSettings.ignoreNavAndAds
        )

        val existing = repository.getBookByHash(parsed.contentHash)
        if (existing != null) {
            val ext = sourceFile.extension.ifBlank { format.name.lowercase() }
            val managedCopy = copyIntoBooksDir(sourceFile, existing.id, ext)
            if (existing.isMissingSource || existing.localCopyPath == null || !File(existing.localCopyPath!!).exists()) {
                repository.updateBookSourcePaths(
                    bookId = existing.id,
                    sourceUri = sourceUri ?: existing.sourceUri,
                    localCopyPath = managedCopy.absolutePath,
                    isMissingSource = false
                )
                // Also ensure chapters are present if missing
                if (repository.getChaptersForBook(existing.id).isEmpty()) {
                    persistParsedChapters(existing.id, parsed)
                }
                val updated = repository.getBookById(existing.id) ?: existing
                return@withContext ImportResult.Relinked(updated)
            }
            return@withContext ImportResult.Imported(existing, wasDuplicate = true)
        }

        val bookId = parsed.id
        val ext = sourceFile.extension.ifBlank { format.name.lowercase() }
        val managedCopy = copyIntoBooksDir(sourceFile, bookId, ext)
        val coverPath = saveCoverIfPresent(bookId, parsed)
        val now = System.currentTimeMillis()

        val book = BookRecord(
            id = bookId,
            contentHash = parsed.contentHash,
            title = parsed.title,
            author = parsed.author,
            language = parsed.language,
            format = parsed.format,
            sourceUri = sourceUri ?: localPath,
            localCopyPath = managedCopy.absolutePath,
            coverPath = coverPath,
            totalChapters = parsed.chapters.size,
            totalParagraphs = parsed.totalParagraphs,
            totalWords = parsed.totalWords,
            readingTimeSeconds = 0L,
            addedAt = now,
            lastOpenedAt = null,
            isFavorite = false,
            isMissingSource = false
        )

        persistBookAndParsedContent(book, parsed)
        ImportResult.Imported(book, wasDuplicate = false)
    }

    suspend fun importClipboard(rawText: String, titleHint: String? = null): ImportResult =
        withContext(Dispatchers.IO) {
            storagePaths.ensureDirectories()
            val parsed = documentEngine.parseClipboardText(rawText, titleHint)
            val existing = repository.getBookByHash(parsed.contentHash)
            if (existing != null) {
                return@withContext ImportResult.Imported(existing, wasDuplicate = true)
            }

            val bookId = parsed.id
            val localTxt = File(storagePaths.booksDir, "$bookId.txt")
            localTxt.writeText(rawText, Charsets.UTF_8)

            val now = System.currentTimeMillis()
            val book = BookRecord(
                id = bookId,
                contentHash = parsed.contentHash,
                title = parsed.title,
                author = null,
                language = parsed.language,
                format = BookFormat.CLIPBOARD,
                sourceUri = null,
                localCopyPath = localTxt.absolutePath,
                coverPath = null,
                totalChapters = parsed.chapters.size,
                totalParagraphs = parsed.totalParagraphs,
                totalWords = parsed.totalWords,
                addedAt = now
            )

            persistBookAndParsedContent(book, parsed)
            ImportResult.Imported(book, wasDuplicate = false)
        }

    suspend fun loadChapterParagraphs(
        book: BookRecord,
        chapter: ChapterRecord
    ): List<ParagraphRecord> = withContext(Dispatchers.IO) {
        val existing = repository.getParagraphsForChapter(chapter.id)
        if (chapter.isLoaded && existing.isNotEmpty()) {
            return@withContext existing
        }

        val ref = chapter.sourceRef
        val sourcePath = book.localCopyPath?.takeIf { File(it).exists() }
            ?: book.sourceUri?.takeIf { File(it).exists() }

        if (ref != null && sourcePath != null) {
            val parsedList = documentEngine.loadChapterParagraphs(sourcePath, book.format, ref)
            if (parsedList.isNotEmpty()) {
                val baseGlobal = chapter.chapterIndex * 10_000
                val records = parsedList.mapIndexed { idx, p ->
                    ParagraphRecord(
                        id = "${chapter.id}_$idx",
                        bookId = book.id,
                        chapterId = chapter.id,
                        paragraphIndex = idx,
                        globalIndex = baseGlobal + idx,
                        kind = p.kind,
                        text = p.text,
                        pageNumber = p.pageNumber
                    )
                }
                repository.storeChapterParagraphs(chapter.id, records)
                return@withContext records
            }
        }
        existing
    }

    /**
     * Deletes the library entry and app-managed copies ONLY. Never deletes the user's original external file.
     */
    suspend fun deleteLibraryEntry(bookId: String) = withContext(Dispatchers.IO) {
        val book = repository.getBookById(bookId)
        if (book != null) {
            book.localCopyPath?.let { path ->
                val f = File(path)
                val booksRoot = File(storagePaths.booksDir).canonicalPath
                if (f.exists() && f.canonicalPath.startsWith(booksRoot)) {
                    f.delete()
                }
            }
            book.coverPath?.let { path ->
                val f = File(path)
                val coversRoot = File(storagePaths.coversDir).canonicalPath
                if (f.exists() && f.canonicalPath.startsWith(coversRoot)) {
                    f.delete()
                }
            }
        }
        repository.deleteBookEntry(bookId)
    }

    private suspend fun persistBookAndParsedContent(book: BookRecord, parsed: ParsedDocument) {
        val chapters = mutableListOf<ChapterRecord>()
        val paragraphsByChapter = mutableMapOf<String, List<ParagraphRecord>>()
        var runningGlobal = 0

        parsed.chapters.forEach { pch ->
            val chId = "${book.id}_ch_${pch.index}"
            val wordCount = pch.paragraphs.sumOf { p ->
                p.text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            }
            chapters += ChapterRecord(
                id = chId,
                bookId = book.id,
                chapterIndex = pch.index,
                title = pch.title,
                sourceRef = pch.sourceRef,
                paragraphCount = pch.paragraphs.size,
                wordCount = wordCount,
                isLoaded = pch.isLoaded
            )
            if (pch.isLoaded && pch.paragraphs.isNotEmpty()) {
                val pRecords = pch.paragraphs.mapIndexed { idx, p ->
                    ParagraphRecord(
                        id = "${chId}_$idx",
                        bookId = book.id,
                        chapterId = chId,
                        paragraphIndex = idx,
                        globalIndex = runningGlobal++,
                        kind = p.kind,
                        text = p.text,
                        pageNumber = p.pageNumber
                    )
                }
                paragraphsByChapter[chId] = pRecords
            }
        }

        repository.saveBookWithChapters(book, chapters, paragraphsByChapter)
    }

    private suspend fun persistParsedChapters(bookId: String, parsed: ParsedDocument) {
        val chapters = mutableListOf<ChapterRecord>()
        val paragraphsByChapter = mutableMapOf<String, List<ParagraphRecord>>()
        var runningGlobal = 0
        parsed.chapters.forEach { pch ->
            val chId = "${bookId}_ch_${pch.index}"
            val pRecords = pch.paragraphs.mapIndexed { idx, p ->
                ParagraphRecord(
                    id = "${chId}_$idx",
                    bookId = bookId,
                    chapterId = chId,
                    paragraphIndex = idx,
                    globalIndex = runningGlobal++,
                    kind = p.kind,
                    text = p.text,
                    pageNumber = p.pageNumber
                )
            }
            val words = pRecords.sumOf { it.text.split(Regex("\\s+")).count { w -> w.isNotEmpty() } }
            chapters += ChapterRecord(
                id = chId,
                bookId = bookId,
                chapterIndex = pch.index,
                title = pch.title,
                sourceRef = pch.sourceRef,
                paragraphCount = pRecords.size,
                wordCount = words,
                isLoaded = pch.isLoaded
            )
            if (pRecords.isNotEmpty()) {
                paragraphsByChapter[chId] = pRecords
            }
        }
        val existingBook = repository.getBookById(bookId) ?: return
        repository.saveBookWithChapters(existingBook, chapters, paragraphsByChapter)
    }

    private fun copyIntoBooksDir(sourceFile: File, bookId: String, extension: String): File {
        val cleanExt = extension.lowercase().replace(Regex("[^a-z0-9]"), "").ifBlank { "bin" }
        val dest = File(storagePaths.booksDir, "$bookId.$cleanExt")
        if (sourceFile.canonicalPath != dest.canonicalPath) {
            sourceFile.inputStream().buffered().use { inp ->
                dest.outputStream().buffered().use { out ->
                    inp.copyTo(out, 32 * 1024)
                }
            }
        }
        return dest
    }

    private fun saveCoverIfPresent(bookId: String, parsed: ParsedDocument): String? {
        val bytes = parsed.coverBytes ?: return null
        val ext = parsed.coverExtension?.lowercase()?.replace(Regex("[^a-z0-9]"), "")?.ifBlank { "jpg" } ?: "jpg"
        val coverFile = File(storagePaths.coversDir, "$bookId.$ext")
        coverFile.writeBytes(bytes)
        return coverFile.absolutePath
    }
}
