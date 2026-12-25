package com.oneread.update

import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.io.File
import java.security.MessageDigest
import java.util.Base64

/**
 * Pure BouncyCastle Ed25519 signature verifier and SHA-256 helper.
 * Works consistently across Android API 26+, Linux JDK 17/21, and Windows JDK 17/21
 * without relying on API 33+ platform Ed25519 JCA providers.
 */
object Ed25519Verifier {
    private const val PUBLIC_KEY_BYTES = 32
    private const val SIGNATURE_BYTES = 64

    fun verify(
        rawMessage: ByteArray,
        signatureBase64: String,
        publicKeyRawBase64: String = UpdateConfig.EMBEDDED_ED25519_PUBLIC_KEY_B64
    ): Boolean {
        return runCatching {
            val cleanedSig = signatureBase64.filterNot { it.isWhitespace() }
            val cleanedKey = publicKeyRawBase64.filterNot { it.isWhitespace() }
            val sigBytes = Base64.getDecoder().decode(cleanedSig)
            val keyBytes = Base64.getDecoder().decode(cleanedKey)
            if (keyBytes.size != PUBLIC_KEY_BYTES || sigBytes.size != SIGNATURE_BYTES) {
                return false
            }
            val pubKey = Ed25519PublicKeyParameters(keyBytes, 0)
            val signer = Ed25519Signer()
            signer.init(false, pubKey)
            signer.update(rawMessage, 0, rawMessage.size)
            signer.verifySignature(sigBytes)
        }.getOrDefault(false)
    }

    fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.toLowerHex()
    }

    fun computeSha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(64 * 1024).use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = inp.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().toLowerHex()
    }

    private fun ByteArray.toLowerHex(): String {
        val hexChars = "0123456789abcdef"
        val out = CharArray(size * 2)
        for (i in indices) {
            val v = this[i].toInt() and 0xFF
            out[i * 2] = hexChars[v ushr 4]
            out[i * 2 + 1] = hexChars[v and 0x0F]
        }
        return String(out)
    }
}
