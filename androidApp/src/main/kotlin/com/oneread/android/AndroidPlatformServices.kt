package com.oneread.android

import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.WindowManager
import androidx.core.content.FileProvider
import com.oneread.platform.PickedDocumentInput
import com.oneread.platform.PlatformServices
import com.oneread.speech.AndroidMedia3PlayerHolder
import com.oneread.speech.ExternalMediaCommand
import com.oneread.update.UpdateConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.ref.WeakReference
import java.security.MessageDigest
import kotlin.math.abs

class AndroidPlatformServices(
    private val appContext: Context
) : PlatformServices {

    override val platformName: String = "Android ${Build.VERSION.RELEASE} (${Build.MODEL})"
    override val deviceAbi: String = Build.SUPPORTED_ABIS.joinToString(", ").ifBlank { "unknown" }
    override val isDesktop: Boolean = false
    override val supportsSystemFloatingOverlay: Boolean = true
    override val updatePlatformId: String = "android"
    override val updateArch: String = Build.SUPPORTED_ABIS.firstOrNull() ?: "universal"
    override val expectedAndroidCertSha256: String = UpdateConfig.EXPECTED_ANDROID_CERT_SHA256
    override val updateCacheDir: String get() = appContext.cacheDir.absolutePath

    var onScreenOnPause: (() -> Unit)? = null

    private var activityRef: WeakReference<Activity>? = null
    private var openDocumentLauncher: ((Array<String>) -> Unit)? = null
    private var openFontLauncher: ((Array<String>) -> Unit)? = null
    private var openBackupLauncher: ((Array<String>) -> Unit)? = null
    private var createBackupLauncher: ((String) -> Unit)? = null
    private var openJsonLauncher: ((Array<String>) -> Unit)? = null
    private var createJsonLauncher: ((String) -> Unit)? = null

    private var pendingDocResult: CompletableDeferred<PickedDocumentInput?>? = null
    private var pendingFontResult: CompletableDeferred<PickedDocumentInput?>? = null
    private var pendingBackupImportResult: CompletableDeferred<String?>? = null
    private var pendingBackupSaveFile: File? = null
    private var pendingJsonImportResult: CompletableDeferred<String?>? = null
    private var pendingJsonSaveFile: File? = null

    private var shakeSensorListener: SensorEventListener? = null
    private var screenAndHeadsetReceiver: BroadcastReceiver? = null
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var lastShakeAtMs: Long = 0L

    fun attachActivity(
        activity: Activity,
        openDocument: (Array<String>) -> Unit,
        openFont: (Array<String>) -> Unit,
        openBackup: (Array<String>) -> Unit,
        createBackup: (String) -> Unit,
        openJson: (Array<String>) -> Unit,
        createJson: (String) -> Unit
    ) {
        activityRef = WeakReference(activity)
        openDocumentLauncher = openDocument
        openFontLauncher = openFont
        openBackupLauncher = openBackup
        createBackupLauncher = createBackup
        openJsonLauncher = openJson
        createJsonLauncher = createJson
    }

    fun detachActivity(activity: Activity) {
        if (activityRef?.get() === activity) {
            activityRef = null
            openDocumentLauncher = null
            openFontLauncher = null
            openBackupLauncher = null
            createBackupLauncher = null
            openJsonLauncher = null
            createJsonLauncher = null
        }
    }

    fun onDocumentUriPicked(uri: Uri?) {
        val deferred = pendingDocResult
        pendingDocResult = null
        if (uri == null) {
            deferred?.complete(null)
            return
        }
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val copied = copyUriToCache(uri, "imports")
        deferred?.complete(copied)
    }

    fun onFontUriPicked(uri: Uri?) {
        val deferred = pendingFontResult
        pendingFontResult = null
        if (uri == null) {
            deferred?.complete(null)
            return
        }
        val copied = copyUriToCache(uri, "fonts_in")
        deferred?.complete(copied)
    }

    fun onBackupImportUriPicked(uri: Uri?) {
        val deferred = pendingBackupImportResult
        pendingBackupImportResult = null
        if (uri == null) {
            deferred?.complete(null)
            return
        }
        val copied = copyUriToCache(uri, "backups_in")
        deferred?.complete(copied?.localPath)
    }

    fun onBackupCreateUriPicked(uri: Uri?) {
        val src = pendingBackupSaveFile
        pendingBackupSaveFile = null
        writeFileToUri(src, uri)
    }

    fun onJsonImportUriPicked(uri: Uri?) {
        val deferred = pendingJsonImportResult
        pendingJsonImportResult = null
        if (uri == null) {
            deferred?.complete(null)
            return
        }
        val copied = copyUriToCache(uri, "json_in")
        deferred?.complete(copied?.localPath)
    }

    fun onJsonCreateUriPicked(uri: Uri?) {
        val src = pendingJsonSaveFile
        pendingJsonSaveFile = null
        writeFileToUri(src, uri)
    }

    private fun writeFileToUri(src: File?, uri: Uri?) {
        if (uri == null || src == null || !src.exists()) return
        runCatching {
            appContext.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().buffered().use { inp ->
                    inp.copyTo(out, 32 * 1024)
                }
            }
        }
    }

    fun copyUriToCache(uri: Uri, subDir: String): PickedDocumentInput? {
        val resolver = appContext.contentResolver
        val displayName = queryDisplayName(uri) ?: "document_${System.currentTimeMillis()}"
        val mimeType = resolver.getType(uri)
        val cacheFolder = File(appContext.cacheDir, subDir).apply { mkdirs() }
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val destFile = File(cacheFolder, "${System.currentTimeMillis()}_$safeName")

        return runCatching {
            resolver.openInputStream(uri)?.use { inp ->
                destFile.outputStream().buffered().use { out ->
                    inp.copyTo(out, 32 * 1024)
                }
            } ?: return null
            PickedDocumentInput(
                localPath = destFile.absolutePath,
                displayName = displayName,
                sourceUri = uri.toString(),
                mimeType = mimeType
            )
        }.getOrNull()
    }

    override suspend fun pickDocumentFile(): PickedDocumentInput? {
        val launcher = openDocumentLauncher ?: return null
        val deferred = CompletableDeferred<PickedDocumentInput?>()
        pendingDocResult = deferred
        withContext(Dispatchers.Main.immediate) {
            launcher(
                arrayOf(
                    "application/epub+zip",
                    "application/pdf",
                    "text/plain",
                    "text/markdown",
                    "text/html",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    "*/*"
                )
            )
        }
        return deferred.await()
    }

    override suspend fun pickFontFile(): PickedDocumentInput? {
        val launcher = openFontLauncher ?: return null
        val deferred = CompletableDeferred<PickedDocumentInput?>()
        pendingFontResult = deferred
        withContext(Dispatchers.Main.immediate) {
            launcher(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "*/*"))
        }
        return deferred.await()
    }

    override suspend fun pickDirectory(initialPath: String?): String? = null

    override suspend fun pickBackupExportPath(suggestedName: String): String? = null

    override suspend fun onBackupExported(localFilePath: String, fileName: String) {
        val launcher = createBackupLauncher ?: return
        val file = File(localFilePath)
        if (!file.exists()) return
        pendingBackupSaveFile = file
        withContext(Dispatchers.Main.immediate) {
            launcher(fileName)
        }
    }

    override suspend fun pickBackupImportFile(): String? {
        val launcher = openBackupLauncher ?: return null
        val deferred = CompletableDeferred<String?>()
        pendingBackupImportResult = deferred
        withContext(Dispatchers.Main.immediate) {
            launcher(arrayOf("application/octet-stream", "application/zip", "*/*"))
        }
        return deferred.await()
    }

    override suspend fun pickJsonImportFile(): String? {
        val launcher = openJsonLauncher ?: return null
        val deferred = CompletableDeferred<String?>()
        pendingJsonImportResult = deferred
        withContext(Dispatchers.Main.immediate) {
            launcher(arrayOf("application/json", "text/plain", "*/*"))
        }
        return deferred.await()
    }

    override suspend fun pickJsonExportPath(suggestedName: String): String? = null

    override suspend fun onJsonExported(localFilePath: String, fileName: String) {
        val launcher = createJsonLauncher ?: return
        val file = File(localFilePath)
        if (!file.exists()) return
        pendingJsonSaveFile = file
        withContext(Dispatchers.Main.immediate) {
            launcher(fileName)
        }
    }

    override fun readClipboardText(): String? {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
        val clip = cm.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(appContext)?.toString()
    }

    override fun setKeepScreenAwake(enabled: Boolean) {
        val activity = activityRef?.get() ?: return
        activity.runOnUiThread {
            if (enabled) {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    override fun hasSystemOverlayPermission(): Boolean {
        return Settings.canDrawOverlays(appContext)
    }

    override fun requestSystemOverlayPermission() {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${appContext.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }

    override fun configureHardwareListeners(
        shakeGestureEnabled: Boolean,
        pauseOnScreenOn: Boolean,
        startOnHeadsetConnect: Boolean,
        stopOnHeadsetDisconnect: Boolean
    ) {
        // Horizontal shake accelerometer listener
        val sm = appContext.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        shakeSensorListener?.let { old -> sm?.unregisterListener(old) }
        shakeSensorListener = null
        if (shakeGestureEnabled && sm != null) {
            val accel = sm.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (accel != null) {
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val lateralX = abs(event.values[0])
                        val threshold = if (accel.type == Sensor.TYPE_LINEAR_ACCELERATION) 11.5f else 18.0f
                        if (lateralX >= threshold) {
                            val now = System.currentTimeMillis()
                            if (now - lastShakeAtMs > 1200L) {
                                lastShakeAtMs = now
                                AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.PLAY_PAUSE)
                            }
                        }
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
                }
                sm.registerListener(listener, accel, SensorManager.SENSOR_DELAY_UI)
                shakeSensorListener = listener
            }
        }

        // Screen-on broadcast receiver
        screenAndHeadsetReceiver?.let { old -> runCatching { appContext.unregisterReceiver(old) } }
        screenAndHeadsetReceiver = null
        if (pauseOnScreenOn) {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_ON) {
                        onScreenOnPause?.invoke()
                    }
                }
            }
            appContext.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_ON))
            screenAndHeadsetReceiver = receiver
        }

        // AudioDeviceCallback for wired / Bluetooth headset connect & disconnect
        val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        audioDeviceCallback?.let { old -> am?.unregisterAudioDeviceCallback(old) }
        audioDeviceCallback = null
        if ((startOnHeadsetConnect || stopOnHeadsetDisconnect) && am != null) {
            val callback = object : AudioDeviceCallback() {
                private fun isHeadset(dev: AudioDeviceInfo): Boolean {
                    return dev.isSink && (
                        dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                            (Build.VERSION.SDK_INT >= 31 && dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                        )
                }

                override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                    if (addedDevices.any(::isHeadset)) {
                        AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.HEADSET_CONNECTED)
                    }
                }

                override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                    if (removedDevices.any(::isHeadset)) {
                        AndroidMedia3PlayerHolder.externalCommands.tryEmit(ExternalMediaCommand.HEADSET_DISCONNECTED)
                    }
                }
            }
            am.registerAudioDeviceCallback(callback, null)
            audioDeviceCallback = callback
        }
    }

    override fun openExternalUrl(url: String) {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        }
    }

    override suspend fun installVerifiedUpdate(filePath: String, expectedCertSha256: String?): Result<String> {
        val apkFile = File(filePath)
        if (!apkFile.exists() || !apkFile.isFile) {
            return Result.failure(IllegalStateException("Downloaded APK file is missing."))
        }
        val expected = (expectedCertSha256 ?: expectedAndroidCertSha256).trim().lowercase()
        val pm = appContext.packageManager
        val archiveInfo = try {
            if (Build.VERSION.SDK_INT >= 28) {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, android.content.pm.PackageManager.GET_SIGNATURES)
            }
        } catch (t: Throwable) {
            return Result.failure(SecurityException("Failed to inspect update APK: ${t.message}", t))
        } ?: return Result.failure(SecurityException("Downloaded file is not a valid Android APK."))

        if (archiveInfo.packageName != appContext.packageName) {
            return Result.failure(SecurityException("APK package mismatch (${archiveInfo.packageName} != ${appContext.packageName})."))
        }

        val certBytes = if (Build.VERSION.SDK_INT >= 28) {
            archiveInfo.signingInfo?.apkContentsSigners?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            archiveInfo.signatures?.firstOrNull()?.toByteArray()
        } ?: return Result.failure(SecurityException("Update APK has no signing certificate."))

        val actualSha256 = MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString("") { "%02x".format(it) }
        if (actualSha256 != expected) {
            return Result.failure(SecurityException("Update APK signing certificate does not match official ONE READ key."))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !pm.canRequestPackageInstalls()) {
            runCatching {
                val settingsIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${appContext.packageName}")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                appContext.startActivity(settingsIntent)
            }
            return Result.failure(
                IllegalStateException("Allow 'Install unknown apps' for ONE READ in Android settings, then tap Install again.")
            )
        }

        return runCatching {
            val contentUri = FileProvider.getUriForFile(
                appContext,
                "${appContext.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(installIntent)
            "Opened Android package installer."
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }
}
