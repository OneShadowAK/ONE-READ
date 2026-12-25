package com.oneread.update

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Cryptographically verified cross-platform auto-update coordinator.
 *
 * Security invariants:
 * - Ed25519 signature MUST verify against the exact raw bytes of `manifest.json`.
 * - Downgrades and version ties are rejected (`candidate > current`).
 * - Downloaded binaries MUST pass SHA-256 verification (and size check when specified) before promotion.
 * - Android manifests carrying `androidCertSha256` MUST match the app's expected release signing certificate.
 */
class UpdateService(
    private val transport: UpdateTransport = HttpUpdateTransport(),
    private val manifestUrl: String = UpdateConfig.DEFAULT_MANIFEST_URL,
    private val signatureUrl: String = UpdateConfig.DEFAULT_SIGNATURE_URL,
    private val publicKeyRawB64: String = UpdateConfig.EMBEDDED_ED25519_PUBLIC_KEY_B64,
    private val currentVersion: String = UpdateConfig.CURRENT_APP_VERSION,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(UpdateState(currentVersion = currentVersion))
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    @Volatile
    private var activeDownloadJob: Job? = null

    suspend fun checkForUpdates(
        channel: UpdateChannel,
        platform: UpdatePlatform,
        arch: String,
        isRunningAsAppImage: Boolean,
        expectedAndroidCertSha256: String? = null,
        showPromptWhenAvailable: Boolean = true
    ): UpdateCheckResult {
        val now = clockMs()
        _state.update { it.copy(phase = UpdatePhase.CHECKING, errorMessage = null) }

        return try {
            val rawManifest = transport.fetchBytes(manifestUrl)
            val rawSig = transport.fetchBytes(signatureUrl).toString(Charsets.UTF_8).trim()

            if (!Ed25519Verifier.verify(rawManifest, rawSig, publicKeyRawB64)) {
                val msg = "Update manifest signature verification failed. Aborting update for security."
                _state.update { it.copy(phase = UpdatePhase.ERROR, checkedAtMs = now, errorMessage = msg) }
                return UpdateCheckResult.Error(msg, now)
            }

            val manifest = json.decodeFromString(
                UpdateManifest.serializer(),
                rawManifest.toString(Charsets.UTF_8)
            )
            if (manifest.schemaVersion != 1) {
                val msg = "Unsupported update manifest schema version: ${manifest.schemaVersion}."
                _state.update { it.copy(phase = UpdatePhase.ERROR, checkedAtMs = now, errorMessage = msg) }
                return UpdateCheckResult.Error(msg, now)
            }

            if (!UpdateManifestValidator.isChannelCompatible(manifest.channel, channel)) {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.UP_TO_DATE,
                        checkedAtMs = now,
                        availableManifest = null,
                        selectedAsset = null,
                        errorMessage = null,
                        isMandatory = false,
                        promptVisible = false
                    )
                }
                return UpdateCheckResult.UpToDate(currentVersion, now)
            }

            if (!UpdateManifestValidator.isNewerVersion(manifest.version, currentVersion)) {
                _state.update {
                    it.copy(
                        phase = UpdatePhase.UP_TO_DATE,
                        checkedAtMs = now,
                        availableManifest = null,
                        selectedAsset = null,
                        errorMessage = null,
                        isMandatory = false,
                        promptVisible = false
                    )
                }
                return UpdateCheckResult.UpToDate(currentVersion, now)
            }

            if (platform == UpdatePlatform.ANDROID && !expectedAndroidCertSha256.isNullOrBlank()) {
                val manifestCert = manifest.androidCertSha256?.trim()?.lowercase()
                if (!manifestCert.isNullOrBlank() && manifestCert != expectedAndroidCertSha256.trim().lowercase()) {
                    val msg = "Update manifest Android signing certificate mismatch. Rejecting update."
                    _state.update { it.copy(phase = UpdatePhase.ERROR, checkedAtMs = now, errorMessage = msg) }
                    return UpdateCheckResult.Error(msg, now)
                }
            }

            val asset = UpdateManifestValidator.selectBestAsset(manifest, platform, arch, isRunningAsAppImage)
                ?: run {
                    val msg = "No compatible update binary found for ${platform.id} ($arch)."
                    _state.update { it.copy(phase = UpdatePhase.ERROR, checkedAtMs = now, errorMessage = msg) }
                    return UpdateCheckResult.Error(msg, now)
                }

            val mandatory = UpdateManifestValidator.isMandatoryUpdate(manifest, currentVersion)
            _state.update {
                it.copy(
                    phase = UpdatePhase.UPDATE_AVAILABLE,
                    checkedAtMs = now,
                    availableManifest = manifest,
                    selectedAsset = asset,
                    downloadedFilePath = null,
                    downloadedBytes = 0L,
                    totalBytes = asset.sizeBytes,
                    progressFraction = 0f,
                    errorMessage = null,
                    isMandatory = mandatory,
                    promptVisible = showPromptWhenAvailable
                )
            }
            UpdateCheckResult.UpdateAvailable(manifest, asset, mandatory, now)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Could not reach update server."
            _state.update { it.copy(phase = UpdatePhase.ERROR, checkedAtMs = now, errorMessage = msg) }
            UpdateCheckResult.Error(msg, now)
        }
    }

    suspend fun downloadAndVerifyAsset(cacheDir: String, downloadJob: Job? = null): Result<String> {
        val current = _state.value
        val asset = current.selectedAsset
            ?: return Result.failure(IllegalStateException("No update asset selected."))
        val expectedSha = asset.sha256.trim().lowercase()
        if (expectedSha.length != 64 || !expectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
            val msg = "Update manifest contains an invalid SHA-256 digest."
            _state.update { it.copy(phase = UpdatePhase.ERROR, errorMessage = msg) }
            return Result.failure(SecurityException(msg))
        }

        val updatesDir = File(cacheDir, "updates").apply { mkdirs() }
        val safeName = asset.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val partFile = File(updatesDir, "$safeName.part")
        val finalFile = File(updatesDir, safeName)

        activeDownloadJob = downloadJob
        _state.update {
            it.copy(
                phase = UpdatePhase.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = asset.sizeBytes,
                progressFraction = 0f,
                errorMessage = null
            )
        }

        return try {
            withContext(Dispatchers.IO) {
                runCatching { partFile.delete() }
                transport.downloadToFile(asset.downloadUrl, partFile.absolutePath) { done, total ->
                    val effectiveTotal = if (total > 0L) total else asset.sizeBytes
                    val fraction = if (effectiveTotal > 0L) {
                        (done.toFloat() / effectiveTotal.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    _state.update {
                        it.copy(
                            downloadedBytes = done,
                            totalBytes = effectiveTotal,
                            progressFraction = fraction
                        )
                    }
                }

                _state.update { it.copy(phase = UpdatePhase.VERIFYING, progressFraction = 1f) }

                if (asset.sizeBytes > 0L && partFile.length() != asset.sizeBytes) {
                    partFile.delete()
                    error("Downloaded file size mismatch (expected ${asset.sizeBytes} bytes, got ${partFile.length()} bytes).")
                }

                val actualSha = Ed25519Verifier.computeSha256Hex(partFile)
                if (actualSha != expectedSha) {
                    partFile.delete()
                    error("SHA-256 verification failed for $safeName. File discarded.")
                }

                try {
                    Files.move(
                        partFile.toPath(),
                        finalFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: Exception) {
                    Files.move(
                        partFile.toPath(),
                        finalFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                }
            }

            _state.update {
                it.copy(
                    phase = UpdatePhase.READY_TO_INSTALL,
                    downloadedFilePath = finalFile.absolutePath,
                    progressFraction = 1f,
                    errorMessage = null
                )
            }
            Result.success(finalFile.absolutePath)
        } catch (ce: CancellationException) {
            runCatching { partFile.delete() }
            _state.update {
                it.copy(
                    phase = UpdatePhase.UPDATE_AVAILABLE,
                    downloadedBytes = 0L,
                    progressFraction = 0f,
                    errorMessage = null
                )
            }
            throw ce
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            val msg = t.message?.takeIf { it.isNotBlank() } ?: "Update download failed."
            _state.update { it.copy(phase = UpdatePhase.ERROR, errorMessage = msg) }
            Result.failure(t)
        } finally {
            activeDownloadJob = null
        }
    }

    fun cancelActiveDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
    }

    fun setPromptVisible(visible: Boolean) {
        _state.update { it.copy(promptVisible = visible) }
    }

    fun markInstalling() {
        _state.update { it.copy(phase = UpdatePhase.INSTALLING, errorMessage = null) }
    }

    fun markInstallFailed(message: String) {
        _state.update { it.copy(phase = UpdatePhase.ERROR, errorMessage = message) }
    }
}
