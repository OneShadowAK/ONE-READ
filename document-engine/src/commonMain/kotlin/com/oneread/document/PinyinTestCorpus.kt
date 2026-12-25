package com.oneread.document

/**
 * Dedicated pronunciation & cultivation test corpus for benchmarking English, multilingual,
 * and custom dictionary rules against real novel prose containing Chinese Pinyin names.
 */
object PinyinTestCorpus {

    data class CorpusItem(
        val id: String,
        val category: String,
        val text: String
    )

    val defaultItems: List<CorpusItem> = listOf(
        CorpusItem(
            id = "pinyin-names-1",
            category = "Chinese Pinyin Names",
            text = "Qin Ming looked across the courtyard toward Li Weiyi, Su Mohua, and Elder Xuanji."
        ),
        CorpusItem(
            id = "pinyin-places-1",
            category = "Chinese Place Names",
            text = "The caravan departed Zhongzhou before dawn and reached the mist-veiled peaks of Qingshan."
        ),
        CorpusItem(
            id = "cultivation-terms-1",
            category = "Cultivation Terminology",
            text = "Circulating pure Qi through his Dantian and meridians, the Daoist disciple forged a Golden Core inside the Jianghu."
        ),
        CorpusItem(
            id = "mixed-english-pinyin-1",
            category = "Mixed English & Pinyin",
            text = "Though Dr. Chen warned Qin Ming to wait, Xuanji activated the 3rd formation at 100% power vs. the Crimson Sect."
        ),
        CorpusItem(
            id = "numbers-abbrev-1",
            category = "Numbers & Abbreviations",
            text = "Prof. Lin measured 42.5 km/h winds at Mt. Tai, i.e. roughly 15% stronger than last winter."
        ),
        CorpusItem(
            id = "long-novel-paragraph",
            category = "Long Novel Paragraph",
            text = "Under the silver moonlight of Zhongzhou, Qin Ming adjusted his robes and nodded quietly to Li Weiyi. Neither Su Mohua nor Xuanji spoke a word, for every elder in the pavilion knew that condensing a Nascent Soul demanded absolute focus across all twelve meridians. If the spiritual Qi surged even half a breath too early, three years of secluded cultivation would scatter like ash in the wind."
        )
    )

    /**
     * Audition templates users can inspect/customize in the Pronunciation Dictionary UI.
     * Never silently applied unless explicitly added by the user.
     */
    val starterTemplates: List<Pair<String, String>> = listOf(
        "Qin Ming" to "Chin Ming",
        "Li Weiyi" to "Lee Way-ee",
        "Su Mohua" to "Soo Mo-hwah",
        "Xuanji" to "Shoo-en-jee",
        "Zhongzhou" to "Jong-joe",
        "Qingshan" to "Ching-shahn",
        "Dantian" to "Dahn-tee-en",
        "Jianghu" to "Jyahng-hoo",
        "Qi" to "Chee",
        "Daoist" to "Dow-ist"
    )
}
