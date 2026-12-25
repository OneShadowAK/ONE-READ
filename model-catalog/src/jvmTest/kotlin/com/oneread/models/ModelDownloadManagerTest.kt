package com.oneread.models

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.oneread.database.DatabaseFactory
import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.OneReadDatabase
import com.oneread.database.OneReadRepository
import com.oneread.database.StoragePaths
import com.oneread.database.VoiceGender
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.Properties
import java.util.concurrent.atomic.AtomicInteger

class ModelDownloadManagerTest {

    private fun testPaths(root: File) = object : StoragePaths {
        override val dataDir = root.absolutePath
        override val cacheDir = File(root, "cache").apply { mkdirs() }.absolutePath
        override val databasePath = File(root, "db.sqlite").absolutePath
        override val booksDir = File(root, "books").apply { mkdirs() }.absolutePath
        override val coversDir = File(root, "covers").apply { mkdirs() }.absolutePath
        override val defaultModelsDir = File(root, "models").apply { mkdirs() }.absolutePath
        override val audioCacheDir = File(root, "audio").apply { mkdirs() }.absolutePath
        override val backupsDir = File(root, "backups").apply { mkdirs() }.absolutePath
        override val fontsDir = File(root, "fonts").apply { mkdirs() }.absolutePath
        override fun ensureDirectories() {}
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun buildTarBz2(entries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        BZip2CompressorOutputStream(baos).use { bzo ->
            TarArchiveOutputStream(bzo).use { tar ->
                for ((name, content) in entries) {
                    val entry = TarArchiveEntry(name)
                    entry.size = content.size.toLong()
                    tar.putArchiveEntry(entry)
                    tar.write(content)
                    tar.closeArchiveEntry()
                }
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun `installs matcha model and vocoder dependency atomically with HTTP range resume and selective repair`() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("dl-mgr-test-").toFile()
        val archiveBytes = buildTarBz2(
            mapOf(
                "matcha-test/model-steps-3.onnx" to ByteArray(4096) { 7 },
                "matcha-test/tokens.txt" to "a 0\nb 1\n".toByteArray(),
                "matcha-test/espeak-ng-data/phontab" to byteArrayOf(1, 2, 3, 4)
            )
        )
        val vocoderBytes = ByteArray(1_200_000) { idx -> (idx % 251).toByte() }
        val archiveSha = sha256Hex(archiveBytes)
        val vocoderSha = sha256Hex(vocoderBytes)

        val archiveRequestCount = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port

        server.createContext("/matcha.tar.bz2") { ex ->
            val count = archiveRequestCount.incrementAndGet()
            val range = ex.requestHeaders.getFirst("Range")
            if (count == 1 && range == null) {
                // Simulate interrupted connection midway before retry with Range resume!
                val half = archiveBytes.size / 2
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                ex.sendResponseHeaders(200, archiveBytes.size.toLong())
                ex.responseBody.use { out ->
                    out.write(archiveBytes, 0, half)
                    out.flush()
                }
            } else {
                val start = range?.removePrefix("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
                val slice = archiveBytes.copyOfRange(start, archiveBytes.size)
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                if (start > 0) {
                    ex.responseHeaders.add("Content-Range", "bytes $start-${archiveBytes.size - 1}/${archiveBytes.size}")
                    ex.sendResponseHeaders(206, slice.size.toLong())
                } else {
                    ex.sendResponseHeaders(200, slice.size.toLong())
                }
                ex.responseBody.use { out -> out.write(slice) }
            }
        }
        server.createContext("/vocos-22khz-univ.onnx") { ex ->
            ex.sendResponseHeaders(200, vocoderBytes.size.toLong())
            ex.responseBody.use { out -> out.write(vocoderBytes) }
        }
        server.start()

        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))

            val spec = CatalogModelSpec(
                id = "matcha-test",
                name = "Matcha Test",
                family = "Matcha",
                version = "v1",
                engineType = ModelEngineType.MATCHA,
                language = "en",
                localeTag = "en-US",
                gender = VoiceGender.FEMALE,
                speakerName = "LJSpeech",
                sizeBytes = archiveBytes.size.toLong(),
                sha256 = archiveSha,
                downloadUrl = "http://127.0.0.1:$port/matcha.tar.bz2",
                dependencies = listOf(
                    ModelDependencySpec(
                        id = "vocos-22khz-univ",
                        fileName = "vocos-22khz-univ.onnx",
                        kind = DependencyKind.VOCODER,
                        downloadUrl = "http://127.0.0.1:$port/vocos-22khz-univ.onnx",
                        sizeBytes = vocoderBytes.size.toLong(),
                        sha256 = vocoderSha
                    )
                ),
                licenseId = "Apache-2.0",
                licenseUrl = "https://github.com/k2-fsa/sherpa-onnx",
                description = "Test Matcha"
            )
            repo.upsertModel(spec.toRegistryRecord())

            // Also create an unrelated installed model dir to confirm delete never touches unrelated models
            val unrelatedDir = File(root, "models/unrelated-model").apply { mkdirs() }
            val unrelatedFile = File(unrelatedDir, "keep.txt").apply { writeText("keep") }

            val dl = ModelDownloadManager(repo, testPaths(root)) { id -> if (id == spec.id) spec else null }
            // Duplicate download requests must queue once cleanly
            dl.startOrResumeDownload(spec.id)
            dl.startOrResumeDownload(spec.id)

            val deadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < deadline) {
                val m = repo.getModelById(spec.id)!!
                if (m.installStatus == ModelInstallStatus.READY) break
                if (m.installStatus == ModelInstallStatus.ERROR) throw AssertionError("Unexpected error: ${m.errorMessage}")
                delay(50L)
            }

            val readyModel = repo.getModelById(spec.id)!!
            assertEquals(ModelInstallStatus.READY, readyModel.installStatus)
            assertTrue("Should resume via HTTP 206 after mid-stream interrupt", archiveRequestCount.get() >= 2)
            val installDir = File(readyModel.installDir!!)
            assertTrue(File(installDir, "vocos-22khz-univ.onnx").exists())
            assertTrue(File(installDir, "model-steps-3.onnx").exists())

            // Simulate missing vocoder ONLY -> repair must fetch only vocoder without re-fetching archive!
            val prevCount = archiveRequestCount.get()
            File(installDir, "vocos-22khz-univ.onnx").delete()
            val badInspect = ModelFileInspector.inspectDirectory(spec.id, spec.engineType, installDir, spec.dependencies)
            assertEquals(ModelInstallStatus.INCOMPLETE, badInspect.status)
            assertTrue(badInspect.missingDependencyIds.contains("vocos-22khz-univ"))

            dl.repairMissingDependencies(spec.id)
            val repairDeadline = System.currentTimeMillis() + 10_000L
            while (System.currentTimeMillis() < repairDeadline) {
                val m = repo.getModelById(spec.id)!!
                if (m.installStatus == ModelInstallStatus.READY && File(installDir, "vocos-22khz-univ.onnx").exists()) break
                delay(50L)
            }
            assertEquals(ModelInstallStatus.READY, repo.getModelById(spec.id)!!.installStatus)
            assertEquals("Primary archive should not be re-downloaded when only vocoder missing", prevCount, archiveRequestCount.get())

            // Delete removes target without deleting unrelated model
            dl.deleteInstalledModel(spec.id)
            delay(150L)
            assertFalse(installDir.exists())
            assertTrue(unrelatedFile.exists())
            driver.close()
        } finally {
            server.stop(0)
            root.deleteRecursively()
        }
    }

