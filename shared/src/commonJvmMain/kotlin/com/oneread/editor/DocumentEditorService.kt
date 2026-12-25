package com.oneread.editor

import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.ChapterRecord
import com.oneread.database.EditorChapterRecord
import com.oneread.database.EditorDocumentRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.ReadingProgressRecord
import com.oneread.database.StoragePaths
import com.oneread.database.TextDraftRecord
import com.oneread.document.SentenceSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

enum class EditorCreateKind {
    NEW_TEXT, PASTE_TEXT, NEW_ARTICLE
}

@Serializable
data class DraftSnapshot(
    val chapters: List<EditorChapterRecord>
)

data class LoadedEditorBundle(
    val document: EditorDocumentRecord,
    val chapters: List<EditorChapterRecord>,
    val recoverableDraft: TextDraftRecord? = null
)

class DocumentEditorService(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun createDocument(
        kind: EditorCreateKind,
        pastedText: String? = null,
        titleHint: String? = null
    ): LoadedEditorBundle = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val docId = UUID.randomUUID().toString()
        val chId = UUID.randomUUID().toString()

        val (title, chapterTitle, body) = when (kind) {
            EditorCreateKind.NEW_TEXT -> Triple(
                titleHint?.takeIf { it.isNotBlank() } ?: "Untitled Text",
                "Chapter 1",
                ""
            )
            EditorCreateKind.PASTE_TEXT -> {
                val raw = pastedText?.trim().orEmpty()
                val inferred = titleHint?.takeIf { it.isNotBlank() }
                    ?: raw.lineSequence().firstOrNull { it.isNotBlank() }?.take(60)?.trim('#', ' ')
                    ?: "Pasted Text"
                Triple(inferred, "Chapter 1", raw)
            }
            EditorCreateKind.NEW_ARTICLE -> Triple(
                titleHint?.takeIf { it.isNotBlank() } ?: "New Article",
                "Introduction",
                "# Article Title\n\nWrite or paste your opening paragraph here.\n\n## Key Section\n\n- Key point one\n- Key point two\n"
            )
        }

        val doc = EditorDocumentRecord(
            id = docId,
            title = title,
            author = null,
            language = SentenceSplitter.detectLanguage(body.take(2000)),
            libraryBookId = null,
            activeChapterId = chId,
            createdAt = now,
            updatedAt = now
        )
        val ch = EditorChapterRecord(
            id = chId,
            documentId = docId,
            chapterIndex = 0,
            title = chapterTitle,
            contentMarkdown = body,
            wordCount = countWords(body),
            charCount = body.length,
            updatedAt = now
        )
        repository.saveEditorDocumentWithChapters(doc, listOf(ch))
        LoadedEditorBundle(doc, listOf(ch), recoverableDraft = null)
    }

    suspend fun loadDocument(documentId: String): LoadedEditorBundle? = withContext(Dispatchers.IO) {
        val doc = repository.getEditorDocumentById(documentId) ?: return@withContext null
        val chapters = repository.getEditorChapters(documentId)
        val draft = repository.getLatestDraftForDocument(documentId)
        val recoverable = if (draft != null && draft.savedAt > doc.updatedAt) draft else null
        LoadedEditorBundle(doc, chapters, recoverable)
    }

    suspend fun saveDraftSnapshot(
        doc: EditorDocumentRecord,
        chapters: List<EditorChapterRecord>,
        cursorChapterIndex: Int,
        cursorOffset: Int
    ) = withContext(Dispatchers.IO) {
        val snapshotJson = json.encodeToString(DraftSnapshot(chapters))
        val draft = TextDraftRecord(
            id = "autosave_${doc.id}",
            documentId = doc.id,
            title = doc.title,
            author = doc.author,
            snapshotJson = snapshotJson,
            cursorChapterIndex = cursorChapterIndex,
            cursorOffset = cursorOffset,
            isAutoSave = true,
            savedAt = System.currentTimeMillis()
        )
        repository.saveTextDraft(draft)
    }

    fun decodeDraftChapters(draft: TextDraftRecord): List<EditorChapterRecord> {
        return runCatching { json.decodeFromString<DraftSnapshot>(draft.snapshotJson).chapters }
            .getOrDefault(emptyList())
    }

    /**
     * Persists the editor document + chapters AND syncs to the Library BookRecord
     * while preserving reading progress (clamped safely if chapter/paragraph counts changed).
     */
    suspend fun saveToLibrary(
        doc: EditorDocumentRecord,
        chapters: List<EditorChapterRecord>
    ): BookRecord = withContext(Dispatchers.IO) {
        storagePaths.ensureDirectories()
        val now = System.currentTimeMillis()
        val normalizedChapters = chapters.mapIndexed { idx, ch ->
            ch.copy(
                chapterIndex = idx,
                wordCount = countWords(ch.contentMarkdown),
                charCount = ch.contentMarkdown.length,
                updatedAt = now
            )
        }

        val bookId = doc.libraryBookId ?: UUID.randomUUID().toString()
        val combinedMarkdown = normalizedChapters.joinToString("\n\n---\n\n") { "# ${it.title}\n\n${it.contentMarkdown}" }
        val localFile = File(storagePaths.booksDir, "$bookId.md")
        localFile.writeText(combinedMarkdown, Charsets.UTF_8)
        val hash = sha256(combinedMarkdown)

        val existingBook = repository.getBookById(bookId)
        val dbChapters = mutableListOf<ChapterRecord>()
        val dbParagraphsByChapter = mutableMapOf<String, List<ParagraphRecord>>()
        var runningGlobal = 0
        var totalWords = 0

        normalizedChapters.forEach { edCh ->
            val chDbId = "${bookId}_ch_${edCh.chapterIndex}"
            val parsedParas = markdownToParagraphs(edCh.contentMarkdown, bookId, chDbId, runningGlobal)
            runningGlobal += parsedParas.size
            val words = parsedParas.sumOf { countWords(it.text) }
            totalWords += words
            dbChapters += ChapterRecord(
                id = chDbId,
                bookId = bookId,
                chapterIndex = edCh.chapterIndex,
                title = edCh.title,
                sourceRef = null,
                paragraphCount = parsedParas.size,
                wordCount = words,
                isLoaded = true
            )
            dbParagraphsByChapter[chDbId] = parsedParas
        }

        val lang = SentenceSplitter.detectLanguage(combinedMarkdown.take(2500))
        val book = BookRecord(
            id = bookId,
            contentHash = hash,
            title = doc.title.ifBlank { "Untitled" },
            author = doc.author?.takeIf { it.isNotBlank() },
            language = lang,
            format = BookFormat.MD,
            sourceUri = existingBook?.sourceUri,
            localCopyPath = localFile.absolutePath,
            coverPath = existingBook?.coverPath,
            totalChapters = dbChapters.size,
            totalParagraphs = dbParagraphsByChapter.values.sumOf { it.size },
            totalWords = totalWords,
            readingTimeSeconds = existingBook?.readingTimeSeconds ?: 0L,
            addedAt = existingBook?.addedAt ?: now,
            lastOpenedAt = existingBook?.lastOpenedAt ?: now,
            isFavorite = existingBook?.isFavorite ?: false,
            isMissingSource = false
        )

        repository.saveBookWithChapters(book, dbChapters, dbParagraphsByChapter)

        // Preserve reading progress safely if this book already had saved progress
        val prevProgress = repository.getProgressForBook(bookId)
        if (prevProgress != null && dbChapters.isNotEmpty()) {
            val safeChIdx = prevProgress.chapterIndex.coerceIn(0, dbChapters.lastIndex)
            val maxPIdx = (dbChapters[safeChIdx].paragraphCount - 1).coerceAtLeast(0)
            val safePIdx = prevProgress.paragraphIndex.coerceIn(0, maxPIdx)
            repository.saveProgress(
                ReadingProgressRecord(
                    bookId = bookId,
                    chapterIndex = safeChIdx,
                    paragraphIndex = safePIdx,
                    sentenceIndex = if (safeChIdx == prevProgress.chapterIndex && safePIdx == prevProgress.paragraphIndex) prevProgress.sentenceIndex else 0,
                    charOffset = 0,
                    pageNumber = 0,
                    progressFraction = ((safeChIdx.toFloat() + if (safePIdx > 0) 0.5f else 0f) / dbChapters.size.coerceAtLeast(1)).coerceIn(0f, 1f),
                    playbackPositionMs = prevProgress.playbackPositionMs,
                    readingMode = prevProgress.readingMode,
                    updatedAt = now
                )
            )
        }

        val updatedDoc = doc.copy(
            libraryBookId = bookId,
            language = lang,
            updatedAt = now
        )
        repository.saveEditorDocumentWithChapters(updatedDoc, normalizedChapters)
        repository.deleteDraftsForDocument(doc.id)
        book
    }

    fun markdownToParagraphs(
        markdown: String,
        bookId: String,
        chapterId: String,
        globalStart: Int = 0
    ): List<ParagraphRecord> {
        val blocks = markdown.replace("\r\n", "\n")
            .split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val out = mutableListOf<ParagraphRecord>()
        for (raw in blocks) {
            val (kind, cleanText) = when {
                raw.startsWith("### ") -> ParagraphKind.HEADING_3 to raw.removePrefix("### ").trim()
                raw.startsWith("## ") -> ParagraphKind.HEADING_2 to raw.removePrefix("## ").trim()
                raw.startsWith("# ") -> ParagraphKind.HEADING_1 to raw.removePrefix("# ").trim()
                raw.startsWith("> ") -> ParagraphKind.QUOTE to raw.removePrefix("> ").trim()
                raw.startsWith("- ") || raw.startsWith("* ") -> ParagraphKind.LIST_ITEM to "• ${raw.drop(2).trim()}"
                else -> ParagraphKind.BODY to raw
            }
            val stripped = cleanText
                .replace(Regex("""\*\*(.+?)\*\*"""), "$1")
                .replace(Regex("""\*(.+?)\*"""), "$1")
                .replace(Regex("[ \\t]+"), " ")
                .trim()
            if (stripped.isNotEmpty()) {
                out += ParagraphRecord(
                    id = "${chapterId}_${out.size}",
                    bookId = bookId,
                    chapterId = chapterId,
                    paragraphIndex = out.size,
                    globalIndex = globalStart + out.size,
                    kind = kind,
                    text = stripped
                )
            }
        }
        return out
    }

    fun splitChapterAtOffset(
        chapters: List<EditorChapterRecord>,
        chapterIndex: Int,
        offset: Int
    ): List<EditorChapterRecord> {
        val target = chapters.getOrNull(chapterIndex) ?: return chapters
        val safeOff = offset.coerceIn(0, target.contentMarkdown.length)
        val firstPart = target.contentMarkdown.substring(0, safeOff).trimEnd()
        val secondPart = target.contentMarkdown.substring(safeOff).trimStart()
        val now = System.currentTimeMillis()
        val updatedFirst = target.copy(
            contentMarkdown = firstPart,
            wordCount = countWords(firstPart),
            charCount = firstPart.length,
            updatedAt = now
        )
        val newSecond = EditorChapterRecord(
            id = UUID.randomUUID().toString(),
            documentId = target.documentId,
            chapterIndex = chapterIndex + 1,
            title = "${target.title} (Part 2)",
            contentMarkdown = secondPart,
            wordCount = countWords(secondPart),
            charCount = secondPart.length,
            updatedAt = now
        )
        val list = chapters.toMutableList()
        list[chapterIndex] = updatedFirst
        list.add(chapterIndex + 1, newSecond)
        return list.mapIndexed { idx, ch -> ch.copy(chapterIndex = idx) }
    }

    fun mergeWithNextChapter(
        chapters: List<EditorChapterRecord>,
        chapterIndex: Int
    ): List<EditorChapterRecord> {
        if (chapterIndex !in 0 until chapters.lastIndex) return chapters
        val cur = chapters[chapterIndex]
        val next = chapters[chapterIndex + 1]
        val combined = listOf(cur.contentMarkdown.trimEnd(), next.contentMarkdown.trimStart())
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
        val merged = cur.copy(
            contentMarkdown = combined,
            wordCount = countWords(combined),
            charCount = combined.length,
            updatedAt = System.currentTimeMillis()
        )
        val list = chapters.toMutableList()
        list[chapterIndex] = merged
        list.removeAt(chapterIndex + 1)
        return list.mapIndexed { idx, ch -> ch.copy(chapterIndex = idx) }
    }

    fun moveParagraphBetweenChapters(
        chapters: List<EditorChapterRecord>,
        fromChapterIndex: Int,
        paragraphBlockIndex: Int,
        toChapterIndex: Int
    ): List<EditorChapterRecord> {
        if (fromChapterIndex == toChapterIndex) return chapters
        val src = chapters.getOrNull(fromChapterIndex) ?: return chapters
        val dst = chapters.getOrNull(toChapterIndex) ?: return chapters
        val srcBlocks = src.contentMarkdown.replace("\r\n", "\n").split(Regex("\\n\\s*\\n")).toMutableList()
        if (paragraphBlockIndex !in srcBlocks.indices) return chapters
        val movedBlock = srcBlocks.removeAt(paragraphBlockIndex).trim()
        if (movedBlock.isEmpty()) return chapters
        val newSrcContent = srcBlocks.joinToString("\n\n")
        val newDstContent = if (dst.contentMarkdown.isBlank()) movedBlock else "${dst.contentMarkdown.trimEnd()}\n\n$movedBlock"
        val now = System.currentTimeMillis()
        val list = chapters.toMutableList()
        list[fromChapterIndex] = src.copy(
            contentMarkdown = newSrcContent,
            wordCount = countWords(newSrcContent),
            charCount = newSrcContent.length,
            updatedAt = now
        )
        list[toChapterIndex] = dst.copy(
            contentMarkdown = newDstContent,
            wordCount = countWords(newDstContent),
            charCount = newDstContent.length,
            updatedAt = now
        )
        return list
    }

    fun countWords(text: String): Int {
        if (text.isBlank()) return 0
        return text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
    }

    private fun sha256(text: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
