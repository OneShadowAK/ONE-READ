package com.oneread.document

import com.oneread.database.BookFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class UnifiedDocumentEngine : DocumentEngine {

    private val pdfExtractor = PdfDocumentExtractor()

    override suspend fun parseFile(
        filePath: String,
        formatHint: BookFormat?,
        titleHint: String?,
        ignoreUnwantedHtml: Boolean,
        ignoreNavAndAds: Boolean
    ): ParsedDocument = withContext(Dispatchers.IO) {
        val file = File(filePath)
        val format = formatHint ?: FormatDetector.detectFromPath(file.name)
        when (format) {
            BookFormat.TXT -> PlainTextAndMarkdownParser.parseTxtFile(file, titleHint)
            BookFormat.MD -> PlainTextAndMarkdownParser.parseMarkdownFile(file, titleHint)
            BookFormat.HTML -> HtmlDocumentParser.parseHtmlFile(
                file = file,
                titleHint = titleHint,
                ignoreUnwantedHtml = ignoreUnwantedHtml,
                ignoreNavAndAds = ignoreNavAndAds
            )
            BookFormat.EPUB -> EpubDocumentParser.inspectEpub(file, titleHint)
            BookFormat.DOCX -> DocxDocumentParser.parseDocxFile(file, titleHint)
            BookFormat.PDF -> pdfExtractor.inspect(file.absolutePath, titleHint)
            BookFormat.CLIPBOARD -> PlainTextAndMarkdownParser.parseClipboard(file.readText(), titleHint)
        }
    }

    override suspend fun parseClipboardText(
        rawText: String,
        titleHint: String?
    ): ParsedDocument = withContext(Dispatchers.Default) {
        PlainTextAndMarkdownParser.parseClipboard(rawText, titleHint)
    }

    override suspend fun loadChapterParagraphs(
        filePath: String,
        format: BookFormat,
        sourceRef: String
    ): List<ParsedParagraph> = withContext(Dispatchers.IO) {
        val file = File(filePath)
        when (format) {
            BookFormat.EPUB -> EpubDocumentParser.loadChapterParagraphs(file, sourceRef)
            BookFormat.PDF -> pdfExtractor.loadChapterParagraphs(file.absolutePath, sourceRef)
            else -> emptyList()
        }
    }
}
