package com.oneread.desktop

import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.oneread.app.OneReadAppController
import com.oneread.backup.BackupManager
import com.oneread.database.DatabaseDriverFactory
import com.oneread.database.DatabaseFactory
import com.oneread.database.OneReadRepository
import com.oneread.database.PlatformStoragePaths
import com.oneread.document.UnifiedDocumentEngine
import com.oneread.editor.DocumentEditorService
import com.oneread.library.LibraryService
import com.oneread.models.ModelDownloadManager
import com.oneread.speech.AudiobookPlaybackController
import com.oneread.speech.LinuxJvmAudioPlayer
import com.oneread.speech.PlatformSpeechEngine
import com.oneread.ui.OneReadApp
import org.jetbrains.skia.Image
import java.awt.Dimension
import java.io.File

fun main(args: Array<String>) {
    LinuxDesktopIntegration.ensureRegisteredIfPackaged()
    val storagePaths = PlatformStoragePaths()
    storagePaths.ensureDirectories()

    val driver = DatabaseDriverFactory().createDriver(storagePaths.databasePath)
    val database = DatabaseFactory.createDatabase(driver)
    val repository = OneReadRepository(database)

    val documentEngine = UnifiedDocumentEngine()
    val libraryService = LibraryService(repository, storagePaths, documentEngine)
    val editorService = DocumentEditorService(repository, storagePaths)
    val modelDownloadManager = ModelDownloadManager(repository, storagePaths)
    val speechEngine = PlatformSpeechEngine()
    val audioPlayer = LinuxJvmAudioPlayer()
    val playbackController = AudiobookPlaybackController(
        repository = repository,
        storagePaths = storagePaths,
        speechEngine = speechEngine,
        audioPlayer = audioPlayer,
        isModelBusy = modelDownloadManager::isModelBusy
    )
    val backupManager = BackupManager(repository, storagePaths)
    val platformServices = DesktopPlatformServices(storagePaths.backupsDir)

    val controller = OneReadAppController(
        repository = repository,
        storagePaths = storagePaths,
        libraryService = libraryService,
        editorService = editorService,
        modelDownloadManager = modelDownloadManager,
        playbackController = playbackController,
        backupManager = backupManager,
        platformServices = platformServices
    )

    // Optional file path argument from KDE desktop file handler / CLI launch
    args.firstOrNull()?.let { argPath ->
        val file = File(argPath)
        if (file.exists() && file.isFile) {
            if (file.name.endsWith(".orbackup", ignoreCase = true)) {
                controller.inspectBackupFile(file.absolutePath)
            } else {
                controller.importDocumentFromPath(file.absolutePath, titleHint = file.nameWithoutExtension)
            }
        }
    }

    val iconPainter = loadWindowIconPainter()

    application {
        val windowState = rememberWindowState(
            size = DpSize(1180.dp, 780.dp),
            position = WindowPosition.Aligned(Alignment.Center)
        )

        Window(
            onCloseRequest = {
                controller.release()
                driver.close()
                exitApplication()
            },
            title = "ONE READ — Read Your Way. Listen Naturally.",
            icon = iconPainter,
            state = windowState,
            onKeyEvent = { ev ->
                if (ev.type != KeyEventType.KeyDown) return@Window false
                when {
                    ev.isCtrlPressed && ev.key == Key.O -> {
                        controller.importDocumentViaPicker()
                        true
                    }
                    ev.isCtrlPressed && ev.isShiftPressed && ev.key == Key.V -> {
                        controller.importFromClipboard()
                        true
                    }
                    ev.key == Key.F11 -> {
                        controller.updateSettings { it.copy(fullscreenMode = !it.fullscreenMode) }
                        true
                    }
                    ev.isCtrlPressed && ev.key == Key.P -> {
                        controller.togglePlayPause()
                        true
                    }
                    ev.isCtrlPressed && ev.key == Key.DirectionRight -> {
                        controller.nextSentence()
                        true
                    }
                    ev.isCtrlPressed && ev.key == Key.DirectionLeft -> {
                        controller.previousSentence()
                        true
                    }
                    else -> false
                }
            }
        ) {
            window.minimumSize = Dimension(720, 520)
            OneReadApp(actions = controller)
        }
    }
}

private fun loadWindowIconPainter(): BitmapPainter? {
    return runCatching {
        val stream = object {}.javaClass.getResourceAsStream("/one-read-icon.png") ?: return null
        val bytes = stream.use { it.readBytes() }
        BitmapPainter(Image.makeFromEncoded(bytes).toComposeImageBitmap())
    }.getOrNull()
}
