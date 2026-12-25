package com.oneread.document

import com.oneread.database.BookFormat
import com.oneread.database.ParagraphKind
import kotlinx.serialization.Serializable

@Serializable
data class ParsedParagraph(
    val index: Int,
    val kind: ParagraphKind,
    val text: String,
    val pageNumber: Int? = null
)

@Serializable
data class ParsedSection(
    val title: String?,
    val startParagraphIndex: Int,
    val endParagraphIndex: Int
)

@Serializable
data class ParsedChapter(
    val index: Int,
    val title: String,
    val sourceRef: String? = null,
    val sections: List<ParsedSection> = emptyList(),
    val paragraphs: List<ParsedParagraph> = emptyList(),
    val isLoaded: Boolean = paragraphs.isNotEmpty()
)

data class ParsedDocument(
    val id: String,
    val contentHash: String,
    val title: String,
    val author: String? = null,
    val language: String = "en",
    val format: BookFormat,
    val coverBytes: ByteArray? = null,
    val coverExtension: String? = null,
    val chapters: List<ParsedChapter>,
    val metadata: Map<String, String> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val isScannedPdfWithoutText: Boolean = false
) {
    val totalParagraphs: Int
        get() = chapters.sumOf { it.paragraphs.size }

    val totalWords: Int
        get() = chapters.sumOf { ch ->
            ch.paragraphs.sumOf { p ->
                p.text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            }
        }
}

sealed class DocumentParseException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class UnsupportedFormat(message: String) : DocumentParseException(message)
    class ScannedPdfNoTextLayer(message: String) : DocumentParseException(message)
    class CorruptedDocument(message: String, cause: Throwable? = null) : DocumentParseException(message, cause)
    class EmptyDocument(message: String) : DocumentParseException(message)
}
