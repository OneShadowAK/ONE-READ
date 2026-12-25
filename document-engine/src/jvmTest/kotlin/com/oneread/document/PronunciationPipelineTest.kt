package com.oneread.document

import com.oneread.database.CustomReadingRule
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.SpeechSettingsRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PronunciationPipelineTest {

    private val dictGlobal = PronunciationDictionaryRecord(
        id = "d-global",
        name = "Global Pinyin",
        scope = PronunciationScope.GLOBAL,
        isEnabled = true,
        createdAt = 1L,
        updatedAt = 1L
    )

    private val dictBook = PronunciationDictionaryRecord(
        id = "d-book",
        name = "Novel Specific",
        scope = PronunciationScope.BOOK,
        bookId = "book-1",
        isEnabled = true,
        createdAt = 1L,
        updatedAt = 1L
    )

    @Test
    fun `custom dictionary overrides pronunciation while preserving original text and offsets`() {
        val entries = listOf(
            PronunciationEntryRecord(
                id = "e1", dictionaryId = "d-global", originalText = "Qin Ming",
                spokenPronunciation = "Chin Ming", language = "en",
                scope = PronunciationScope.GLOBAL, matchMode = PronunciationMatchMode.PHRASE,
                caseSensitive = false, priority = 100, isEnabled = true, createdAt = 1L, updatedAt = 1L
            ),
            PronunciationEntryRecord(
                id = "e2", dictionaryId = "d-global", originalText = "Xuanji",
                spokenPronunciation = "Shoo-en-jee", language = "en",
                scope = PronunciationScope.GLOBAL, matchMode = PronunciationMatchMode.WHOLE_WORD,
                caseSensitive = false, priority = 100, isEnabled = true, createdAt = 1L, updatedAt = 1L
            ),
            // Book-specific override takes precedence over global
            PronunciationEntryRecord(
                id = "e3", dictionaryId = "d-book", originalText = "Qin Ming",
                spokenPronunciation = "Cheen Meeng", language = "en",
                scope = PronunciationScope.BOOK, bookId = "book-1", matchMode = PronunciationMatchMode.PHRASE,
                caseSensitive = false, priority = 50, isEnabled = true, createdAt = 1L, updatedAt = 1L
            )
        )

        val paragraphText = "Qin Ming bowed[1] to Dr. Xuanji. [voice:whisper] They entered Zhongzhou."
        val paragraph = ParagraphRecord("p1", "book-1", "c0", 0, 0, ParagraphKind.BODY, paragraphText)
        val settings = SpeechSettingsRecord(
            skipFootnoteNumbers = true,
            hideVoiceChangeInstructions = true,
            normalizeTextRules = true
        )

        val segments = PronunciationPipeline.prepareParagraphSentences(
            paragraph = paragraph,
            bookId = "book-1",
            bookLanguage = "en",
            activeModelId = null,
            settings = settings,
            dictionaries = listOf(dictGlobal, dictBook),
            entries = entries,
            customRules = listOf(CustomReadingRule("Zhongzhou", "Jong-joe", isRegex = false, enabled = true))
        )

        assertEquals(2, segments.size)
        // Original text is preserved untouched!
        assertEquals("Qin Ming bowed[1] to Dr. Xuanji.", segments[0].originalText)
        assertEquals(
            segments[0].originalText,
            paragraphText.substring(segments[0].startOffsetInParagraph, segments[0].endOffsetInParagraph)
        )
        // Spoken text applies book override + Dr. normalization + footnote stripping
        assertEquals("Cheen Meeng bowed to Doctor Shoo-en-jee.", segments[0].spokenText)
        // Voice instruction stripped and custom reading rule applied
        assertEquals("They entered Jong-joe.", segments[1].spokenText)
    }

    @Test
    fun `whole word mode does not match substrings`() {
        val entries = listOf(
            PronunciationEntryRecord(
                id = "e-qi", dictionaryId = "d-global", originalText = "Qi",
                spokenPronunciation = "Chee", language = "en",
                scope = PronunciationScope.GLOBAL, matchMode = PronunciationMatchMode.WHOLE_WORD,
                caseSensitive = false, priority = 100, isEnabled = true, createdAt = 1L, updatedAt = 1L
            )
        )
        val res = PronunciationPipeline.transformText(
            originalText = "Quietly circulating Qi inside his core.",
            bookId = null,
            fallbackLanguage = "en",
            activeModelId = null,
            settings = SpeechSettingsRecord(),
            dictionaries = listOf(dictGlobal),
            entries = entries
        )
        assertTrue(res.spokenText.startsWith("Quietly"))
        assertTrue(res.spokenText.contains("Chee"))
    }

    @Test
    fun `word token mapper preserves original offsets for pinyin overrides and hindi matras`() {
        val sentence = "Qin Ming looked at Xuanji, then bowed."
        val rules = listOf(
            AppliedPronunciationRule("Qin Ming", "Chin Ming", "GLOBAL"),
            AppliedPronunciationRule("Xuanji", "Shoo-en-jee", "GLOBAL")
        )
        val tokens = WordTokenMapper.tokenizeSentence(sentence, rules)
        assertEquals(listOf("Qin", "Ming", "looked", "at", "Xuanji", "then", "bowed"), tokens.map { it.text })
        tokens.forEach { t ->
            assertEquals(t.text, sentence.substring(t.startOffsetInSentence, t.endOffsetInSentence))
        }
        // "Xuanji" (index 4) picks up expanded spoken syllable weight from "Shoo-en-jee" (>= 3)
        assertTrue(tokens[4].estimatedSyllables >= 3)
        assertTrue(tokens[4].isClauseBreakAfter)

        // Hindi Devanagari combining matras stay whole inside each word token
        val hiSentence = "गीतांजलि और प्रथम अध्याय।"
        val hiTokens = WordTokenMapper.tokenizeSentence(hiSentence)
        assertEquals(listOf("गीतांजलि", "और", "प्रथम", "अध्याय"), hiTokens.map { it.text })
        hiTokens.forEach { t ->
            assertEquals(t.text, hiSentence.substring(t.startOffsetInSentence, t.endOffsetInSentence))
        }
    }
}
