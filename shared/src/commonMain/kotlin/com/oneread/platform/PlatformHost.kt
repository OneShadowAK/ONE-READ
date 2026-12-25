package com.oneread.platform

data class PickedDocumentInput(
    val localPath: String,
    val displayName: String,
    val sourceUri: String,
    val mimeType: String? = null
)

interface PlatformServices {
    val platformName: String
    val deviceAbi: String get() = System.getProperty("os.arch") ?: "unknown"
    val isDesktop: Boolean
    val supportsSystemFloatingOverlay: Boolean get() = false
    val updatePlatformId: String get() = "linux"
    val updateArch: String get() = System.getProperty("os.arch") ?: "x86_64"
    val isRunningAsAppImage: Boolean get() = false
    val expectedAndroidCertSha256: String? get() = null
    val updateCacheDir: String get() = System.getProperty("java.io.tmpdir") ?: "."

    suspend fun pickDocumentFile(): PickedDocumentInput?
    suspend fun pickFontFile(): PickedDocumentInput? = null
    suspend fun pickDirectory(initialPath: String? = null): String?
    suspend fun pickBackupExportPath(suggestedName: String): String?
    suspend fun pickBackupImportFile(): String?
    suspend fun pickJsonImportFile(): String? = null
    suspend fun pickJsonExportPath(suggestedName: String): String? = null
    suspend fun onBackupExported(localFilePath: String, fileName: String) {}
    suspend fun onJsonExported(localFilePath: String, fileName: String) {}
    fun readClipboardText(): String?
    fun setKeepScreenAwake(enabled: Boolean)
    fun hasSystemOverlayPermission(): Boolean = false
    fun requestSystemOverlayPermission() {}
    fun configureHardwareListeners(
        shakeGestureEnabled: Boolean,
        pauseOnScreenOn: Boolean,
        startOnHeadsetConnect: Boolean,
        stopOnHeadsetDisconnect: Boolean
    ) {}
    fun openExternalUrl(url: String)
    suspend fun installVerifiedUpdate(filePath: String, expectedCertSha256: String? = null): Result<String> =
        Result.failure(UnsupportedOperationException("In-app updates are not implemented on this platform."))
}
