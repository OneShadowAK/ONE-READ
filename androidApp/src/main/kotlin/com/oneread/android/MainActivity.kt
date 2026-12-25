package com.oneread.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.oneread.ui.OneReadApp

class MainActivity : ComponentActivity() {

    private val openDocLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app().platformServices.onDocumentUriPicked(uri)
    }

    private val openFontLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app().platformServices.onFontUriPicked(uri)
    }

    private val openBackupLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app().platformServices.onBackupImportUriPicked(uri)
    }

    private val createBackupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        app().platformServices.onBackupCreateUriPicked(uri)
    }

    private val openJsonLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        app().platformServices.onJsonImportUriPicked(uri)
    }

    private val createJsonLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        app().platformServices.onJsonCreateUriPicked(uri)
    }

    private val requestNotifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val application = app()
        application.platformServices.attachActivity(
            activity = this,
            openDocument = { mimes -> openDocLauncher.launch(mimes) },
            openFont = { mimes -> openFontLauncher.launch(mimes) },
            openBackup = { mimes -> openBackupLauncher.launch(mimes) },
            createBackup = { name -> createBackupLauncher.launch(name) },
            openJson = { mimes -> openJsonLauncher.launch(mimes) },
            createJson = { name -> createJsonLauncher.launch(name) }
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val st = application.controller.uiState.value
                when {
                    st.activeEditor != null -> application.controller.closeEditor()
                    st.showSpeechSettingsScreen -> application.controller.setShowSpeechSettingsScreen(false)
                    st.showReaderAppearanceScreen -> application.controller.setShowReaderAppearanceScreen(false)
                    st.showPronunciationScreen -> application.controller.setShowPronunciationScreen(false)
                    st.showDiagnosticsScreen -> application.controller.setShowDiagnosticsScreen(false)
                    st.activeReader != null -> {
                        if (!st.speechSettings.continueOnBackPressed && st.playback.isPlaying) {
                            application.controller.pausePlayback()
                        }
                        application.controller.closeReader()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        requestNotificationPermissionIfNeeded()
        handleIncomingIntent(intent)

        setContent {
            OneReadApp(actions = application.controller)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        app().platformServices.detachActivity(this)
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val controller = app().controller
        val services = app().platformServices

        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (!sharedText.isNullOrBlank()) {
                    val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
                    controller.importDocumentFromPathOrClipboard(sharedText, subject)
                    return
                }
                val streamUri = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (streamUri != null) {
                    services.copyUriToCache(streamUri, "shared")?.let { picked ->
                        if (picked.displayName.endsWith(".orbackup", ignoreCase = true)) {
                            controller.inspectBackupFile(picked.localPath)
                        } else {
                            controller.importDocumentFromPath(
                                localPath = picked.localPath,
                                sourceUri = picked.sourceUri,
                                titleHint = picked.displayName.substringBeforeLast('.'),
                                mimeType = picked.mimeType
                            )
                        }
                    }
                }
            }
            Intent.ACTION_VIEW -> {
                val dataUri = intent.data ?: return
                services.copyUriToCache(dataUri, "opened")?.let { picked ->
                    if (picked.displayName.endsWith(".orbackup", ignoreCase = true)) {
                        controller.inspectBackupFile(picked.localPath)
                    } else {
                        controller.importDocumentFromPath(
                            localPath = picked.localPath,
                            sourceUri = picked.sourceUri,
                            titleHint = picked.displayName.substringBeforeLast('.'),
                            mimeType = picked.mimeType
                        )
                    }
                }
            }
        }
    }

    private fun com.oneread.app.OneReadAppController.importDocumentFromPathOrClipboard(text: String, subject: String?) {
        // Handle shared plain text directly through clipboard/text import path
        val tmpFile = java.io.File(cacheDir, "shared_text_${System.currentTimeMillis()}.txt")
        tmpFile.writeText(text, Charsets.UTF_8)
        importDocumentFromPath(tmpFile.absolutePath, titleHint = subject ?: "Shared Note", mimeType = "text/plain")
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun app(): OneReadApplication = application as OneReadApplication
}
