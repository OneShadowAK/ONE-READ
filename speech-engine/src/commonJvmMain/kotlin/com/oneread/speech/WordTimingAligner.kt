package com.oneread.speech

import com.oneread.document.WordToken
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Generates word-level timing alignments synchronized to synthesized audio PCM envelopes
 * and phonetic syllable weights (derived from the spoken/dictionary-mapped representation
 * while preserving exact original displayed character offsets).
 */
object WordTimingAligner {

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Builds approximate acoustic-envelope-anchored word timings across voiced segments of [speechSamples].
     * [speechSamples] must contain the synthesized sentence speech BEFORE trailing inter-sentence silence padding.
     */
    fun buildAcousticAlignment(
        sentenceText: String,
        tokens: List<WordToken>,
        speechSamples: FloatArray,
        sampleRate: Int
    ): SentenceWordAlignment {
        if (tokens.isEmpty() || speechSamples.isEmpty() || sampleRate <= 0) {
            return SentenceWordAlignment(
                sentenceText = sentenceText,
                timings = emptyList(),
                source = AlignmentSource.ACOUSTIC_APPROXIMATE,
                speechStartMs = 0L,
                speechEndMs = 0L
            )
        }

        val frameMs = 10
        val frameSize = ((sampleRate * frameMs) / 1000).coerceAtLeast(64)
        val numFrames = speechSamples.size / frameSize
        val totalAudioMs = (speechSamples.size.toLong() * 1000L) / sampleRate

        if (numFrames <= 2) {
            return buildUniformProportional(sentenceText, tokens, 0L, totalAudioMs.coerceAtLeast(50L))
        }

        val rmsFrames = FloatArray(numFrames)
        var peakRms = 0f
        for (f in 0 until numFrames) {
            val base = f * frameSize
            var sumSq = 0.0
            for (j in 0 until frameSize) {
                val s = speechSamples[base + j]
                sumSq += s * s
            }
            val rms = sqrt(sumSq / frameSize).toFloat()
            rmsFrames[f] = rms
            if (rms > peakRms) peakRms = rms
        }

        if (peakRms < 0.002f) {
            return buildUniformProportional(sentenceText, tokens, 0L, totalAudioMs.coerceAtLeast(50L))
        }

        val threshold = max(0.004f, peakRms * 0.08f)
        val firstActiveFrame = rmsFrames.indexOfFirst { it >= threshold }.let { if (it < 0) 0 else it }
        val lastActiveFrame = rmsFrames.indexOfLast { it >= threshold }.let { if (it < 0) numFrames - 1 else it }

        val speechStartMs = (firstActiveFrame.toLong() * frameMs).coerceIn(0L, totalAudioMs)
        val speechEndMs = (((lastActiveFrame + 1).toLong() * frameMs) + 20L).coerceIn(speechStartMs + 40L, totalAudioMs.coerceAtLeast(speechStartMs + 40L))

        // Detect internal silence pauses >= 80ms (8 frames) between clauses
        val pauseMidpointsMs = mutableListOf<Long>()
        var f = firstActiveFrame + 1
        while (f < lastActiveFrame) {
            if (rmsFrames[f] < threshold) {
                val sStart = f
                while (f < lastActiveFrame && rmsFrames[f] < threshold) f++
                val silentFrames = f - sStart
                if (silentFrames >= 8) {
                    val midFrame = (sStart + f) / 2
                    pauseMidpointsMs += (midFrame.toLong() * frameMs).coerceIn(speechStartMs + 20L, speechEndMs - 20L)
                }
            } else {
                f++
            }
        }

        // Pair internal acoustic pauses with punctuation clause breaks when counts align cleanly
        val clauseTokenIndices = tokens.dropLast(1).filter { it.isClauseBreakAfter }.map { it.wordIndex }
        if (pauseMidpointsMs.isNotEmpty() && pauseMidpointsMs.size == clauseTokenIndices.size) {
            val timings = mutableListOf<WordTiming>()
            var segStartToken = 0
            var segStartMs = speechStartMs
            for (k in clauseTokenIndices.indices) {
                val breakAfterToken = clauseTokenIndices[k]
                val segEndMs = pauseMidpointsMs[k]
                val slice = tokens.subList(segStartToken, breakAfterToken + 1)
                timings += distributeSegment(slice, segStartMs, segEndMs)
                segStartToken = breakAfterToken + 1
                segStartMs = segEndMs
            }
            if (segStartToken <= tokens.lastIndex) {
                val tailSlice = tokens.subList(segStartToken, tokens.size)
                timings += distributeSegment(tailSlice, segStartMs, speechEndMs)
            }
            return SentenceWordAlignment(
                sentenceText = sentenceText,
                timings = timings,
                source = AlignmentSource.ACOUSTIC_APPROXIMATE,
                speechStartMs = speechStartMs,
                speechEndMs = speechEndMs
            )
        }

        return buildUniformProportional(sentenceText, tokens, speechStartMs, speechEndMs)
    }

