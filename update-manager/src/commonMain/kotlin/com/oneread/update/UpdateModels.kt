package com.oneread.update

import kotlinx.serialization.Serializable

object UpdateConfig {
    const val CURRENT_APP_VERSION: String = "1.0.0"
    const val DEFAULT_MANIFEST_URL: String =
        "https://github.com/OneShadowAK/ONE-READ/releases/latest/download/manifest.json"
    const val DEFAULT_SIGNATURE_URL: String =
        "https://github.com/OneShadowAK/ONE-READ/releases/latest/download/manifest.json.sig"
    const val DEFAULT_RELEASES_PAGE_URL: String =
        "https://github.com/OneShadowAK/ONE-READ/releases/latest"

    /** Public Ed25519 key (raw 32 bytes, Base64-encoded). Private key lives exclusively in release signing CI secrets. */
    const val EMBEDDED_ED25519_PUBLIC_KEY_B64: String =
        "CDHQIAIrxT2JycEdS1p9Km8WQv4v/5Tda0K7iaHsMec="

    /** Lowercase hex SHA-256 fingerprint of the official Android release signing certificate. */
    const val EXPECTED_ANDROID_CERT_SHA256: String =
        "0d571d417d83736f641abf9c840517044314ff7c0a41bc20f74dc367543a98b2"
}

@Serializable
enum class UpdateChannel(val label: String) {
    STABLE("Stable"),
    BETA("Beta")
}

@Serializable
enum class UpdatePlatform(val id: String) {
    ANDROID("android"),
    LINUX("linux"),
    WINDOWS("windows");

    companion object {
        fun fromId(raw: String): UpdatePlatform = when (raw.lowercase()) {
            "android" -> ANDROID
            "windows", "win" -> WINDOWS
            else -> LINUX
        }
    }
}

@Serializable
data class UpdateAsset(
    val platform: String,
    val arch: String,
    val packageType: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long = 0L,
    val sha256: String,
    val minOsVersion: String? = null
)

@Serializable
data class UpdateManifest(
    val schemaVersion: Int = 1,
    val version: String,
    val channel: String = "STABLE",
    val publishedAt: String = "",
    val mandatory: Boolean = false,
    val minSupportedVersion: String? = null,
    val releaseNotes: String = "",
    val releaseUrl: String = UpdateConfig.DEFAULT_RELEASES_PAGE_URL,
    val androidCertSha256: String? = null,
    val assets: List<UpdateAsset> = emptyList()
)

enum class UpdatePhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    INSTALLING,
    ERROR
}

data class UpdateState(
    val phase: UpdatePhase = UpdatePhase.IDLE,
    val currentVersion: String = UpdateConfig.CURRENT_APP_VERSION,
    val checkedAtMs: Long = 0L,
    val availableManifest: UpdateManifest? = null,
    val selectedAsset: UpdateAsset? = null,
    val downloadedFilePath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val progressFraction: Float = 0f,
    val errorMessage: String? = null,
    val isMandatory: Boolean = false,
    val promptVisible: Boolean = false
)

sealed interface UpdateCheckResult {
    data class UpToDate(val currentVersion: String, val checkedAtMs: Long) : UpdateCheckResult
    data class UpdateAvailable(
        val manifest: UpdateManifest,
        val asset: UpdateAsset,
        val isMandatory: Boolean,
        val checkedAtMs: Long
    ) : UpdateCheckResult

    data class Error(val message: String, val checkedAtMs: Long) : UpdateCheckResult
}

interface UpdateTransport {
    suspend fun fetchBytes(url: String): ByteArray
    suspend fun downloadToFile(
        url: String,
        destPath: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    )
}
