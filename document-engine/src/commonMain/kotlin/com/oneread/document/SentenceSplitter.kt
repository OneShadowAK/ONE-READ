package com.oneread.document

import kotlinx.serialization.Serializable

@Serializable
data class TextSentence(
    val index: Int,
    val text: String,
    val startOffset: Int,
    val endOffset: Int,
    val detectedLanguage: String
)

/**
 * Splits English and Hindi (Devanagari) paragraphs into clean, natural sentences
 * for TTS synthesis and sentence-level reading synchronization.
 */
object SentenceSplitter {

    private val abbreviations = setOf(
        "mr", "mrs", "ms", "dr", "prof", "sr", "jr", "st", "vs", "etc",
        "e.g", "i.e", "fig", "eq", "vol", "no", "pp", "ch", "rev", "est",
        "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec"
    )

    fun detectLanguage(text: String): String {
        var devanagariCount = 0
        var latinCount = 0
        for (ch in text) {
            when (ch) {
                in '\u0900'..'\u097F' -> devanagariCount++
                in 'A'..'Z', in 'a'..'z' -> latinCount++
            }
        }
        val total = devanagariCount + latinCount
        if (total == 0) return "en"
        return if (devanagariCount * 100 / total >= 15) "hi" else "en"
    }

    fun split(paragraphText: String, fallbackLang: String = "en"): List<TextSentence> {
        val trimmed = paragraphText.trim()
        if (trimmed.isEmpty()) return emptyList()

        val sentences = mutableListOf<TextSentence>()
        var start = 0
        var i = 0
        val len = trimmed.length

        while (i < len) {
            val ch = trimmed[i]
            val isTerminator = ch == '।' || ch == '॥' || ch == '!' || ch == '?' || ch == '.'
            if (isTerminator) {
                var end = i + 1
                // Consume consecutive terminators (e.g., "...", "?!", "।।")
                while (end < len && (trimmed[end] == '.' || trimmed[end] == '!' || trimmed[end] == '?' || trimmed[end] == '।' || trimmed[end] == '॥')) {
                    end++
                }
                // Consume closing quotes/brackets immediately following punctuation
                while (end < len && (trimmed[end] == '"' || trimmed[end] == '\'' || trimmed[end] == '”' || trimmed[end] == '’' || trimmed[end] == ')' || trimmed[end] == ']')) {
                    end++
                }

                val shouldBreak = when {
                    ch == '।' || ch == '॥' || ch == '!' || ch == '?' -> {
                        end == len || trimmed[end].isWhitespace()
                    }
                    ch == '.' -> {
                        if (end < len && !trimmed[end].isWhitespace()) {
                            // e.g., 3.14 or example.com -> do not split
                            false
                        } else {
                            val tokenStart = findWordStartBefore(trimmed, i)
                            val wordBeforeDot = trimmed.substring(tokenStart, i).lowercase()
                            val isSingleInitial = wordBeforeDot.length == 1 && trimmed[tokenStart].isUpperCase()
                            val nextNonSpace = (end until len).firstOrNull { !trimmed[it].isWhitespace() }?.let { trimmed[it] }
                            val isDottedAcronymMidSentence = wordBeforeDot.contains('.') && nextNonSpace?.isLowerCase() == true
                            !isSingleInitial && !isDottedAcronymMidSentence && wordBeforeDot !in abbreviations
                        }
                    }
                    else -> false
                }

                if (shouldBreak) {
                    val raw = trimmed.substring(start, end).trim()
                    if (raw.isNotEmpty()) {
                        val actualStart = trimmed.indexOf(raw, startIndex = start).coerceAtLeast(start)
                        sentences += TextSentence(
                            index = sentences.size,
                            text = raw,
                            startOffset = actualStart,
                            endOffset = actualStart + raw.length,
                            detectedLanguage = detectLanguage(raw).ifBlank { fallbackLang }
                        )
                    }
                    start = end
                    while (start < len && trimmed[start].isWhitespace()) {
                        start++
                    }
                    i = start
                    continue
                }
                i = end
                continue
            }
            i++
        }

        if (start < len) {
            val tail = trimmed.substring(start).trim()
            if (tail.isNotEmpty()) {
                val actualStart = trimmed.indexOf(tail, startIndex = start).coerceAtLeast(start)
                sentences += TextSentence(
                    index = sentences.size,
                    text = tail,
                    startOffset = actualStart,
                    endOffset = actualStart + tail.length,
                    detectedLanguage = detectLanguage(tail).ifBlank { fallbackLang }
                )
            }
        }

        // If a single sentence is excessively long (> 350 chars) for TTS, split softly at commas/semicolons
        return splitOverlongSentences(sentences, maxChars = 320)
    }

    private fun findWordStartBefore(text: String, dotIndex: Int): Int {
        var idx = dotIndex - 1
        while (idx >= 0 && (text[idx].isLetterOrDigit() || text[idx] == '.')) {
            idx--
        }
        return idx + 1
    }

    private fun splitOverlongSentences(
        input: List<TextSentence>,
        maxChars: Int
    ): List<TextSentence> {
        val result = mutableListOf<TextSentence>()
        for (s in input) {
            if (s.text.length <= maxChars) {
                result += s.copy(index = result.size)
            } else {
                var offset = 0
                val text = s.text
                while (offset < text.length) {
                    val remaining = text.length - offset
                    if (remaining <= maxChars) {
                        val part = text.substring(offset).trim()
                        if (part.isNotEmpty()) {
                            result += TextSentence(
                                index = result.size,
                                text = part,
                                startOffset = s.startOffset + offset,
                                endOffset = s.startOffset + text.length,
                                detectedLanguage = s.detectedLanguage
                            )
                        }
                        break
                    }
                    val windowEnd = (offset + maxChars).coerceAtMost(text.length)
                    var splitAt = -1
                    for (j in windowEnd downTo offset + maxChars / 2) {
                        val c = text[j - 1]
                        if (c == ';' || c == ':' || c == ',' || c == '—' || c == '-') {
                            splitAt = j
                            break
                        }
                    }
                    if (splitAt == -1) {
                        for (j in windowEnd downTo offset + maxChars / 2) {
                            if (text[j - 1].isWhitespace()) {
                                splitAt = j
                                break
                            }
                        }
                    }
                    if (splitAt <= offset) splitAt = windowEnd
                    val part = text.substring(offset, splitAt).trim()
                    if (part.isNotEmpty()) {
                        result += TextSentence(
                            index = result.size,
                            text = part,
                            startOffset = s.startOffset + offset,
                            endOffset = s.startOffset + splitAt,
                            detectedLanguage = s.detectedLanguage
                        )
                    }
                    offset = splitAt
                    while (offset < text.length && text[offset].isWhitespace()) offset++
                }
            }
        }
        return result
    }
}
