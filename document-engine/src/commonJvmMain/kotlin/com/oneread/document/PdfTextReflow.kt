package com.oneread.document

import com.oneread.database.ParagraphKind

internal object PdfTextReflow {

    /**
     * Converts raw per-page extracted text lines into clean paragraphs while preserving page numbers.
     */
    fun pageTextsToParagraphs(pageEntries: List<Pair<Int, String>>): List<ParsedParagraph> {
        val result = mutableListOf<ParsedParagraph>()
        for ((pageNum, rawPageText) in pageEntries) {
            val normalized = rawPageText.replace("\r\n", "\n").trim()
            if (normalized.isEmpty()) continue
            val blocks = normalized.split(Regex("\\n\\s*\\n"))
            for (block in blocks) {
                val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
                if (lines.isEmpty()) continue
                val joined = joinWrappedLines(lines)
                if (joined.isBlank()) continue
                val kind = if (joined.length <= 75 && !joined.endsWith(".") && !joined.endsWith("।") && lines.size == 1) {
                    ParagraphKind.HEADING_3
                } else {
                    ParagraphKind.BODY
                }
                result += ParsedParagraph(
                    index = result.size,
                    kind = kind,
                    text = joined,
                    pageNumber = pageNum
                )
            }
        }
        return result
    }

    fun parsePageRangeRef(sourceRef: String): IntRange? {
        if (!sourceRef.startsWith("pages:")) return null
        val parts = sourceRef.removePrefix("pages:").split("-")
        if (parts.size != 2) return null
        val start = parts[0].toIntOrNull() ?: return null
        val end = parts[1].toIntOrNull() ?: return null
        return start..end
    }

    private fun joinWrappedLines(lines: List<String>): String {
        val sb = StringBuilder()
        for (line in lines) {
            if (sb.isEmpty()) {
                sb.append(line)
            } else if (sb.endsWith("-")) {
                // Rejoin hyphenated line breaks cleanly
                sb.deleteCharAt(sb.length - 1)
                sb.append(line)
            } else {
                sb.append(' ').append(line)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }
}
