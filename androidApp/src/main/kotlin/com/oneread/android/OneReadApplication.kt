package com.oneread.android

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.oneread.android.playback.OneReadMediaService
import com.oneread.app.OneReadAppController
import com.oneread.backup.BackupManager
import com.oneread.database.DatabaseDriverFactory
import com.oneread.database.DatabaseFactory
import com.oneread.database.OneReadRepository
import com.oneread.database.PlatformStoragePaths
import com.oneread.document.AndroidDocumentInit
import com.oneread.document.UnifiedDocumentEngine
import com.oneread.editor.DocumentEditorService
import com.oneread.library.LibraryService
import com.oneread.models.ModelDownloadManager
import com.oneread.speech.AndroidMedia3AudioPlayer
import com.oneread.speech.AndroidMedia3PlayerHolder
import com.oneread.speech.AndroidSystemTtsBackend
import com.oneread.speech.AudiobookPlaybackController
import com.oneread.speech.PlatformSpeechEngine

class OneReadApplication : Application() {

    lateinit var platformServices: AndroidPlatformServices
        private set
    lateinit var controller: OneReadAppController
        private set

    override fun onCreate() {
        super.onCreate()
        AndroidDocumentInit.init(applicationContext)

        val storagePaths = PlatformStoragePaths(applicationContext)
        storagePaths.ensureDirectories()

        val driver = DatabaseDriverFactory(applicationContext).createDriver(storagePaths.databasePath)
        val database = DatabaseFactory.createDatabase(driver)
        val repository = OneReadRepository(database)

        val documentEngine = UnifiedDocumentEngine()
        val libraryService = LibraryService(repository, storagePaths, documentEngine)
        val editorService = DocumentEditorService(repository, storagePaths)
        val modelDownloadManager = ModelDownloadManager(repository, storagePaths)
        val speechEngine = PlatformSpeechEngine()

        AndroidMedia3PlayerHolder.onServiceStartRequested = {
            val intent = Intent(applicationContext, OneReadMediaService::class.java)
            runCatching {
                ContextCompat.startForegroundService(applicationContext, intent)
            }
        }
        val audioPlayer = AndroidMedia3AudioPlayer(applicationContext)
        val systemTtsBackend = AndroidSystemTtsBackend(applicationContext)
        val playbackController = AudiobookPlaybackController(
            repository = repository,
            storagePaths = storagePaths,
            speechEngine = speechEngine,
            audioPlayer = audioPlayer,
            isModelBusy = modelDownloadManager::isModelBusy,
            systemTtsBackend = systemTtsBackend
        )
        val backupManager = BackupManager(repository, storagePaths)

        platformServices = AndroidPlatformServices(applicationContext)
        controller = OneReadAppController(
            repository = repository,
            storagePaths = storagePaths,
            libraryService = libraryService,
            editorService = editorService,
            modelDownloadManager = modelDownloadManager,
            playbackController = playbackController,
            backupManager = backupManager,
            platformServices = platformServices
        )
        platformServices.onScreenOnPause = {
            if (playbackController.state.value.isPlaying) {
                controller.pausePlayback()
            }
        }
    }
}
