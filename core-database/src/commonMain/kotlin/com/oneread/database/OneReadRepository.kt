package com.oneread.database

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Unified local SQLite repository backing library, reader progress, voice profiles,
 * model registry, settings, bookmarks, notes, collections, and playback history.
 */
class OneReadRepository(
    private val db: OneReadDatabase
) {
    private val queries = db.oneReadDatabaseQueries

    // --- Books ---

    fun observeAllBooks(): Flow<List<BookRecord>> =
        queries.selectAllBooks().asFlow().mapToList(Dispatchers.IO).map { list -> list.map { it.toDomain() } }

    fun observeFavoriteBooks(): Flow<List<BookRecord>> =
        queries.selectFavoriteBooks().asFlow().mapToList(Dispatchers.IO).map { list -> list.map { it.toDomain() } }

    suspend fun getAllBooks(): List<BookRecord> = withContext(Dispatchers.IO) {
        queries.selectAllBooks().executeAsList().map { it.toDomain() }
    }

    suspend fun getBookById(id: String): BookRecord? = withContext(Dispatchers.IO) {
        queries.selectBookById(id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun getBookByHash(contentHash: String): BookRecord? = withContext(Dispatchers.IO) {
        queries.selectBookByHash(contentHash).executeAsOneOrNull()?.toDomain()
    }

    suspend fun saveBookWithChapters(
        book: BookRecord,
        chapters: List<ChapterRecord>,
        initialParagraphs: Map<String, List<ParagraphRecord>> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        db.transaction {
            queries.insertOrReplaceBook(
                id = book.id,
                content_hash = book.contentHash,
                title = book.title,
                author = book.author,
                language = book.language,
                format = book.format.name,
                source_uri = book.sourceUri,
                local_copy_path = book.localCopyPath,
                cover_path = book.coverPath,
                total_chapters = book.totalChapters.toLong(),
                total_paragraphs = book.totalParagraphs.toLong(),
                total_words = book.totalWords.toLong(),
                reading_time_seconds = book.readingTimeSeconds,
                added_at = book.addedAt,
                last_opened_at = book.lastOpenedAt,
                is_favorite = if (book.isFavorite) 1L else 0L,
                is_missing_source = if (book.isMissingSource) 1L else 0L
            )
            chapters.forEach { chapter ->
                queries.insertOrReplaceChapter(
                    id = chapter.id,
                    book_id = chapter.bookId,
                    chapter_index = chapter.chapterIndex.toLong(),
                    title = chapter.title,
                    source_ref = chapter.sourceRef,
                    paragraph_count = chapter.paragraphCount.toLong(),
                    word_count = chapter.wordCount.toLong(),
                    is_loaded = if (chapter.isLoaded) 1L else 0L
                )
            }
            initialParagraphs.values.flatten().forEach { p ->
                queries.insertOrReplaceParagraph(
                    id = p.id,
                    book_id = p.bookId,
                    chapter_id = p.chapterId,
                    paragraph_index = p.paragraphIndex.toLong(),
                    global_index = p.globalIndex.toLong(),
                    kind = p.kind.name,
                    text = p.text,
                    page_number = p.pageNumber?.toLong()
                )
            }
        }
    }

    suspend fun upsertBook(book: BookRecord) = withContext(Dispatchers.IO) {
        queries.insertOrReplaceBook(
            id = book.id,
            content_hash = book.contentHash,
            title = book.title,
            author = book.author,
            language = book.language,
            format = book.format.name,
            source_uri = book.sourceUri,
            local_copy_path = book.localCopyPath,
            cover_path = book.coverPath,
            total_chapters = book.totalChapters.toLong(),
            total_paragraphs = book.totalParagraphs.toLong(),
            total_words = book.totalWords.toLong(),
            reading_time_seconds = book.readingTimeSeconds,
            added_at = book.addedAt,
            last_opened_at = book.lastOpenedAt,
            is_favorite = if (book.isFavorite) 1L else 0L,
            is_missing_source = if (book.isMissingSource) 1L else 0L
        )
    }

    suspend fun markBookOpened(bookId: String, timestamp: Long) = withContext(Dispatchers.IO) {
        queries.updateBookOpened(last_opened_at = timestamp, id = bookId)
    }

    suspend fun setBookFavorite(bookId: String, favorite: Boolean) = withContext(Dispatchers.IO) {
        queries.updateBookFavorite(is_favorite = if (favorite) 1L else 0L, id = bookId)
    }

    suspend fun addReadingTime(bookId: String, deltaSeconds: Long) = withContext(Dispatchers.IO) {
        if (deltaSeconds > 0) {
            queries.addBookReadingTime(reading_time_seconds = deltaSeconds, id = bookId)
        }
    }

    suspend fun updateBookSourcePaths(
        bookId: String,
        sourceUri: String?,
        localCopyPath: String?,
        isMissingSource: Boolean
    ) = withContext(Dispatchers.IO) {
        queries.updateBookSourcePaths(
            source_uri = sourceUri,
            local_copy_path = localCopyPath,
            is_missing_source = if (isMissingSource) 1L else 0L,
            id = bookId
        )
    }

    suspend fun deleteBookEntry(bookId: String) = withContext(Dispatchers.IO) {
        queries.deleteBookById(bookId)
    }

    // --- Chapters & Paragraphs ---

    suspend fun getChaptersForBook(bookId: String): List<ChapterRecord> = withContext(Dispatchers.IO) {
        queries.selectChaptersForBook(bookId).executeAsList().map { it.toDomain() }
    }

    suspend fun getChapterByIndex(bookId: String, chapterIndex: Int): ChapterRecord? = withContext(Dispatchers.IO) {
        queries.selectChapterByIndex(bookId, chapterIndex.toLong()).executeAsOneOrNull()?.toDomain()
    }

    suspend fun getParagraphsForChapter(chapterId: String): List<ParagraphRecord> = withContext(Dispatchers.IO) {
        queries.selectParagraphsForChapter(chapterId).executeAsList().map { it.toDomain() }
    }

    suspend fun storeChapterParagraphs(
        chapterId: String,
        paragraphs: List<ParagraphRecord>
    ) = withContext(Dispatchers.IO) {
        db.transaction {
            queries.deleteParagraphsForChapter(chapterId)
            paragraphs.forEach { p ->
                queries.insertOrReplaceParagraph(
                    id = p.id,
                    book_id = p.bookId,
                    chapter_id = p.chapterId,
                    paragraph_index = p.paragraphIndex.toLong(),
                    global_index = p.globalIndex.toLong(),
                    kind = p.kind.name,
                    text = p.text,
                    page_number = p.pageNumber?.toLong()
                )
            }
            val words = paragraphs.sumOf { it.text.split(Regex("\\s+")).count { w -> w.isNotEmpty() } }
            queries.markChapterLoaded(
                is_loaded = 1L,
                paragraph_count = paragraphs.size.toLong(),
                word_count = words.toLong(),
                id = chapterId
            )
        }
    }

    // --- Reading Progress ---

    fun observeAllProgress(): Flow<Map<String, ReadingProgressRecord>> =
        queries.selectAllProgress().asFlow().mapToList(Dispatchers.IO).map { rows ->
            rows.associate { row -> row.book_id to row.toDomain() }
        }

    fun observeProgressForBook(bookId: String): Flow<ReadingProgressRecord?> =
        queries.selectProgressForBook(bookId).asFlow().mapToOneOrNull(Dispatchers.IO).map { it?.toDomain() }

    suspend fun getProgressForBook(bookId: String): ReadingProgressRecord? = withContext(Dispatchers.IO) {
        queries.selectProgressForBook(bookId).executeAsOneOrNull()?.toDomain()
    }

    suspend fun getAllProgress(): List<ReadingProgressRecord> = withContext(Dispatchers.IO) {
        queries.selectAllProgress().executeAsList().map { it.toDomain() }
    }

    suspend fun saveProgress(progress: ReadingProgressRecord) = withContext(Dispatchers.IO) {
        queries.upsertProgress(
            book_id = progress.bookId,
            chapter_index = progress.chapterIndex.toLong(),
            paragraph_index = progress.paragraphIndex.toLong(),
            sentence_index = progress.sentenceIndex.toLong(),
            char_offset = progress.charOffset.toLong(),
            page_number = progress.pageNumber.toLong(),
            progress_fraction = progress.progressFraction.toDouble(),
            playback_position_ms = progress.playbackPositionMs,
            reading_mode = progress.readingMode.name,
            updated_at = progress.updatedAt
        )
    }

    // --- Bookmarks & Notes ---

    fun observeBookmarksForBook(bookId: String): Flow<List<BookmarkRecord>> =
        queries.selectBookmarksForBook(bookId).asFlow().mapToList(Dispatchers.IO).map { it.map { r -> r.toDomain() } }

    suspend fun getAllBookmarks(): List<BookmarkRecord> = withContext(Dispatchers.IO) {
        queries.selectAllBookmarks().executeAsList().map { it.toDomain() }
    }

    suspend fun saveBookmark(bookmark: BookmarkRecord) = withContext(Dispatchers.IO) {
        queries.insertOrReplaceBookmark(
            id = bookmark.id,
            book_id = bookmark.bookId,
            chapter_index = bookmark.chapterIndex.toLong(),
            paragraph_index = bookmark.paragraphIndex.toLong(),
            sentence_index = bookmark.sentenceIndex.toLong(),
            label = bookmark.label,
            excerpt = bookmark.excerpt,
            created_at = bookmark.createdAt
        )
    }

    suspend fun deleteBookmark(bookmarkId: String) = withContext(Dispatchers.IO) {
        queries.deleteBookmarkById(bookmarkId)
    }

    fun observeNotesForBook(bookId: String): Flow<List<NoteRecord>> =
        queries.selectNotesForBook(bookId).asFlow().mapToList(Dispatchers.IO).map { it.map { r -> r.toDomain() } }

    suspend fun getAllNotes(): List<NoteRecord> = withContext(Dispatchers.IO) {
        queries.selectAllNotes().executeAsList().map { it.toDomain() }
    }

    suspend fun saveNote(note: NoteRecord) = withContext(Dispatchers.IO) {
        queries.insertOrReplaceNote(
            id = note.id,
            book_id = note.bookId,
            chapter_index = note.chapterIndex.toLong(),
            paragraph_index = note.paragraphIndex.toLong(),
            quote_text = note.quoteText,
            note_text = note.noteText,
            color_tag = note.colorTag,
            created_at = note.createdAt,
            updated_at = note.updatedAt
        )
    }

    suspend fun deleteNote(noteId: String) = withContext(Dispatchers.IO) {
        queries.deleteNoteById(noteId)
    }

    // --- Collections ---

    fun observeCollections(): Flow<List<CollectionRecord>> =
        queries.selectAllCollections().asFlow().mapToList(Dispatchers.IO).map { it.map { c -> c.toDomain() } }

    fun observeAllBookCollections(): Flow<List<BookCollectionLink>> =
        queries.selectAllBookCollections().asFlow().mapToList(Dispatchers.IO).map {
            it.map { link -> BookCollectionLink(link.book_id, link.collection_id, link.added_at) }
        }

    suspend fun getAllCollections(): List<CollectionRecord> = withContext(Dispatchers.IO) {
        queries.selectAllCollections().executeAsList().map { it.toDomain() }
    }

    suspend fun getAllBookCollections(): List<BookCollectionLink> = withContext(Dispatchers.IO) {
        queries.selectAllBookCollections().executeAsList().map {
            BookCollectionLink(it.book_id, it.collection_id, it.added_at)
        }
    }

    suspend fun saveCollection(collection: CollectionRecord) = withContext(Dispatchers.IO) {
        queries.insertOrReplaceCollection(
            id = collection.id,
            name = collection.name,
            description = collection.description,
            created_at = collection.createdAt
        )
    }

    suspend fun deleteCollection(collectionId: String) = withContext(Dispatchers.IO) {
        queries.deleteCollectionById(collectionId)
    }

    suspend fun addBookToCollection(bookId: String, collectionId: String, addedAt: Long) = withContext(Dispatchers.IO) {
        queries.addBookToCollection(book_id = bookId, collection_id = collectionId, added_at = addedAt)
    }

    suspend fun removeBookFromCollection(bookId: String, collectionId: String) = withContext(Dispatchers.IO) {
        queries.removeBookFromCollection(book_id = bookId, collection_id = collectionId)
    }

    // --- Voice Profiles & Model Registry ---

    fun observeVoiceProfiles(): Flow<List<VoiceProfileRecord>> =
        queries.selectAllVoiceProfiles().asFlow().mapToList(Dispatchers.IO).map { it.map { v -> v.toDomain() } }

    suspend fun getVoiceProfiles(): List<VoiceProfileRecord> = withContext(Dispatchers.IO) {
        queries.selectAllVoiceProfiles().executeAsList().map { it.toDomain() }
    }

    suspend fun getVoiceProfile(id: String): VoiceProfileRecord? = withContext(Dispatchers.IO) {
        queries.selectVoiceProfileById(id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun saveVoiceProfile(profile: VoiceProfileRecord) = withContext(Dispatchers.IO) {
        queries.upsertVoiceProfile(
            id = profile.id,
            display_name = profile.displayName,
            gender = profile.gender.name,
            english_model_id = profile.englishModelId,
            english_speaker_id = profile.englishSpeakerId.toLong(),
            hindi_model_id = profile.hindiModelId,
            hindi_speaker_id = profile.hindiSpeakerId.toLong(),
            speed = profile.speed.toDouble(),
            pitch = profile.pitch.toDouble(),
            updated_at = profile.updatedAt
        )
    }

    fun observeModels(): Flow<List<ModelRegistryRecord>> =
        queries.selectAllModels().asFlow().mapToList(Dispatchers.IO).map { it.map { m -> m.toDomain() } }

    suspend fun getAllModels(): List<ModelRegistryRecord> = withContext(Dispatchers.IO) {
        queries.selectAllModels().executeAsList().map { it.toDomain() }
    }

    suspend fun getModelById(id: String): ModelRegistryRecord? = withContext(Dispatchers.IO) {
        queries.selectModelById(id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun upsertModel(model: ModelRegistryRecord) = withContext(Dispatchers.IO) {
        queries.upsertModel(
            id = model.id,
            name = model.name,
            engine_type = model.engineType.name,
            language = model.language,
            gender = model.gender.name,
            speaker_name = model.speakerName,
            speaker_id = model.speakerId.toLong(),
            size_bytes = model.sizeBytes,
            sha256 = model.sha256,
            download_url = model.downloadUrl,
            license_id = model.licenseId,
            license_url = model.licenseUrl,
            install_status = model.installStatus.name,
            downloaded_bytes = model.downloadedBytes,
            install_dir = model.installDir,
            error_message = model.errorMessage,
            verified_at = model.verifiedAt,
            missing_dependencies = model.missingDependencies,
            active_stage_detail = model.activeStageDetail
        )
    }

    suspend fun updateModelStatus(
        modelId: String,
        status: ModelInstallStatus,
        downloadedBytes: Long,
        installDir: String?,
        errorMessage: String?,
        verifiedAt: Long?,
        missingDependencies: String? = null,
        activeStageDetail: String? = null
    ) = withContext(Dispatchers.IO) {
        queries.updateModelStatus(
            install_status = status.name,
            downloaded_bytes = downloadedBytes,
            install_dir = installDir,
            error_message = errorMessage,
            verified_at = verifiedAt,
            missing_dependencies = missingDependencies,
            active_stage_detail = activeStageDetail,
            id = modelId
        )
    }

    // --- Book Voice Preference ---

    fun observeAllBookVoicePreferences(): Flow<Map<String, BookVoicePreferenceRecord>> =
        queries.selectAllBookVoicePreferences().asFlow().mapToList(Dispatchers.IO).map { list ->
            list.associate { row ->
                row.book_id to BookVoicePreferenceRecord(
                    bookId = row.book_id,
                    modelId = row.model_id,
                    speakerId = row.speaker_id.toInt(),
                    language = row.language,
                    updatedAt = row.updated_at
                )
            }
        }

    suspend fun getBookVoicePreference(bookId: String): BookVoicePreferenceRecord? = withContext(Dispatchers.IO) {
        queries.selectBookVoicePreference(bookId).executeAsOneOrNull()?.let { row ->
            BookVoicePreferenceRecord(
                bookId = row.book_id,
                modelId = row.model_id,
                speakerId = row.speaker_id.toInt(),
                language = row.language,
                updatedAt = row.updated_at
            )
        }
    }

    suspend fun saveBookVoicePreference(pref: BookVoicePreferenceRecord) = withContext(Dispatchers.IO) {
        queries.upsertBookVoicePreference(
            book_id = pref.bookId,
            model_id = pref.modelId,
            speaker_id = pref.speakerId.toLong(),
            language = pref.language,
            updated_at = pref.updatedAt
        )
    }

    suspend fun deleteBookVoicePreference(bookId: String) = withContext(Dispatchers.IO) {
        queries.deleteBookVoicePreference(bookId)
    }

    // --- Reading Settings ---

    fun observeSettings(): Flow<ReadingSettingsRecord> =
        queries.selectReadingSettings().asFlow().mapToOneOrNull(Dispatchers.IO).map {
            it?.toDomain() ?: ReadingSettingsRecord()
        }

    suspend fun getSettings(): ReadingSettingsRecord = withContext(Dispatchers.IO) {
        queries.selectReadingSettings().executeAsOneOrNull()?.toDomain() ?: ReadingSettingsRecord()
    }

    suspend fun saveSettings(settings: ReadingSettingsRecord) = withContext(Dispatchers.IO) {
        queries.upsertReadingSettings(
            id = settings.id,
            theme_mode = settings.themeMode.name,
            reading_mode = settings.readingMode.name,
            aspect_ratio_preset = settings.aspectRatioPreset.name,
            two_page_desktop = if (settings.twoPageDesktop) 1L else 0L,
            font_family = settings.fontFamily.name,
            font_size_sp = settings.fontSizeSp.toDouble(),
            font_weight = settings.fontWeight.toLong(),
            line_height_multiplier = settings.lineHeightMultiplier.toDouble(),
            paragraph_spacing_dp = settings.paragraphSpacingDp.toDouble(),
            letter_spacing_sp = settings.letterSpacingSp.toDouble(),
            text_alignment = settings.textAlignment.name,
            first_line_indent_dp = settings.firstLineIndentDp.toDouble(),
            reader_bg_color = settings.readerBgColor,
            reader_text_color = settings.readerTextColor,
            reading_width_dp = settings.readingWidthDp.toLong(),
            horizontal_margin_dp = settings.horizontalMarginDp.toLong(),
            vertical_margin_dp = settings.verticalMarginDp.toLong(),
            keep_screen_awake = if (settings.keepScreenAwake) 1L else 0L,
            auto_scroll_enabled = if (settings.autoScrollEnabled) 1L else 0L,
            auto_scroll_speed = settings.autoScrollSpeed.toDouble(),
            fullscreen_mode = if (settings.fullscreenMode) 1L else 0L,
            library_view_mode = settings.libraryViewMode.name,
            default_narrator_id = settings.defaultNarratorId,
            default_language = settings.defaultLanguage,
            default_speech_speed = settings.defaultSpeechSpeed.toDouble(),
            sleep_timer_default_minutes = settings.sleepTimerDefaultMinutes.toLong(),
            auto_next_chapter = if (settings.autoNextChapter) 1L else 0L,
            tts_threads = settings.ttsThreads.toLong(),
            unload_unused_models = if (settings.unloadUnusedModels) 1L else 0L,
            max_audio_cache_mb = settings.maxAudioCacheMb.toLong(),
            custom_model_dir = settings.customModelDir,
            updated_at = settings.updatedAt,
            reader_accent_color = settings.readerAccentColor,
            sentence_centering = if (settings.sentenceCentering) 1L else 0L,
            simple_controls = if (settings.simpleControls) 1L else 0L,
            media_style_notification = if (settings.mediaStyleNotification) 1L else 0L,
            custom_font_path = settings.customFontPath,
            bold_reading_mode = if (settings.boldReadingMode) 1L else 0L,
            hyphenation_enabled = if (settings.hyphenationEnabled) 1L else 0L,
            preserve_original_styles = if (settings.preserveOriginalStyles) 1L else 0L,
            preload_next_sentence = if (settings.preloadNextSentence) 1L else 0L,
            preload_next_paragraph = if (settings.preloadNextParagraph) 1L else 0L,
            upcoming_paragraph_count = settings.upcomingParagraphCount.toLong(),
            low_memory_mode = if (settings.lowMemoryMode) 1L else 0L,
            background_synthesis_enabled = if (settings.backgroundSynthesisEnabled) 1L else 0L,
            model_download_concurrency = settings.modelDownloadConcurrency.toLong(),
            show_experimental_models = if (settings.showExperimentalModels) 1L else 0L,
            auto_check_updates = if (settings.autoCheckUpdates) 1L else 0L,
            update_channel = settings.updateChannel,
            dismissed_update_version = settings.dismissedUpdateVersion,
            last_update_check_ms = settings.lastUpdateCheckMs
        )
    }

    // --- Speech Settings ---

    fun observeSpeechSettings(): Flow<SpeechSettingsRecord> =
        queries.selectSpeechSettings().asFlow().mapToOneOrNull(Dispatchers.IO).map {
            it?.toDomain() ?: SpeechSettingsRecord()
        }

    suspend fun getSpeechSettings(): SpeechSettingsRecord = withContext(Dispatchers.IO) {
        queries.selectSpeechSettings().executeAsOneOrNull()?.toDomain() ?: SpeechSettingsRecord()
    }

    suspend fun saveSpeechSettings(s: SpeechSettingsRecord) = withContext(Dispatchers.IO) {
        queries.upsertSpeechSettings(
            id = s.id,
            speak_immediately = if (s.speakImmediately) 1L else 0L,
            start_html_from_first_heading = if (s.startHtmlFromFirstHeading) 1L else 0L,
            start_from_first_visible_if_outside = if (s.startFromFirstVisibleIfOutside) 1L else 0L,
            highlight_spoken_words = if (s.highlightSpokenWords) 1L else 0L,
            highlight_next_sentence_immediately = if (s.highlightNextSentenceImmediately) 1L else 0L,
            pause_when_screen_turns_on = if (s.pauseWhenScreenTurnsOn) 1L else 0L,
            shake_gesture_toggle = if (s.shakeGestureToggle) 1L else 0L,
            continue_on_back_pressed = if (s.continueOnBackPressed) 1L else 0L,
            keep_screen_awake_during_playback = if (s.keepScreenAwakeDuringPlayback) 1L else 0L,
            auto_scroll_active_sentence = if (s.autoScrollActiveSentence) 1L else 0L,
            controls_auto_hide_seconds = s.controlsAutoHideSeconds.toLong(),
            floating_controls_enabled = if (s.floatingControlsEnabled) 1L else 0L,
            speech_speed = s.speechSpeed.toDouble(),
            speech_pitch = s.speechPitch.toDouble(),
            read_footnotes = if (s.readFootnotes) 1L else 0L,
            skip_footnote_numbers = if (s.skipFootnoteNumbers) 1L else 0L,
            hide_voice_change_instructions = if (s.hideVoiceChangeInstructions) 1L else 0L,
            read_pronunciation_instructions = if (s.readPronunciationInstructions) 1L else 0L,
            read_chapter_headings = if (s.readChapterHeadings) 1L else 0L,
            read_lists_and_quotes = if (s.readListsAndQuotes) 1L else 0L,
            ignore_unwanted_html = if (s.ignoreUnwantedHtml) 1L else 0L,
            ignore_nav_and_ads = if (s.ignoreNavAndAds) 1L else 0L,
            normalize_text_rules = if (s.normalizeTextRules) 1L else 0L,
            custom_reading_rules_json = s.customReadingRulesJson,
            interruption_delay_ms = s.interruptionDelayMs.toLong(),
            pause_for_nav_and_alerts = if (s.pauseForNavAndAlerts) 1L else 0L,
            sentence_pause_ms = s.sentencePauseMs.toLong(),
            paragraph_pause_ms = s.paragraphPauseMs.toLong(),
            chapter_pause_ms = s.chapterPauseMs.toLong(),
            notification_volume_duck_percent = s.notificationVolumeDuckPercent.toLong(),
            chapter_transition_chime = if (s.chapterTransitionChime) 1L else 0L,
            announce_chapter_titles = if (s.announceChapterTitles) 1L else 0L,
            audio_ducking_enabled = if (s.audioDuckingEnabled) 1L else 0L,
            resume_after_interruption = if (s.resumeAfterInterruption) 1L else 0L,
            start_on_headset_connect = if (s.startOnHeadsetConnect) 1L else 0L,
            stop_on_headset_disconnect = if (s.stopOnHeadsetDisconnect) 1L else 0L,
            wired_headset_buttons = if (s.wiredHeadsetButtons) 1L else 0L,
            bluetooth_headset_buttons = if (s.bluetoothHeadsetButtons) 1L else 0L,
            skip_sentence_count = s.skipSentenceCount.toLong(),
            play_pause_behavior = s.playPauseBehavior.name,
            reverse_prev_next = if (s.reversePrevNext) 1L else 0L,
            headset_bookmark_action = if (s.headsetBookmarkAction) 1L else 0L,
            remember_speed_and_pitch = if (s.rememberSpeedAndPitch) 1L else 0L,
            settings_scope = s.settingsScope.name,
            audio_output_stream = s.audioOutputStream.name,
            music_ducking = if (s.musicDucking) 1L else 0L,
            background_music_behavior = s.backgroundMusicBehavior.name,
            notification_volume_percent = s.notificationVolumePercent.toLong(),
            audio_focus_enabled = if (s.audioFocusEnabled) 1L else 0L,
            preferred_output_device = s.preferredOutputDevice,
            playback_panel_mode = s.playbackPanelMode.name,
            playback_volume = s.playbackVolume.toDouble(),
            updated_at = s.updatedAt,
            highlight_sentence_enabled = if (s.highlightSentenceEnabled) 1L else 0L,
            highlight_next_sentence_in_advance = if (s.highlightNextSentenceInAdvance) 1L else 0L,
            sentence_highlight_color = s.sentenceHighlightColor,
            word_highlight_color = s.wordHighlightColor,
            sentence_highlight_opacity = s.sentenceHighlightOpacity.toDouble(),
            word_highlight_opacity = s.wordHighlightOpacity.toDouble(),
            highlight_corner_radius_dp = s.highlightCornerRadiusDp.toDouble(),
            highlight_text_contrast = s.highlightTextContrast.toDouble(),
            highlight_animation_enabled = if (s.highlightAnimationEnabled) 1L else 0L,
            continuous_narration_mode = if (s.continuousNarrationMode) 1L else 0L,
            speech_provider = s.speechProvider.name,
            system_tts_engine_package = s.systemTtsEnginePackage,
            system_tts_voice_id = s.systemTtsVoiceId,
            system_tts_voice_name = s.systemTtsVoiceName,
            system_tts_locale = s.systemTtsLocale
        )
    }

    // --- Repeat & Sleep Timer ---

    fun observeRepeatConfiguration(): Flow<RepeatConfigurationRecord> =
        queries.selectRepeatConfiguration().asFlow().mapToOneOrNull(Dispatchers.IO).map {
            it?.toDomain() ?: RepeatConfigurationRecord()
        }

    suspend fun getRepeatConfiguration(): RepeatConfigurationRecord = withContext(Dispatchers.IO) {
        queries.selectRepeatConfiguration().executeAsOneOrNull()?.toDomain() ?: RepeatConfigurationRecord()
    }

    suspend fun saveRepeatConfiguration(r: RepeatConfigurationRecord) = withContext(Dispatchers.IO) {
        queries.upsertRepeatConfiguration(
            id = r.id,
            repeat_mode = r.repeatMode.name,
            shuffle_playlist = if (r.shufflePlaylist) 1L else 0L,
            repeat_each_sentence = if (r.repeatEachSentence) 1L else 0L,
            sentence_repeat_count = r.sentenceRepeatCount.toLong(),
            repeat_each_paragraph = if (r.repeatEachParagraph) 1L else 0L,
            paragraph_repeat_count = r.paragraphRepeatCount.toLong(),
            document_repeat_count = r.documentRepeatCount.toLong(),
            updated_at = r.updatedAt
        )
    }

    fun observeSleepTimerConfiguration(): Flow<SleepTimerConfigurationRecord> =
        queries.selectSleepTimerConfiguration().asFlow().mapToOneOrNull(Dispatchers.IO).map {
            it?.toDomain() ?: SleepTimerConfigurationRecord()
        }

    suspend fun getSleepTimerConfiguration(): SleepTimerConfigurationRecord = withContext(Dispatchers.IO) {
        queries.selectSleepTimerConfiguration().executeAsOneOrNull()?.toDomain() ?: SleepTimerConfigurationRecord()
    }

    suspend fun saveSleepTimerConfiguration(c: SleepTimerConfigurationRecord) = withContext(Dispatchers.IO) {
        queries.upsertSleepTimerConfiguration(
            id = c.id,
            enabled = if (c.enabled) 1L else 0L,
            duration_minutes = c.durationMinutes.toLong(),
            fade_out_enabled = if (c.fadeOutEnabled) 1L else 0L,
            pause_at_chapter_end = if (c.pauseAtChapterEnd) 1L else 0L,
            updated_at = c.updatedAt
        )
    }

    // --- Voice Configurations & Favorites ---

    fun observeVoiceConfigurations(): Flow<List<VoiceConfigurationRecord>> =
        queries.selectAllVoiceConfigurations().asFlow().mapToList(Dispatchers.IO).map { it.map { v -> v.toDomain() } }

    suspend fun getAllVoiceConfigurations(): List<VoiceConfigurationRecord> = withContext(Dispatchers.IO) {
        queries.selectAllVoiceConfigurations().executeAsList().map { it.toDomain() }
    }

    suspend fun getVoiceConfiguration(id: String): VoiceConfigurationRecord? = withContext(Dispatchers.IO) {
        queries.selectVoiceConfigurationById(id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun saveVoiceConfiguration(c: VoiceConfigurationRecord) = withContext(Dispatchers.IO) {
        queries.upsertVoiceConfiguration(
            id = c.id,
            language = c.language,
            model_id = c.modelId,
            speaker_id = c.speakerId.toLong(),
            speed = c.speed.toDouble(),
            pitch = c.pitch.toDouble(),
            volume = c.volume.toDouble(),
            is_default_for_language = if (c.isDefaultForLanguage) 1L else 0L,
            updated_at = c.updatedAt
        )
    }

    fun observeVoiceFavorites(): Flow<List<VoiceFavoriteRecord>> =
        queries.selectAllVoiceFavorites().asFlow().mapToList(Dispatchers.IO).map { it.map { f -> f.toDomain() } }

    suspend fun getAllVoiceFavorites(): List<VoiceFavoriteRecord> = withContext(Dispatchers.IO) {
        queries.selectAllVoiceFavorites().executeAsList().map { it.toDomain() }
    }

    suspend fun saveVoiceFavorite(fav: VoiceFavoriteRecord) = withContext(Dispatchers.IO) {
        queries.insertOrReplaceVoiceFavorite(
            id = fav.id,
            model_id = fav.modelId,
            speaker_id = fav.speakerId.toLong(),
            language = fav.language,
            display_name = fav.displayName,
            notes = fav.notes,
            created_at = fav.createdAt
        )
    }

    suspend fun deleteVoiceFavorite(id: String) = withContext(Dispatchers.IO) {
        queries.deleteVoiceFavoriteById(id)
    }

    // --- Pronunciation Dictionaries & Entries ---

    fun observePronunciationDictionaries(): Flow<List<PronunciationDictionaryRecord>> =
        queries.selectAllPronunciationDictionaries().asFlow().mapToList(Dispatchers.IO).map { it.map { d -> d.toDomain() } }

    suspend fun getAllPronunciationDictionaries(): List<PronunciationDictionaryRecord> = withContext(Dispatchers.IO) {
        queries.selectAllPronunciationDictionaries().executeAsList().map { it.toDomain() }
    }

    suspend fun savePronunciationDictionary(dict: PronunciationDictionaryRecord) = withContext(Dispatchers.IO) {
        queries.upsertPronunciationDictionary(
            id = dict.id,
            name = dict.name,
            description = dict.description,
            scope = dict.scope.name,
            book_id = dict.bookId,
            is_enabled = if (dict.isEnabled) 1L else 0L,
            created_at = dict.createdAt,
            updated_at = dict.updatedAt
        )
    }

    suspend fun deletePronunciationDictionary(id: String) = withContext(Dispatchers.IO) {
        queries.deletePronunciationDictionaryById(id)
    }

    fun observeAllPronunciationEntries(): Flow<List<PronunciationEntryRecord>> =
        queries.selectAllPronunciationEntries().asFlow().mapToList(Dispatchers.IO).map { it.map { e -> e.toDomain() } }

    suspend fun getAllPronunciationEntries(): List<PronunciationEntryRecord> = withContext(Dispatchers.IO) {
        queries.selectAllPronunciationEntries().executeAsList().map { it.toDomain() }
    }

    suspend fun savePronunciationEntry(entry: PronunciationEntryRecord) = withContext(Dispatchers.IO) {
        queries.upsertPronunciationEntry(
            id = entry.id,
            dictionary_id = entry.dictionaryId,
            original_text = entry.originalText,
            spoken_pronunciation = entry.spokenPronunciation,
            language = entry.language,
            preferred_voice_id = entry.preferredVoiceId,
            scope = entry.scope.name,
            book_id = entry.bookId,
            match_mode = entry.matchMode.name,
            case_sensitive = if (entry.caseSensitive) 1L else 0L,
            priority = entry.priority.toLong(),
            is_enabled = if (entry.isEnabled) 1L else 0L,
            created_at = entry.createdAt,
            updated_at = entry.updatedAt
        )
    }

    suspend fun deletePronunciationEntry(id: String) = withContext(Dispatchers.IO) {
        queries.deletePronunciationEntryById(id)
    }

    // --- Editor Documents, Chapters & Drafts ---

    fun observeEditorDocuments(): Flow<List<EditorDocumentRecord>> =
        queries.selectAllEditorDocuments().asFlow().mapToList(Dispatchers.IO).map { it.map { d -> d.toDomain() } }

    suspend fun getAllEditorDocuments(): List<EditorDocumentRecord> = withContext(Dispatchers.IO) {
        queries.selectAllEditorDocuments().executeAsList().map { it.toDomain() }
    }

    suspend fun getEditorDocumentById(id: String): EditorDocumentRecord? = withContext(Dispatchers.IO) {
        queries.selectEditorDocumentById(id).executeAsOneOrNull()?.toDomain()
    }

    suspend fun getEditorChapters(documentId: String): List<EditorChapterRecord> = withContext(Dispatchers.IO) {
        queries.selectEditorChaptersForDocument(documentId).executeAsList().map { it.toDomain() }
    }

    suspend fun getAllEditorChapters(): List<EditorChapterRecord> = withContext(Dispatchers.IO) {
        queries.selectAllEditorChapters().executeAsList().map { it.toDomain() }
    }

    suspend fun saveEditorDocumentWithChapters(
        doc: EditorDocumentRecord,
        chapters: List<EditorChapterRecord>
    ) = withContext(Dispatchers.IO) {
        db.transaction {
            queries.upsertEditorDocument(
                id = doc.id,
                title = doc.title,
                author = doc.author,
                language = doc.language,
                library_book_id = doc.libraryBookId,
                active_chapter_id = doc.activeChapterId,
                created_at = doc.createdAt,
                updated_at = doc.updatedAt
            )
            queries.deleteEditorChaptersForDocument(doc.id)
            chapters.forEach { ch ->
                queries.upsertEditorChapter(
                    id = ch.id,
                    document_id = doc.id,
                    chapter_index = ch.chapterIndex.toLong(),
                    title = ch.title,
                    content_markdown = ch.contentMarkdown,
                    word_count = ch.wordCount.toLong(),
                    char_count = ch.charCount.toLong(),
                    updated_at = ch.updatedAt
                )
            }
        }
    }

    suspend fun deleteEditorDocument(documentId: String) = withContext(Dispatchers.IO) {
        queries.deleteEditorDocumentById(documentId)
    }

    suspend fun getLatestDraftForDocument(documentId: String): TextDraftRecord? = withContext(Dispatchers.IO) {
        queries.selectLatestDraftForDocument(documentId).executeAsOneOrNull()?.toDomain()
    }

    suspend fun getAllTextDrafts(): List<TextDraftRecord> = withContext(Dispatchers.IO) {
        queries.selectAllTextDrafts().executeAsList().map { it.toDomain() }
    }

    suspend fun saveTextDraft(draft: TextDraftRecord) = withContext(Dispatchers.IO) {
        queries.upsertTextDraft(
            id = draft.id,
            document_id = draft.documentId,
            title = draft.title,
            author = draft.author,
            snapshot_json = draft.snapshotJson,
            cursor_chapter_index = draft.cursorChapterIndex.toLong(),
            cursor_offset = draft.cursorOffset.toLong(),
            is_auto_save = if (draft.isAutoSave) 1L else 0L,
            saved_at = draft.savedAt
        )
    }

    suspend fun deleteDraftsForDocument(documentId: String) = withContext(Dispatchers.IO) {
        queries.deleteDraftsForDocument(documentId)
    }

    // --- Playback History ---

    fun observeRecentPlaybackHistory(limit: Int = 20): Flow<List<PlaybackHistoryRecord>> =
        queries.selectRecentPlaybackHistory(limit.toLong()).asFlow().mapToList(Dispatchers.IO).map {
            it.map { h -> h.toDomain() }
        }

    suspend fun recordPlaybackHistory(entry: PlaybackHistoryRecord) = withContext(Dispatchers.IO) {
        queries.insertPlaybackHistory(
            id = entry.id,
            book_id = entry.bookId,
            chapter_index = entry.chapterIndex.toLong(),
            paragraph_index = entry.paragraphIndex.toLong(),
            sentence_index = entry.sentenceIndex.toLong(),
            narrator_id = entry.narratorId,
            language = entry.language,
            duration_ms = entry.durationMs,
            played_at = entry.playedAt
        )
    }

    // --- Row mappers ---

    private fun Book.toDomain() = BookRecord(
        id = id,
        contentHash = content_hash,
        title = title,
        author = author,
        language = language,
        format = enumValueOrDefault(format, BookFormat.TXT),
        sourceUri = source_uri,
        localCopyPath = local_copy_path,
        coverPath = cover_path,
        totalChapters = total_chapters.toInt(),
        totalParagraphs = total_paragraphs.toInt(),
        totalWords = total_words.toInt(),
        readingTimeSeconds = reading_time_seconds,
        addedAt = added_at,
        lastOpenedAt = last_opened_at,
        isFavorite = is_favorite != 0L,
        isMissingSource = is_missing_source != 0L
    )

    private fun Chapter.toDomain() = ChapterRecord(
        id = id,
        bookId = book_id,
        chapterIndex = chapter_index.toInt(),
        title = title,
        sourceRef = source_ref,
        paragraphCount = paragraph_count.toInt(),
        wordCount = word_count.toInt(),
        isLoaded = is_loaded != 0L
    )

    private fun Paragraph.toDomain() = ParagraphRecord(
        id = id,
        bookId = book_id,
        chapterId = chapter_id,
        paragraphIndex = paragraph_index.toInt(),
        globalIndex = global_index.toInt(),
        kind = enumValueOrDefault(kind, ParagraphKind.BODY),
        text = text,
        pageNumber = page_number?.toInt()
    )

    private fun ReadingProgress.toDomain() = ReadingProgressRecord(
        bookId = book_id,
        chapterIndex = chapter_index.toInt(),
        paragraphIndex = paragraph_index.toInt(),
        sentenceIndex = sentence_index.toInt(),
        charOffset = char_offset.toInt(),
        pageNumber = page_number.toInt(),
        progressFraction = progress_fraction.toFloat(),
        playbackPositionMs = playback_position_ms,
        readingMode = enumValueOrDefault(reading_mode, ReadingMode.CONTINUOUS),
        updatedAt = updated_at
    )

    private fun Bookmark.toDomain() = BookmarkRecord(
        id = id,
        bookId = book_id,
        chapterIndex = chapter_index.toInt(),
        paragraphIndex = paragraph_index.toInt(),
        sentenceIndex = sentence_index.toInt(),
        label = label,
        excerpt = excerpt,
        createdAt = created_at
    )

    private fun Note.toDomain() = NoteRecord(
        id = id,
        bookId = book_id,
        chapterIndex = chapter_index.toInt(),
        paragraphIndex = paragraph_index.toInt(),
        quoteText = quote_text,
        noteText = note_text,
        colorTag = color_tag,
        createdAt = created_at,
        updatedAt = updated_at
    )

    private fun Collection.toDomain() = CollectionRecord(
        id = id,
        name = name,
        description = description,
        createdAt = created_at
    )

    private fun VoiceProfile.toDomain() = VoiceProfileRecord(
        id = id,
        displayName = display_name,
        gender = enumValueOrDefault(gender, VoiceGender.FEMALE),
        englishModelId = english_model_id,
        englishSpeakerId = english_speaker_id.toInt(),
        hindiModelId = hindi_model_id,
        hindiSpeakerId = hindi_speaker_id.toInt(),
        speed = speed.toFloat(),
        pitch = pitch.toFloat(),
        updatedAt = updated_at
    )

    private fun ModelRegistry.toDomain() = ModelRegistryRecord(
        id = id,
        name = name,
        engineType = enumValueOrDefault(engine_type, ModelEngineType.VITS_PIPER),
        language = language,
        gender = enumValueOrDefault(gender, VoiceGender.FEMALE),
        speakerName = speaker_name,
        speakerId = speaker_id.toInt(),
        sizeBytes = size_bytes,
        sha256 = sha256,
        downloadUrl = download_url,
        licenseId = license_id,
        licenseUrl = license_url,
        installStatus = enumValueOrDefault(install_status, ModelInstallStatus.NOT_INSTALLED),
        downloadedBytes = downloaded_bytes,
        installDir = install_dir,
        errorMessage = error_message,
        verifiedAt = verified_at,
        missingDependencies = missing_dependencies,
        activeStageDetail = active_stage_detail
    )

    private fun ReadingSettings.toDomain() = ReadingSettingsRecord(
        id = id,
        themeMode = enumValueOrDefault(theme_mode, ThemeMode.DARK),
        readingMode = enumValueOrDefault(reading_mode, ReadingMode.CONTINUOUS),
        aspectRatioPreset = enumValueOrDefault(aspect_ratio_preset, AspectRatioPreset.CUSTOM),
        twoPageDesktop = two_page_desktop != 0L,
        fontFamily = enumValueOrDefault(font_family, FontFamilyChoice.SERIF),
        fontSizeSp = font_size_sp.toFloat(),
        fontWeight = font_weight.toInt(),
        lineHeightMultiplier = line_height_multiplier.toFloat(),
        paragraphSpacingDp = paragraph_spacing_dp.toFloat(),
        letterSpacingSp = letter_spacing_sp.toFloat(),
        textAlignment = enumValueOrDefault(text_alignment, TextAlignChoice.START),
        firstLineIndentDp = first_line_indent_dp.toFloat(),
        readerBgColor = reader_bg_color,
        readerTextColor = reader_text_color,
        readingWidthDp = reading_width_dp.toInt(),
        horizontalMarginDp = horizontal_margin_dp.toInt(),
        verticalMarginDp = vertical_margin_dp.toInt(),
        keepScreenAwake = keep_screen_awake != 0L,
        autoScrollEnabled = auto_scroll_enabled != 0L,
        autoScrollSpeed = auto_scroll_speed.toFloat(),
        fullscreenMode = fullscreen_mode != 0L,
        libraryViewMode = enumValueOrDefault(library_view_mode, LibraryViewMode.GRID),
        defaultNarratorId = default_narrator_id,
        defaultLanguage = default_language,
        defaultSpeechSpeed = default_speech_speed.toFloat(),
        sleepTimerDefaultMinutes = sleep_timer_default_minutes.toInt(),
        autoNextChapter = auto_next_chapter != 0L,
        ttsThreads = tts_threads.toInt(),
        unloadUnusedModels = unload_unused_models != 0L,
        maxAudioCacheMb = max_audio_cache_mb.toInt(),
        customModelDir = custom_model_dir,
        updatedAt = updated_at,
        readerAccentColor = reader_accent_color,
        sentenceCentering = sentence_centering != 0L,
        simpleControls = simple_controls != 0L,
        mediaStyleNotification = media_style_notification != 0L,
        customFontPath = custom_font_path,
        boldReadingMode = bold_reading_mode != 0L,
        hyphenationEnabled = hyphenation_enabled != 0L,
        preserveOriginalStyles = preserve_original_styles != 0L,
        preloadNextSentence = preload_next_sentence != 0L,
        preloadNextParagraph = preload_next_paragraph != 0L,
        upcomingParagraphCount = upcoming_paragraph_count.toInt(),
        lowMemoryMode = low_memory_mode != 0L,
        backgroundSynthesisEnabled = background_synthesis_enabled != 0L,
        modelDownloadConcurrency = model_download_concurrency.toInt(),
        showExperimentalModels = show_experimental_models != 0L,
        autoCheckUpdates = auto_check_updates != 0L,
        updateChannel = update_channel,
        dismissedUpdateVersion = dismissed_update_version,
        lastUpdateCheckMs = last_update_check_ms
    )

    private fun SpeechSettings.toDomain() = SpeechSettingsRecord(
        id = id,
        speakImmediately = speak_immediately != 0L,
        startHtmlFromFirstHeading = start_html_from_first_heading != 0L,
        startFromFirstVisibleIfOutside = start_from_first_visible_if_outside != 0L,
        highlightSpokenWords = highlight_spoken_words != 0L,
        highlightNextSentenceImmediately = highlight_next_sentence_immediately != 0L,
        pauseWhenScreenTurnsOn = pause_when_screen_turns_on != 0L,
        shakeGestureToggle = shake_gesture_toggle != 0L,
        continueOnBackPressed = continue_on_back_pressed != 0L,
        keepScreenAwakeDuringPlayback = keep_screen_awake_during_playback != 0L,
        autoScrollActiveSentence = auto_scroll_active_sentence != 0L,
        controlsAutoHideSeconds = controls_auto_hide_seconds.toInt(),
        floatingControlsEnabled = floating_controls_enabled != 0L,
        speechSpeed = speech_speed.toFloat(),
        speechPitch = speech_pitch.toFloat(),
        readFootnotes = read_footnotes != 0L,
        skipFootnoteNumbers = skip_footnote_numbers != 0L,
        hideVoiceChangeInstructions = hide_voice_change_instructions != 0L,
        readPronunciationInstructions = read_pronunciation_instructions != 0L,
        readChapterHeadings = read_chapter_headings != 0L,
        readListsAndQuotes = read_lists_and_quotes != 0L,
        ignoreUnwantedHtml = ignore_unwanted_html != 0L,
        ignoreNavAndAds = ignore_nav_and_ads != 0L,
        normalizeTextRules = normalize_text_rules != 0L,
        customReadingRulesJson = custom_reading_rules_json,
        interruptionDelayMs = interruption_delay_ms.toInt(),
        pauseForNavAndAlerts = pause_for_nav_and_alerts != 0L,
        sentencePauseMs = sentence_pause_ms.toInt(),
        paragraphPauseMs = paragraph_pause_ms.toInt(),
        chapterPauseMs = chapter_pause_ms.toInt(),
        notificationVolumeDuckPercent = notification_volume_duck_percent.toInt(),
        chapterTransitionChime = chapter_transition_chime != 0L,
        announceChapterTitles = announce_chapter_titles != 0L,
        audioDuckingEnabled = audio_ducking_enabled != 0L,
        resumeAfterInterruption = resume_after_interruption != 0L,
        startOnHeadsetConnect = start_on_headset_connect != 0L,
        stopOnHeadsetDisconnect = stop_on_headset_disconnect != 0L,
        wiredHeadsetButtons = wired_headset_buttons != 0L,
        bluetoothHeadsetButtons = bluetooth_headset_buttons != 0L,
        skipSentenceCount = skip_sentence_count.toInt(),
        playPauseBehavior = enumValueOrDefault(play_pause_behavior, PlayPauseBehavior.TOGGLE),
        reversePrevNext = reverse_prev_next != 0L,
        headsetBookmarkAction = headset_bookmark_action != 0L,
        rememberSpeedAndPitch = remember_speed_and_pitch != 0L,
        settingsScope = enumValueOrDefault(settings_scope, SettingsScope.PER_VOICE),
        audioOutputStream = enumValueOrDefault(audio_output_stream, AudioOutputStreamMode.MEDIA),
        musicDucking = music_ducking != 0L,
        backgroundMusicBehavior = enumValueOrDefault(background_music_behavior, BackgroundMusicBehavior.PAUSE_OTHERS),
        notificationVolumePercent = notification_volume_percent.toInt(),
        audioFocusEnabled = audio_focus_enabled != 0L,
        preferredOutputDevice = preferred_output_device,
        playbackPanelMode = enumValueOrDefault(playback_panel_mode, PlaybackPanelMode.DOCKED),
        playbackVolume = playback_volume.toFloat(),
        updatedAt = updated_at,
        highlightSentenceEnabled = highlight_sentence_enabled != 0L,
        highlightNextSentenceInAdvance = highlight_next_sentence_in_advance != 0L,
        sentenceHighlightColor = sentence_highlight_color,
        wordHighlightColor = word_highlight_color,
        sentenceHighlightOpacity = sentence_highlight_opacity.toFloat(),
        wordHighlightOpacity = word_highlight_opacity.toFloat(),
        highlightCornerRadiusDp = highlight_corner_radius_dp.toFloat(),
        highlightTextContrast = highlight_text_contrast.toFloat(),
        highlightAnimationEnabled = highlight_animation_enabled != 0L,
        continuousNarrationMode = continuous_narration_mode != 0L,
        speechProvider = enumValueOrDefault(speech_provider, SpeechProvider.SHERPA_ONNX),
        systemTtsEnginePackage = system_tts_engine_package,
        systemTtsVoiceId = system_tts_voice_id,
        systemTtsVoiceName = system_tts_voice_name,
        systemTtsLocale = system_tts_locale
    )

    private fun RepeatConfiguration.toDomain() = RepeatConfigurationRecord(
        id = id,
        repeatMode = enumValueOrDefault(repeat_mode, RepeatMode.DISABLED),
        shufflePlaylist = shuffle_playlist != 0L,
        repeatEachSentence = repeat_each_sentence != 0L,
        sentenceRepeatCount = sentence_repeat_count.toInt(),
        repeatEachParagraph = repeat_each_paragraph != 0L,
        paragraphRepeatCount = paragraph_repeat_count.toInt(),
        documentRepeatCount = document_repeat_count.toInt(),
        updatedAt = updated_at
    )

    private fun SleepTimerConfiguration.toDomain() = SleepTimerConfigurationRecord(
        id = id,
        enabled = enabled != 0L,
        durationMinutes = duration_minutes.toInt(),
        fadeOutEnabled = fade_out_enabled != 0L,
        pauseAtChapterEnd = pause_at_chapter_end != 0L,
        updatedAt = updated_at
    )

    private fun VoiceConfiguration.toDomain() = VoiceConfigurationRecord(
        id = id,
        language = language,
        modelId = model_id,
        speakerId = speaker_id.toInt(),
        speed = speed.toFloat(),
        pitch = pitch.toFloat(),
        volume = volume.toFloat(),
        isDefaultForLanguage = is_default_for_language != 0L,
        updatedAt = updated_at
    )

    private fun VoiceFavorites.toDomain() = VoiceFavoriteRecord(
        id = id,
        modelId = model_id,
        speakerId = speaker_id.toInt(),
        language = language,
        displayName = display_name,
        notes = notes,
        createdAt = created_at
    )

    private fun PronunciationDictionary.toDomain() = PronunciationDictionaryRecord(
        id = id,
        name = name,
        description = description,
        scope = enumValueOrDefault(scope, PronunciationScope.GLOBAL),
        bookId = book_id,
        isEnabled = is_enabled != 0L,
        createdAt = created_at,
        updatedAt = updated_at
    )

    private fun PronunciationEntry.toDomain() = PronunciationEntryRecord(
        id = id,
        dictionaryId = dictionary_id,
        originalText = original_text,
        spokenPronunciation = spoken_pronunciation,
        language = language,
        preferredVoiceId = preferred_voice_id,
        scope = enumValueOrDefault(scope, PronunciationScope.GLOBAL),
        bookId = book_id,
        matchMode = enumValueOrDefault(match_mode, PronunciationMatchMode.WHOLE_WORD),
        caseSensitive = case_sensitive != 0L,
        priority = priority.toInt(),
        isEnabled = is_enabled != 0L,
        createdAt = created_at,
        updatedAt = updated_at
    )

    private fun EditorDocument.toDomain() = EditorDocumentRecord(
        id = id,
        title = title,
        author = author,
        language = language,
        libraryBookId = library_book_id,
        activeChapterId = active_chapter_id,
        createdAt = created_at,
        updatedAt = updated_at
    )

    private fun EditorChapter.toDomain() = EditorChapterRecord(
        id = id,
        documentId = document_id,
        chapterIndex = chapter_index.toInt(),
        title = title,
        contentMarkdown = content_markdown,
        wordCount = word_count.toInt(),
        charCount = char_count.toInt(),
        updatedAt = updated_at
    )

    private fun TextDraft.toDomain() = TextDraftRecord(
        id = id,
        documentId = document_id,
        title = title,
        author = author,
        snapshotJson = snapshot_json,
        cursorChapterIndex = cursor_chapter_index.toInt(),
        cursorOffset = cursor_offset.toInt(),
        isAutoSave = is_auto_save != 0L,
        savedAt = saved_at
    )

    private fun PlaybackHistory.toDomain() = PlaybackHistoryRecord(
        id = id,
        bookId = book_id,
        chapterIndex = chapter_index.toInt(),
        paragraphIndex = paragraph_index.toInt(),
        sentenceIndex = sentence_index.toInt(),
        narratorId = narrator_id,
        language = language,
        durationMs = duration_ms,
        playedAt = played_at
    )

    private inline fun <reified T : Enum<T>> enumValueOrDefault(name: String, default: T): T {
        return enumValues<T>().firstOrNull { it.name == name } ?: default
    }
}
