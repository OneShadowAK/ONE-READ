package com.oneread.document

import com.oneread.database.CustomReadingRule
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.SpeechSettingsRecord
import kotlinx.serialization.Serializable

@Serializable
data class PronunciationDictionaryBundle(
    val version: Int = 1,
    val dictionary: PronunciationDictionaryRecord,
    val entries: List<PronunciationEntryRecord>
)

data class AppliedPronunciationRule(
    val original: String,
    val replacement: String,
    val scope: String
)

data class TransformedTextResult(
    val originalText: String,
    val spokenText: String,
    val detectedLanguage: String,
    val appliedRules: List<AppliedPronunciationRule>
)

data class PreparedSentenceSegment(
    val sentenceIndex: Int,
    val originalText: String,
    val spokenText: String,
    val startOffsetInParagraph: Int,
    val endOffsetInParagraph: Int,
    val detectedLanguage: String,
    val preferredVoiceId: String? = null,
    val appliedRules: List<AppliedPronunciationRule> = emptyList()
)

/**
 * Implements the reversible reading & pronunciation pipeline:
 * Original text -> Text normalization -> Custom dictionary matching ->
 * Language identification -> Pronunciation transformation -> Sentence segmentation.
 *
 * Displayed document text is NEVER altered; only TTS synthesis input is transformed,
 * while preserving original paragraph offsets for accurate highlighting.
 */
object PronunciationPipeline {

    private val footnoteMarkerRegex = Regex("""(\[\d{1,3}]|[¹²³⁴⁵⁶⁷⁸⁹⁰]+)""")
    private val voiceInstructionRegex = Regex("""\[(voice|narrator|pause|sfx):[^\]]*]""", RegexOption.IGNORE_CASE)
    private val pronunciationHintRegex = Regex("""\(pronounced\s+([^)]+)\)|\[pron:\s*([^\]]+)]""", RegexOption.IGNORE_CASE)
    private val htmlTagRegex = Regex("""</?[a-zA-Z][^>]{0,80}>""")
    private val navAndAdRegex = Regex(
        """^(advertisement|sponsored|sponsored content|cookie policy|accept all cookies|skip to content|table of contents|menu|navigation|subscribe now|sign in|log in|privacy policy|terms of service)$""",
        RegexOption.IGNORE_CASE
    )
    private val whitespaceRegex = Regex("[ \\t]+")
    private val numberedFootnoteLineRegex = Regex("""^\d{1,3}\.\s+.*""")

    private val compiledEntryRegexCache = LinkedHashMap<String, Regex?>(128, 0.75f)
    private val compiledCustomRegexCache = LinkedHashMap<String, Regex?>(64, 0.75f)

    @Suppress("UNUSED_PARAMETER")
    private fun cachedEntryRegex(entry: PronunciationEntryRecord): Regex? {
        val key = "${entry.id}|${entry.originalText}|${entry.matchMode.name}|${entry.caseSensitive}"
        synchronized(compiledEntryRegexCache) {
            if (compiledEntryRegexCache.containsKey(key)) {
                return compiledEntryRegexCache[key]
            }
        }
        val built = buildMatchRegex(entry)
        synchronized(compiledEntryRegexCache) {
            if (compiledEntryRegexCache.size >= 256) {
                val firstKey = compiledEntryRegexCache.keys.firstOrNull()
                if (firstKey != null) compiledEntryRegexCache.remove(firstKey)
            }
            compiledEntryRegexCache[key] = built
        }
        return built
    }

    private fun cachedCustomRuleRegex(rule: CustomReadingRule): Regex? {
        val key = "${rule.isRegex}|${rule.pattern}"
        synchronized(compiledCustomRegexCache) {
            if (compiledCustomRegexCache.containsKey(key)) {
                return compiledCustomRegexCache[key]
            }
        }
        val built = if (rule.isRegex) {
            runCatching { Regex(rule.pattern) }.getOrNull()
        } else {
            Regex(Regex.escape(rule.pattern))
        }
        synchronized(compiledCustomRegexCache) {
            if (compiledCustomRegexCache.size >= 128) {
                val firstKey = compiledCustomRegexCache.keys.firstOrNull()
                if (firstKey != null) compiledCustomRegexCache.remove(firstKey)
            }
            compiledCustomRegexCache[key] = built
        }
        return built
    }

