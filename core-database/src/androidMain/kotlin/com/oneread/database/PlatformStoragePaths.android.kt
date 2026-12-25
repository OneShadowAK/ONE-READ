package com.oneread.database

import android.content.Context
import java.io.File

actual class PlatformStoragePaths(
    private val context: Context
) : StoragePaths {
    override val dataDir: String = context.filesDir.absolutePath
    override val cacheDir: String = context.cacheDir.absolutePath
    override val databasePath: String = context.getDatabasePath("one-read.db").absolutePath
    override val booksDir: String = File(context.filesDir, "books").absolutePath
    override val coversDir: String = File(context.filesDir, "covers").absolutePath
    override val defaultModelsDir: String = File(context.filesDir, "models").absolutePath
    override val audioCacheDir: String = File(context.cacheDir, "tts_audio").absolutePath
    override val backupsDir: String = File(context.filesDir, "backups").absolutePath
    override val fontsDir: String = File(context.filesDir, "fonts").absolutePath

    init {
        ensureDirectories()
    }

    override fun ensureDirectories() {
        listOf(
            dataDir,
            cacheDir,
            File(databasePath).parent ?: dataDir,
            booksDir,
            coversDir,
            defaultModelsDir,
            audioCacheDir,
            backupsDir,
            fontsDir
        ).forEach { File(it).mkdirs() }
    }
}
