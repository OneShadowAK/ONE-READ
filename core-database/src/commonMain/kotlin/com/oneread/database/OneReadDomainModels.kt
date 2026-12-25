package com.oneread.database

import kotlinx.serialization.Serializable

@Serializable
enum class BookFormat {
    TXT, MD, HTML, EPUB, PDF, DOCX, CLIPBOARD
}

@Serializable
enum class ParagraphKind {
    HEADING_1, HEADING_2, HEADING_3, BODY, LIST_ITEM, QUOTE, CODE
}

@Serializable
enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    BLACK_OLED("Black / OLED"),
    SEPIA("Sepia"),
    MIST("Mist"),
    SAGE("Sage"),
    AZURE("Azure"),
    BLUSH("Blush"),
    LAVENDER("Lavender"),
    HONEY("Honey"),
    SLATE("Slate"),
    CUSTOM("Custom"),
    SYSTEM("System")
}

@Serializable
enum class ReadingMode {
    CONTINUOUS, PAGINATED
}

@Serializable
enum class AspectRatioPreset(val label: String, val ratioWidth: Float?, val ratioHeight: Float?) {
    RATIO_9_16("9:16", 9f, 16f),
    RATIO_16_9("16:9", 16f, 9f),
    RATIO_16_10("16:10", 16f, 10f),
    RATIO_4_3("4:3", 4f, 3f),
    CUSTOM("Custom", null, null)
}

@Serializable
enum class FontFamilyChoice(val label: String) {
    SYSTEM("System Default"),
    SERIF("Serif"),
    SANS_SERIF("Sans Serif"),
    MONO("Monospace"),
    DEVANAGARI_SERIF("Devanagari / Bilingual"),
    CUSTOM_FILE("Imported Font")
}

@Serializable
enum class TextAlignChoice(val label: String) {
    START("Left / Start"),
    JUSTIFY("Justify"),
    CENTER("Center")
}

@Serializable
enum class LibraryViewMode {
    GRID, LIST
}

@Serializable
enum class VoiceGender {
    MALE, FEMALE, MULTI
}

@Serializable
enum class ModelEngineType {
    VITS_PIPER, KOKORO, KITTEN, MATCHA, SUPERTONIC, ZIPVOICE, POCKET
}

@Serializable
enum class ModelInstallStatus {
    NOT_INSTALLED,
    QUEUED,
    DOWNLOADING,
    PAUSED,
    VERIFYING,
    EXTRACTING,
    INSTALLING,
    READY,
    INSTALLED,
    ERROR,
    INCOMPLETE;

    val isReady: Boolean
        get() = this == READY || this == INSTALLED
}

@Serializable
enum class PlayPauseBehavior(val label: String) {
    TOGGLE("Toggle Play / Pause"),
    PAUSE_ONLY("Pause Only"),
    PLAY_FROM_VISIBLE("Play from Visible Sentence")
}

@Serializable
enum class SettingsScope(val label: String) {
    GLOBAL("Global"),
    PER_LANGUAGE("Per Language"),
    PER_VOICE("Per Voice")
}

@Serializable
enum class SpeechProvider(val label: String) {
    SHERPA_ONNX("ONE READ Offline TTS (Sherpa-ONNX)"),
    ANDROID_SYSTEM_TTS("Android System TTS")
}

@Serializable
enum class AudioOutputStreamMode(val label: String) {
    MEDIA("Media Stream"),
    ACCESSIBILITY("Accessibility Stream"),
    NOTIFICATION("Notification Stream")
}

@Serializable
enum class BackgroundMusicBehavior(val label: String) {
    PAUSE_OTHERS("Pause Other Audio"),
    DUCK_OTHERS("Duck Other Audio"),
    MIX("Mix with Background Music")
}

@Serializable
enum class PlaybackPanelMode(val label: String) {
    COMPACT("Compact"),
    EXPANDED("Expanded"),
    DOCKED("Docked Bottom"),
    FLOATING("Floating Overlay")
}