    private val defaultAbbrevRules: List<Pair<Regex, String>> = listOf(
        Regex("""\bDr\.""") to "Doctor",
        Regex("""\bMr\.""") to "Mister",
        Regex("""\bMrs\.""") to "Missus",
        Regex("""\bMs\.""") to "Miz",
        Regex("""\bProf\.""") to "Professor",
        Regex("""\bvs\.""", RegexOption.IGNORE_CASE) to "versus",
        Regex("""\be\.g\.""", RegexOption.IGNORE_CASE) to "for example",
        Regex("""\bi\.e\.""", RegexOption.IGNORE_CASE) to "that is",
        Regex("""(\d+)\s*%""") to "$1 percent",
        Regex("""\s&\s""") to " and ",
        Regex("""\bkm/h\b""", RegexOption.IGNORE_CASE) to "kilometers per hour"
    )

    fun shouldSpeakParagraph(
        paragraph: ParagraphRecord,
        settings: SpeechSettingsRecord
    ): Boolean {
        val trimmed = paragraph.text.trim()
        if (settings.ignoreNavAndAds && trimmed.isNotEmpty()) {
            if (navAndAdRegex.matches(trimmed) || trimmed.startsWith("Advertisement:", ignoreCase = true)) {
                return false
            }
        }
        return when (paragraph.kind) {
            ParagraphKind.HEADING_1, ParagraphKind.HEADING_2, ParagraphKind.HEADING_3 -> settings.readChapterHeadings
            ParagraphKind.LIST_ITEM, ParagraphKind.QUOTE -> settings.readListsAndQuotes
            else -> {
                if (!settings.readFootnotes && looksLikeFootnoteParagraph(paragraph.text)) {
                    false
                } else {
                    true
                }
            }
        }
    }

    fun prepareParagraphSentences(
        paragraph: ParagraphRecord,
        bookId: String?,
        bookLanguage: String,
        activeModelId: String?,
        settings: SpeechSettingsRecord,
        dictionaries: List<PronunciationDictionaryRecord>,
        entries: List<PronunciationEntryRecord>,
        customRules: List<CustomReadingRule> = emptyList()
    ): List<PreparedSentenceSegment> {
        if (!shouldSpeakParagraph(paragraph, settings)) return emptyList()

        // 1. Segment original paragraph FIRST so displayed offsets remain exact
        val rawSentences = SentenceSplitter.split(paragraph.text, fallbackLang = bookLanguage)
        return rawSentences.mapNotNull { sent ->
            val transformed = transformText(
                originalText = sent.text,
                bookId = bookId,
                fallbackLanguage = if (bookLanguage == "hi" || sent.detectedLanguage == "hi") "hi" else "en",
                activeModelId = activeModelId,
                settings = settings,
                dictionaries = dictionaries,
                entries = entries,
                customRules = customRules
            )
            if (transformed.spokenText.isBlank()) {
                null
            } else {
                val preferredVoice = findPreferredVoiceForSentence(
                    originalText = sent.text,
                    bookId = bookId,
                    language = transformed.detectedLanguage,
                    dictionaries = dictionaries,
                    entries = entries
                )
                PreparedSentenceSegment(
                    sentenceIndex = sent.index,
                    originalText = sent.text,
                    spokenText = transformed.spokenText,
                    startOffsetInParagraph = sent.startOffset,
                    endOffsetInParagraph = sent.endOffset,
                    detectedLanguage = transformed.detectedLanguage,
                    preferredVoiceId = preferredVoice,
                    appliedRules = transformed.appliedRules
                )
            }
        }
    }

