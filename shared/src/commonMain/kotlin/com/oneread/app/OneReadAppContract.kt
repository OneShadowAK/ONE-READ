package com.oneread.app

import com.oneread.database.AspectRatioPreset
import com.oneread.database.BookFormat
import com.oneread.database.BookRecord
import com.oneread.database.BookVoicePreferenceRecord
import com.oneread.database.BookmarkRecord
import com.oneread.database.ChapterRecord
import com.oneread.database.CollectionRecord
import com.oneread.database.CustomReadingRule
import com.oneread.database.EditorChapterRecord
import com.oneread.database.EditorDocumentRecord
import com.oneread.database.FontFamilyChoice
import com.oneread.database.LibraryViewMode
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.NoteRecord
import com.oneread.database.ParagraphRecord
import com.oneread.database.PlaybackHistoryRecord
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
import com.oneread.database.SpeechProvider
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.TextAlignChoice
import com.oneread.database.TextDraftRecord
import com.oneread.database.ThemeMode
import com.oneread.database.VoiceConfigurationRecord
import com.oneread.database.VoiceFavoriteRecord
import com.oneread.database.VoiceProfileRecord
import com.oneread.models.DownloadProgress
import com.oneread.speech.AudiobookPlaybackState
import com.oneread.speech.SystemTtsEngineInfo
import com.oneread.speech.SystemTtsVoiceInfo
import com.oneread.speech.TtsDiagnosticsSnapshot
import com.oneread.speech.TtsSegmentTraceEvent
import com.oneread.update.UpdateChannel
import com.oneread.update.UpdateState
import kotlinx.coroutines.flow.StateFlow

enum class AppTab(val label: String) {
    HOME("Home"),
    LIBRARY("Library"),
    VOICE_STUDIO("Voice Studio"),
    SETTINGS("Settings")
}

enum class LibrarySort(val label: String) {
    RECENTLY_OPENED("Recently Opened"),
    RECENTLY_ADDED("Recently Added"),
    TITLE_ASC("Title (A–Z)"),
    PROGRESS_DESC("Reading Progress")
}

enum class LibraryFilter(val label: String) {
    ALL("All Books"),
    FAVORITES("Favorites"),
    ENGLISH("English"),
    HINDI("Hindi"),
    IN_PROGRESS("In Progress")
}

data class ReaderSessionState(
    val book: BookRecord,
    val chapters: List<ChapterRecord>,
    val currentChapterIndex: Int,
    val paragraphs: List<ParagraphRecord>,
    val currentParagraphIndex: Int = 0,
    val currentSentenceIndex: Int = 0,
    val currentPageIndex: Int = 0,
    val bookmarks: List<BookmarkRecord> = emptyList(),
    val notes: List<NoteRecord> = emptyList(),
    val isLoadingChapter: Boolean = false
)

data class EditorSessionState(
    val document: EditorDocumentRecord,
    val chapters: List<EditorChapterRecord>,
    val activeChapterIndex: Int = 0,
    val recoverableDraft: TextDraftRecord? = null,
    val isDirty: Boolean = false,
    val lastAutoSavedAt: Long? = null
)

data class BackupPreviewUi(
    val archivePath: String,
    val exportedAt: Long,
    val sourcePlatform: String,
    val includesDocuments: Boolean,
    val includesModels: Boolean,
    val newBooksCount: Int,
    val duplicateBooksCount: Int,
    val missingSourceNames: List<String>,
    val bookmarksCount: Int,
    val notesCount: Int,
    val collectionsCount: Int,
    val pronunciationEntriesCount: Int = 0,
    val editorDocumentsCount: Int = 0
)

data class BackupRestoreSummaryUi(
    val restoredBooksCount: Int,
    val updatedDuplicatesCount: Int,
    val restoredBookmarksCount: Int,
    val restoredNotesCount: Int,
    val restoredCollectionsCount: Int,
    val booksNeedingOriginalFile: List<String>
)

