package com.oneread.update

import kotlinx.coroutines.runBlocking
import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.SecureRandom
import java.util.Base64

class UpdateManagerTest {

    // Test-only ephemeral vector signed by Python cryptography (scripts/generate_signed_manifest.py format)
    private val pyPubKeyB64 = "ZNTtfWlztKyh9/mBemG0JZJ42jgQoJS6GZEvYhfBjPk="
    private val pySigB64 = "W92Dh5MKI3Nk7P+5joPsaRCA93dfcbtu+dx+wYIE7l/3ogMQEW3WaXwJA5UutQkZFtqp+qIQh6h7Zy8dWQoWDw=="
    private val pyPayload = "hello one read update".toByteArray(Charsets.UTF_8)
    private val pyPayloadSha = "915496d2c5d7c829931765992da69b496c9679e2fb883b706ced5bacd313c390"
    private val pyManifestBytes = Base64.getDecoder().decode(
        "ewogICJzY2hlbWFWZXJzaW9uIjogMSwKICAidmVyc2lvbiI6ICIxLjEuMCIsCiAgImNoYW5uZWwiOiAiU1RBQkxFIiwKICAicHVibGlzaGVkQXQiOiAiMjAyNi0xMi0yNlQwMDowMDowMFoiLAogICJtYW5kYXRvcnkiOiBmYWxzZSwKICAibWluU3VwcG9ydGVkVmVyc2lvbiI6IG51bGwsCiAgInJlbGVhc2VOb3RlcyI6ICJQZXJmb3JtYW5jZSBpbXByb3ZlbWVudHMgYW5kIG9mZmxpbmUgdm9pY2UgcG9saXNoLiIsCiAgInJlbGVhc2VVcmwiOiAiaHR0cHM6Ly9naXRodWIuY29tL09uZVNoYWRvd0FLL09ORS1SRUFEL3JlbGVhc2VzL3RhZy92MS4xLjAiLAogICJhbmRyb2lkQ2VydFNoYTI1NiI6ICIwZDU3MWQ0MTdkODM3MzZmNjQxYWJmOWM4NDA1MTcwNDQzMTRmZjdjMGE0MWJjMjBmNzRkYzM2NzU0M2E5OGIyIiwKICAiYXNzZXRzIjogWwogICAgewogICAgICAicGxhdGZvcm0iOiAiYW5kcm9pZCIsCiAgICAgICJhcmNoIjogInVuaXZlcnNhbCIsCiAgICAgICJwYWNrYWdlVHlwZSI6ICJhcGsiLAogICAgICAiZmlsZU5hbWUiOiAib25lLXJlYWQtdjEuMS4wLWFuZHJvaWQuYXBrIiwKICAgICAgImRvd25sb2FkVXJsIjogImh0dHBzOi8vZ2l0aHViLmNvbS9PbmVTaGFkb3dBSy9PTkUtUkVBRC9yZWxlYXNlcy9kb3dubG9hZC92MS4xLjAvb25lLXJlYWQtdjEuMS4wLWFuZHJvaWQuYXBrIiwKICAgICAgInNpemVCeXRlcyI6IDIxLAogICAgICAic2hhMjU2IjogIjkxNTQ5NmQyYzVkN2M4Mjk5MzE3NjU5OTJkYTY5YjQ5NmM5Njc5ZTJmYjg4M2I3MDZjZWQ1YmFjZDMxM2MzOTAiLAogICAgICAibWluT3NWZXJzaW9uIjogIkFuZHJvaWQgOC4wKyIKICAgIH0sCiAgICB7CiAgICAgICJwbGF0Zm9ybSI6ICJsaW51eCIsCiAgICAgICJhcmNoIjogIng4Nl82NCIsCiAgICAgICJwYWNrYWdlVHlwZSI6ICJhcHBpbWFnZSIsCiAgICAgICJmaWxlTmFtZSI6ICJvbmUtcmVhZC12MS4xLjAtbGludXgteDg2XzY0LkFwcEltYWdlIiwKICAgICAgImRvd25sb2FkVXJsIjogImh0dHBzOi8vZ2l0aHViLmNvbS9PbmVTaGFkb3dBSy9PTkUtUkVBRC9yZWxlYXNlcy9kb3dubG9hZC92MS4xLjAvb25lLXJlYWQtdjEuMS4wLWxpbnV4LXg4Nl82NC5BcHBJbWFnZSIsCiAgICAgICJzaXplQnl0ZXMiOiAyMSwKICAgICAgInNoYTI1NiI6ICI5MTU0OTZkMmM1ZDdjODI5OTMxNzY1OTkyZGE2OWI0OTZjOTY3OWUyZmI4ODNiNzA2Y2VkNWJhY2QzMTNjMzkwIiwKICAgICAgIm1pbk9zVmVyc2lvbiI6ICJMaW51eCB4ODZfNjQiCiAgICB9LAogICAgewogICAgICAicGxhdGZvcm0iOiAid2luZG93cyIsCiAgICAgICJhcmNoIjogIng4Nl82NCIsCiAgICAgICJwYWNrYWdlVHlwZSI6ICJtc2kiLAogICAgICAiZmlsZU5hbWUiOiAib25lLXJlYWQtdjEuMS4wLXdpbmRvd3MteDY0Lm1zaSIsCiAgICAgICJkb3dubG9hZFVybCI6ICJodHRwczovL2dpdGh1Yi5jb20vT25lU2hhZG93QUsvT05FLVJFQUQvcmVsZWFzZXMvZG93bmxvYWQvdjEuMS4wL29uZS1yZWFkLXYxLjEuMC13aW5kb3dzLXg2NC5tc2kiLAogICAgICAic2l6ZUJ5dGVzIjogMjEsCiAgICAgICJzaGEyNTYiOiAiOTE1NDk2ZDJjNWQ3YzgyOTkzMTc2NTk5MmRhNjliNDk2Yzk2NzllMmZiODgzYjcwNmNlZDViYWNkMzEzYzM5MCIsCiAgICAgICJtaW5Pc1ZlcnNpb24iOiAiV2luZG93cyAxMC8xMSB4NjQiCiAgICB9CiAgXQp9Cg=="
    )