    /**
     * Fallback alignment when loading an already-cached WAV file that lacks a sidecar .align.json:
     * parses the 16-bit PCM samples, trims [trailingPauseMs], and analyzes its RMS envelope.
     */
    fun buildFromWavFile(
        sentenceText: String,
        tokens: List<WordToken>,
        wavFile: File,
        trailingPauseMs: Int
    ): SentenceWordAlignment? {
        if (!wavFile.exists() || wavFile.length() <= 44L) return null
        val bytes = runCatching { wavFile.readBytes() }.getOrNull() ?: return null
        if (bytes.size < 44) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var sampleRate = 22050
        var dataOffset = -1
        var dataSize = 0
        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(offset + 4)
            val payload = offset + 8
            if (chunkId == "fmt " && payload + 16 <= bytes.size) {
                sampleRate = bb.getInt(payload + 4)
            } else if (chunkId == "data") {
                dataOffset = payload
                dataSize = minOf(chunkSize, bytes.size - payload).coerceAtLeast(0)
                break
            }
            offset = payload + chunkSize + (chunkSize and 1)
        }
        if (dataOffset < 0 || dataSize <= 0 || sampleRate <= 0) return null
        val totalSamples = dataSize / 2
        val trailingSamples = ((sampleRate.toLong() * trailingPauseMs.coerceAtLeast(0)) / 1000L).toInt()
        val speechSampleCount = (totalSamples - trailingSamples).coerceAtLeast(1)
        val samples = FloatArray(speechSampleCount) { idx ->
            val s = bb.getShort(dataOffset + idx * 2)
            s / 32767f
        }
        return buildAcousticAlignment(sentenceText, tokens, samples, sampleRate)
    }

    fun wordAtPosition(alignment: SentenceWordAlignment?, positionMs: Long): WordTiming? {
        if (alignment == null || alignment.timings.isEmpty()) return null
        if (positionMs > alignment.speechEndMs + 120L) return null
        val clamped = positionMs.coerceIn(alignment.timings.first().startMs, alignment.timings.last().endMs - 1L)
        var lo = 0
        var hi = alignment.timings.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val item = alignment.timings[mid]
            when {
                clamped < item.startMs -> hi = mid - 1
                clamped >= item.endMs -> lo = mid + 1
                else -> return item
            }
        }
        return alignment.timings.minByOrNull { abs((it.startMs + it.endMs) / 2L - clamped) }
    }

    fun sidecarFileForWav(wavFile: File): File {
        return File(wavFile.parentFile, "${wavFile.nameWithoutExtension}.align.json")
    }

    fun saveSidecar(wavFile: File, alignment: SentenceWordAlignment) {
        runCatching {
            sidecarFileForWav(wavFile).writeText(json.encodeToString(alignment), Charsets.UTF_8)
        }
    }

    fun loadSidecar(wavFile: File): SentenceWordAlignment? {
        val f = sidecarFileForWav(wavFile)
        if (!f.exists() || !f.isFile) return null
        return runCatching {
            json.decodeFromString<SentenceWordAlignment>(f.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    private fun buildUniformProportional(
        sentenceText: String,
        tokens: List<WordToken>,
        speechStartMs: Long,
        speechEndMs: Long
    ): SentenceWordAlignment {
        val timings = distributeSegment(tokens, speechStartMs, speechEndMs)
        return SentenceWordAlignment(
            sentenceText = sentenceText,
            timings = timings,
            source = AlignmentSource.ACOUSTIC_APPROXIMATE,
            speechStartMs = speechStartMs,
            speechEndMs = speechEndMs
        )
    }

    private fun distributeSegment(
        slice: List<WordToken>,
        startMs: Long,
        endMs: Long
    ): List<WordTiming> {
        if (slice.isEmpty()) return emptyList()
        val spanMs = (endMs - startMs).coerceAtLeast(slice.size.toLong() * 20L)
        val weights = slice.map { tok ->
            tok.estimatedSyllables.toFloat().coerceAtLeast(1f) + (tok.pauseWeight * 0.5f)
        }
        val totalWeight = weights.sum().coerceAtLeast(1f)
        var cursorMs = startMs.toDouble()
        return slice.mapIndexed { idx, tok ->
            val wStart = cursorMs.toLong()
            val portion = (weights[idx] / totalWeight) * spanMs
            cursorMs += portion
            val wEnd = if (idx == slice.lastIndex) startMs + spanMs else cursorMs.toLong().coerceAtLeast(wStart + 10L)
            WordTiming(
                wordIndex = tok.wordIndex,
                wordText = tok.text,
                startOffsetInSentence = tok.startOffsetInSentence,
                endOffsetInSentence = tok.endOffsetInSentence,
                startMs = wStart,
                endMs = wEnd
            )
        }
    }
}