data class OneReadUiState(
    val currentTab: AppTab = AppTab.HOME,
    val books: List<BookRecord> = emptyList(),
    val progressByBookId: Map<String, ReadingProgressRecord> = emptyMap(),
    val collections: List<CollectionRecord> = emptyList(),
    val bookCollectionIds: Map<String, Set<String>> = emptyMap(),
    val playbackHistory: List<PlaybackHistoryRecord> = emptyList(),
    val voiceProfiles: List<VoiceProfileRecord> = emptyList(),
    val voiceConfigurations: List<VoiceConfigurationRecord> = emptyList(),
    val voiceFavorites: List<VoiceFavoriteRecord> = emptyList(),
    val bookVoicePreferences: Map<String, BookVoicePreferenceRecord> = emptyMap(),
    val models: List<ModelRegistryRecord> = emptyList(),
    val modelDownloadProgress: Map<String, DownloadProgress> = emptyMap(),
    val settings: ReadingSettingsRecord = ReadingSettingsRecord(),
    val speechSettings: SpeechSettingsRecord = SpeechSettingsRecord(),
    val repeatConfig: RepeatConfigurationRecord = RepeatConfigurationRecord(),
    val sleepTimerConfig: SleepTimerConfigurationRecord = SleepTimerConfigurationRecord(),
    val pronunciationDictionaries: List<PronunciationDictionaryRecord> = emptyList(),
    val pronunciationEntries: List<PronunciationEntryRecord> = emptyList(),
    val customPinyinCorpusItems: List<String> = emptyList(),
    val editorDocuments: List<EditorDocumentRecord> = emptyList(),
    val activeEditor: EditorSessionState? = null,
    val playback: AudiobookPlaybackState = AudiobookPlaybackState(),
    val ttsDiagnostics: TtsDiagnosticsSnapshot = TtsDiagnosticsSnapshot(),
    val ttsDiagnosticLogs: List<TtsSegmentTraceEvent> = emptyList(),
    val activeReader: ReaderSessionState? = null,
    val isFullPlayerOpen: Boolean = false,
    val showCreateMenu: Boolean = false,
    val showSpeechSettingsScreen: Boolean = false,
    val showReaderAppearanceScreen: Boolean = false,
    val showPronunciationScreen: Boolean = false,
    val showDiagnosticsScreen: Boolean = false,
    val availableAudioOutputs: List<String> = emptyList(),
    val audioDiagnosticsResult: String? = null,
    val isExportingChapterAudio: Boolean = false,
    val librarySearchQuery: String = "",
    val librarySort: LibrarySort = LibrarySort.RECENTLY_OPENED,
    val libraryFilter: LibraryFilter = LibraryFilter.ALL,
    val selectedCollectionId: String? = null,
    val selectedFormatFilter: BookFormat? = null,
    val isImporting: Boolean = false,
    val statusBanner: String? = null,
    val errorDialogMessage: String? = null,
    val backupPreview: BackupPreviewUi? = null,
    val backupRestoreSummary: BackupRestoreSummaryUi? = null,
    val audioCacheBytes: Long = 0L,
    val platformName: String = "",
    val deviceAbi: String = "",
    val isDesktop: Boolean = false,
    val supportsSystemOverlay: Boolean = false,
    val hasSystemOverlayPermission: Boolean = false,
    val defaultModelsDir: String = "",
    val dataDir: String = "",
    val fontsDir: String = "",
    // Android System TTS dynamic discovery state
    val systemTtsSupported: Boolean = false,
    val systemTtsEngines: List<SystemTtsEngineInfo> = emptyList(),
    val systemTtsVoices: List<SystemTtsVoiceInfo> = emptyList(),
    val systemTtsActiveVoice: SystemTtsVoiceInfo? = null,
    val systemTtsInitError: String? = null,
    // Signed cross-platform auto-update state
    val updateState: UpdateState = UpdateState()
)

interface OneReadActions {
    val uiState: StateFlow<OneReadUiState>

