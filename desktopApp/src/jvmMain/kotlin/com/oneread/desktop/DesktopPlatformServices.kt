package com.oneread.desktop

import com.oneread.platform.PickedDocumentInput
import com.oneread.platform.PlatformServices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.swing.JFileChooser
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.filechooser.FileNameExtensionFilter
import kotlin.system.exitProcess

class DesktopPlatformServices(
    private val defaultBackupDir: String
) : PlatformServices {

    override val platformName: String = run {
        val os = System.getProperty("os.name").orEmpty()
        val arch = System.getProperty("os.arch").orEmpty()
        val family = when {
            os.lowercase().contains("win") -> "Windows"
            os.lowercase().contains("mac") -> "macOS"
            else -> "Linux"
        }
        "$family ($os $arch)"
    }
    override val isDesktop: Boolean = true
    override val updatePlatformId: String = run {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (os.contains("win")) "windows" else "linux"
    }
    override val updateArch: String = System.getProperty("os.arch").orEmpty().ifBlank { "x86_64" }
    override val isRunningAsAppImage: Boolean
        get() = !System.getenv("APPIMAGE").isNullOrBlank()
    override val updateCacheDir: String
        get() = File(defaultBackupDir).parentFile?.let { File(it, "cache").absolutePath }
            ?: (System.getProperty("java.io.tmpdir") ?: ".")

    init {
        runCatching {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName())
        }
    }

    override suspend fun pickDocumentFile(): PickedDocumentInput? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt {
            JFileChooser().apply {
                dialogTitle = "Import Document into ONE READ"
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter(
                    "Supported Documents (EPUB, PDF, TXT, MD, HTML, DOCX)",
                    "epub", "pdf", "txt", "md", "markdown", "html", "htm", "docx"
                )
            }
        } ?: return@withContext null

        PickedDocumentInput(
            localPath = selected.absolutePath,
            displayName = selected.name,
            sourceUri = selected.toURI().toString()
        )
    }

    override suspend fun pickDirectory(initialPath: String?): String? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt {
            JFileChooser(initialPath?.let(::File)).apply {
                dialogTitle = "Select Voice Model Directory"
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            }
        }
        selected?.absolutePath
    }

    override suspend fun pickBackupExportPath(suggestedName: String): String? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt(isSave = true) {
            JFileChooser(File(defaultBackupDir)).apply {
                dialogTitle = "Export ONE READ Backup (.orbackup)"
                selectedFile = File(defaultBackupDir, suggestedName)
                fileFilter = FileNameExtensionFilter("ONE READ Backup (*.orbackup)", "orbackup")
            }
        } ?: return@withContext null

        if (selected.name.endsWith(".orbackup", ignoreCase = true)) {
            selected.absolutePath
        } else {
            "${selected.absolutePath}.orbackup"
        }
    }

    override suspend fun pickBackupImportFile(): String? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt {
            JFileChooser(File(defaultBackupDir)).apply {
                dialogTitle = "Import ONE READ Backup (.orbackup)"
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter("ONE READ Backup (*.orbackup)", "orbackup")
            }
        }
        selected?.absolutePath
    }

    override suspend fun pickFontFile(): PickedDocumentInput? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt {
            JFileChooser().apply {
                dialogTitle = "Import Custom Font (.ttf / .otf)"
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter("Font Files (TTF, OTF)", "ttf", "otf")
            }
        } ?: return@withContext null

        PickedDocumentInput(
            localPath = selected.absolutePath,
            displayName = selected.name,
            sourceUri = selected.toURI().toString()
        )
    }

    override suspend fun pickJsonImportFile(): String? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt {
            JFileChooser(File(defaultBackupDir)).apply {
                dialogTitle = "Import Pronunciation Dictionary (.json)"
                fileSelectionMode = JFileChooser.FILES_ONLY
                fileFilter = FileNameExtensionFilter("JSON Files (*.json)", "json")
            }
        }
        selected?.absolutePath
    }

    override suspend fun pickJsonExportPath(suggestedName: String): String? = withContext(Dispatchers.IO) {
        val selected = showChooserOnEdt(isSave = true) {
            JFileChooser(File(defaultBackupDir)).apply {
                dialogTitle = "Export Pronunciation Dictionary (.json)"
                selectedFile = File(defaultBackupDir, suggestedName)
                fileFilter = FileNameExtensionFilter("JSON Files (*.json)", "json")
            }
        } ?: return@withContext null

        if (selected.name.endsWith(".json", ignoreCase = true)) {
            selected.absolutePath
        } else {
            "${selected.absolutePath}.json"
        }
    }

    override fun readClipboardText(): String? {
        return runCatching {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            if (clipboard.isDataFlavorAvailable(DataFlavor.stringFlavor)) {
                clipboard.getData(DataFlavor.stringFlavor) as? String
            } else null
        }.getOrNull()
    }

    override fun setKeepScreenAwake(enabled: Boolean) {
        // Desktop power management is left to KDE Plasma; no invasive system modification
    }

    override fun openExternalUrl(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                ProcessBuilder("xdg-open", url).start()
            }
        }
    }

    override suspend fun installVerifiedUpdate(filePath: String, expectedCertSha256: String?): Result<String> =
        withContext(Dispatchers.IO) {
            val newFile = File(filePath)
            if (!newFile.exists() || !newFile.isFile) {
                return@withContext Result.failure(IllegalStateException("Downloaded update file is missing."))
            }

            if (updatePlatformId == "windows") {
                return@withContext runCatching {
                    if (newFile.name.endsWith(".msi", ignoreCase = true)) {
                        ProcessBuilder("msiexec", "/i", newFile.absolutePath).start()
                        exitProcess(0)
                    } else if (Desktop.isDesktopSupported()) {
                        Desktop.getDesktop().open(newFile.parentFile ?: newFile)
                        "Opened folder containing ${newFile.name}. Close ONE READ before replacing files."
                    } else {
                        "Verified update saved to ${newFile.absolutePath}"
                    }
                }
            }

            // Linux: atomic self-replacement when running from an AppImage
            val currentAppImagePath = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }
            if (currentAppImagePath != null && newFile.name.endsWith(".AppImage", ignoreCase = true)) {
                val target = File(currentAppImagePath).absoluteFile
                val targetDir = target.parentFile
                    ?: return@withContext Result.failure(IllegalStateException("Cannot determine AppImage directory."))
                val staged = File(targetDir, ".${target.name}.update-${System.currentTimeMillis()}")
                return@withContext runCatching {
                    Files.copy(newFile.toPath(), staged.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    staged.setExecutable(true, false)
                    try {
                        Files.move(
                            staged.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE
                        )
                    } catch (_: Exception) {
                        Files.move(
                            staged.toPath(),
                            target.toPath(),
                            StandardCopyOption.REPLACE_EXISTING
                        )
                    }
                    LinuxDesktopIntegration.ensureRegisteredIfPackaged()
                    val pb = ProcessBuilder(target.absolutePath)
                    pb.environment().remove("APPDIR")
                    pb.environment().remove("OWD")
                    pb.start()
                    exitProcess(0)
                }.onFailure {
                    runCatching { staged.delete() }
                }
            }

            // Portable tarball or dev launch: open containing folder
            runCatching {
                val folder = newFile.parentFile ?: newFile
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.OPEN)) {
                    Desktop.getDesktop().open(folder)
                } else {
                    ProcessBuilder("xdg-open", folder.absolutePath).start()
                }
                "Verified update saved to ${newFile.absolutePath}. Replace your installation folder and relaunch."
            }
        }

    private fun showChooserOnEdt(isSave: Boolean = false, builder: () -> JFileChooser): File? {
        var result: File? = null
        val task = Runnable {
            val chooser = builder()
            val status = if (isSave) chooser.showSaveDialog(null) else chooser.showOpenDialog(null)
            if (status == JFileChooser.APPROVE_OPTION) {
                result = chooser.selectedFile
            }
        }
        if (SwingUtilities.isEventDispatchThread()) {
            task.run()
        } else {
            SwingUtilities.invokeAndWait(task)
        }
        return result
    }
}
