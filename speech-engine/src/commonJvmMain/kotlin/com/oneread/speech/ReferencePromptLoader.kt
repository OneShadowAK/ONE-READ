package com.oneread.speech

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class LoadedReferenceAudio(
    val samples: FloatArray,
    val sampleRate: Int,
    val transcript: String
)

internal object ReferencePromptLoader {

    fun loadDefaultOrError(config: TtsModelLaunchConfig): LoadedReferenceAudio {
        val explicitFile = config.referenceAudioPath?.takeIf { it.isNotBlank() }?.let(::File)
        val modelRoot = File(config.onnxModelPath).parentFile
        val wavFile = explicitFile?.takeIf { it.exists() && it.isFile }
            ?: File(modelRoot, "test_wavs").takeIf { it.exists() && it.isDirectory }
                ?.listFiles()?.firstOrNull { it.extension.equals("wav", ignoreCase = true) }
            ?: error("Experimental zero-shot model requires a reference WAV prompt under test_wavs/ or custom path.")

        val transcript = config.referenceText?.takeIf { it.isNotBlank() }
            ?: "Hello from ONE READ offline reader."

        val bytes = wavFile.readBytes()
        if (bytes.size < 44) error("Reference audio WAV is invalid: ${wavFile.name}")
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var channels = 1
        var sampleRate = 24000
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0
        while (offset + 8 <= bytes.size) {
            val id = String(bytes, offset, 4, Charsets.US_ASCII)
            val sz = bb.getInt(offset + 4)
            val payload = offset + 8
            if (id == "fmt " && payload + 16 <= bytes.size) {
                channels = bb.getShort(payload + 2).toInt().coerceAtLeast(1)
                sampleRate = bb.getInt(payload + 4).coerceAtLeast(8000)
                bitsPerSample = bb.getShort(payload + 14).toInt().coerceAtLeast(8)
            } else if (id == "data") {
                dataOffset = payload
                dataSize = minOf(sz, bytes.size - payload).coerceAtLeast(0)
                break
            }
            offset = payload + sz + (sz and 1)
        }
        if (dataOffset < 0 || dataSize <= 0) error("No PCM data chunk found in ${wavFile.name}")

        val frameBytes = (bitsPerSample / 8) * channels
        val sampleCount = (dataSize / frameBytes).coerceAtLeast(1)
        val floats = FloatArray(sampleCount)
        if (bitsPerSample == 16) {
            for (i in 0 until sampleCount) {
                val sample = bb.getShort(dataOffset + i * frameBytes).toFloat() / 32768.0f
                floats[i] = sample.coerceIn(-1.0f, 1.0f)
            }
        }
        return LoadedReferenceAudio(floats, sampleRate, transcript)
    }
}