    private class FakeTransport(
        private val manifestBytes: ByteArray,
        private val signatureBytes: ByteArray,
        private val binaryBytes: ByteArray = ByteArray(0)
    ) : UpdateTransport {
        override suspend fun fetchBytes(url: String): ByteArray =
            if (url.endsWith(".sig")) signatureBytes else manifestBytes

        override suspend fun downloadToFile(
            url: String,
            destPath: String,
            onProgress: (Long, Long) -> Unit
        ) {
            val f = File(destPath)
            f.parentFile?.mkdirs()
            f.writeBytes(binaryBytes)
            onProgress(binaryBytes.size.toLong(), binaryBytes.size.toLong())
        }
    }

    private fun generateKeyPairAndSign(message: ByteArray): Pair<String, String> {
        val gen = Ed25519KeyPairGenerator()
        gen.init(Ed25519KeyGenerationParameters(SecureRandom()))
        val kp = gen.generateKeyPair()
        val priv = kp.private as Ed25519PrivateKeyParameters
        val pub = kp.public as Ed25519PublicKeyParameters
        val signer = Ed25519Signer()
        signer.init(true, priv)
        signer.update(message, 0, message.size)
        val sig = signer.generateSignature()
        return Base64.getEncoder().encodeToString(pub.encoded) to Base64.getEncoder().encodeToString(sig)
    }

