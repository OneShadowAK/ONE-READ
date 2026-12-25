package com.oneread.desktop

import java.io.File

/**
 * First-launch user-space XDG / KDE Plasma desktop integration for packaged Linux builds
 * (AppImage or bundled `OneRead` app-image). Never touches system directories or user data.
 */
object LinuxDesktopIntegration {

    fun ensureRegisteredIfPackaged() {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        if (!os.contains("linux")) return

        val execTarget = resolvePackagedExecutable() ?: return
        runCatching {
            val home = System.getProperty("user.home").orEmpty()
            if (home.isBlank()) return
            val xdgDataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                ?: "$home/.local/share"

            val appsDir = File(xdgDataHome, "applications").apply { mkdirs() }
            val iconDir = File(xdgDataHome, "icons/hicolor/256x256/apps").apply { mkdirs() }

            val iconDest = File(iconDir, "one-read.png")
            val iconBytes = LinuxDesktopIntegration::class.java
                .getResourceAsStream("/one-read-icon.png")
                ?.use { it.readBytes() }
            if (iconBytes != null && (!iconDest.exists() || iconDest.length() != iconBytes.size.toLong())) {
                iconDest.writeBytes(iconBytes)
            }

            // Quote Exec safely for paths containing spaces
            val escapedExec = execTarget.replace("\\", "\\\\").replace("\"", "\\\"")
            val desktopContent = buildString {
                appendLine("[Desktop Entry]")
                appendLine("Type=Application")
                appendLine("Version=1.0")
                appendLine("Name=ONE READ")
                appendLine("GenericName=Offline Reader & Audiobook Player")
                appendLine("Comment=Read Your Way. Listen Naturally.")
                appendLine("Exec=\"$escapedExec\" %f")
                appendLine("Icon=one-read")
                appendLine("Terminal=false")
                appendLine("Categories=Office;AudioVideo;")
                appendLine("MimeType=application/epub+zip;application/pdf;text/plain;text/markdown;text/html;application/vnd.openxmlformats-officedocument.wordprocessingml.document;")
                appendLine("StartupWMClass=com-oneread-desktop-MainKt")
                appendLine("Keywords=ebook;epub;pdf;tts;audiobook;reader;hindi;")
            }

            val desktopFile = File(appsDir, "one-read.desktop")
            if (!desktopFile.exists() || desktopFile.readText(Charsets.UTF_8) != desktopContent) {
                desktopFile.writeText(desktopContent, Charsets.UTF_8)
                refreshDesktopCaches(appsDir.absolutePath)
            }
        }
    }

    fun resolvePackagedExecutable(): String? {
        val appImage = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }
        if (appImage != null && File(appImage).exists()) {
            return File(appImage).absolutePath
        }
        val jpackageLauncher = System.getProperty("jpackage.app-path")?.takeIf { it.isNotBlank() }
        if (jpackageLauncher != null && File(jpackageLauncher).exists()) {
            return File(jpackageLauncher).absolutePath
        }
        return null
    }

    fun refreshDesktopCaches(appsDir: String) {
        val commands = listOf(
            listOf("update-desktop-database", appsDir),
            listOf("kbuildsycoca6", "--noincremental"),
            listOf("kbuildsycoca5", "--noincremental")
        )
        for (cmd in commands) {
            runCatching {
                ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .start()
            }
        }
    }
}