    fun transformText(
        originalText: String,
        bookId: String?,
        fallbackLanguage: String,
        activeModelId: String?,
        settings: SpeechSettingsRecord,
        dictionaries: List<PronunciationDictionaryRecord>,
        entries: List<PronunciationEntryRecord>,
        customRules: List<CustomReadingRule> = emptyList()
    ): TransformedTextResult {
        val applied = mutableListOf<AppliedPronunciationRule>()
        var working = originalText

        // Stage 1: Structural / HTML / Reading cleanup normalization
        if (settings.ignoreUnwantedHtml) {
            working = htmlTagRegex.replace(working, "")
        }
        if (settings.skipFootnoteNumbers) {
            working = footnoteMarkerRegex.replace(working, "")
        }
        if (settings.hideVoiceChangeInstructions) {
            working = voiceInstructionRegex.replace(working, "")
        }
        working = if (settings.readPronunciationInstructions) {
            pronunciationHintRegex.replace(working) { mr ->
                mr.groupValues[1].ifBlank { mr.groupValues[2] }
            }
        } else {
            pronunciationHintRegex.replace(working, "")
        }

        // Stage 2: Language identification on original text
        val detectedLang = if (SentenceSplitter.detectLanguage(originalText) == "hi") "hi" else fallbackLanguage

        // Stage 3: Custom dictionary matching (takes precedence over automatic normalization rules!)
        val enabledDictIds = dictionaries.filter { it.isEnabled }.map { it.id }.toSet()
        val eligibleEntries = entries.filter { e ->
            e.isEnabled &&
                e.dictionaryId in enabledDictIds &&
                (e.language == "all" || e.language == detectedLang) &&
                (e.scope == PronunciationScope.GLOBAL || (e.scope == PronunciationScope.BOOK && e.bookId == bookId)) &&
                (e.preferredVoiceId.isNullOrBlank() || activeModelId == null || e.preferredVoiceId == activeModelId)
        }.sortedWith(
            compareByDescending<PronunciationEntryRecord> { if (it.scope == PronunciationScope.BOOK) 1 else 0 }
                .thenByDescending { it.priority }
                .thenByDescending { it.originalText.length }
        )

        // Protect matched custom spans with placeholder tokens so automatic rules or chained dictionary entries don't corrupt them
        val protectedReplacements = mutableListOf<String>()
        for (entry in eligibleEntries) {
            val regex = cachedEntryRegex(entry) ?: continue
            working = regex.replace(working) { match ->
                val tokenIdx = protectedReplacements.size
                protectedReplacements += entry.spokenPronunciation
                applied += AppliedPronunciationRule(
                    original = match.value,
                    replacement = entry.spokenPronunciation,
                    scope = entry.scope.name
                )
                "\uE000${tokenIdx}\uE001"
            }
        }

        // Stage 4: Custom reading rules (abbreviations, numbers, symbols)
        for (rule in customRules) {
            if (!rule.enabled || rule.pattern.isBlank()) continue
            val rx = cachedCustomRuleRegex(rule) ?: continue
            if (rx.containsMatchIn(working)) {
                working = rx.replace(working, rule.replacement)
                applied += AppliedPronunciationRule(rule.pattern, rule.replacement, "CUSTOM_RULE")
            }
        }

        // Stage 5: Automatic text normalization rules (applied only outside custom dictionary spans)
        if (settings.normalizeTextRules) {
            for ((rx, repl) in defaultAbbrevRules) {
                if (rx.containsMatchIn(working)) {
                    working = rx.replace(working, repl)
                }
            }
        }

        // Unwrap protected custom pronunciation tokens
        for (i in protectedReplacements.indices) {
            working = working.replace("\uE000${i}\uE001", protectedReplacements[i])
        }

        val cleanedSpoken = whitespaceRegex.replace(working, " ").trim()
        return TransformedTextResult(
            originalText = originalText,
            spokenText = cleanedSpoken,
            detectedLanguage = detectedLang,
            appliedRules = applied
        )
    }

    private fun findPreferredVoiceForSentence(
        originalText: String,
        bookId: String?,
        language: String,
        dictionaries: List<PronunciationDictionaryRecord>,
        entries: List<PronunciationEntryRecord>
    ): String? {
        val enabledDictIds = dictionaries.filter { it.isEnabled }.map { it.id }.toSet()
        return entries.firstOrNull { e ->
            e.isEnabled &&
                e.dictionaryId in enabledDictIds &&
                !e.preferredVoiceId.isNullOrBlank() &&
                (e.language == "all" || e.language == language) &&
                (e.scope == PronunciationScope.GLOBAL || e.bookId == bookId) &&
                (cachedEntryRegex(e)?.containsMatchIn(originalText) == true)
        }?.preferredVoiceId
    }

    private fun buildMatchRegex(entry: PronunciationEntryRecord): Regex? {
        val raw = entry.originalText.trim()
        if (raw.isEmpty()) return null
        val escaped = Regex.escape(raw)
        val options = if (entry.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
        return when (entry.matchMode) {
            PronunciationMatchMode.EXACT -> Regex("^$escaped$", options)
            PronunciationMatchMode.PHRASE -> Regex(escaped, options)
            PronunciationMatchMode.WHOLE_WORD -> Regex("""(?<!\p{L})$escaped(?!\p{L})""", options)
        }
    }

    private fun looksLikeFootnoteParagraph(text: String): Boolean {
        val trimmed = text.trim()
        return trimmed.startsWith("[") && trimmed.indexOf(']') in 2..4 ||
            trimmed.startsWith("Footnote ", ignoreCase = true) ||
            numberedFootnoteLineRegex.matches(trimmed)
    }
}