    @Test
    fun `resumes already-complete part file without HTTP 416 failure and cancels cleanly`() = runBlocking {
        val root = java.nio.file.Files.createTempDirectory("dl-416-test-").toFile()
        val archiveBytes = buildTarBz2(
            mapOf(
                "piper-test/en_GB-test.onnx" to ByteArray(4096) { 3 },
                "piper-test/tokens.txt" to "a 0\n".toByteArray(),
                "piper-test/espeak-ng-data/phontab" to byteArrayOf(1, 2)
            )
        )
        val archiveSha = sha256Hex(archiveBytes)
        val hits = AtomicInteger(0)
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/piper-test.tar.bz2") { ex ->
            hits.incrementAndGet()
            val range = ex.requestHeaders.getFirst("Range")
            if (range != null) {
                val start = range.removePrefix("bytes=").substringBefore("-").toIntOrNull() ?: 0
                if (start >= archiveBytes.size) {
                    ex.responseHeaders.add("Content-Range", "bytes */${archiveBytes.size}")
                    ex.sendResponseHeaders(416, -1)
                    ex.close()
                    return@createContext
                }
            }
            ex.sendResponseHeaders(200, archiveBytes.size.toLong())
            ex.responseBody.use { out -> out.write(archiveBytes) }
        }
        server.start()

        try {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties())
            OneReadDatabase.Schema.create(driver)
            val repo = OneReadRepository(DatabaseFactory.createDatabase(driver))
            val spec = CatalogModelSpec(
                id = "piper-test",
                name = "Piper Test",
                family = "Piper VITS",
                version = "v1",
                engineType = ModelEngineType.VITS_PIPER,
                language = "en",
                localeTag = "en-GB",
                gender = VoiceGender.FEMALE,
                speakerName = "Tester",
                sizeBytes = archiveBytes.size.toLong(),
                sha256 = archiveSha,
                downloadUrl = "http://127.0.0.1:$port/piper-test.tar.bz2",
                licenseId = "MIT",
                licenseUrl = "https://github.com/k2-fsa/sherpa-onnx",
                description = "HTTP 416 regression test"
            )
            repo.upsertModel(spec.toRegistryRecord())

            // Pre-populate .staging with 100% of archive bytes (simulating prior interrupted extraction)
            val partFile = File(root, "models/.staging/piper-test/archive.tar.bz2.part").apply {
                parentFile.mkdirs()
                writeBytes(archiveBytes)
            }
            assertTrue(partFile.exists())

            val dl = ModelDownloadManager(repo, testPaths(root)) { id -> if (id == spec.id) spec else null }
            dl.startOrResumeDownload(spec.id)

            val deadline = System.currentTimeMillis() + 8_000L
            while (System.currentTimeMillis() < deadline) {
                val m = repo.getModelById(spec.id)!!
                if (m.installStatus == ModelInstallStatus.READY) break
                if (m.installStatus == ModelInstallStatus.ERROR) throw AssertionError("HTTP 416 caused failure: ${m.errorMessage}")
                delay(40L)
            }
            assertEquals(ModelInstallStatus.READY, repo.getModelById(spec.id)!!.installStatus)
            assertEquals("Complete staged archive must not fire unnecessary HTTP Range request", 0, hits.get())

            // Cancel a second clean run and verify clean reset
            dl.deleteInstalledModel(spec.id)
            delay(100L)
            dl.cancelDownload(spec.id)
            delay(100L)
            assertFalse(File(root, "models/.staging/piper-test").exists())
            driver.close()
        } finally {
            server.stop(0)
            root.deleteRecursively()
        }
    }
}