    @Test
    fun `semantic version parsing and comparison handles prefixes prereleases and invalid input`() {
        assertTrue(SemanticVersion.parse("v1.0.1") > SemanticVersion.parse("1.0.0"))
        assertTrue(SemanticVersion.parse("2.0.0") > SemanticVersion.parse("1.9.9"))
        assertTrue(SemanticVersion.parse("1.1.0") > SemanticVersion.parse("1.1.0-beta.2"))
        assertTrue(SemanticVersion.parse("1.1.0-beta.10") > SemanticVersion.parse("1.1.0-beta.2"))
        assertEquals(0, SemanticVersion.parse("1.0.0+abc").compareTo(SemanticVersion.parse("v1.0.0")))
        assertNull(SemanticVersion.parseOrNull("not-a-version"))
        assertFalse(UpdateManifestValidator.isNewerVersion("1.0.0", "1.0.0"))
        assertFalse(UpdateManifestValidator.isNewerVersion("0.9.9", "1.0.0"))
    }

    @Test
    fun `verifies python-generated Ed25519 signature and rejects tampered bytes`() {
        assertTrue(Ed25519Verifier.verify(pyManifestBytes, pySigB64, pyPubKeyB64))
        val tampered = pyManifestBytes.copyOf().also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x01).toByte() }
        assertFalse(Ed25519Verifier.verify(tampered, pySigB64, pyPubKeyB64))
        assertFalse(Ed25519Verifier.verify(pyManifestBytes, "AAAA", pyPubKeyB64))
        assertFalse(Ed25519Verifier.verify(pyManifestBytes, pySigB64, UpdateConfig.EMBEDDED_ED25519_PUBLIC_KEY_B64))
    }

    @Test
    fun `channel filter and asset selector match platform and arch correctly`() {
        assertTrue(UpdateManifestValidator.isChannelCompatible("STABLE", UpdateChannel.STABLE))
        assertFalse(UpdateManifestValidator.isChannelCompatible("BETA", UpdateChannel.STABLE))
        assertTrue(UpdateManifestValidator.isChannelCompatible("BETA", UpdateChannel.BETA))
        assertTrue(UpdateManifestValidator.isChannelCompatible("STABLE", UpdateChannel.BETA))

        val manifest = UpdateManifest(
            version = "1.2.0",
            assets = listOf(
                UpdateAsset("android", "universal", "apk", "app.apk", "https://example.com/app.apk", 10, "a".repeat(64)),
                UpdateAsset("linux", "x86_64", "appimage", "app.AppImage", "https://example.com/app.AppImage", 10, "b".repeat(64)),
                UpdateAsset("linux", "x86_64", "tar.gz", "app.tar.gz", "https://example.com/app.tar.gz", 10, "c".repeat(64)),
                UpdateAsset("windows", "x86_64", "msi", "app.msi", "https://example.com/app.msi", 10, "d".repeat(64)),
                UpdateAsset("windows", "x86_64", "zip", "app.zip", "https://example.com/app.zip", 10, "e".repeat(64))
            )
        )
        assertEquals("app.apk", UpdateManifestValidator.selectBestAsset(manifest, UpdatePlatform.ANDROID, "armeabi-v7a", false)?.fileName)
        assertEquals("app.AppImage", UpdateManifestValidator.selectBestAsset(manifest, UpdatePlatform.LINUX, "amd64", true)?.fileName)
        assertEquals("app.msi", UpdateManifestValidator.selectBestAsset(manifest, UpdatePlatform.WINDOWS, "amd64", false)?.fileName)
        assertNull(UpdateManifestValidator.selectBestAsset(manifest, UpdatePlatform.LINUX, "arm64-v8a", true))
    }

    @Test
    fun `full update check download and SHA256 verification succeeds with valid signature`() = runBlocking {
        val tempDir = File.createTempFile("oneread-upd-", "").apply { delete(); mkdirs() }
        try {
            val service = UpdateService(
                transport = FakeTransport(pyManifestBytes, pySigB64.toByteArray(Charsets.UTF_8), pyPayload),
                publicKeyRawB64 = pyPubKeyB64,
                currentVersion = "1.0.0",
                clockMs = { 12345L }
            )
            val result = service.checkForUpdates(
                channel = UpdateChannel.STABLE,
                platform = UpdatePlatform.LINUX,
                arch = "x86_64",
                isRunningAsAppImage = true
            )
            assertTrue(result is UpdateCheckResult.UpdateAvailable)
            val dl = service.downloadAndVerifyAsset(tempDir.absolutePath)
            assertTrue(dl.isSuccess)
            val file = File(dl.getOrThrow())
            assertTrue(file.exists())
            assertEquals(pyPayloadSha, Ed25519Verifier.computeSha256Hex(file))
            assertEquals(UpdatePhase.READY_TO_INSTALL, service.state.value.phase)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects SHA256 mismatch and deletes corrupt download`() = runBlocking {
        val tempDir = File.createTempFile("oneread-badsha-", "").apply { delete(); mkdirs() }
        try {
            val service = UpdateService(
                transport = FakeTransport(pyManifestBytes, pySigB64.toByteArray(Charsets.UTF_8), "corrupted bytes 12345".toByteArray()),
                publicKeyRawB64 = pyPubKeyB64,
                currentVersion = "1.0.0"
            )
            val res = service.checkForUpdates(UpdateChannel.STABLE, UpdatePlatform.LINUX, "amd64", true)
            assertTrue(res is UpdateCheckResult.UpdateAvailable)
            val dl = service.downloadAndVerifyAsset(tempDir.absolutePath)
            assertTrue(dl.isFailure)
            assertEquals(UpdatePhase.ERROR, service.state.value.phase)
            val leftover = File(tempDir, "updates").listFiles().orEmpty()
            assertTrue(leftover.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `rejects Android cert mismatch downgrades and escalates minSupportedVersion`() = runBlocking {
        val serviceBadCert = UpdateService(
            transport = FakeTransport(pyManifestBytes, pySigB64.toByteArray(Charsets.UTF_8)),
            publicKeyRawB64 = pyPubKeyB64,
            currentVersion = "1.0.0"
        )
        val certRes = serviceBadCert.checkForUpdates(
            channel = UpdateChannel.STABLE,
            platform = UpdatePlatform.ANDROID,
            arch = "arm64-v8a",
            isRunningAsAppImage = false,
            expectedAndroidCertSha256 = "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff"
        )
        assertTrue(certRes is UpdateCheckResult.Error)

        val serviceDowngrade = UpdateService(
            transport = FakeTransport(pyManifestBytes, pySigB64.toByteArray(Charsets.UTF_8)),
            publicKeyRawB64 = pyPubKeyB64,
            currentVersion = "2.0.0"
        )
        val downRes = serviceDowngrade.checkForUpdates(UpdateChannel.STABLE, UpdatePlatform.LINUX, "amd64", true)
        assertTrue(downRes is UpdateCheckResult.UpToDate)

        // Dynamic mandatory test using minSupportedVersion
        val mandatoryJson = """
            {"schemaVersion":1,"version":"1.5.0","channel":"STABLE","mandatory":false,"minSupportedVersion":"1.2.0",
             "assets":[{"platform":"linux","arch":"x86_64","packageType":"appimage","fileName":"x.AppImage",
             "downloadUrl":"https://example.com/x.AppImage","sizeBytes":3,"sha256":"${Ed25519Verifier.computeSha256Hex("abc".toByteArray())}"}]}
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val (pub, sig) = generateKeyPairAndSign(mandatoryJson)
        val serviceMandatory = UpdateService(
            transport = FakeTransport(mandatoryJson, sig.toByteArray(Charsets.UTF_8), "abc".toByteArray()),
            publicKeyRawB64 = pub,
            currentVersion = "1.0.0"
        )
        val mandRes = serviceMandatory.checkForUpdates(UpdateChannel.STABLE, UpdatePlatform.LINUX, "x86_64", true)
        assertTrue(mandRes is UpdateCheckResult.UpdateAvailable)
        assertTrue((mandRes as UpdateCheckResult.UpdateAvailable).isMandatory)
        assertNotNull(serviceMandatory.state.value.selectedAsset)
    }
}
