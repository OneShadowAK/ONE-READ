package com.oneread.app

import com.oneread.backup.BackupManager
import com.oneread.database.AspectRatioPreset
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.BookmarkRecord
import com.oneread.database.CollectionRecord
import com.oneread.database.CustomReadingRule
import com.oneread.database.EditorChapterRecord
import com.oneread.database.FontFamilyChoice
import com.oneread.database.LibraryViewMode
import com.oneread.database.ModelInstallStatus
import com.oneread.database.NoteRecord
import com.oneread.database.OneReadRepository
import com.oneread.database.PlaybackPanelMode
import com.oneread.database.PronunciationDictionaryRecord
import com.oneread.database.PronunciationEntryRecord
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.database.ReadingMode
import com.oneread.database.ReadingProgressRecord
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.RepeatConfigurationRecord
import com.oneread.database.SleepTimerConfigurationRecord
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.StoragePaths
import com.oneread.database.TextAlignChoice
import com.oneread.database.ThemeMode
import com.oneread.database.VoiceFavoriteRecord
import com.oneread.document.DocumentParseException
import com.oneread.document.PronunciationDictionaryBundle
import com.oneread.document.PronunciationPipeline
import com.oneread.editor.DocumentEditorService
import com.oneread.editor.EditorCreateKind
import com.oneread.library.ImportResult
import com.oneread.library.LibraryService
import com.oneread.models.ModelDownloadManager
import com.oneread.platform.PlatformServices
import com.oneread.speech.AudiobookPlaybackController
import com.oneread.update.UpdateChannel
import com.oneread.update.UpdateCheckResult
import com.oneread.update.UpdatePlatform
import com.oneread.update.UpdateService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class OneReadAppController(
    private val repository: OneReadRepository,
    private val storagePaths: StoragePaths,
    private val libraryService: LibraryService,
    private val editorService: DocumentEditorService,
    private val modelDownloadManager: ModelDownloadManager,
    private val playbackController: AudiobookPlaybackController,
    private val backupManager: BackupManager,
    private val platformServices: PlatformServices,
    private val updateService: UpdateService = UpdateService()
) : OneReadActions {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

    private val _uiState = MutableStateFlow(
        OneReadUiState(
            platformName = platformServices.platformName,
            deviceAbi = platformServices.deviceAbi,
            isDesktop = platformServices.isDesktop,
            supportsSystemOverlay = platformServices.supportsSystemFloatingOverlay,
            hasSystemOverlayPermission = platformServices.hasSystemOverlayPermission(),
            defaultModelsDir = storagePaths.defaultModelsDir,
            dataDir = storagePaths.dataDir,
            fontsDir = storagePaths.fontsDir,
            audioCacheBytes = playbackController.currentAudioCacheBytes(),
            availableAudioOutputs = playbackController.listOutputDevices(),
            systemTtsSupported = playbackController.isSystemTtsSupported
        )
    )
    override val uiState: StateFlow<OneReadUiState> = _uiState.asStateFlow()

    private var readerMetaJob: Job? = null
    private var readingTimerJob: Job? = null
    private var editorAutoSaveJob: Job? = null
    private var previewVoiceJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var lastCursorChapterIdx: Int = 0
    private var lastCursorOffset: Int = 0

    init {
        storagePaths.ensureDirectories()
        com.oneread.speech.TtsPipelineDiagnostics.setEnvironmentInfo(platformServices.deviceAbi)
        modelDownloadManager.onModelFilesChanged = { changedModelId ->
            playbackController.invalidateCachedModelFiles(changedModelId)
        }
        modelDownloadManager.onDownloadError = { failedModelId, err ->
            com.oneread.speech.TtsPipelineDiagnostics.recordFailure("download($failedModelId)", err)
        }
        setupPlaybackCallbacks()
        observeDatabaseFlows()
        scope.launch {
            modelDownloadManager.syncCatalogAndVerifyInstalled()
            refreshValidationSummary()
            ensureDefaultPronunciationDictionary()
            playbackController.prewarmSelectedVoice()
            val savedSettings = repository.getSettings()
            if (savedSettings.autoCheckUpdates) {
                runUpdateCheck(manual = false)
            }
        }
    }

    private fun updateValidationSummary(all: List<com.oneread.database.ModelRegistryRecord>) {
        val readyCount = all.count { it.installStatus.isReady }
        val incompleteCount = all.count { it.installStatus == ModelInstallStatus.INCOMPLETE || it.installStatus == ModelInstallStatus.ERROR }
        val pausedCount = all.count { it.installStatus == ModelInstallStatus.PAUSED }
        val summary = "$readyCount ready, $pausedCount paused, $incompleteCount error/incomplete (of ${all.size})"
        com.oneread.speech.TtsPipelineDiagnostics.setEnvironmentInfo(platformServices.deviceAbi, summary)
    }

    private suspend fun refreshValidationSummary() {
        updateValidationSummary(repository.getAllModels())
    }

    private suspend fun ensureDefaultPronunciationDictionary() {
        val dicts = repository.getAllPronunciationDictionaries()
        if (dicts.isEmpty()) {
            val now = System.currentTimeMillis()
            repository.savePronunciationDictionary(
                PronunciationDictionaryRecord(
                    id = "global_default",
                    name = "Global Pronunciation Dictionary",
                    description = "Custom pronunciations for Chinese Pinyin names, cultivation terms, and novel prose.",
                    scope = PronunciationScope.GLOBAL,
                    bookId = null,
                    isEnabled = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
    }

    private fun setupPlaybackCallbacks() {
        playbackController.setCallbacks(
            onChapterFinished = { book, nextChapterIndex ->
                val chapters = repository.getChaptersForBook(book.id)
                val nextChapter = chapters.firstOrNull { it.chapterIndex == nextChapterIndex } ?: return@setCallbacks
                val paragraphs = libraryService.loadChapterParagraphs(book, nextChapter)
                if (paragraphs.isNotEmpty()) {
                    if (_uiState.value.activeReader?.book?.id == book.id) {
                        _uiState.value = _uiState.value.copy(
                            activeReader = _uiState.value.activeReader?.copy(
                                chapters = chapters,
                                currentChapterIndex = nextChapterIndex,
                                paragraphs = paragraphs,
                                currentParagraphIndex = 0,
                                currentSentenceIndex = 0
                            )
                        )
                    }
                    playbackController.startPlayback(
                        book = book,
                        chapterTitle = nextChapter.title,
                        chapterIndex = nextChapterIndex,
                        paragraphs = paragraphs,
                        startParagraphIndex = 0,
                        startSentenceIndex = 0,
                        narratorId = _uiState.value.playback.narratorId,
                        speedOverride = _uiState.value.playback.speed,
                        pitchOverride = _uiState.value.playback.pitch,
                        isChapterTransition = true
                    )
                }
            },
            onProgressSync = { book, chapterIdx, paragraphIdx, sentenceIdx, positionMs ->
                saveBookProgress(book, chapterIdx, paragraphIdx, sentenceIdx, positionMs)
            },
            onPlaylistAdvance = { currentBookId, shuffle ->
                val books = _uiState.value.books.filter { !it.isMissingSource }
                if (books.isEmpty()) return@setCallbacks
                val nextBook = if (shuffle && books.size > 1) {
                    books.filter { it.id != currentBookId }.random()
                } else {
                    val idx = books.indexOfFirst { it.id == currentBookId }
                    books.getOrElse((idx + 1) % books.size) { books.first() }
                }
                val chapters = repository.getChaptersForBook(nextBook.id)
                val ch = chapters.firstOrNull() ?: return@setCallbacks
                val paragraphs = libraryService.loadChapterParagraphs(nextBook, ch)
                if (paragraphs.isNotEmpty()) {
                    playbackController.startPlayback(
                        book = nextBook,
                        chapterTitle = ch.title,
                        chapterIndex = ch.chapterIndex,
                        paragraphs = paragraphs,
                        isChapterTransition = true
                    )
                }
            },
            onHeadsetBookmark = { book, chIdx, pIdx, sIdx ->
                val excerpt = _uiState.value.activeReader?.paragraphs?.getOrNull(pIdx)?.text?.take(120) ?: book.title
                repository.saveBookmark(
                    BookmarkRecord(
                        id = UUID.randomUUID().toString(),
                        bookId = book.id,
                        chapterIndex = chIdx,
                        paragraphIndex = pIdx,
                        sentenceIndex = sIdx,
                        label = "Headset Bookmark",
                        excerpt = excerpt,
                        createdAt = System.currentTimeMillis()
                    )
                )
                _uiState.update { it.copy(statusBanner = "Saved headset bookmark.") }
            },
            onVisibleSentenceRequest = {
                val r = _uiState.value.activeReader
                if (r != null) r.currentParagraphIndex to r.currentSentenceIndex else null
            }
        )
    }

    private fun observeDatabaseFlows() {
        scope.launch { repository.observeAllBooks().collect { books -> _uiState.update { it.copy(books = books) } } }
        scope.launch { repository.observeAllProgress().collect { map -> _uiState.update { it.copy(progressByBookId = map) } } }
        scope.launch { repository.observeCollections().collect { cols -> _uiState.update { it.copy(collections = cols) } } }
        scope.launch {
            repository.observeAllBookCollections().collect { links ->
                val grouped = links.groupBy({ it.bookId }, { it.collectionId }).mapValues { it.value.toSet() }
                _uiState.update { it.copy(bookCollectionIds = grouped) }
            }
        }
        scope.launch { repository.observeRecentPlaybackHistory(20).collect { h -> _uiState.update { it.copy(playbackHistory = h) } } }
        scope.launch { repository.observeVoiceProfiles().collect { p -> _uiState.update { it.copy(voiceProfiles = p) } } }
        scope.launch { repository.observeVoiceConfigurations().collect { c -> _uiState.update { it.copy(voiceConfigurations = c) } } }
        scope.launch { repository.observeVoiceFavorites().collect { f -> _uiState.update { it.copy(voiceFavorites = f) } } }
        scope.launch { repository.observeAllBookVoicePreferences().collect { prefs -> _uiState.update { it.copy(bookVoicePreferences = prefs) } } }
        scope.launch {
            repository.observeModels().collect { m ->
                _uiState.update { it.copy(models = m) }
                updateValidationSummary(m)
            }
        }
        scope.launch { modelDownloadManager.progress.collect { dl -> _uiState.update { it.copy(modelDownloadProgress = dl) } } }
        scope.launch { updateService.state.collect { us -> _uiState.update { it.copy(updateState = us) } } }
        scope.launch {
            repository.observeSettings().collect { settings ->
                _uiState.update { it.copy(settings = settings) }
                if (_uiState.value.activeReader != null) {
                    platformServices.setKeepScreenAwake(settings.keepScreenAwake)
                }
            }
        }
        scope.launch {
            repository.observeSpeechSettings().collect { ss ->
                _uiState.update {
                    it.copy(
                        speechSettings = ss,
                        hasSystemOverlayPermission = platformServices.hasSystemOverlayPermission()
                    )
                }
                platformServices.configureHardwareListeners(
                    shakeGestureEnabled = ss.shakeGestureToggle,
                    pauseOnScreenOn = ss.pauseWhenScreenTurnsOn,
                    startOnHeadsetConnect = ss.startOnHeadsetConnect,
                    stopOnHeadsetDisconnect = ss.stopOnHeadsetDisconnect
                )
            }
        }
        scope.launch { repository.observeRepeatConfiguration().collect { rc -> _uiState.update { it.copy(repeatConfig = rc) } } }
        scope.launch { repository.observeSleepTimerConfiguration().collect { sc -> _uiState.update { it.copy(sleepTimerConfig = sc) } } }
        scope.launch { repository.observePronunciationDictionaries().collect { d -> _uiState.update { it.copy(pronunciationDictionaries = d) } } }
        scope.launch { repository.observeAllPronunciationEntries().collect { e -> _uiState.update { it.copy(pronunciationEntries = e) } } }
        scope.launch { repository.observeEditorDocuments().collect { d -> _uiState.update { it.copy(editorDocuments = d) } } }
        scope.launch {
            playbackController.state.collect { pb ->
                _uiState.update { state ->
                    val reader = state.activeReader
                    val syncedReader = if (reader != null && pb.isActive && pb.bookId == reader.book.id && pb.chapterIndex == reader.currentChapterIndex) {
                        reader.copy(currentParagraphIndex = pb.paragraphIndex, currentSentenceIndex = pb.sentenceIndex)
                    } else {
                        reader
                    }
                    state.copy(
                        playback = pb,
                        activeReader = syncedReader,
                        audioCacheBytes = playbackController.currentAudioCacheBytes()
                    )
                }
                if (_uiState.value.activeReader != null && _uiState.value.speechSettings.keepScreenAwakeDuringPlayback) {
                    platformServices.setKeepScreenAwake(pb.isPlaying || _uiState.value.settings.keepScreenAwake)
                }
            }
        }
        scope.launch {
            com.oneread.speech.TtsPipelineDiagnostics.snapshot.collect { diag ->
                _uiState.update {
                    it.copy(
                        ttsDiagnostics = diag,
                        ttsDiagnosticLogs = com.oneread.speech.TtsPipelineDiagnostics.recentEvents()
                    )
                }
            }
        }
        scope.launch { playbackController.systemTtsEngines.collect { engs -> _uiState.update { it.copy(systemTtsEngines = engs) } } }
        scope.launch { playbackController.systemTtsVoices.collect { voices -> _uiState.update { it.copy(systemTtsVoices = voices) } } }
        scope.launch { playbackController.systemTtsActiveVoice.collect { active -> _uiState.update { it.copy(systemTtsActiveVoice = active) } } }
        scope.launch { playbackController.systemTtsInitError.collect { err -> _uiState.update { it.copy(systemTtsInitError = err) } } }
    }

    override fun selectTab(tab: AppTab) {
        val prevTab = _uiState.value.currentTab
        if (prevTab == AppTab.VOICE_STUDIO && tab != AppTab.VOICE_STUDIO) {
            stopVoicePreview()
        }
        _uiState.update {
            it.copy(
                currentTab = tab,
                showSpeechSettingsScreen = false,
                showReaderAppearanceScreen = false,
                showPronunciationScreen = false,
                showDiagnosticsScreen = false
            )
        }
    }

    override fun dismissBanner() { _uiState.update { it.copy(statusBanner = null) } }
    override fun dismissErrorDialog() { _uiState.update { it.copy(errorDialogMessage = null) } }
    override fun setFullPlayerOpen(open: Boolean) { _uiState.update { it.copy(isFullPlayerOpen = open) } }
    override fun setShowCreateMenu(show: Boolean) { _uiState.update { it.copy(showCreateMenu = show) } }
    override fun setShowSpeechSettingsScreen(show: Boolean) { _uiState.update { it.copy(showSpeechSettingsScreen = show) } }
    override fun setShowReaderAppearanceScreen(show: Boolean) { _uiState.update { it.copy(showReaderAppearanceScreen = show) } }
    override fun setShowPronunciationScreen(show: Boolean) {
        if (!show) stopVoicePreview()
        _uiState.update { it.copy(showPronunciationScreen = show) }
    }
    override fun setShowDiagnosticsScreen(show: Boolean) { _uiState.update { it.copy(showDiagnosticsScreen = show) } }

    override fun prewarmActiveVoice() {
        val reader = _uiState.value.activeReader
        playbackController.prewarmSelectedVoice(
            languageOverride = reader?.book?.language ?: _uiState.value.settings.defaultLanguage,
            bookId = reader?.book?.id
        )
    }

    override fun stopVoicePreview() {
        previewVoiceJob?.cancel()
        previewVoiceJob = null
        playbackController.stopPreview()
    }

    override fun retryModelValidation() {
        scope.launch {
            modelDownloadManager.syncCatalogAndVerifyInstalled()
            refreshValidationSummary()
            _uiState.update {
                it.copy(statusBanner = "Model validation refreshed (${it.ttsDiagnostics.modelValidationSummary ?: "done"}). ")
            }
        }
    }

    override fun exportTtsDiagnosticsLog() {
        scope.launch(Dispatchers.IO) {
            val report = com.oneread.speech.TtsPipelineDiagnostics.exportReport()
            val outDir = File(storagePaths.backupsDir).apply { mkdirs() }
            val outFile = File(outDir, "oneread_tts_diagnostics_${System.currentTimeMillis()}.txt")
            outFile.writeText(report, Charsets.UTF_8)
            _uiState.update { it.copy(statusBanner = "Exported TTS diagnostics log to ${outFile.name}") }
        }
    }

    override fun exportActiveChapterAudio() {
        val reader = _uiState.value.activeReader ?: run {
            _uiState.update { it.copy(statusBanner = "Open a book chapter in Reader before exporting audio.") }
            return
        }
        if (_uiState.value.isExportingChapterAudio) return
        val chapterTitle = reader.chapters.firstOrNull { it.chapterIndex == reader.currentChapterIndex }?.title
            ?: "Chapter ${reader.currentChapterIndex + 1}"
        scope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExportingChapterAudio = true,
                    statusBanner = "Exporting \"$chapterTitle\" audio (WAV)..."
                )
            }
            val safeTitle = reader.book.title
                .replace(Regex("[^A-Za-z0-9._-]+"), "_")
                .trim('_')
                .take(48)
                .ifBlank { "book" }
            val outDir = File(storagePaths.backupsDir).apply { mkdirs() }
            val outFile = File(outDir, "${safeTitle}_ch${reader.currentChapterIndex + 1}_${System.currentTimeMillis()}.wav")
            val result = playbackController.exportChapterAudioWav(
                book = reader.book,
                chapterTitle = chapterTitle,
                chapterIndex = reader.currentChapterIndex,
                paragraphs = reader.paragraphs,
                outputFile = outFile,
                onProgress = { done, total ->
                    if (total > 0 && (done == total || done % 10 == 0)) {
                        _uiState.update {
                            it.copy(statusBanner = "Exporting \"$chapterTitle\": $done/$total sentences...")
                        }
                    }
                }
            )
            result.onSuccess { file ->
                _uiState.update {
                    it.copy(
                        isExportingChapterAudio = false,
                        statusBanner = "Exported chapter audio to ${file.name}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isExportingChapterAudio = false,
                        errorDialogMessage = err.message ?: "Failed to export chapter audio."
                    )
                }
            }
        }
    }

    override fun resetTtsDiagnostics() {
        com.oneread.speech.TtsPipelineDiagnostics.reset()
        _uiState.update {
            it.copy(
                ttsDiagnostics = com.oneread.speech.TtsPipelineDiagnostics.snapshot.value,
                ttsDiagnosticLogs = emptyList()
            )
        }
    }

    // --- Library & Import ---

    override fun importDocumentViaPicker() {
        scope.launch {
            val picked = platformServices.pickDocumentFile() ?: return@launch
            importDocumentFromPath(picked.localPath, picked.sourceUri, picked.displayName.substringBeforeLast('.'), picked.mimeType)
        }
    }

    override fun importDocumentFromPath(localPath: String, sourceUri: String?, titleHint: String?, mimeType: String?) {
        scope.launch {
            _uiState.update { it.copy(isImporting = true) }
            try {
                when (val result = libraryService.importDocument(localPath, sourceUri, titleHint, mimeType)) {
                    is ImportResult.Imported -> {
                        val msg = if (result.wasDuplicate) "\"${result.book.title}\" is already in your library." else "Imported \"${result.book.title}\""
                        _uiState.update { it.copy(isImporting = false, statusBanner = msg) }
                        if (!result.wasDuplicate) openBook(result.book.id)
                    }
                    is ImportResult.Relinked -> {
                        _uiState.update { it.copy(isImporting = false, statusBanner = "Re-linked original file for \"${result.book.title}\".") }
                    }
                }
            } catch (e: DocumentParseException.ScannedPdfNoTextLayer) {
                _uiState.update {
                    it.copy(isImporting = false, errorDialogMessage = e.message ?: "Scanned PDF without text layer is not supported (OCR unavailable).")
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isImporting = false, errorDialogMessage = "Could not import document: ${e.message ?: "Unknown error"}")
                }
            }
        }
    }

    override fun importFromClipboard(customTitle: String?) {
        scope.launch {
            val text = platformServices.readClipboardText()?.trim()
            if (text.isNullOrEmpty()) {
                _uiState.update { it.copy(statusBanner = "Clipboard is empty.") }
                return@launch
            }
            _uiState.update { it.copy(isImporting = true) }
            try {
                val res = libraryService.importClipboard(text, customTitle)
                val book = when (res) {
                    is ImportResult.Imported -> res.book
                    is ImportResult.Relinked -> res.book
                }
                _uiState.update { it.copy(isImporting = false, statusBanner = "Imported clipboard text: \"${book.title}\"") }
                openBook(book.id)
            } catch (e: Exception) {
                _uiState.update { it.copy(isImporting = false, errorDialogMessage = e.message) }
            }
        }
    }

    override fun relinkMissingBook(bookId: String) {
        scope.launch {
            val picked = platformServices.pickDocumentFile() ?: return@launch
            importDocumentFromPath(picked.localPath, picked.sourceUri, picked.displayName.substringBeforeLast('.'), picked.mimeType)
        }
    }

    override fun toggleFavorite(bookId: String) {
        scope.launch {
            val current = repository.getBookById(bookId) ?: return@launch
            repository.setBookFavorite(bookId, !current.isFavorite)
        }
    }

    override fun deleteBook(bookId: String) {
        scope.launch {
            if (_uiState.value.playback.bookId == bookId) playbackController.stop()
            if (_uiState.value.activeReader?.book?.id == bookId) closeReader()
            libraryService.deleteLibraryEntry(bookId)
            _uiState.update { it.copy(statusBanner = "Removed entry from library. Original source file was not deleted.") }
        }
    }

    override fun updateLibrarySearch(query: String) { _uiState.update { it.copy(librarySearchQuery = query) } }
    override fun updateLibrarySort(sort: LibrarySort) { _uiState.update { it.copy(librarySort = sort) } }
    override fun updateLibraryFilter(filter: LibraryFilter) { _uiState.update { it.copy(libraryFilter = filter) } }
    override fun selectCollectionFilter(collectionId: String?) { _uiState.update { it.copy(selectedCollectionId = collectionId) } }
    override fun selectFormatFilter(format: BookFormat?) { _uiState.update { it.copy(selectedFormatFilter = format) } }

    override fun createCollection(name: String, description: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        scope.launch {
            repository.saveCollection(CollectionRecord(UUID.randomUUID().toString(), clean, description.trim(), System.currentTimeMillis()))
        }
    }

    override fun deleteCollection(collectionId: String) {
        scope.launch {
            repository.deleteCollection(collectionId)
            if (_uiState.value.selectedCollectionId == collectionId) _uiState.update { it.copy(selectedCollectionId = null) }
        }
    }

    override fun toggleBookInCollection(bookId: String, collectionId: String) {
        scope.launch {
            val currentSet = _uiState.value.bookCollectionIds[bookId].orEmpty()
            if (collectionId in currentSet) repository.removeBookFromCollection(bookId, collectionId)
            else repository.addBookToCollection(bookId, collectionId, System.currentTimeMillis())
        }
    }

    override fun setLibraryViewMode(mode: LibraryViewMode) = updateSettings { it.copy(libraryViewMode = mode) }

    // --- Plus (+) Button & Built-in Rich Text Editor ---

    override fun createNewTextDocument() {
        scope.launch {
            val bundle = editorService.createDocument(EditorCreateKind.NEW_TEXT)
            _uiState.update {
                it.copy(
                    showCreateMenu = false,
                    activeEditor = EditorSessionState(bundle.document, bundle.chapters, 0, null, isDirty = false)
                )
            }
        }
    }

    override fun createArticleDocument() {
        scope.launch {
            val bundle = editorService.createDocument(EditorCreateKind.NEW_ARTICLE)
            _uiState.update {
                it.copy(
                    showCreateMenu = false,
                    activeEditor = EditorSessionState(bundle.document, bundle.chapters, 0, null, isDirty = false)
                )
            }
        }
    }

    override fun pasteTextIntoNewEditor() {
        scope.launch {
            val clip = platformServices.readClipboardText()?.trim().orEmpty()
            if (clip.isEmpty()) {
                _uiState.update { it.copy(showCreateMenu = false, statusBanner = "Clipboard is empty — opened blank editor.") }
            }
            val bundle = editorService.createDocument(EditorCreateKind.PASTE_TEXT, pastedText = clip)
            _uiState.update {
                it.copy(
                    showCreateMenu = false,
                    activeEditor = EditorSessionState(bundle.document, bundle.chapters, 0, null, isDirty = false)
                )
            }
        }
    }

    override fun openEditorDocument(documentId: String) {
        scope.launch {
            val bundle = editorService.loadDocument(documentId) ?: return@launch
            val activeIdx = bundle.chapters.indexOfFirst { it.id == bundle.document.activeChapterId }.coerceAtLeast(0)
            _uiState.update {
                it.copy(
                    activeEditor = EditorSessionState(
                        document = bundle.document,
                        chapters = bundle.chapters,
                        activeChapterIndex = activeIdx,
                        recoverableDraft = bundle.recoverableDraft,
                        isDirty = false
                    )
                )
            }
        }
    }

    override fun openBookInEditor(bookId: String) {
        scope.launch {
            val existingEditor = _uiState.value.editorDocuments.firstOrNull { it.libraryBookId == bookId }
            if (existingEditor != null) {
                openEditorDocument(existingEditor.id)
                return@launch
            }
            val book = repository.getBookById(bookId) ?: return@launch
            val chapters = repository.getChaptersForBook(bookId)
            val now = System.currentTimeMillis()
            val edDocId = UUID.randomUUID().toString()
            val edChapters = chapters.mapIndexed { idx, ch ->
                val paras = libraryService.loadChapterParagraphs(book, ch)
                val md = paras.joinToString("\n\n") { it.text }
                EditorChapterRecord(
                    id = "${edDocId}_ch_$idx",
                    documentId = edDocId,
                    chapterIndex = idx,
                    title = ch.title,
                    contentMarkdown = md,
                    wordCount = editorService.countWords(md),
                    charCount = md.length,
                    updatedAt = now
                )
            }
            val doc = com.oneread.database.EditorDocumentRecord(
                id = edDocId,
                title = book.title,
                author = book.author,
                language = book.language,
                libraryBookId = book.id,
                activeChapterId = edChapters.firstOrNull()?.id,
                createdAt = now,
                updatedAt = now
            )
            repository.saveEditorDocumentWithChapters(doc, edChapters)
            _uiState.update {
                it.copy(
                    activeReader = null,
                    activeEditor = EditorSessionState(doc, edChapters, 0, null, isDirty = false)
                )
            }
        }
    }

    override fun closeEditor() {
        val session = _uiState.value.activeEditor
        editorAutoSaveJob?.cancel()
        if (session != null && session.isDirty) {
            scope.launch {
                editorService.saveDraftSnapshot(session.document, session.chapters, lastCursorChapterIdx, lastCursorOffset)
            }
        }
        _uiState.update { it.copy(activeEditor = null) }
    }

    override fun updateEditorMetadata(title: String, author: String?) {
        val cur = _uiState.value.activeEditor ?: return
        val updatedDoc = cur.document.copy(title = title, author = author, updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(activeEditor = cur.copy(document = updatedDoc, isDirty = true)) }
        scheduleEditorAutoSave()
    }

    override fun updateEditorChapterContent(chapterIndex: Int, title: String, contentMarkdown: String, cursorOffset: Int) {
        val cur = _uiState.value.activeEditor ?: return
        if (chapterIndex !in cur.chapters.indices) return
        lastCursorChapterIdx = chapterIndex
        lastCursorOffset = cursorOffset
        val updatedList = cur.chapters.toMutableList()
        updatedList[chapterIndex] = updatedList[chapterIndex].copy(
            title = title,
            contentMarkdown = contentMarkdown,
            wordCount = editorService.countWords(contentMarkdown),
            charCount = contentMarkdown.length,
            updatedAt = System.currentTimeMillis()
        )
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = updatedList, isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun addEditorChapter(title: String) {
        val cur = _uiState.value.activeEditor ?: return
        val nextIdx = cur.chapters.size
        val newCh = EditorChapterRecord(
            id = UUID.randomUUID().toString(),
            documentId = cur.document.id,
            chapterIndex = nextIdx,
            title = title.ifBlank { "Chapter ${nextIdx + 1}" },
            contentMarkdown = "",
            updatedAt = System.currentTimeMillis()
        )
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = cur.chapters + newCh, activeChapterIndex = nextIdx, isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun deleteEditorChapter(chapterIndex: Int) {
        val cur = _uiState.value.activeEditor ?: return
        if (cur.chapters.size <= 1 || chapterIndex !in cur.chapters.indices) return
        val updated = cur.chapters.toMutableList().apply { removeAt(chapterIndex) }
            .mapIndexed { idx, ch -> ch.copy(chapterIndex = idx) }
        val nextActive = cur.activeChapterIndex.coerceIn(0, updated.lastIndex)
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = updated, activeChapterIndex = nextActive, isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun moveEditorChapter(fromIndex: Int, toIndex: Int) {
        val cur = _uiState.value.activeEditor ?: return
        if (fromIndex !in cur.chapters.indices || toIndex !in cur.chapters.indices || fromIndex == toIndex) return
        val list = cur.chapters.toMutableList()
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        val reindexed = list.mapIndexed { idx, ch -> ch.copy(chapterIndex = idx) }
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = reindexed, activeChapterIndex = toIndex, isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun splitEditorChapter(chapterIndex: Int, offset: Int) {
        val cur = _uiState.value.activeEditor ?: return
        val split = editorService.splitChapterAtOffset(cur.chapters, chapterIndex, offset)
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = split, activeChapterIndex = (chapterIndex + 1).coerceAtMost(split.lastIndex), isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun mergeEditorChapterWithNext(chapterIndex: Int) {
        val cur = _uiState.value.activeEditor ?: return
        val merged = editorService.mergeWithNextChapter(cur.chapters, chapterIndex)
        _uiState.update {
            it.copy(activeEditor = cur.copy(chapters = merged, activeChapterIndex = chapterIndex.coerceIn(0, merged.lastIndex), isDirty = true))
        }
        scheduleEditorAutoSave()
    }

    override fun moveEditorParagraph(fromChapterIndex: Int, paragraphIndex: Int, toChapterIndex: Int) {
        val cur = _uiState.value.activeEditor ?: return
        val updated = editorService.moveParagraphBetweenChapters(cur.chapters, fromChapterIndex, paragraphIndex, toChapterIndex)
        _uiState.update { it.copy(activeEditor = cur.copy(chapters = updated, isDirty = true)) }
        scheduleEditorAutoSave()
    }

    override fun selectEditorChapter(chapterIndex: Int) {
        val cur = _uiState.value.activeEditor ?: return
        if (chapterIndex !in cur.chapters.indices) return
        val chId = cur.chapters[chapterIndex].id
        _uiState.update {
            it.copy(activeEditor = cur.copy(activeChapterIndex = chapterIndex, document = cur.document.copy(activeChapterId = chId)))
        }
    }

    override fun recoverDraftForActiveEditor() {
        val cur = _uiState.value.activeEditor ?: return
        val draft = cur.recoverableDraft ?: return
        val chapters = editorService.decodeDraftChapters(draft)
        if (chapters.isNotEmpty()) {
            _uiState.update {
                it.copy(
                    activeEditor = cur.copy(
                        document = cur.document.copy(title = draft.title, author = draft.author),
                        chapters = chapters,
                        activeChapterIndex = draft.cursorChapterIndex.coerceIn(0, chapters.lastIndex),
                        recoverableDraft = null,
                        isDirty = true
                    ),
                    statusBanner = "Recovered autosaved draft."
                )
            }
        }
    }

    override fun discardDraftForActiveEditor() {
        val cur = _uiState.value.activeEditor ?: return
        scope.launch { repository.deleteDraftsForDocument(cur.document.id) }
        _uiState.update { it.copy(activeEditor = cur.copy(recoverableDraft = null)) }
    }

    override fun saveEditorToLibrary(openInReaderAfter: Boolean) {
        val cur = _uiState.value.activeEditor ?: return
        scope.launch {
            editorAutoSaveJob?.cancel()
            val savedBook = editorService.saveToLibrary(cur.document, cur.chapters)
            val refreshedDoc = repository.getEditorDocumentById(cur.document.id) ?: cur.document.copy(libraryBookId = savedBook.id)
            _uiState.update {
                it.copy(
                    activeEditor = cur.copy(document = refreshedDoc, isDirty = false, recoverableDraft = null),
                    statusBanner = "Saved \"${savedBook.title}\" to Library."
                )
            }
            if (openInReaderAfter) {
                _uiState.update { it.copy(activeEditor = null) }
                openBook(savedBook.id)
            }
        }
    }

    override fun deleteEditorDocument(documentId: String) {
        scope.launch {
            if (_uiState.value.activeEditor?.document?.id == documentId) {
                _uiState.update { it.copy(activeEditor = null) }
            }
            repository.deleteEditorDocument(documentId)
        }
    }

    override fun readEditorText(text: String, title: String) {
        scope.launch {
            val lang = com.oneread.document.SentenceSplitter.detectLanguage(text)
            val res = playbackController.speakAdHocText(
                rawText = text,
                title = title,
                language = lang,
                bookId = _uiState.value.activeEditor?.document?.libraryBookId
            )
            if (res.isFailure) {
                _uiState.update { it.copy(errorDialogMessage = res.exceptionOrNull()?.message ?: "Speech preview failed.") }
            }
        }
    }

    private fun scheduleEditorAutoSave() {
        editorAutoSaveJob?.cancel()
        editorAutoSaveJob = scope.launch {
            delay(1500L)
            val session = _uiState.value.activeEditor ?: return@launch
            editorService.saveDraftSnapshot(session.document, session.chapters, lastCursorChapterIdx, lastCursorOffset)
            _uiState.update {
                if (it.activeEditor?.document?.id == session.document.id) {
                    it.copy(activeEditor = it.activeEditor.copy(lastAutoSavedAt = System.currentTimeMillis()))
                } else it
            }
        }
    }

    // --- Reader ---

    override fun openBook(bookId: String) {
        scope.launch {
            val book = repository.getBookById(bookId) ?: return@launch
            if (book.isMissingSource && book.localCopyPath == null) {
                _uiState.update {
                    it.copy(errorDialogMessage = "\"${book.title}\" was restored without its document file. Please tap Re-link File in Library.")
                }
                return@launch
            }
            repository.markBookOpened(bookId, System.currentTimeMillis())
            val chapters = repository.getChaptersForBook(bookId)
            val progress = repository.getProgressForBook(bookId)
            val targetChapterIdx = (progress?.chapterIndex ?: 0).coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
            val targetChapter = chapters.getOrNull(targetChapterIdx)

            _uiState.update {
                it.copy(
                    activeReader = ReaderSessionState(
                        book = book,
                        chapters = chapters,
                        currentChapterIndex = targetChapterIdx,
                        paragraphs = emptyList(),
                        currentParagraphIndex = progress?.paragraphIndex ?: 0,
                        currentSentenceIndex = progress?.sentenceIndex ?: 0,
                        currentPageIndex = progress?.pageNumber ?: 0,
                        isLoadingChapter = true
                    )
                )
            }

            val paragraphs = if (targetChapter != null) libraryService.loadChapterParagraphs(book, targetChapter) else emptyList()
            _uiState.update { st ->
                st.copy(activeReader = st.activeReader?.copy(paragraphs = paragraphs, isLoadingChapter = false))
            }
            observeReaderMetadata(bookId)
            startReadingTimeTracker(bookId)
            platformServices.setKeepScreenAwake(_uiState.value.settings.keepScreenAwake)
            if (!_uiState.value.playback.isPlaying) {
                playbackController.prewarmSelectedVoice(languageOverride = book.language, bookId = book.id)
            }
        }
    }

    private fun observeReaderMetadata(bookId: String) {
        readerMetaJob?.cancel()
        readerMetaJob = scope.launch {
            launch {
                repository.observeBookmarksForBook(bookId).collect { bms ->
                    _uiState.update { st ->
                        if (st.activeReader?.book?.id == bookId) st.copy(activeReader = st.activeReader.copy(bookmarks = bms)) else st
                    }
                }
            }
            launch {
                repository.observeNotesForBook(bookId).collect { notes ->
                    _uiState.update { st ->
                        if (st.activeReader?.book?.id == bookId) st.copy(activeReader = st.activeReader.copy(notes = notes)) else st
                    }
                }
            }
        }
    }

    private fun startReadingTimeTracker(bookId: String) {
        readingTimerJob?.cancel()
        readingTimerJob = scope.launch {
            while (isActive) {
                delay(15_000L)
                if (_uiState.value.activeReader?.book?.id == bookId) {
                    repository.addReadingTime(bookId, 15L)
                }
            }
        }
    }

    override fun closeReader() {
        readerMetaJob?.cancel()
        readingTimerJob?.cancel()
        if (!_uiState.value.speechSettings.continueOnBackPressed && _uiState.value.playback.isPlaying) {
            playbackController.pause()
        }
        platformServices.setKeepScreenAwake(false)
        _uiState.update { it.copy(activeReader = null) }
    }

    override fun selectChapter(chapterIndex: Int) {
        val reader = _uiState.value.activeReader ?: return
        val chapter = reader.chapters.getOrNull(chapterIndex) ?: return
        scope.launch {
            _uiState.update { it.copy(activeReader = reader.copy(isLoadingChapter = true)) }
            val paragraphs = libraryService.loadChapterParagraphs(reader.book, chapter)
            _uiState.update { st ->
                st.copy(
                    activeReader = st.activeReader?.copy(
                        currentChapterIndex = chapterIndex,
                        paragraphs = paragraphs,
                        currentParagraphIndex = 0,
                        currentSentenceIndex = 0,
                        currentPageIndex = 0,
                        isLoadingChapter = false
                    )
                )
            }
            saveBookProgress(reader.book, chapterIndex, 0, 0, 0L)
            val pb = _uiState.value.playback
            if (pb.isActive && pb.bookId == reader.book.id) {
                playbackController.startPlayback(
                    book = reader.book,
                    chapterTitle = chapter.title,
                    chapterIndex = chapterIndex,
                    paragraphs = paragraphs,
                    startParagraphIndex = 0,
                    startSentenceIndex = 0,
                    narratorId = pb.narratorId,
                    isChapterTransition = true
                )
            }
        }
    }

    override fun updateVisiblePosition(paragraphIndex: Int, pageIndex: Int) {
        val reader = _uiState.value.activeReader ?: return
        if (reader.currentParagraphIndex == paragraphIndex && reader.currentPageIndex == pageIndex) return
        _uiState.update { st ->
            st.copy(activeReader = st.activeReader?.copy(currentParagraphIndex = paragraphIndex, currentPageIndex = pageIndex))
        }
        scope.launch {
            saveBookProgress(reader.book, reader.currentChapterIndex, paragraphIndex, reader.currentSentenceIndex, _uiState.value.playback.positionMs, pageIndex)
        }
    }

    override fun toggleReaderMode() {
        val next = if (_uiState.value.settings.readingMode == ReadingMode.CONTINUOUS) ReadingMode.PAGINATED else ReadingMode.CONTINUOUS
        setReadingMode(next)
    }

    override fun addBookmark(label: String, paragraphIndex: Int, sentenceIndex: Int) {
        val reader = _uiState.value.activeReader ?: return
        val excerpt = reader.paragraphs.getOrNull(paragraphIndex)?.text?.take(120).orEmpty()
        val chTitle = reader.chapters.getOrNull(reader.currentChapterIndex)?.title ?: "Chapter ${reader.currentChapterIndex + 1}"
        scope.launch {
            repository.saveBookmark(
                BookmarkRecord(
                    id = UUID.randomUUID().toString(),
                    bookId = reader.book.id,
                    chapterIndex = reader.currentChapterIndex,
                    paragraphIndex = paragraphIndex,
                    sentenceIndex = sentenceIndex,
                    label = label.ifBlank { chTitle },
                    excerpt = excerpt,
                    createdAt = System.currentTimeMillis()
                )
            )
            _uiState.update { it.copy(statusBanner = "Bookmark saved.") }
        }
    }

    override fun deleteBookmark(bookmarkId: String) { scope.launch { repository.deleteBookmark(bookmarkId) } }

    override fun addNote(paragraphIndex: Int, quoteText: String, noteText: String) {
        val reader = _uiState.value.activeReader ?: return
        val cleanNote = noteText.trim()
        if (cleanNote.isEmpty()) return
        val now = System.currentTimeMillis()
        scope.launch {
            repository.saveNote(
                NoteRecord(UUID.randomUUID().toString(), reader.book.id, reader.currentChapterIndex, paragraphIndex, quoteText.take(220), cleanNote, "AMBER", now, now)
            )
            _uiState.update { it.copy(statusBanner = "Note saved.") }
        }
    }

    override fun deleteNote(noteId: String) { scope.launch { repository.deleteNote(noteId) } }

    override fun jumpToBookmarkOrNote(chapterIndex: Int, paragraphIndex: Int, sentenceIndex: Int) {
        val reader = _uiState.value.activeReader ?: return
        scope.launch {
            if (chapterIndex != reader.currentChapterIndex) {
                val chapter = reader.chapters.getOrNull(chapterIndex) ?: return@launch
                val paragraphs = libraryService.loadChapterParagraphs(reader.book, chapter)
                _uiState.update { st ->
                    st.copy(
                        activeReader = st.activeReader?.copy(
                            currentChapterIndex = chapterIndex,
                            paragraphs = paragraphs,
                            currentParagraphIndex = paragraphIndex,
                            currentSentenceIndex = sentenceIndex
                        )
                    )
                }
            } else {
                _uiState.update { st ->
                    st.copy(activeReader = st.activeReader?.copy(currentParagraphIndex = paragraphIndex, currentSentenceIndex = sentenceIndex))
                }
            }
            saveBookProgress(reader.book, chapterIndex, paragraphIndex, sentenceIndex, 0L)
        }
    }

    // --- Settings & Appearance ---

    override fun updateSettings(transform: (ReadingSettingsRecord) -> ReadingSettingsRecord) {
        val updated = transform(_uiState.value.settings).copy(updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(settings = updated) }
        scope.launch { repository.saveSettings(updated) }
    }

    override fun setThemeMode(mode: ThemeMode) = updateSettings { it.copy(themeMode = mode) }
    override fun setReadingMode(mode: ReadingMode) = updateSettings { it.copy(readingMode = mode) }
    override fun setAspectRatioPreset(preset: AspectRatioPreset) = updateSettings { it.copy(aspectRatioPreset = preset) }
    override fun setFontFamily(family: FontFamilyChoice) = updateSettings { it.copy(fontFamily = family) }
    override fun setTextAlign(align: TextAlignChoice) = updateSettings { it.copy(textAlignment = align) }

    override fun importCustomFontFile() {
        scope.launch {
            val picked = platformServices.pickFontFile() ?: return@launch
            val src = File(picked.localPath)
            if (!src.exists()) return@launch
            val destDir = File(storagePaths.fontsDir).apply { mkdirs() }
            val safeName = picked.displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(destDir, safeName)
            if (src.canonicalPath != dest.canonicalPath) {
                src.copyTo(dest, overwrite = true)
            }
            updateSettings { it.copy(fontFamily = FontFamilyChoice.CUSTOM_FILE, customFontPath = dest.absolutePath) }
            _uiState.update { it.copy(statusBanner = "Imported font: ${picked.displayName}") }
        }
    }

    override fun pickCustomModelDirectory() {
        scope.launch {
            val dir = platformServices.pickDirectory(_uiState.value.settings.customModelDir ?: storagePaths.defaultModelsDir) ?: return@launch
            updateSettings { it.copy(customModelDir = dir) }
            modelDownloadManager.syncCatalogAndVerifyInstalled()
            _uiState.update { it.copy(statusBanner = "Voice model storage set to $dir") }
        }
    }

    override fun clearAudioCache() {
        val freed = playbackController.clearAudioCache()
        _uiState.update { it.copy(audioCacheBytes = 0L, statusBanner = "Cleared ${freed / (1024 * 1024)} MB of cached TTS audio.") }
    }

    // --- Advanced Speech, Repeat, Sleep Timer & Audio Settings ---

    override fun updateSpeechSettings(transform: (SpeechSettingsRecord) -> SpeechSettingsRecord) {
        val updated = transform(_uiState.value.speechSettings).copy(updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(speechSettings = updated) }
        scope.launch { repository.saveSpeechSettings(updated) }
    }

    override fun restoreDefaultSpeechSettings() {
        val defaults = SpeechSettingsRecord(updatedAt = System.currentTimeMillis())
        val defaultRepeat = RepeatConfigurationRecord(updatedAt = System.currentTimeMillis())
        val defaultSleep = SleepTimerConfigurationRecord(updatedAt = System.currentTimeMillis())
        _uiState.update {
            it.copy(
                speechSettings = defaults,
                repeatConfig = defaultRepeat,
                sleepTimerConfig = defaultSleep,
                statusBanner = "Restored default speech & playback settings."
            )
        }
        scope.launch {
            repository.saveSpeechSettings(defaults)
            repository.saveRepeatConfiguration(defaultRepeat)
            repository.saveSleepTimerConfiguration(defaultSleep)
        }
    }

    override fun updateCustomReadingRules(rules: List<CustomReadingRule>) {
        val encoded = json.encodeToString(rules)
        updateSpeechSettings { it.copy(customReadingRulesJson = encoded) }
    }

    override fun updateRepeatConfig(transform: (RepeatConfigurationRecord) -> RepeatConfigurationRecord) {
        val updated = transform(_uiState.value.repeatConfig).copy(updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(repeatConfig = updated) }
        scope.launch { repository.saveRepeatConfiguration(updated) }
    }

    override fun updateSleepTimerConfig(transform: (SleepTimerConfigurationRecord) -> SleepTimerConfigurationRecord) {
        val updated = transform(_uiState.value.sleepTimerConfig).copy(updatedAt = System.currentTimeMillis())
        _uiState.update { it.copy(sleepTimerConfig = updated) }
        scope.launch { repository.saveSleepTimerConfiguration(updated) }
        if (updated.enabled) playbackController.setSleepTimer(updated.durationMinutes)
        else playbackController.setSleepTimer(null)
    }

    override fun setPlaybackPanelMode(mode: PlaybackPanelMode) {
        updateSpeechSettings { it.copy(playbackPanelMode = mode) }
    }

    override fun refreshAudioDevices() {
        _uiState.update {
            it.copy(
                availableAudioOutputs = playbackController.listOutputDevices(),
                hasSystemOverlayPermission = platformServices.hasSystemOverlayPermission()
            )
        }
    }

    override fun selectAudioOutputDevice(deviceName: String?) {
        playbackController.selectOutputDevice(deviceName)
        updateSpeechSettings { it.copy(preferredOutputDevice = deviceName) }
    }

    override fun runAudioDiagnostics() {
        scope.launch {
            val res = playbackController.runAudioDiagnostics()
            res.onSuccess { msg ->
                _uiState.update { it.copy(audioDiagnosticsResult = msg, availableAudioOutputs = playbackController.listOutputDevices()) }
            }.onFailure { err ->
                _uiState.update { it.copy(audioDiagnosticsResult = "Audio diagnostics error: ${err.message}") }
            }
        }
    }

    override fun requestSystemOverlayPermission() {
        platformServices.requestSystemOverlayPermission()
        _uiState.update { it.copy(hasSystemOverlayPermission = platformServices.hasSystemOverlayPermission()) }
    }

    // --- Audiobook & Voice Studio ---

    override fun startReadingAloud(startParagraphIndex: Int, startSentenceIndex: Int) {
        val reader = _uiState.value.activeReader ?: return
        val chapterTitle = reader.chapters.getOrNull(reader.currentChapterIndex)?.title ?: "Chapter ${reader.currentChapterIndex + 1}"
        playbackController.startPlayback(
            book = reader.book,
            chapterTitle = chapterTitle,
            chapterIndex = reader.currentChapterIndex,
            paragraphs = reader.paragraphs,
            startParagraphIndex = startParagraphIndex,
            startSentenceIndex = startSentenceIndex,
            narratorId = _uiState.value.settings.defaultNarratorId,
            speedOverride = null
        )
    }

    override fun togglePlayPause() = playbackController.togglePlayPause()
    override fun pausePlayback() = playbackController.pause()
    override fun resumePlayback() = playbackController.resume()
    override fun stopPlayback() = playbackController.stop()
    override fun previousSentence() = playbackController.previousSentence()
    override fun nextSentence() = playbackController.nextSentence()
    override fun rewind10s() = playbackController.rewind10s()
    override fun forward10s() = playbackController.forward10s()

    override fun setPlaybackSpeed(speed: Float) {
        playbackController.setSpeed(speed)
        updateSettings { it.copy(defaultSpeechSpeed = speed) }
        updateSpeechSettings { it.copy(speechSpeed = speed) }
    }

    override fun setPlaybackPitch(pitch: Float) {
        playbackController.setPitch(pitch)
        updateSpeechSettings { it.copy(speechPitch = pitch) }
    }

    override fun setPlaybackVolume(volume: Float) = playbackController.setVolume(volume)

    override fun switchNarrator(narratorId: String) {
        playbackController.switchNarrator(narratorId)
        updateSettings { it.copy(defaultNarratorId = narratorId) }
    }

    override fun switchActiveVoice(modelId: String, speakerId: Int, saveForBook: Boolean) {
        playbackController.switchActiveVoice(modelId, speakerId, saveForBook)
    }

    override fun clearPerBookVoiceOverride() {
        playbackController.clearPerBookVoiceOverride()
    }

    override fun switchSpeechProvider(provider: com.oneread.database.SpeechProvider) {
        playbackController.switchSpeechProvider(provider)
    }

    override fun refreshSystemTtsCatalog(enginePackage: String?) {
        scope.launch {
            playbackController.refreshSystemTtsCatalog(enginePackage)
        }
    }

    override fun selectSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        voiceName: String?,
        activateProvider: Boolean
    ) {
        playbackController.selectSystemTtsVoice(
            enginePackage = enginePackage,
            voiceId = voiceId,
            localeTag = localeTag,
            voiceName = voiceName,
            activateProvider = activateProvider
        )
        _uiState.update {
            it.copy(statusBanner = "Selected Android System TTS voice: ${voiceName ?: voiceId ?: "Default"}")
        }
    }

    override fun previewSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        sampleOverride: String?,
        speedOverride: Float?,
        pitchOverride: Float?
    ) {
        previewVoiceJob?.cancel()
        previewVoiceJob = scope.launch {
            val sample = sampleOverride?.takeIf { it.isNotBlank() }
                ?: com.oneread.speech.SystemTtsQueueManager.DEFAULT_PREVIEW_SAMPLE
            val res = playbackController.previewSystemTtsVoice(
                enginePackage = enginePackage,
                voiceId = voiceId,
                localeTag = localeTag,
                sampleText = sample,
                speed = speedOverride ?: _uiState.value.speechSettings.speechSpeed,
                pitch = pitchOverride ?: _uiState.value.speechSettings.speechPitch,
                volume = _uiState.value.speechSettings.playbackVolume
            )
            if (res.isFailure) {
                _uiState.update {
                    it.copy(errorDialogMessage = res.exceptionOrNull()?.message ?: "System TTS voice preview failed.")
                }
            }
        }
    }

    override fun setRepeatSentence(enabled: Boolean) = playbackController.setRepeatSentence(enabled)
    override fun setSleepTimer(minutes: Int?) {
        playbackController.setSleepTimer(minutes)
        updateSleepTimerConfig {
            it.copy(enabled = minutes != null && minutes > 0, durationMinutes = minutes ?: it.durationMinutes)
        }
    }

    override fun downloadOrResumeModel(modelId: String) = modelDownloadManager.startOrResumeDownload(modelId)
    override fun repairModelDependencies(modelId: String) = modelDownloadManager.repairMissingDependencies(modelId)
    override fun pauseModelDownload(modelId: String) = modelDownloadManager.pauseDownload(modelId)
    override fun cancelModelDownload(modelId: String) = modelDownloadManager.cancelDownload(modelId)

    override fun deleteModel(modelId: String) {
        scope.launch {
            modelDownloadManager.deleteInstalledModel(modelId)
            _uiState.update { it.copy(statusBanner = "Deleted voice model files.") }
        }
    }

    override fun verifyModel(modelId: String) {
        scope.launch {
            val res = modelDownloadManager.verifyModel(modelId)
            _uiState.update { it.copy(statusBanner = res.message ?: if (res.isValid) "Model verified." else "Verification failed.") }
        }
    }

    override fun previewModelVoice(
        modelId: String,
        speakerId: Int,
        sampleOverride: String?,
        speedOverride: Float?,
        pitchOverride: Float?
    ) {
        previewVoiceJob?.cancel()
        previewVoiceJob = scope.launch {
            val model = repository.getModelById(modelId) ?: return@launch
            val sample = sampleOverride?.takeIf { it.isNotBlank() } ?: if (model.language == "hi") {
                "नमस्ते। वन रीड में आपका स्वागत है। अपनी तरह पढ़ें, स्वाभाविक रूप से सुनें।"
            } else {
                "Hello from ONE READ. Qin Ming bowed to Elder Xuanji inside the pavilion."
            }
            val res = playbackController.previewVoice(
                modelId = modelId,
                speakerId = speakerId,
                sampleText = sample,
                speed = speedOverride ?: _uiState.value.speechSettings.speechSpeed,
                pitch = pitchOverride ?: _uiState.value.speechSettings.speechPitch,
                volume = _uiState.value.speechSettings.playbackVolume
            )
            if (res.isFailure) {
                _uiState.update { it.copy(errorDialogMessage = res.exceptionOrNull()?.message ?: "Voice preview failed.") }
            }
        }
    }

    override fun assignModelToNarrator(narratorId: String, language: String, modelId: String, speakerId: Int) {
        scope.launch {
            val profile = repository.getVoiceProfile(narratorId) ?: return@launch
            val updated = if (language == "hi") {
                profile.copy(hindiModelId = modelId, hindiSpeakerId = speakerId, updatedAt = System.currentTimeMillis())
            } else {
                profile.copy(englishModelId = modelId, englishSpeakerId = speakerId, updatedAt = System.currentTimeMillis())
            }
            repository.saveVoiceProfile(updated)
            playbackController.prewarmSelectedVoice(languageOverride = language)
            _uiState.update { it.copy(statusBanner = "Assigned model to ${profile.displayName} ($language).") }
        }
    }

    override fun updateNarratorSpeed(narratorId: String, speed: Float) {
        scope.launch {
            val profile = repository.getVoiceProfile(narratorId) ?: return@launch
            repository.saveVoiceProfile(profile.copy(speed = speed, updatedAt = System.currentTimeMillis()))
        }
    }

    override fun toggleFavoriteVoice(modelId: String, speakerId: Int, language: String, displayName: String) {
        scope.launch {
            val favId = "${modelId}_${speakerId}_$language"
            val existing = _uiState.value.voiceFavorites.firstOrNull { it.id == favId }
            if (existing != null) {
                repository.deleteVoiceFavorite(favId)
            } else {
                repository.saveVoiceFavorite(
                    VoiceFavoriteRecord(favId, modelId, speakerId, language, displayName, "", System.currentTimeMillis())
                )
            }
        }
    }

    // --- Chinese Pinyin & Pronunciation System ---

    override fun savePronunciationEntry(
        id: String?,
        originalText: String,
        spokenPronunciation: String,
        language: String,
        preferredVoiceId: String?,
        scope: PronunciationScope,
        bookId: String?,
        matchMode: PronunciationMatchMode,
        caseSensitive: Boolean
    ) {
        val cleanOrig = originalText.trim()
        val cleanSpoken = spokenPronunciation.trim()
        if (cleanOrig.isEmpty() || cleanSpoken.isEmpty()) return

        this.scope.launch {
            ensureDefaultPronunciationDictionary()
            val dicts = repository.getAllPronunciationDictionaries()
            val targetDictId = dicts.firstOrNull { it.scope == scope && (scope == PronunciationScope.GLOBAL || it.bookId == bookId) }?.id
                ?: dicts.first().id
            val now = System.currentTimeMillis()
            repository.savePronunciationEntry(
                PronunciationEntryRecord(
                    id = id ?: UUID.randomUUID().toString(),
                    dictionaryId = targetDictId,
                    originalText = cleanOrig,
                    spokenPronunciation = cleanSpoken,
                    language = language,
                    preferredVoiceId = preferredVoiceId?.takeIf { it.isNotBlank() },
                    scope = scope,
                    bookId = if (scope == PronunciationScope.BOOK) bookId else null,
                    matchMode = matchMode,
                    caseSensitive = caseSensitive,
                    priority = if (scope == PronunciationScope.BOOK) 200 else 100,
                    isEnabled = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
            _uiState.update { it.copy(statusBanner = "Saved pronunciation: \"$cleanOrig\" → \"$cleanSpoken\"") }
        }
    }

    override fun deletePronunciationEntry(entryId: String) {
        scope.launch { repository.deletePronunciationEntry(entryId) }
    }

    override fun togglePronunciationEntry(entryId: String, enabled: Boolean) {
        scope.launch {
            val entry = _uiState.value.pronunciationEntries.firstOrNull { it.id == entryId } ?: return@launch
            repository.savePronunciationEntry(entry.copy(isEnabled = enabled, updatedAt = System.currentTimeMillis()))
        }
    }

    override fun previewPronunciationText(text: String, applyDictionary: Boolean, bookId: String?) {
        scope.launch {
            val res = playbackController.speakAdHocText(
                rawText = text,
                title = if (applyDictionary) "Corrected Pronunciation Preview" else "Original Pronunciation Preview",
                language = "en",
                bookId = bookId,
                applyPronunciationPipeline = applyDictionary
            )
            if (res.isFailure) {
                _uiState.update { it.copy(errorDialogMessage = res.exceptionOrNull()?.message ?: "Preview failed.") }
            }
        }
    }

    override fun addCustomCorpusExample(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(customPinyinCorpusItems = (it.customPinyinCorpusItems + clean).distinct()) }
    }

    override fun exportPronunciationDictionary() {
        scope.launch {
            ensureDefaultPronunciationDictionary()
            val dicts = repository.getAllPronunciationDictionaries()
            val dict = dicts.firstOrNull() ?: return@launch
            val entries = repository.getAllPronunciationEntries()
            val bundle = PronunciationDictionaryBundle(version = 1, dictionary = dict, entries = entries)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val fileName = "oneread-pronunciation-$stamp.json"
            val path = platformServices.pickJsonExportPath(fileName)
                ?: File(storagePaths.backupsDir, fileName).absolutePath
            File(path).writeText(json.encodeToString(bundle), Charsets.UTF_8)
            platformServices.onJsonExported(path, fileName)
            _uiState.update { it.copy(statusBanner = "Exported ${entries.size} pronunciation rules to $fileName") }
        }
    }

    override fun importPronunciationDictionary() {
        scope.launch {
            val path = platformServices.pickJsonImportFile() ?: return@launch
            runCatching {
                val bundle = json.decodeFromString<PronunciationDictionaryBundle>(File(path).readText(Charsets.UTF_8))
                repository.savePronunciationDictionary(bundle.dictionary)
                bundle.entries.forEach { repository.savePronunciationEntry(it) }
                _uiState.update { it.copy(statusBanner = "Imported ${bundle.entries.size} pronunciation rules.") }
            }.onFailure { err ->
                _uiState.update { it.copy(errorDialogMessage = "Failed to import dictionary: ${err.message}") }
            }
        }
    }

    // --- Backup & Restore ---

    override fun exportBackup(includeDocuments: Boolean, includeModels: Boolean) {
        scope.launch {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val suggested = "oneread-backup-$stamp.orbackup"
            val path = platformServices.pickBackupExportPath(suggested)
                ?: File(storagePaths.backupsDir, suggested).absolutePath

            val res = backupManager.exportBackup(path, includeDocuments, includeModels, platformServices.platformName)
            res.onSuccess { file ->
                platformServices.onBackupExported(file.absolutePath, file.name)
                _uiState.update { it.copy(statusBanner = "Backup exported to ${file.name} (${file.length() / 1024} KB)") }
            }.onFailure { err ->
                _uiState.update { it.copy(errorDialogMessage = "Backup export failed: ${err.message}") }
            }
        }
    }

    override fun pickAndInspectBackup() {
        scope.launch {
            val path = platformServices.pickBackupImportFile() ?: return@launch
            inspectBackupFile(path)
        }
    }

    override fun inspectBackupFile(path: String) {
        scope.launch {
            backupManager.inspectBackup(path)
                .onSuccess { preview ->
                    _uiState.update {
                        it.copy(
                            backupPreview = BackupPreviewUi(
                                archivePath = preview.archivePath,
                                exportedAt = preview.manifest.exportedAt,
                                sourcePlatform = preview.manifest.sourcePlatform,
                                includesDocuments = preview.manifest.includesDocuments,
                                includesModels = preview.manifest.includesModels,
                                newBooksCount = preview.newBooks.size,
                                duplicateBooksCount = preview.duplicateBooks.size,
                                missingSourceNames = preview.booksNeedingOriginalFile.map { e ->
                                    "${e.book.title} (${e.originalFileName ?: e.book.format.name})"
                                },
                                bookmarksCount = preview.manifest.bookmarks.size,
                                notesCount = preview.manifest.notes.size,
                                collectionsCount = preview.manifest.collections.size,
                                pronunciationEntriesCount = preview.manifest.pronunciationEntries.size,
                                editorDocumentsCount = preview.manifest.editorDocuments.size
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorDialogMessage = "Invalid backup file: ${err.message}") }
                }
        }
    }

    override fun confirmRestoreBackup(restoreSettings: Boolean, restoreVoices: Boolean) {
        val preview = _uiState.value.backupPreview ?: return
        scope.launch {
            backupManager.restoreBackup(preview.archivePath, restoreSettings, restoreVoices, overwriteDuplicateProgress = true)
                .onSuccess { summary ->
                    modelDownloadManager.syncCatalogAndVerifyInstalled()
                    _uiState.update {
                        it.copy(
                            backupPreview = null,
                            backupRestoreSummary = BackupRestoreSummaryUi(
                                restoredBooksCount = summary.restoredBooksCount,
                                updatedDuplicatesCount = summary.updatedDuplicatesCount,
                                restoredBookmarksCount = summary.restoredBookmarksCount,
                                restoredNotesCount = summary.restoredNotesCount,
                                restoredCollectionsCount = summary.restoredCollectionsCount,
                                booksNeedingOriginalFile = summary.booksNeedingOriginalFile
                            )
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(backupPreview = null, errorDialogMessage = "Restore failed: ${err.message}") }
                }
        }
    }

    override fun dismissBackupDialogs() { _uiState.update { it.copy(backupPreview = null, backupRestoreSummary = null) } }
    override fun openExternalUrl(url: String) { platformServices.openExternalUrl(url) }

    override fun checkForUpdates(manual: Boolean) {
        scope.launch { runUpdateCheck(manual = manual) }
    }

    private suspend fun runUpdateCheck(manual: Boolean) {
        val currentSettings = repository.getSettings()
        val channel = if (currentSettings.updateChannel.equals("BETA", ignoreCase = true)) {
            UpdateChannel.BETA
        } else {
            UpdateChannel.STABLE
        }
        val platform = UpdatePlatform.fromId(platformServices.updatePlatformId)
        val result = updateService.checkForUpdates(
            channel = channel,
            platform = platform,
            arch = platformServices.updateArch,
            isRunningAsAppImage = platformServices.isRunningAsAppImage,
            expectedAndroidCertSha256 = platformServices.expectedAndroidCertSha256,
            showPromptWhenAvailable = manual
        )
        val checkedAt = when (result) {
            is UpdateCheckResult.UpToDate -> result.checkedAtMs
            is UpdateCheckResult.UpdateAvailable -> result.checkedAtMs
            is UpdateCheckResult.Error -> result.checkedAtMs
        }
        repository.saveSettings(currentSettings.copy(lastUpdateCheckMs = checkedAt, updatedAt = checkedAt))
        when (result) {
            is UpdateCheckResult.UpdateAvailable -> {
                val shouldPrompt = manual || result.isMandatory ||
                    result.manifest.version != currentSettings.dismissedUpdateVersion
                if (shouldPrompt) {
                    updateService.setPromptVisible(true)
                }
            }
            is UpdateCheckResult.UpToDate -> {
                if (manual) {
                    _uiState.update { it.copy(statusBanner = "ONE READ v${result.currentVersion} is up to date.") }
                }
            }
            is UpdateCheckResult.Error -> {
                if (manual) {
                    _uiState.update { it.copy(statusBanner = "Update check failed: ${result.message}") }
                }
            }
        }
    }

    override fun downloadAvailableUpdate() {
        if (updateDownloadJob?.isActive == true) return
        val job = scope.launch {
            val res = updateService.downloadAndVerifyAsset(platformServices.updateCacheDir, coroutineContext[Job])
            res.onSuccess {
                _uiState.update { it.copy(statusBanner = "Update verified (SHA-256). Ready to install.") }
            }.onFailure { err ->
                _uiState.update { it.copy(statusBanner = "Update download failed: ${err.message}") }
            }
        }
        updateDownloadJob = job
    }

    override fun cancelUpdateDownload() {
        updateService.cancelActiveDownload()
        updateDownloadJob?.cancel()
        updateDownloadJob = null
    }

    override fun installDownloadedUpdate() {
        val us = _uiState.value.updateState
        val path = us.downloadedFilePath ?: return
        val expectedCert = us.availableManifest?.androidCertSha256 ?: platformServices.expectedAndroidCertSha256
        scope.launch {
            updateService.markInstalling()
            platformServices.installVerifiedUpdate(path, expectedCert)
                .onSuccess { msg ->
                    updateService.setPromptVisible(false)
                    _uiState.update { it.copy(statusBanner = msg) }
                }
                .onFailure { err ->
                    val msg = err.message ?: "Could not launch update installer."
                    updateService.markInstallFailed(msg)
                    _uiState.update { it.copy(errorDialogMessage = msg) }
                }
        }
    }

    override fun dismissUpdatePrompt(skipVersion: Boolean) {
        val us = _uiState.value.updateState
        if (us.isMandatory) {
            // Mandatory updates allow closing temporarily while playback finishes, never skipping permanently.
            updateService.setPromptVisible(false)
            return
        }
        updateService.setPromptVisible(false)
        if (skipVersion) {
            val ver = us.availableManifest?.version
            if (!ver.isNullOrBlank()) {
                updateSettings { it.copy(dismissedUpdateVersion = ver) }
            }
        }
    }

    override fun setUpdateChannel(channel: UpdateChannel) {
        updateSettings { it.copy(updateChannel = channel.name) }
    }

    override fun setAutoCheckUpdates(enabled: Boolean) {
        updateSettings { it.copy(autoCheckUpdates = enabled) }
    }

    private suspend fun saveBookProgress(
        book: BookRecord,
        chapterIndex: Int,
        paragraphIndex: Int,
        sentenceIndex: Int,
        playbackPositionMs: Long,
        pageNumber: Int = 0
    ) {
        val totalChapters = book.totalChapters.coerceAtLeast(1)
        val fraction = ((chapterIndex.toFloat() + if (paragraphIndex > 0) 0.5f else 0f) / totalChapters).coerceIn(0f, 1f)
        repository.saveProgress(
            ReadingProgressRecord(
                bookId = book.id,
                chapterIndex = chapterIndex,
                paragraphIndex = paragraphIndex,
                sentenceIndex = sentenceIndex,
                pageNumber = pageNumber,
                progressFraction = fraction,
                playbackPositionMs = playbackPositionMs,
                readingMode = _uiState.value.settings.readingMode,
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    fun release() {
        readerMetaJob?.cancel()
        readingTimerJob?.cancel()
        editorAutoSaveJob?.cancel()
        updateDownloadJob?.cancel()
        playbackController.release()
        scope.cancel()
    }
}
