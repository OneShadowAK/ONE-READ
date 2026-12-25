package com.oneread.document

import com.oneread.database.BookFormat

interface DocumentEngine {
    suspend fun parseFile(
        filePath: String,
        formatHint: BookFormat? = null,
        titleHint: String? = null,
        ignoreUnwantedHtml: Boolean = true,
        ignoreNavAndAds: Boolean = true
    ): ParsedDocument

    suspend fun parseClipboardText(
        rawText: String,
        titleHint: String? = null
    ): ParsedDocument

    suspend fun loadChapterParagraphs(
        filePath: String,
        format: BookFormat,
        sourceRef: String
    ): List<ParsedParagraph>
}

object FormatDetector {
    fun detectFromPath(pathOrName: String, mimeType: String? = null): BookFormat {
        val ext = pathOrName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            "epub" -> BookFormat.EPUB
            "pdf" -> BookFormat.PDF
            "md", "markdown", "mdown" -> BookFormat.MD
            "html", "htm", "xhtml" -> BookFormat.HTML
            "docx" -> BookFormat.DOCX
            "txt", "text", "log" -> BookFormat.TXT
            else -> when (mimeType?.lowercase()) {
                "application/epub+zip" -> BookFormat.EPUB
                "application/pdf" -> BookFormat.PDF
                "text/markdown" -> BookFormat.MD
                "text/html" -> BookFormat.HTML
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> BookFormat.DOCX
                else -> BookFormat.TXT
            }
        }
    }
}

expect class PdfDocumentExtractor() {
    fun inspect(filePath: String, titleHint: String?): ParsedDocument
    fun loadChapterParagraphs(filePath: String, sourceRef: String): List<ParsedParagraph>
}
