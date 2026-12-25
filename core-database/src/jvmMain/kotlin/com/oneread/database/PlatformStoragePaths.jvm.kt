package com.oneread.database

import java.io.File

/**
 * Cross-platform JVM desktop storage paths:
 * - Linux (Arch KDE Plasma): follows XDG Base Directory specification (~/.local/share/one-read)
 * - Windows: uses %LOCALAPPDATA%\ONE READ (or %APPDATA%\ONE READ)
 * - macOS: uses ~/Library/Application Support/ONE READ
 */
actual class PlatformStoragePaths : StoragePaths {

    private val isWindows: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("win")

    private val isMac: Boolean =
        System.getProperty("os.name").orEmpty().lowercase().contains("mac")

    override val dataDir: String by lazy {
        val home = System.getProperty("user.home").orEmpty()
        when {
            isWindows -> {
                val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }
                    ?: System.getenv("APPDATA")?.takeIf { it.isNotBlank() }
                    ?: File(home, "AppData/Local").absolutePath
                File(base, "ONE READ").absolutePath
            }
            isMac -> {
                File(home, "Library/Application Support/ONE READ").absolutePath
            }
            else -> {
                val xdgData = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(home, ".local/share").absolutePath
                File(xdgData, "one-read").absolutePath
            }
        }
    }

    override val cacheDir: String by lazy {
        val home = System.getProperty("user.home").orEmpty()
        when {
            isWindows -> {
                File(dataDir, "cache").absolutePath
            }
            isMac -> {
                File(home, "Library/Caches/ONE READ").absolutePath
            }
            else -> {
                val xdgCache = System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }
                    ?: File(home, ".cache").absolutePath
                File(xdgCache, "one-read").absolutePath
            }
        }
    }

    override val databasePath: String
        get() = File(dataDir, "one-read.db").absolutePath

    override val booksDir: String
        get() = File(dataDir, "books").absolutePath

    override val coversDir: String
        get() = File(dataDir, "covers").absolutePath

    override val defaultModelsDir: String
        get() = File(dataDir, "models").absolutePath

    override val audioCacheDir: String
        get() = File(cacheDir, "tts-audio").absolutePath

    override val backupsDir: String
        get() = File(dataDir, "backups").absolutePath

    override val fontsDir: String
        get() = File(dataDir, "fonts").absolutePath

    override fun ensureDirectories() {
        listOf(
            dataDir,
            cacheDir,
            booksDir,
            coversDir,
            defaultModelsDir,
            audioCacheDir,
            backupsDir,
            fontsDir
        ).forEach { path ->
            File(path).mkdirs()
        }
    }
}
