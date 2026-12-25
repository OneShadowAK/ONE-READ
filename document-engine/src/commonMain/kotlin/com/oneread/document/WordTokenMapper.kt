package com.oneread.document

import kotlinx.serialization.Serializable

@Serializable
data class WordToken(
    val wordIndex: Int,
    val text: String,
    val startOffsetInSentence: Int,
    val endOffsetInSentence: Int,
    val spokenEquivalent: String,
    val estimatedSyllables: Int,
    val pauseWeight: Float = 0f,
    val isClauseBreakAfter: Boolean = false
)

/**
 * Maps any original displayed sentence into ordered [WordToken] spans while preserving exact
 * original character offsets and incorporating spoken syllable weights from custom pronunciation
 * dictionary substitutions and text normalization rules.
 */
object WordTokenMapper {

    private val defaultExpansions: Map<String, String> = mapOf(
        "dr" to "doctor",
        "mr" to "mister",
        "mrs" to "missus",
        "ms" to "miz",
        "prof" to "professor",
        "vs" to "versus",
        "e.g" to "for example",
        "i.e" to "that is",
        "km/h" to "kilometers per hour",
        "&" to "and"
    )

    fun tokenizeSentence(
        originalSentence: String,
        appliedRules: List<AppliedPronunciationRule> = emptyList()
    ): List<WordToken> {
        if (originalSentence.isBlank()) return emptyList()

        val rawRanges = findOriginalWordSpans(originalSentence)
        if (rawRanges.isEmpty()) return emptyList()

        // Find phrase-level replacement mappings so multi-word names like "Qin Ming" -> "Chin Ming"
        // and single-word overrides like "Xuanji" -> "Shoo-en-jee" get exact acoustic syllable weights.
        val tokenSpokenOverrides = HashMap<Int, Pair<String, Int>>()
        for (rule in appliedRules) {
            val origNeedle = rule.original.trim()
            if (origNeedle.isEmpty()) continue
            var searchFrom = 0
            while (searchFrom < originalSentence.length) {
                val foundIdx = originalSentence.indexOf(origNeedle, startIndex = searchFrom, ignoreCase = true)
                if (foundIdx < 0) break
                val foundEnd = foundIdx + origNeedle.length
                val coveredIndices = rawRanges.withIndex()
                    .filter { (_, span) -> span.first < foundEnd && span.second > foundIdx }
                    .map { it.index }
                if (coveredIndices.isNotEmpty()) {
                    val replSyllables = countSpeechWeightUnits(rule.replacement).coerceAtLeast(1)
                    val totalOrigUnits = coveredIndices.sumOf { idx ->
                        countSpeechWeightUnits(originalSentence.substring(rawRanges[idx].first, rawRanges[idx].second)).coerceAtLeast(1)
                    }.coerceAtLeast(1)
                    val replWords = rule.replacement.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
                    coveredIndices.forEachIndexed { pos, tokenIdx ->
                        val origSub = originalSentence.substring(rawRanges[tokenIdx].first, rawRanges[tokenIdx].second)
                        val share = if (coveredIndices.size == 1) {
                            replSyllables
                        } else {
                            val origUnits = countSpeechWeightUnits(origSub).coerceAtLeast(1)
                            ((replSyllables.toFloat() * origUnits) / totalOrigUnits).toInt().coerceAtLeast(1)
                        }
                        val spokenLabel = replWords.getOrNull(pos) ?: rule.replacement
                        tokenSpokenOverrides[tokenIdx] = spokenLabel to share
                    }
                }
                searchFrom = foundEnd
            }
        }

        return rawRanges.mapIndexed { idx, (start, end) ->
            val wordText = originalSentence.substring(start, end)
            val trailingStart = end
            val trailingEnd = rawRanges.getOrNull(idx + 1)?.first ?: originalSentence.length
            val trailing = originalSentence.substring(trailingStart, trailingEnd)
            val isClauseBreak = trailing.any { it == ',' || it == ';' || it == ':' || it == '—' || it == '–' || it == ')' || it == '।' || it == '॥' }
            val pauseW = when {
                trailing.any { it == ';' || it == ':' || it == '—' } -> 1.2f
                trailing.any { it == ',' || it == '–' } -> 0.7f
                else -> 0f
            }

            val override = tokenSpokenOverrides[idx]
            val (spokenEq, syllables) = if (override != null) {
                override
            } else {
                val expanded = defaultExpansions[wordText.trimEnd('.').lowercase()] ?: wordText
                val extraPercent = if (trailing.trimStart().startsWith("%")) " percent" else ""
                val finalSpoken = expanded + extraPercent
                finalSpoken to countSpeechWeightUnits(finalSpoken).coerceAtLeast(1)
            }

            WordToken(
                wordIndex = idx,
                text = wordText,
                startOffsetInSentence = start,
                endOffsetInSentence = end,
                spokenEquivalent = spokenEq,
                estimatedSyllables = syllables,
                pauseWeight = pauseW,
                isClauseBreakAfter = isClauseBreak
            )
        }
    }

    private fun findOriginalWordSpans(sentence: String): List<Pair<Int, Int>> {
        val spans = mutableListOf<Pair<Int, Int>>()
        var i = 0
        val len = sentence.length
        while (i < len) {
            if (!isWordChar(sentence[i])) {
                i++
                continue
            }
            val start = i
            while (i < len) {
                val ch = sentence[i]
                if (isWordChar(ch)) {
                    i++
                } else if ((ch == '\'' || ch == '’' || ch == '.') && i + 1 < len && isWordChar(sentence[i + 1])) {
                    // Preserve contractions ("don't", "Elder's") and mid-token dots ("3.14", "e.g.") inside one token
                    i++
                } else {
                    break
                }
            }
            spans += start to i
        }
        return spans
    }

    private fun isWordChar(ch: Char): Boolean {
        if (ch.isLetterOrDigit()) return true
        // Devanagari block including dependent vowel signs / matras, anusvara, visarga, halant
        // Excludes Devanagari punctuation danda ('।' U+0964) and double danda ('॥' U+0965)
        if (ch in '\u0900'..'\u0963' || ch in '\u0966'..'\u097F') return true
        return false
    }

    fun countSpeechWeightUnits(text: String): Int {
        val clean = text.trim().lowercase()
        if (clean.isEmpty()) return 1
        var total = 0
        val parts = clean.split(Regex("[\\s-]+")).filter { it.isNotBlank() }
        for (part in parts) {
            val isDevanagari = part.any { it in '\u0900'..'\u097F' }
            total += if (isDevanagari) {
                // Count consonant/independent vowel cores in Devanagari as approximate aksharas (syllables)
                val aksharas = part.count { it in '\u0904'..'\u0939' || it in '\u0958'..'\u0961' }
                aksharas.coerceAtLeast(1)
            } else {
                countEnglishSyllables(part)
            }
        }
        return total.coerceAtLeast(1)
    }

    private fun countEnglishSyllables(word: String): Int {
        val lettersOnly = word.filter { it in 'a'..'z' || it in '0'..'9' }
        if (lettersOnly.isEmpty()) return 1
        if (lettersOnly.all { it in '0'..'9' }) {
            return (lettersOnly.length * 1.4f).toInt().coerceAtLeast(1)
        }
        val vowels = "aeiouy"
        var syllables = 0
        var prevVowel = false
        for (ch in lettersOnly) {
            val isV = ch in vowels
            if (isV && !prevVowel) syllables++
            prevVowel = isV
        }
        if (lettersOnly.endsWith("e") && syllables > 1 && !lettersOnly.endsWith("le")) {
            syllables--
        }
        return syllables.coerceAtLeast(1)
    }
}