    fun selectTab(tab: AppTab)
    fun dismissBanner()
    fun dismissErrorDialog()
    fun setFullPlayerOpen(open: Boolean)
    fun setShowCreateMenu(show: Boolean)
    fun setShowSpeechSettingsScreen(show: Boolean)
    fun setShowReaderAppearanceScreen(show: Boolean)
    fun setShowPronunciationScreen(show: Boolean)
    fun setShowDiagnosticsScreen(show: Boolean)
    fun prewarmActiveVoice()
    fun stopVoicePreview()
    fun retryModelValidation()
    fun exportTtsDiagnosticsLog()
    fun resetTtsDiagnostics()

    // Library & Import
    fun importDocumentViaPicker()
    fun importDocumentFromPath(localPath: String, sourceUri: String? = null, titleHint: String? = null, mimeType: String? = null)
    fun importFromClipboard(customTitle: String? = null)
    fun relinkMissingBook(bookId: String)
    fun toggleFavorite(bookId: String)
    fun deleteBook(bookId: String)
    fun updateLibrarySearch(query: String)
    fun updateLibrarySort(sort: LibrarySort)
    fun updateLibraryFilter(filter: LibraryFilter)
    fun selectCollectionFilter(collectionId: String?)
    fun selectFormatFilter(format: BookFormat?)
    fun createCollection(name: String, description: String = "")
    fun deleteCollection(collectionId: String)
    fun toggleBookInCollection(bookId: String, collectionId: String)
    fun setLibraryViewMode(mode: LibraryViewMode)

    // Plus (+) Button & Built-in Text Editor
    fun createNewTextDocument()
    fun createArticleDocument()
    fun pasteTextIntoNewEditor()
    fun openEditorDocument(documentId: String)
    fun openBookInEditor(bookId: String)
    fun closeEditor()
    fun updateEditorMetadata(title: String, author: String?)
    fun updateEditorChapterContent(chapterIndex: Int, title: String, contentMarkdown: String, cursorOffset: Int = 0)
    fun addEditorChapter(title: String = "")
    fun deleteEditorChapter(chapterIndex: Int)
    fun moveEditorChapter(fromIndex: Int, toIndex: Int)
    fun splitEditorChapter(chapterIndex: Int, offset: Int)
    fun mergeEditorChapterWithNext(chapterIndex: Int)
    fun moveEditorParagraph(fromChapterIndex: Int, paragraphIndex: Int, toChapterIndex: Int)
    fun selectEditorChapter(chapterIndex: Int)
    fun recoverDraftForActiveEditor()
    fun discardDraftForActiveEditor()
    fun saveEditorToLibrary(openInReaderAfter: Boolean = false)
    fun deleteEditorDocument(documentId: String)
    fun readEditorText(text: String, title: String = "Editor Speech")

    // Reader
    fun openBook(bookId: String)
    fun closeReader()
    fun selectChapter(chapterIndex: Int)
    fun updateVisiblePosition(paragraphIndex: Int, pageIndex: Int = 0)
    fun toggleReaderMode()
    fun addBookmark(label: String, paragraphIndex: Int, sentenceIndex: Int = 0)
    fun deleteBookmark(bookmarkId: String)
    fun addNote(paragraphIndex: Int, quoteText: String, noteText: String)
    fun deleteNote(noteId: String)
    fun jumpToBookmarkOrNote(chapterIndex: Int, paragraphIndex: Int, sentenceIndex: Int = 0)

    // Reader Customization, Appearance & General Settings
    fun updateSettings(transform: (ReadingSettingsRecord) -> ReadingSettingsRecord)
    fun setThemeMode(mode: ThemeMode)
    fun setReadingMode(mode: ReadingMode)
    fun setAspectRatioPreset(preset: AspectRatioPreset)
    fun setFontFamily(family: FontFamilyChoice)
    fun importCustomFontFile()
    fun setTextAlign(align: TextAlignChoice)
    fun pickCustomModelDirectory()
    fun clearAudioCache()

