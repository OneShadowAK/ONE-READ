package com.oneread.speech

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Writes synthesized float PCM audio to 16-bit mono WAV files inside a bounded LRU cache directory.
 */
class AudioWavCache(
    private val cacheDirPath: String,
    private var maxBytes: Long = 64L * 1024L * 1024L
) {
    private val dir: File = File(cacheDirPath).apply { mkdirs() }

    fun setMaxSizeMb(maxMb: Int) {
        maxBytes = maxMb.coerceIn(8, 512).toLong() * 1024L * 1024L
        pruneIfNeeded()
    }

    fun cacheKey(
        modelId: String,
        speakerId: Int,
        speed: Float,
        pitch: Float = 1.0f,
        trailingPauseMs: Int = 0,
        text: String
    ): String {
        val raw = "$modelId|$speakerId|${"%.2f".format(speed)}|${"%.2f".format(pitch)}|$trailingPauseMs|$text"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    fun getCachedFile(key: String): File? {
        val f = File(dir, "$key.wav")
        return if (f.exists() && f.length() > 44L) {
            f.setLastModified(System.currentTimeMillis())
            f
        } else null
    }

    fun writeWav(key: String, audio: SynthesizedAudio): File {
        dir.mkdirs()
        val outFile = File(dir, "$key.wav")
        val tmpFile = File(dir, "$key.wav.tmp")
        writePcm16MonoWav(tmpFile, audio.samples, audio.sampleRate)
        if (outFile.exists()) outFile.delete()
        tmpFile.renameTo(outFile)
        pruneIfNeeded()
        return outFile
    }

    fun clearAll() {
        dir.listFiles()?.forEach { it.delete() }
    }

    fun currentSizeBytes(): Long {
        return dir.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
    }

    private fun pruneIfNeeded() {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".wav") } ?: return
        var total = files.sumOf { it.length() }
        if (total <= maxBytes) return
        val sorted = files.sortedBy { it.lastModified() }
        for (f in sorted) {
            if (total <= (maxBytes * 3) / 4) break
            val len = f.length()
            if (f.delete()) {
                total -= len
                WordTimingAligner.sidecarFileForWav(f).delete()
            }
        }
    }

    companion object {
        private val reusableConversionLock = Any()
        private var reusablePcmBuffer = ByteArray(65536)

        /**
         * Converts float [-1.0, 1.0] samples to 16-bit signed little-endian PCM bytes.
         * Returns a clean trimmed ByteArray while performing encoding through a reusable buffer.
         */
        fun floatToPcm16LeBytes(samples: FloatArray): ByteArray {
            val outSize = samples.size * 2
            synchronized(reusableConversionLock) {
                if (reusablePcmBuffer.size < outSize) {
                    reusablePcmBuffer = ByteArray(outSize)
                }
                val buf = reusablePcmBuffer
                var p = 0
                for (sample in samples) {
                    val clamped = sample.coerceIn(-1.0f, 1.0f)
                    val s = (clamped * 32767.0f).toInt().toShort().toInt()
                    buf[p++] = (s and 0xFF).toByte()
                    buf[p++] = ((s ushr 8) and 0xFF).toByte()
                }
                return buf.copyOf(outSize)
            }
        }

        fun writePcm16MonoWavBytes(file: File, pcm16Bytes: ByteArray, sampleRate: Int) {
            val dataSize = pcm16Bytes.size
            val totalDataLen = dataSize + 36
            val byteRate = sampleRate * 2

            BufferedOutputStream(FileOutputStream(file), 32 * 1024).use { out ->
                out.write("RIFF".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, totalDataLen)
                out.write("WAVE".toByteArray(Charsets.US_ASCII))
                out.write("fmt ".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, 16)
                writeShortLE(out, 1)
                writeShortLE(out, 1)
                writeIntLE(out, sampleRate)
                writeIntLE(out, byteRate)
                writeShortLE(out, 2)
                writeShortLE(out, 16)
                out.write("data".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, dataSize)
                out.write(pcm16Bytes)
            }
        }

        fun writePcm16MonoWav(file: File, samples: FloatArray, sampleRate: Int) {
            val dataSize = samples.size * 2
            val totalDataLen = dataSize + 36
            val byteRate = sampleRate * 2

            BufferedOutputStream(FileOutputStream(file), 32 * 1024).use { out ->
                // RIFF header
                out.write("RIFF".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, totalDataLen)
                out.write("WAVE".toByteArray(Charsets.US_ASCII))
                // fmt chunk
                out.write("fmt ".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, 16) // PCM chunk size
                writeShortLE(out, 1) // PCM format
                writeShortLE(out, 1) // mono
                writeIntLE(out, sampleRate)
                writeIntLE(out, byteRate)
                writeShortLE(out, 2) // block align
                writeShortLE(out, 16) // bits per sample
                // data chunk
                out.write("data".toByteArray(Charsets.US_ASCII))
                writeIntLE(out, dataSize)

                val pcmBuf = ByteArray(4096)
                var bufPos = 0
                for (sample in samples) {
                    val clamped = sample.coerceIn(-1.0f, 1.0f)
                    val s = (clamped * 32767.0f).toInt().toShort()
                    pcmBuf[bufPos++] = (s.toInt() and 0xFF).toByte()
                    pcmBuf[bufPos++] = ((s.toInt() ushr 8) and 0xFF).toByte()
                    if (bufPos == pcmBuf.size) {
                        out.write(pcmBuf)
                        bufPos = 0
                    }
                }
                if (bufPos > 0) {
                    out.write(pcmBuf, 0, bufPos)
                }
            }
        }

        private fun writeIntLE(out: BufferedOutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
            out.write((value ushr 16) and 0xFF)
            out.write((value ushr 24) and 0xFF)
        }

        private fun writeShortLE(out: BufferedOutputStream, value: Int) {
            out.write(value and 0xFF)
            out.write((value ushr 8) and 0xFF)
        }

        data class DecodedWavPcm(
            val sampleRate: Int,
            val channels: Int,
            val bitsPerSample: Int,
            val pcmBytes: ByteArray
        )

        /**
         * Reads a standard PCM RIFF/WAVE file into raw PCM bytes + format metadata without JavaSound dependencies.
         */
        fun parseWavFile(file: File): DecodedWavPcm? {
            if (!file.exists() || file.length() <= 44L) return null
            val bytes = file.readBytes()
            if (bytes.size < 44) return null
            val header = String(bytes, 0, 4, Charsets.US_ASCII)
            val wave = String(bytes, 8, 4, Charsets.US_ASCII)
            if (header != "RIFF" || wave != "WAVE") return null

            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            var offset = 12
            var channels = 1
            var sampleRate = 22050
            var bitsPerSample = 16
            var dataOffset = -1
            var dataSize = 0

            while (offset + 8 <= bytes.size) {
                val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                val chunkSize = bb.getInt(offset + 4)
                val payloadOffset = offset + 8
                if (chunkId == "fmt " && payloadOffset + 16 <= bytes.size) {
                    channels = bb.getShort(payloadOffset + 2).toInt().coerceAtLeast(1)
                    sampleRate = bb.getInt(payloadOffset + 4).coerceAtLeast(8000)
                    bitsPerSample = bb.getShort(payloadOffset + 14).toInt().coerceAtLeast(8)
                } else if (chunkId == "data") {
                    dataOffset = payloadOffset
                    dataSize = minOf(chunkSize, bytes.size - payloadOffset).coerceAtLeast(0)
                    break
                }
                offset = payloadOffset + chunkSize + (chunkSize and 1)
            }

            if (dataOffset < 0 || dataSize <= 0) return null
            return DecodedWavPcm(
                sampleRate = sampleRate,
                channels = channels,
                bitsPerSample = bitsPerSample,
                pcmBytes = bytes.copyOfRange(dataOffset, dataOffset + dataSize)
            )
        }
    }
}