@Serializable
enum class RepeatMode(val label: String) {
    DISABLED("Repeat Off"),
    CURRENT_CHAPTER("Repeat Chapter"),
    CURRENT_DOCUMENT("Repeat Document"),
    PLAYLIST("Repeat Playlist")
}

@Serializable
enum class PronunciationMatchMode(val label: String) {
    EXACT("Exact Match"),
    PHRASE("Phrase Match"),
    WHOLE_WORD("Whole Word")
}

@Serializable
enum class PronunciationScope(val label: String) {
    GLOBAL("Global (All Books)"),
    BOOK("Current Book Only")
}

@Serializable
data class CustomReadingRule(
    val pattern: String,
    val replacement: String,
    val isRegex: Boolean = false,
    val enabled: Boolean = true
)

@Serializable
data class BookRecord(
    val id: String,
    val contentHash: String,
    val title: String,
    val author: String? = null,
    val language: String = "en",
    val format: BookFormat,
    val sourceUri: String? = null,
    val localCopyPath: String? = null,
    val coverPath: String? = null,
    val totalChapters: Int = 0,
    val totalParagraphs: Int = 0,
    val totalWords: Int = 0,
    val readingTimeSeconds: Long = 0L,
    val addedAt: Long,
    val lastOpenedAt: Long? = null,
    val isFavorite: Boolean = false,
    val isMissingSource: Boolean = false
)

@Serializable
data class ChapterRecord(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val title: String,
    val sourceRef: String? = null,
    val paragraphCount: Int = 0,
    val wordCount: Int = 0,
    val isLoaded: Boolean = false
)

@Serializable
data class ParagraphRecord(
    val id: String,
    val bookId: String,
    val chapterId: String,
    val paragraphIndex: Int,
    val globalIndex: Int,
    val kind: ParagraphKind = ParagraphKind.BODY,
    val text: String,
    val pageNumber: Int? = null
)

@Serializable
data class ReadingProgressRecord(
    val bookId: String,
    val chapterIndex: Int = 0,
    val paragraphIndex: Int = 0,
    val sentenceIndex: Int = 0,
    val charOffset: Int = 0,
    val pageNumber: Int = 0,
    val progressFraction: Float = 0f,
    val playbackPositionMs: Long = 0L,
    val readingMode: ReadingMode = ReadingMode.CONTINUOUS,
    val updatedAt: Long = 0L
)

@Serializable
data class BookmarkRecord(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int = 0,
    val label: String,
    val excerpt: String,
    val createdAt: Long
)