    // Advanced Speech, Repeat, Sleep Timer & Audio Settings
    fun updateSpeechSettings(transform: (SpeechSettingsRecord) -> SpeechSettingsRecord)
    fun restoreDefaultSpeechSettings()
    fun updateCustomReadingRules(rules: List<CustomReadingRule>)
    fun updateRepeatConfig(transform: (RepeatConfigurationRecord) -> RepeatConfigurationRecord)
    fun updateSleepTimerConfig(transform: (SleepTimerConfigurationRecord) -> SleepTimerConfigurationRecord)
    fun setPlaybackPanelMode(mode: PlaybackPanelMode)
    fun refreshAudioDevices()
    fun selectAudioOutputDevice(deviceName: String?)
    fun runAudioDiagnostics()
    fun exportActiveChapterAudio()
    fun requestSystemOverlayPermission()

    // Audiobook Playback & Voice Studio
    fun startReadingAloud(startParagraphIndex: Int = 0, startSentenceIndex: Int = 0)
    fun togglePlayPause()
    fun pausePlayback()
    fun resumePlayback()
    fun stopPlayback()
    fun previousSentence()
    fun nextSentence()
    fun rewind10s()
    fun forward10s()
    fun setPlaybackSpeed(speed: Float)
    fun setPlaybackPitch(pitch: Float)
    fun setPlaybackVolume(volume: Float)
    fun switchNarrator(narratorId: String)
    fun switchActiveVoice(modelId: String, speakerId: Int, saveForBook: Boolean = false)
    fun clearPerBookVoiceOverride()
    fun switchSpeechProvider(provider: SpeechProvider)
    fun refreshSystemTtsCatalog(enginePackage: String? = null)
    fun selectSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        voiceName: String?,
        activateProvider: Boolean = true
    )
    fun previewSystemTtsVoice(
        enginePackage: String?,
        voiceId: String?,
        localeTag: String?,
        sampleOverride: String? = null,
        speedOverride: Float? = null,
        pitchOverride: Float? = null
    )
    fun setRepeatSentence(enabled: Boolean)
    fun setSleepTimer(minutes: Int?)

    fun downloadOrResumeModel(modelId: String)
    fun repairModelDependencies(modelId: String)
    fun pauseModelDownload(modelId: String)
    fun cancelModelDownload(modelId: String)
    fun deleteModel(modelId: String)
    fun verifyModel(modelId: String)
    fun previewModelVoice(modelId: String, speakerId: Int = 0, sampleOverride: String? = null, speedOverride: Float? = null, pitchOverride: Float? = null)
    fun assignModelToNarrator(narratorId: String, language: String, modelId: String, speakerId: Int = 0)
    fun updateNarratorSpeed(narratorId: String, speed: Float)
    fun toggleFavoriteVoice(modelId: String, speakerId: Int, language: String, displayName: String)

    // Chinese Pinyin & Pronunciation System
    fun savePronunciationEntry(
        id: String? = null,
        originalText: String,
        spokenPronunciation: String,
        language: String = "en",
        preferredVoiceId: String? = null,
        scope: PronunciationScope = PronunciationScope.GLOBAL,
        bookId: String? = null,
        matchMode: PronunciationMatchMode = PronunciationMatchMode.WHOLE_WORD,
        caseSensitive: Boolean = false
    )
    fun deletePronunciationEntry(entryId: String)
    fun togglePronunciationEntry(entryId: String, enabled: Boolean)
    fun previewPronunciationText(text: String, applyDictionary: Boolean, bookId: String? = null)
    fun addCustomCorpusExample(text: String)
    fun exportPronunciationDictionary()
    fun importPronunciationDictionary()

    // Backup & Restore
    fun exportBackup(includeDocuments: Boolean, includeModels: Boolean)
    fun pickAndInspectBackup()
    fun inspectBackupFile(path: String)
    fun confirmRestoreBackup(restoreSettings: Boolean, restoreVoices: Boolean)
    fun dismissBackupDialogs()
    fun openExternalUrl(url: String)

    // Cross-platform Auto-Update (Ed25519 + SHA-256 verified)
    fun checkForUpdates(manual: Boolean = true)
    fun downloadAvailableUpdate()
    fun cancelUpdateDownload()
    fun installDownloadedUpdate()
    fun dismissUpdatePrompt(skipVersion: Boolean = false)
    fun setUpdateChannel(channel: UpdateChannel)
    fun setAutoCheckUpdates(enabled: Boolean)
}
