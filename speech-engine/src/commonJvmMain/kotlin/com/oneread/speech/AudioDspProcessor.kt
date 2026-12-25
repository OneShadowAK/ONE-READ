package com.oneread.speech

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Lightweight, real-time PCM DSP processor for:
 * 1. Pitch shifting (WSOLA overlap-add time-stretch + linear resampling) so pitch control
 *    genuinely works across all VITS/Kokoro/Kitten/Matcha models while preserving tempo.
 * 2. Volume scaling.
 * 3. Chapter transition chime and trailing pause silence generation.
 */
object AudioDspProcessor {

    fun process(
        samples: FloatArray,
        sampleRate: Int,
        pitch: Float,
        volume: Float,
        trailingSilenceMs: Int = 0
    ): FloatArray {
        val safePitch = pitch.coerceIn(0.70f, 1.45f)
        val safeVol = volume.coerceIn(0f, 1.2f)

        var processed = if (abs(safePitch - 1.0f) < 0.015f || samples.size < sampleRate / 10) {
            samples
        } else {
            shiftPitchPreserveTempo(samples, sampleRate, safePitch)
        }

        if (abs(safeVol - 1.0f) >= 0.01f) {
            processed = FloatArray(processed.size) { i ->
                (processed[i] * safeVol).coerceIn(-1.0f, 1.0f)
            }
        }

        if (trailingSilenceMs > 0 && sampleRate > 0) {
            val padSamples = ((sampleRate.toLong() * trailingSilenceMs.coerceIn(0, 5000)) / 1000L).toInt()
            if (padSamples > 0) {
                val out = FloatArray(processed.size + padSamples)
                processed.copyInto(out)
                return out
            }
        }
        return processed
    }

    /**
     * Shifts pitch by [pitchFactor] (>1 raises pitch, <1 lowers pitch) while preserving duration.
     * Steps: WSOLA time-scale by [pitchFactor], then resample back by 1/[pitchFactor].
     */
    fun shiftPitchPreserveTempo(input: FloatArray, sampleRate: Int, pitchFactor: Float): FloatArray {
        if (input.isEmpty()) return input
        val stretched = wsolaTimeScale(input, sampleRate, stretchFactor = pitchFactor)
        val targetLen = input.size
        val output = FloatArray(targetLen)
        val ratio = (stretched.size - 1).toDouble() / (targetLen - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until targetLen) {
            val pos = i * ratio
            val idx0 = pos.toInt().coerceIn(0, stretched.lastIndex)
            val idx1 = (idx0 + 1).coerceAtMost(stretched.lastIndex)
            val frac = (pos - idx0).toFloat()
            output[i] = (stretched[idx0] * (1f - frac) + stretched[idx1] * frac).coerceIn(-1.0f, 1.0f)
        }
        return output
    }

    private fun wsolaTimeScale(input: FloatArray, sampleRate: Int, stretchFactor: Float): FloatArray {
        val winSize = (sampleRate * 0.036).roundToInt().coerceIn(256, 2048) and 0xFFFE
        val halfWin = winSize / 2
        val searchRadius = (halfWin / 2).coerceAtLeast(32)
        val outLen = (input.size * stretchFactor).roundToInt().coerceAtLeast(winSize)
        val out = FloatArray(outLen + winSize)
        val norm = FloatArray(outLen + winSize)

        val hann = FloatArray(winSize) { i ->
            (0.5 * (1.0 - cos(2.0 * PI * i / (winSize - 1)))).toFloat()
        }

        val synthHop = halfWin
        val analysisHop = (synthHop / stretchFactor).coerceAtLeast(16f)

        var outPos = 0
        var inCursor = 0f

        while (outPos + winSize <= out.size && inCursor.toInt() + winSize < input.size) {
            val nominalIn = inCursor.toInt()
            val bestIn = if (outPos == 0) {
                nominalIn
            } else {
                findBestOverlapOffset(input, out, outPos, nominalIn, halfWin, searchRadius)
            }
            for (i in 0 until winSize) {
                val srcIdx = (bestIn + i).coerceIn(0, input.lastIndex)
                val w = hann[i]
                out[outPos + i] += input[srcIdx] * w
                norm[outPos + i] += w
            }
            outPos += synthHop
            inCursor += analysisHop
        }

        for (i in 0 until outLen) {
            if (norm[i] > 1e-4f) {
                out[i] = (out[i] / norm[i]).coerceIn(-1.0f, 1.0f)
            }
        }
        return out.copyOf(outLen)
    }

    private fun findBestOverlapOffset(
        input: FloatArray,
        out: FloatArray,
        outPos: Int,
        nominalIn: Int,
        overlapLen: Int,
        searchRadius: Int
    ): Int {
        var bestIdx = nominalIn
        var bestScore = Float.NEGATIVE_INFINITY
        val minIdx = (nominalIn - searchRadius).coerceAtLeast(0)
        val maxIdx = (nominalIn + searchRadius).coerceAtMost(input.size - overlapLen - 1)
        if (minIdx > maxIdx) return nominalIn.coerceIn(0, (input.size - overlapLen - 1).coerceAtLeast(0))

        // Coarse step=4 search for fast CPU execution
        var cand = minIdx
        while (cand <= maxIdx) {
            var dot = 0f
            var i = 0
            while (i < overlapLen) {
                dot += input[cand + i] * out[outPos + i]
                i += 2
            }
            if (dot > bestScore) {
                bestScore = dot
                bestIdx = cand
            }
            cand += 4
        }
        return bestIdx
    }

    /**
     * Generates a gentle 2-note harmonic chime for chapter transitions or audio diagnostics.
     */
    fun generateChime(sampleRate: Int = 22050): SynthesizedAudio {
        val durMs = 360L
        val count = ((sampleRate * durMs) / 1000L).toInt()
        val samples = FloatArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val env = sin(PI * i / count.toDouble()).toFloat()
            val freq = if (i < count / 2) 523.25 else 659.25 // C5 -> E5 gentle fifth/third chime
            (sin(2.0 * PI * freq * t).toFloat() * 0.22f * env)
        }
        return SynthesizedAudio(samples, sampleRate, 1L)
    }

    /**
     * Measures trailing natural silence encoded inside the generated waveform (below -54 dBFS)
     * so diagnostics can distinguish model-generated tail silence from pipeline-introduced gaps.
     */
    fun measureTrailingSilenceMs(samples: FloatArray, sampleRate: Int): Long {
        if (samples.isEmpty() || sampleRate <= 0) return 0L
        val threshold = 0.002f // ~ -54 dBFS
        var silentSamples = 0
        for (i in samples.lastIndex downTo 0) {
            if (abs(samples[i]) > threshold) break
            silentSamples++
        }
        return (silentSamples.toLong() * 1000L) / sampleRate.toLong()
    }
}
