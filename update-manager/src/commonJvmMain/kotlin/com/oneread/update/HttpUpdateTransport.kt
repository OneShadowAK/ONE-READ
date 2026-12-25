package com.oneread.update

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Dependency-free HTTPS transport using HttpURLConnection (works on Android API 26+ & JVM 17/21).
 * Strictly enforces HTTPS on initial requests and every redirect hop.
 */
class HttpUpdateTransport(
    private val connectTimeoutMs: Int = 12_000,
    private val readTimeoutMs: Int = 30_000,
    private val maxRedirects: Int = 6,
    private val maxManifestBytes: Long = 2L * 1024L * 1024L
) : UpdateTransport {

    override suspend fun fetchBytes(url: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = openHttpsWithRedirects(url)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code while fetching update metadata.")
            }
            val declaredLen = conn.contentLengthLong
            if (declaredLen > maxManifestBytes) {
                throw IOException("Update metadata exceeded maximum allowed size.")
            }
            conn.inputStream.buffered().use { inp ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(8192)
                var total = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = inp.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxManifestBytes) {
                        throw IOException("Update metadata exceeded maximum allowed size.")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun downloadToFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) = withContext(Dispatchers.IO) {
        val destFile = File(destPath)
        destFile.parentFile?.mkdirs()
        val conn = openHttpsWithRedirects(url)
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code while downloading update package.")
            }
            val totalBytes = conn.contentLengthLong.coerceAtLeast(-1L)
            var downloaded = 0L
            var lastEmitAt = 0L
            conn.inputStream.buffered(64 * 1024).use { inp ->
                destFile.outputStream().buffered(64 * 1024).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = inp.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val now = System.currentTimeMillis()
                        if (now - lastEmitAt >= 120L || (totalBytes > 0 && downloaded == totalBytes)) {
                            lastEmitAt = now
                            onProgress(downloaded, totalBytes)
                        }
                    }
                }
            }
            onProgress(downloaded, totalBytes)
        } catch (t: Throwable) {
            runCatching { destFile.delete() }
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun openHttpsWithRedirects(startUrl: String): HttpURLConnection {
        var currentUrl = startUrl
        repeat(maxRedirects + 1) { hop ->
            val parsed = URI(currentUrl).toURL()
            if (!parsed.protocol.equals("https", ignoreCase = true)) {
                throw SecurityException("Refusing non-HTTPS update URL: ${parsed.protocol}")
            }
            val conn = (parsed.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = connectTimeoutMs
                readTimeout = readTimeoutMs
                requestMethod = "GET"
                setRequestProperty("User-Agent", "ONE-READ/${UpdateConfig.CURRENT_APP_VERSION}")
                setRequestProperty("Accept", "*/*")
            }
            val code = conn.responseCode
            if (code in listOf(301, 302, 303, 307, 308)) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank() || hop == maxRedirects) {
                    throw IOException("Invalid or excessive redirects while contacting update server.")
                }
                currentUrl = URI(currentUrl).resolve(location).toString()
            } else {
                return conn
            }
        }
        throw IOException("Exceeded maximum update redirects.")
    }
}
