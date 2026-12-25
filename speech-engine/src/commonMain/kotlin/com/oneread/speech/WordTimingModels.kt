package com.oneread.speech

import kotlinx.serialization.Serializable

@Serializable
enum class AlignmentSource {
    EXACT_TIMESTAMPS,
    ACOUSTIC_APPROXIMATE
}

@Serializable
data class WordTiming(
    val wordIndex: Int,
    val wordText: String,
    val startOffsetInSentence: Int,
    val endOffsetInSentence: Int,
    val startMs: Long,
    val endMs: Long
)

@Serializable
data class SentenceWordAlignment(
    val sentenceText: String,
    val timings: List<WordTiming>,
    val source: AlignmentSource,
    val speechStartMs: Long,
    val speechEndMs: Long
)