@Serializable
data class NoteRecord(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val quoteText: String,
    val noteText: String,
    val colorTag: String = "DEFAULT",
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class CollectionRecord(
    val id: String,
    val name: String,
    val description: String = "",
    val createdAt: Long
)

@Serializable
data class BookCollectionLink(
    val bookId: String,
    val collectionId: String,
    val addedAt: Long
)

@Serializable
data class VoiceProfileRecord(
    val id: String,
    val displayName: String,
    val gender: VoiceGender,
    val englishModelId: String? = null,
    val englishSpeakerId: Int = 0,
    val hindiModelId: String? = null,
    val hindiSpeakerId: Int = 0,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val updatedAt: Long = 0L
)

@Serializable
data class ModelRegistryRecord(
    val id: String,
    val name: String,
    val engineType: ModelEngineType,
    val language: String,
    val gender: VoiceGender,
    val speakerName: String,
    val speakerId: Int = 0,
    val sizeBytes: Long,
    val sha256: String? = null,
    val downloadUrl: String,
    val licenseId: String,
    val licenseUrl: String,
    val installStatus: ModelInstallStatus = ModelInstallStatus.NOT_INSTALLED,
    val downloadedBytes: Long = 0L,
    val installDir: String? = null,
    val errorMessage: String? = null,
    val verifiedAt: Long? = null,
    val missingDependencies: String? = null,
    val activeStageDetail: String? = null
)

@Serializable
data class BookVoicePreferenceRecord(
    val bookId: String,
    val modelId: String,
    val speakerId: Int = 0,
    val language: String = "en",
    val updatedAt: Long = 0L
)

@Serializable
data class ReadingSettingsRecord(
    val id: String = "default",
    val themeMode: ThemeMode = ThemeMode.DARK,
    val readingMode: ReadingMode = ReadingMode.CONTINUOUS,
    val aspectRatioPreset: AspectRatioPreset = AspectRatioPreset.CUSTOM,
    val twoPageDesktop: Boolean = true,
    val fontFamily: FontFamilyChoice = FontFamilyChoice.SERIF,
    val fontSizeSp: Float = 19f,
    val fontWeight: Int = 400,
    val lineHeightMultiplier: Float = 1.6f,
    val paragraphSpacingDp: Float = 14f,
    val letterSpacingSp: Float = 0f,
    val textAlignment: TextAlignChoice = TextAlignChoice.START,
    val firstLineIndentDp: Float = 0f,
    val readerBgColor: Long = 0L,
    val readerTextColor: Long = 0L,
    val readerAccentColor: Long = 0L,
    val readingWidthDp: Int = 720,
    val horizontalMarginDp: Int = 24,
    val verticalMarginDp: Int = 24,
    val keepScreenAwake: Boolean = true,
    val autoScrollEnabled: Boolean = false,
    val autoScrollSpeed: Float = 1.0f,
    val fullscreenMode: Boolean = false,
    val sentenceCentering: Boolean = false,
    val simpleControls: Boolean = false,
    val mediaStyleNotification: Boolean = true,
    val customFontPath: String? = null,
    val boldReadingMode: Boolean = false,
    val hyphenationEnabled: Boolean = false,
    val preserveOriginalStyles: Boolean = true,
    val libraryViewMode: LibraryViewMode = LibraryViewMode.GRID,
    val defaultNarratorId: String = "female",
    val defaultLanguage: String = "en",
    val defaultSpeechSpeed: Float = 1.0f,
    val sleepTimerDefaultMinutes: Int = 30,
    val autoNextChapter: Boolean = true,
    val ttsThreads: Int = 2,
    val unloadUnusedModels: Boolean = false,
    val maxAudioCacheMb: Int = 64,
    val customModelDir: String? = null,
    val preloadNextSentence: Boolean = true,
    val preloadNextParagraph: Boolean = true,
    val upcomingParagraphCount: Int = 2,
    val lowMemoryMode: Boolean = false,
    val backgroundSynthesisEnabled: Boolean = true,
    val modelDownloadConcurrency: Int = 1,
    val showExperimentalModels: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val updateChannel: String = "STABLE",
    val dismissedUpdateVersion: String? = null,
    val lastUpdateCheckMs: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * Dedicated view model for Reader Appearance Settings backed by ReadingSettingsRecord.
 */
@Serializable
data class ReaderAppearanceSettings(
    val themeMode: ThemeMode,
    val readerBgColor: Long,
    val readerTextColor: Long,
    val readerAccentColor: Long,
    val readingMode: ReadingMode,
    val sentenceCentering: Boolean,
    val simpleControls: Boolean,
    val fullscreenMode: Boolean,
    val mediaStyleNotification: Boolean,
    val readingWidthDp: Int,
    val horizontalMarginDp: Int,
    val verticalMarginDp: Int,
    val fontFamily: FontFamilyChoice,
    val customFontPath: String?,
    val fontSizeSp: Float,
    val fontWeight: Int,
    val boldReadingMode: Boolean,
    val lineHeightMultiplier: Float,
    val paragraphSpacingDp: Float,
    val textAlignment: TextAlignChoice,
    val hyphenationEnabled: Boolean,
    val preserveOriginalStyles: Boolean,
    val firstLineIndentDp: Float,
    val letterSpacingSp: Float
)

fun ReadingSettingsRecord.toAppearance(): ReaderAppearanceSettings = ReaderAppearanceSettings(
    themeMode = themeMode,
    readerBgColor = readerBgColor,
    readerTextColor = readerTextColor,
    readerAccentColor = readerAccentColor,
    readingMode = readingMode,
    sentenceCentering = sentenceCentering,
    simpleControls = simpleControls,
    fullscreenMode = fullscreenMode,
    mediaStyleNotification = mediaStyleNotification,
    readingWidthDp = readingWidthDp,
    horizontalMarginDp = horizontalMarginDp,
    verticalMarginDp = verticalMarginDp,
    fontFamily = fontFamily,
    customFontPath = customFontPath,
    fontSizeSp = fontSizeSp,
    fontWeight = fontWeight,
    boldReadingMode = boldReadingMode,
    lineHeightMultiplier = lineHeightMultiplier,
    paragraphSpacingDp = paragraphSpacingDp,
    textAlignment = textAlignment,
    hyphenationEnabled = hyphenationEnabled,
    preserveOriginalStyles = preserveOriginalStyles,
    firstLineIndentDp = firstLineIndentDp,
    letterSpacingSp = letterSpacingSp
)

@Serializable
data class SpeechSettingsRecord(
    val id: String = "default",
    // A. START
    val speakImmediately: Boolean = true,
    val startHtmlFromFirstHeading: Boolean = true,
    val startFromFirstVisibleIfOutside: Boolean = true,
    val highlightSentenceEnabled: Boolean = true,
    val highlightSpokenWords: Boolean = true,
    val highlightNextSentenceImmediately: Boolean = true,
    val highlightNextSentenceInAdvance: Boolean = false,
    val sentenceHighlightColor: Long = 0L,
    val wordHighlightColor: Long = 0L,
    val sentenceHighlightOpacity: Float = 0.18f,
    val wordHighlightOpacity: Float = 0.42f,
    val highlightCornerRadiusDp: Float = 6f,
    val highlightTextContrast: Float = 1.0f,
    val highlightAnimationEnabled: Boolean = true,
    val pauseWhenScreenTurnsOn: Boolean = false,
    val shakeGestureToggle: Boolean = false,
    val continueOnBackPressed: Boolean = true,
    val keepScreenAwakeDuringPlayback: Boolean = true,
    val autoScrollActiveSentence: Boolean = true,
    val controlsAutoHideSeconds: Int = 5,
    val floatingControlsEnabled: Boolean = false,
    // B. READING
    val speechSpeed: Float = 1.0f,
    val speechPitch: Float = 1.0f,
    val readFootnotes: Boolean = false,
    val skipFootnoteNumbers: Boolean = true,
    val hideVoiceChangeInstructions: Boolean = true,
    val readPronunciationInstructions: Boolean = false,
    val readChapterHeadings: Boolean = true,
    val readListsAndQuotes: Boolean = true,
    val ignoreUnwantedHtml: Boolean = true,
    val ignoreNavAndAds: Boolean = true,
    val normalizeTextRules: Boolean = true,
    val customReadingRulesJson: String = "[]",
    // C. PAUSES (milliseconds)
    val interruptionDelayMs: Int = 300,
    val pauseForNavAndAlerts: Boolean = true,
    val sentencePauseMs: Int = 0,
    val paragraphPauseMs: Int = 0,
    val chapterPauseMs: Int = 0,
    val continuousNarrationMode: Boolean = true,
    val notificationVolumeDuckPercent: Int = 30,
    val chapterTransitionChime: Boolean = false,
    val announceChapterTitles: Boolean = false,
    val audioDuckingEnabled: Boolean = true,
    val resumeAfterInterruption: Boolean = true,
    // E. HEADSET
    val startOnHeadsetConnect: Boolean = false,
    val stopOnHeadsetDisconnect: Boolean = true,
    val wiredHeadsetButtons: Boolean = true,
    val bluetoothHeadsetButtons: Boolean = true,
    val skipSentenceCount: Int = 1,
    val playPauseBehavior: PlayPauseBehavior = PlayPauseBehavior.TOGGLE,
    val reversePrevNext: Boolean = false,
    val headsetBookmarkAction: Boolean = false,
    // F. AUDIO
    val rememberSpeedAndPitch: Boolean = true,
    val settingsScope: SettingsScope = SettingsScope.PER_VOICE,
    val audioOutputStream: AudioOutputStreamMode = AudioOutputStreamMode.MEDIA,
    val musicDucking: Boolean = true,
    val backgroundMusicBehavior: BackgroundMusicBehavior = BackgroundMusicBehavior.PAUSE_OTHERS,
    val notificationVolumePercent: Int = 80,
    val audioFocusEnabled: Boolean = true,
    val preferredOutputDevice: String? = null,
    val playbackPanelMode: PlaybackPanelMode = PlaybackPanelMode.DOCKED,
    val playbackVolume: Float = 1.0f,
    // G. SPEECH PROVIDER (Sherpa-ONNX vs Android System TTS)
    val speechProvider: SpeechProvider = SpeechProvider.SHERPA_ONNX,
    val systemTtsEnginePackage: String? = null,
    val systemTtsVoiceId: String? = null,
    val systemTtsVoiceName: String? = null,
    val systemTtsLocale: String? = null,
    val updatedAt: Long = 0L
)

@Serializable
data class RepeatConfigurationRecord(
    val id: String = "default",
    val repeatMode: RepeatMode = RepeatMode.DISABLED,
    val shufflePlaylist: Boolean = false,
    val repeatEachSentence: Boolean = false,
    val sentenceRepeatCount: Int = 2,
    val repeatEachParagraph: Boolean = false,
    val paragraphRepeatCount: Int = 2,
    val documentRepeatCount: Int = 1,
    val updatedAt: Long = 0L
)

@Serializable
data class SleepTimerConfigurationRecord(
    val id: String = "default",
    val enabled: Boolean = false,
    val durationMinutes: Int = 30,
    val fadeOutEnabled: Boolean = true,
    val pauseAtChapterEnd: Boolean = false,
    val updatedAt: Long = 0L
)

@Serializable
data class VoiceConfigurationRecord(
    val id: String,
    val language: String,
    val modelId: String,
    val speakerId: Int = 0,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val volume: Float = 1.0f,
    val isDefaultForLanguage: Boolean = false,
    val updatedAt: Long = 0L
)

@Serializable
data class VoiceFavoriteRecord(
    val id: String,
    val modelId: String,
    val speakerId: Int = 0,
    val language: String,
    val displayName: String,
    val notes: String = "",
    val createdAt: Long = 0L
)

@Serializable
data class PronunciationDictionaryRecord(
    val id: String,
    val name: String,
    val description: String = "",
    val scope: PronunciationScope = PronunciationScope.GLOBAL,
    val bookId: String? = null,
    val isEnabled: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class PronunciationEntryRecord(
    val id: String,
    val dictionaryId: String,
    val originalText: String,
    val spokenPronunciation: String,
    val language: String = "en",
    val preferredVoiceId: String? = null,
    val scope: PronunciationScope = PronunciationScope.GLOBAL,
    val bookId: String? = null,
    val matchMode: PronunciationMatchMode = PronunciationMatchMode.WHOLE_WORD,
    val caseSensitive: Boolean = false,
    val priority: Int = 100,
    val isEnabled: Boolean = true,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class EditorDocumentRecord(
    val id: String,
    val title: String,
    val author: String? = null,
    val language: String = "en",
    val libraryBookId: String? = null,
    val activeChapterId: String? = null,
    val createdAt: Long,
    val updatedAt: Long
)

@Serializable
data class EditorChapterRecord(
    val id: String,
    val documentId: String,
    val chapterIndex: Int,
    val title: String,
    val contentMarkdown: String,
    val wordCount: Int = 0,
    val charCount: Int = 0,
    val updatedAt: Long
)

@Serializable
data class TextDraftRecord(
    val id: String,
    val documentId: String,
    val title: String,
    val author: String? = null,
    val snapshotJson: String,
    val cursorChapterIndex: Int = 0,
    val cursorOffset: Int = 0,
    val isAutoSave: Boolean = true,
    val savedAt: Long
)

@Serializable
data class PlaybackHistoryRecord(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val sentenceIndex: Int,
    val narratorId: String,
    val language: String,
    val durationMs: Long = 0L,
    val playedAt: Long
)
