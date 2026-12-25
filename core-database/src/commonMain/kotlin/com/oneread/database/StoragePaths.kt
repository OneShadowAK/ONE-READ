package com.oneread.database

/**
 * Platform-resolved application storage directories.
 * Android uses app-private storage; Linux uses XDG Base Directory paths.
 */
interface StoragePaths {
    val dataDir: String
    val cacheDir: String
    val databasePath: String
    val booksDir: String
    val coversDir: String
    val defaultModelsDir: String
    val audioCacheDir: String
    val backupsDir: String
    val fontsDir: String

    fun ensureDirectories()
}

expect class PlatformStoragePaths : StoragePaths
