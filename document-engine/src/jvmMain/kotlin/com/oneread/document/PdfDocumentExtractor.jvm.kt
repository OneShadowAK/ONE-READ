package com.oneread.document

import com.oneread.database.BookFormat
import org.apache.pdfbox.Loader
import org.apache.pdfbox.io.IOUtils
import org.apache.pdfbox.io.RandomAccessReadBufferedFile
import org.apache.pdfbox.text.PDFTextStripper
import java.io.File

actual class PdfDocumentExtractor actual constructor() {

    actual fun inspect(filePath: String, titleHint: String?): ParsedDocument {
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            throw DocumentParseException.CorruptedDocument("PDF file not found: $filePath")
        }
        val hash = EncodingAndHash.sha256File(file)

        Loader.loadPDF(RandomAccessReadBufferedFile(file), "", null, null, IOUtils.createTempFileOnlyStreamCache()).use { doc ->
            val pageCount = doc.numberOfPages
            if (pageCount <= 0) {
                throw DocumentParseException.EmptyDocument("PDF contains zero pages.")
            }

            val info = doc.documentInformation
            val title = info?.title?.trim()?.takeIf { it.isNotEmpty() }
                ?: titleHint ?: file.nameWithoutExtension
            val author = info?.author?.trim()?.takeIf { it.isNotEmpty() }

            // Check text layer on up to first 10 pages (or all if <= 10) to detect scanned PDFs early
            val stripper = PDFTextStripper()
            val samplePages = mutableListOf<Pair<Int, String>>()
            val probeLimit = minOf(pageCount, 10)
            var foundUsableText = false

            for (p in 1..probeLimit) {
                stripper.startPage = p
                stripper.endPage = p
                val text = stripper.getText(doc).trim()
                if (text.any { it.isLetterOrDigit() }) {
                    foundUsableText = true
                }
                samplePages += p to text
            }

            if (!foundUsableText && pageCount > probeLimit) {
                // Probe a few later pages in case front matter was image-only
                val mid = (pageCount / 2).coerceAtLeast(probeLimit + 1)
                for (p in listOf(mid, pageCount).distinct()) {
                    stripper.startPage = p
                    stripper.endPage = p
                    val text = stripper.getText(doc).trim()
                    if (text.any { it.isLetterOrDigit() }) {
                        foundUsableText = true
                        break
                    }
                }
            }

            if (!foundUsableText) {
                throw DocumentParseException.ScannedPdfNoTextLayer(
                    "No extractable text layer found in this PDF. It appears to contain scanned page images, and OCR is not supported."
                )
            }

            val pagesPerChapter = 10
            val chapters = mutableListOf<ParsedChapter>()
            var pageStart = 1
            var chapterIdx = 0
            while (pageStart <= pageCount) {
                val pageEnd = minOf(pageStart + pagesPerChapter - 1, pageCount)
                val ref = "pages:$pageStart-$pageEnd"
                val chapterTitle = if (pageStart == pageEnd) {
                    "Page $pageStart"
                } else {
                    "Pages $pageStart–$pageEnd"
                }
                if (chapterIdx == 0) {
                    val firstChapterParagraphs = PdfTextReflow.pageTextsToParagraphs(
                        samplePages.filter { it.first in pageStart..pageEnd }
                    )
                    chapters += ParsedChapter(
                        index = chapterIdx,
                        title = chapterTitle,
                        sourceRef = ref,
                        paragraphs = firstChapterParagraphs,
                        isLoaded = true
                    )
                } else {
                    chapters += ParsedChapter(
                        index = chapterIdx,
                        title = chapterTitle,
                        sourceRef = ref,
                        paragraphs = emptyList(),
                        isLoaded = false
                    )
                }
                pageStart = pageEnd + 1
                chapterIdx++
            }

            val sampleCombined = samplePages.joinToString(" ") { it.second }.take(2500)
            return ParsedDocument(
                id = EncodingAndHash.newId(),
                contentHash = hash,
                title = title,
                author = author,
                language = SentenceSplitter.detectLanguage(sampleCombined),
                format = BookFormat.PDF,
                chapters = chapters,
                metadata = mapOf("page_count" to pageCount.toString())
            )
        }
    }

    actual fun loadChapterParagraphs(filePath: String, sourceRef: String): List<ParsedParagraph> {
        val range = PdfTextReflow.parsePageRangeRef(sourceRef) ?: return emptyList()
        val file = File(filePath)
        if (!file.exists()) return emptyList()

        Loader.loadPDF(RandomAccessReadBufferedFile(file), "", null, null, IOUtils.createTempFileOnlyStreamCache()).use { doc ->
            val stripper = PDFTextStripper()
            val pageEntries = mutableListOf<Pair<Int, String>>()
            val safeEnd = minOf(range.last, doc.numberOfPages)
            for (p in range.first..safeEnd) {
                stripper.startPage = p
                stripper.endPage = p
                pageEntries += p to stripper.getText(doc)
            }
            return PdfTextReflow.pageTextsToParagraphs(pageEntries)
        }
    }
}
