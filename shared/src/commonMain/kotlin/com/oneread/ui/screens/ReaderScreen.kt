package com.oneread.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.app.ReaderSessionState
import com.oneread.database.AspectRatioPreset
import com.oneread.database.FontFamilyChoice
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.ReadingMode
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.TextAlignChoice
import com.oneread.database.ThemeMode
import com.oneread.document.SentenceSplitter
import com.oneread.reader.ReaderPage
import com.oneread.reader.ReadingEngine
import com.oneread.ui.theme.rememberCustomFontFamily
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val reader = state.activeReader ?: return
    val settings = state.settings
    val speechSettings = state.speechSettings
    val pb = state.playback

    var showChaptersSheet by remember { mutableStateOf(false) }
    var showCustomizeSheet by remember { mutableStateOf(false) }
    var showBookmarksSheet by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var noteTargetParagraph by remember { mutableStateOf<ParagraphRecord?>(null) }
    var actionTargetParagraph by remember { mutableStateOf<ParagraphRecord?>(null) }
    var overlayControlsVisible by remember { mutableStateOf(true) }

    LaunchedEffect(pb.isPlaying, speechSettings.controlsAutoHideSeconds, overlayControlsVisible) {
        val hideSec = speechSettings.controlsAutoHideSeconds
        if (pb.isPlaying && hideSec > 0 && overlayControlsVisible) {
            delay(hideSec * 1000L)
            overlayControlsVisible = false
        }
    }

    val customBgColor = if (settings.readerBgColor != 0L) Color(settings.readerBgColor.toInt()) else MaterialTheme.colorScheme.background
    val customTextColor = if (settings.readerTextColor != 0L) Color(settings.readerTextColor.toInt()) else MaterialTheme.colorScheme.onBackground

    val isAudioPlayingThisBook = pb.isActive && pb.bookId == reader.book.id && pb.chapterIndex == reader.currentChapterIndex

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(customBgColor)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null
            ) {
                overlayControlsVisible = !overlayControlsVisible
            }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Reader Bar (hidden in fullscreen or auto-hidden when configured)
            if (!settings.fullscreenMode && (!speechSettings.controlsAutoHideSeconds.let { it > 0 && !overlayControlsVisible })) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val isNarrow = maxWidth < 560.dp
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { actions.closeReader() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = reader.book.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val chTitle = reader.chapters.getOrNull(reader.currentChapterIndex)?.title ?: ""
                                val syncTag = if (isAudioPlayingThisBook && speechSettings.highlightSpokenWords && pb.alignmentSource != null) {
                                    if (pb.alignmentSource == com.oneread.speech.AlignmentSource.EXACT_TIMESTAMPS) " · Word Sync" else " · Approx Word Sync"
                                } else ""
                                Text(
                                    text = chTitle + syncTag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(onClick = { showChaptersSheet = true }) {
                                Icon(Icons.Rounded.FormatListBulleted, contentDescription = "Chapters")
                            }
                            if (!isNarrow && !settings.simpleControls) {
                                IconButton(onClick = { actions.openBookInEditor(reader.book.id) }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "Edit in Text Editor")
                                }
                                IconButton(onClick = { actions.toggleReaderMode() }) {
                                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = "Toggle Continuous/Paginated")
                                }
                                IconButton(onClick = { showBookmarksSheet = true }) {
                                    Icon(Icons.Rounded.Bookmarks, contentDescription = "Bookmarks and Notes")
                                }
                                IconButton(onClick = { actions.updateSettings { it.copy(fullscreenMode = !it.fullscreenMode) } }) {
                                    Icon(Icons.Rounded.Fullscreen, contentDescription = "Fullscreen")
                                }
                            }
                            IconButton(onClick = { showCustomizeSheet = true }) {
                                Icon(Icons.Rounded.Tune, contentDescription = "Customize Reader")
                            }
                            if (isNarrow && !settings.simpleControls) {
                                Box {
                                    IconButton(onClick = { showMoreMenu = true }) {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = "More tools")
                                    }
                                    DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text("Edit in Text Editor") },
                                            leadingIcon = { Icon(Icons.Rounded.Edit, contentDescription = null) },
                                            onClick = {
                                                showMoreMenu = false
                                                actions.openBookInEditor(reader.book.id)
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (settings.readingMode == ReadingMode.CONTINUOUS) "Switch to Paginated" else "Switch to Continuous") },
                                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null) },
                                            onClick = {
                                                showMoreMenu = false
                                                actions.toggleReaderMode()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Bookmarks & Notes") },
                                            leadingIcon = { Icon(Icons.Rounded.Bookmarks, contentDescription = null) },
                                            onClick = {
                                                showMoreMenu = false
                                                showBookmarksSheet = true
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = {
                                                Text(if (state.isExportingChapterAudio) "Exporting Chapter Audio..." else "Export Chapter Audio (WAV)")
                                            },
                                            leadingIcon = { Icon(Icons.Rounded.Headphones, contentDescription = null) },
                                            enabled = !state.isExportingChapterAudio,
                                            onClick = {
                                                showMoreMenu = false
                                                actions.exportActiveChapterAudio()
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Fullscreen Reading") },
                                            leadingIcon = { Icon(Icons.Rounded.Fullscreen, contentDescription = null) },
                                            onClick = {
                                                showMoreMenu = false
                                                actions.updateSettings { it.copy(fullscreenMode = true) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Main Reading Surface
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                val viewport = ReadingEngine.resolveViewportDimensions(
                    availableWidthDp = maxWidth.value,
                    availableHeightDp = maxHeight.value,
                    settings = settings
                )
                val enableTwoPage = settings.readingMode == ReadingMode.PAGINATED &&
                    settings.twoPageDesktop &&
                    maxWidth >= 820.dp

                if (reader.isLoadingChapter) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else if (reader.paragraphs.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No readable paragraphs in this chapter.", color = customTextColor)
                    }
                } else {
                    Surface(
                        modifier = Modifier
                            .width(viewport.widthDp.dp)
                            .height(viewport.heightDp.dp),
                        color = customBgColor
                    ) {
                        if (settings.readingMode == ReadingMode.CONTINUOUS) {
                            ContinuousReaderBody(
                                reader = reader,
                                settings = settings,
                                speechSettings = speechSettings,
                                textColor = customTextColor,
                                activeParagraphIndex = if (isAudioPlayingThisBook) pb.paragraphIndex else -1,
                                activeSentenceIndex = if (isAudioPlayingThisBook) pb.sentenceIndex else -1,
                                activeWordStartInSentence = if (isAudioPlayingThisBook) pb.activeWordStartOffset else -1,
                                activeWordEndInSentence = if (isAudioPlayingThisBook) pb.activeWordEndOffset else -1,
                                nextSentenceParagraphIndex = if (isAudioPlayingThisBook) pb.nextSentenceParagraphIndex else -1,
                                nextSentenceIndex = if (isAudioPlayingThisBook) pb.nextSentenceIndex else -1,
                                bookLanguage = reader.book.language,
                                onVisibleParagraphChanged = { pIdx -> actions.updateVisiblePosition(pIdx) },
                                onParagraphTap = { p ->
                                    overlayControlsVisible = true
                                    actionTargetParagraph = p
                                },
                                onNextChapter = {
                                    if (reader.currentChapterIndex + 1 < reader.chapters.size) {
                                        actions.selectChapter(reader.currentChapterIndex + 1)
                                    }
                                },
                                onPreviousChapter = {
                                    if (reader.currentChapterIndex > 0) {
                                        actions.selectChapter(reader.currentChapterIndex - 1)
                                    }
                                }
                            )
                        } else {
                            PaginatedReaderBody(
                                reader = reader,
                                settings = settings,
                                speechSettings = speechSettings,
                                textColor = customTextColor,
                                viewportWidthDp = viewport.widthDp,
                                viewportHeightDp = viewport.heightDp,
                                twoPageMode = enableTwoPage,
                                activeParagraphIndex = if (isAudioPlayingThisBook) pb.paragraphIndex else -1,
                                activeSentenceIndex = if (isAudioPlayingThisBook) pb.sentenceIndex else -1,
                                activeWordStartInSentence = if (isAudioPlayingThisBook) pb.activeWordStartOffset else -1,
                                activeWordEndInSentence = if (isAudioPlayingThisBook) pb.activeWordEndOffset else -1,
                                nextSentenceParagraphIndex = if (isAudioPlayingThisBook) pb.nextSentenceParagraphIndex else -1,
                                nextSentenceIndex = if (isAudioPlayingThisBook) pb.nextSentenceIndex else -1,
                                onPageChanged = { pIdx, pageIdx -> actions.updateVisiblePosition(pIdx, pageIdx) },
                                onParagraphTap = { p -> actionTargetParagraph = p },
                                onNextChapter = {
                                    if (reader.currentChapterIndex + 1 < reader.chapters.size) {
                                        actions.selectChapter(reader.currentChapterIndex + 1)
                                    }
                                },
                                onPreviousChapter = {
                                    if (reader.currentChapterIndex > 0) {
                                        actions.selectChapter(reader.currentChapterIndex - 1)
                                    }
                                }
                            )
                        }
                    }
                }
            }
            // Bottom docked Listen Aloud bar (keeps 100% of prose uncovered on phones & tablets)
            if (overlayControlsVisible && !settings.fullscreenMode && !isAudioPlayingThisBook) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Chapter ${reader.currentChapterIndex + 1}/${reader.chapters.size.coerceAtLeast(1)} · Tap paragraph for options",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                actions.startReadingAloud(
                                    startParagraphIndex = reader.currentParagraphIndex,
                                    startSentenceIndex = reader.currentSentenceIndex
                                )
                            }
                        ) {
                            Icon(Icons.Rounded.Headphones, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Listen Aloud")
                        }
                    }
                }
            }
        }

        // Exit fullscreen floating pill
        if (settings.fullscreenMode) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                IconButton(onClick = { actions.updateSettings { it.copy(fullscreenMode = false) } }) {
                    Icon(Icons.Rounded.FullscreenExit, contentDescription = "Exit Fullscreen")
                }
            }
        }
    }

    // Paragraph Action Sheet (Listen from here / Bookmark / Add Note)
    actionTargetParagraph?.let { p ->
        AlertDialog(
            onDismissRequest = { actionTargetParagraph = null },
            title = { Text("Paragraph ${p.paragraphIndex + 1}") },
            text = {
                Text(p.text.take(180), style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis)
            },
            confirmButton = {
                Button(onClick = {
                    actions.startReadingAloud(startParagraphIndex = p.paragraphIndex, startSentenceIndex = 0)
                    actionTargetParagraph = null
                }) { Text("Listen from Here") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        actions.addBookmark("Paragraph ${p.paragraphIndex + 1}", p.paragraphIndex)
                        actionTargetParagraph = null
                    }) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Bookmark")
                    }
                    TextButton(onClick = {
                        noteTargetParagraph = p
                        actionTargetParagraph = null
                    }) {
                        Icon(Icons.Rounded.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Note")
                    }
                }
            }
        )
    }

    // Add Note Dialog
    noteTargetParagraph?.let { p ->
        var noteText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { noteTargetParagraph = null },
            title = { Text("Add Note") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("\"${p.text.take(120)}\"", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(
                        value = noteText,
                        onValueChange = { noteText = it },
                        label = { Text("Your note") },
                        minLines = 3
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    actions.addNote(p.paragraphIndex, p.text, noteText)
                    noteTargetParagraph = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { noteTargetParagraph = null }) { Text("Cancel") }
            }
        )
    }

    // Chapter Selector Sheet
    if (showChaptersSheet) {
        ModalBottomSheet(onDismissRequest = { showChaptersSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp)
            ) {
                Text("Chapters (${reader.chapters.size})", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(reader.chapters, key = { it.id }) { ch ->
                        val active = ch.chapterIndex == reader.currentChapterIndex
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    actions.selectChapter(ch.chapterIndex)
                                    showChaptersSheet = false
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${ch.chapterIndex + 1}. ${ch.title}",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }
        }
    }

    // Bookmarks & Notes Sheet
    if (showBookmarksSheet) {
        ModalBottomSheet(onDismissRequest = { showBookmarksSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Bookmarks & Notes", style = MaterialTheme.typography.titleLarge)
                    Button(onClick = {
                        actions.addBookmark("Position ${reader.currentParagraphIndex + 1}", reader.currentParagraphIndex)
                    }) {
                        Text("Add Here")
                    }
                }
                LazyColumn(modifier = Modifier.height(360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(reader.bookmarks, key = { "bm_${it.id}" }) { bm ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    actions.jumpToBookmarkOrNote(bm.chapterIndex, bm.paragraphIndex, bm.sentenceIndex)
                                    showBookmarksSheet = false
                                }
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Bookmark · ${bm.label}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                    Text(bm.excerpt, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { actions.deleteBookmark(bm.id) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Delete bookmark")
                                }
                            }
                        }
                    }
                    items(reader.notes, key = { "note_${it.id}" }) { note ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    actions.jumpToBookmarkOrNote(note.chapterIndex, note.paragraphIndex)
                                    showBookmarksSheet = false
                                }
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Note", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                                    Text(note.noteText, style = MaterialTheme.typography.bodyMedium)
                                    Text("\"${note.quoteText}\"", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { actions.deleteNote(note.id) }) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Delete note")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Reader Customization Bottom Sheet
    if (showCustomizeSheet) {
        ReaderCustomizeSheet(
            settings = settings,
            actions = actions,
            onDismiss = { showCustomizeSheet = false }
        )
    }
}

@Composable
private fun ContinuousReaderBody(
    reader: ReaderSessionState,
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord,
    textColor: Color,
    activeParagraphIndex: Int,
    activeSentenceIndex: Int,
    activeWordStartInSentence: Int,
    activeWordEndInSentence: Int,
    nextSentenceParagraphIndex: Int,
    nextSentenceIndex: Int,
    bookLanguage: String,
    onVisibleParagraphChanged: (Int) -> Unit,
    onParagraphTap: (ParagraphRecord) -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = reader.currentParagraphIndex.coerceIn(0, (reader.paragraphs.size - 1).coerceAtLeast(0))
    )

    // Sync scroll to active TTS paragraph automatically when enabled
    LaunchedEffect(activeParagraphIndex, speechSettings.autoScrollActiveSentence, settings.sentenceCentering) {
        if (speechSettings.autoScrollActiveSentence && activeParagraphIndex in reader.paragraphs.indices) {
            val offset = if (settings.sentenceCentering) -180 else 0
            listState.animateScrollToItem(activeParagraphIndex, scrollOffset = offset)
        }
    }

    // Auto-scroll timer when user enables automatic scrolling
    LaunchedEffect(settings.autoScrollEnabled, settings.autoScrollSpeed) {
        if (settings.autoScrollEnabled) {
            while (isActive) {
                delay(32L)
                val pxDelta = 1.2f * settings.autoScrollSpeed
                listState.dispatchRawDelta(pxDelta)
            }
        }
    }

    // Persist visible paragraph index cleanly
    LaunchedEffect(listState.firstVisibleItemIndex) {
        onVisibleParagraphChanged(listState.firstVisibleItemIndex)
    }

    SelectionContainer {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(
                horizontal = settings.horizontalMarginDp.dp,
                vertical = settings.verticalMarginDp.dp
            ),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(reader.paragraphs, key = { it.id }) { p ->
                val isActiveParagraph = p.paragraphIndex == activeParagraphIndex
                val isNextParagraph = p.paragraphIndex == nextSentenceParagraphIndex
                ParagraphBlock(
                    paragraph = p,
                    settings = settings,
                    speechSettings = speechSettings,
                    textColor = textColor,
                    isActiveParagraph = isActiveParagraph,
                    activeSentenceIndex = if (isActiveParagraph) activeSentenceIndex else -1,
                    activeWordStartInSentence = if (isActiveParagraph) activeWordStartInSentence else -1,
                    activeWordEndInSentence = if (isActiveParagraph) activeWordEndInSentence else -1,
                    nextSentenceIndexInParagraph = if (isNextParagraph) nextSentenceIndex else -1,
                    fallbackLanguage = bookLanguage,
                    onClick = { onParagraphTap(p) }
                )
            }

            item(key = "chapter_footer_nav") {
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 72.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    OutlinedButton(
                        onClick = onPreviousChapter,
                        enabled = reader.currentChapterIndex > 0
                    ) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                        Text("Previous Chapter")
                    }
                    Button(
                        onClick = onNextChapter,
                        enabled = reader.currentChapterIndex + 1 < reader.chapters.size
                    ) {
                        Text("Next Chapter")
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun PaginatedReaderBody(
    reader: ReaderSessionState,
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord,
    textColor: Color,
    viewportWidthDp: Float,
    viewportHeightDp: Float,
    twoPageMode: Boolean,
    activeParagraphIndex: Int,
    activeSentenceIndex: Int,
    activeWordStartInSentence: Int,
    activeWordEndInSentence: Int,
    nextSentenceParagraphIndex: Int,
    nextSentenceIndex: Int,
    onPageChanged: (paragraphIndex: Int, pageIndex: Int) -> Unit,
    onParagraphTap: (ParagraphRecord) -> Unit,
    onNextChapter: () -> Unit,
    onPreviousChapter: () -> Unit
) {
    val pageWidthDp = if (twoPageMode) (viewportWidthDp - 24f) / 2f else viewportWidthDp
    val pageHeightDp = (viewportHeightDp - 56f).coerceAtLeast(180f)

    val pages = remember(
        reader.paragraphs,
        pageWidthDp,
        pageHeightDp,
        settings.fontSizeSp,
        settings.lineHeightMultiplier,
        settings.paragraphSpacingDp,
        settings.horizontalMarginDp,
        settings.verticalMarginDp,
        settings.letterSpacingSp
    ) {
        ReadingEngine.paginate(reader.paragraphs, pageWidthDp, pageHeightDp, settings)
    }

    val spreads = remember(pages, twoPageMode) {
        ReadingEngine.toSpreads(pages, twoPageMode)
    }

    var currentSpreadIdx by remember(reader.book.id, reader.currentChapterIndex, twoPageMode) {
        val initialPage = ReadingEngine.findPageForParagraph(pages, reader.currentParagraphIndex)
        mutableStateOf(if (twoPageMode) initialPage / 2 else initialPage)
    }
    var pageDirectionForward by remember { mutableStateOf(true) }

    // Follow TTS active paragraph automatically across pages
    LaunchedEffect(activeParagraphIndex, pages) {
        if (activeParagraphIndex >= 0) {
            val targetPage = ReadingEngine.findPageForParagraph(pages, activeParagraphIndex)
            val targetSpread = if (twoPageMode) targetPage / 2 else targetPage
            if (targetSpread != currentSpreadIdx && targetSpread in spreads.indices) {
                pageDirectionForward = targetSpread > currentSpreadIdx
                currentSpreadIdx = targetSpread
            }
        }
    }

    val safeSpreadIdx = currentSpreadIdx.coerceIn(0, (spreads.size - 1).coerceAtLeast(0))
    val spread = spreads.getOrNull(safeSpreadIdx)

    fun goPrev() {
        if (safeSpreadIdx > 0) {
            pageDirectionForward = false
            currentSpreadIdx = safeSpreadIdx - 1
            val pIdx = spreads[currentSpreadIdx].leftPage.firstParagraphIndex
            onPageChanged(pIdx, currentSpreadIdx)
        } else {
            onPreviousChapter()
        }
    }

    fun goNext() {
        if (safeSpreadIdx + 1 < spreads.size) {
            pageDirectionForward = true
            currentSpreadIdx = safeSpreadIdx + 1
            val pIdx = spreads[currentSpreadIdx].leftPage.firstParagraphIndex
            onPageChanged(pIdx, currentSpreadIdx)
        } else {
            onNextChapter()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .focusable()
            .onKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    when (ev.key) {
                        Key.DirectionLeft, Key.PageUp -> { goPrev(); true }
                        Key.DirectionRight, Key.PageDown, Key.Spacebar -> { goNext(); true }
                        else -> false
                    }
                } else false
            }
    ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AnimatedContent(
                targetState = spread,
                transitionSpec = {
                    val dir = if (pageDirectionForward) 1 else -1
                    (slideInHorizontally { it / 5 * dir } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it / 5 * dir } + fadeOut())
                },
                label = "pageTurn"
            ) { activeSpread ->
                if (activeSpread == null) {
                    Box(Modifier.fillMaxSize())
                } else if (twoPageMode) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        SinglePageView(
                            page = activeSpread.leftPage,
                            settings = settings,
                            speechSettings = speechSettings,
                            textColor = textColor,
                            activeParagraphIndex = activeParagraphIndex,
                            activeSentenceIndex = activeSentenceIndex,
                            activeWordStartInSentence = activeWordStartInSentence,
                            activeWordEndInSentence = activeWordEndInSentence,
                            nextSentenceParagraphIndex = nextSentenceParagraphIndex,
                            nextSentenceIndex = nextSentenceIndex,
                            bookLanguage = reader.book.language,
                            onParagraphTap = onParagraphTap,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .fillMaxHeight()
                                .padding(vertical = 24.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                        if (activeSpread.rightPage != null) {
                            SinglePageView(
                                page = activeSpread.rightPage,
                                settings = settings,
                                speechSettings = speechSettings,
                                textColor = textColor,
                                activeParagraphIndex = activeParagraphIndex,
                                activeSentenceIndex = activeSentenceIndex,
                                activeWordStartInSentence = activeWordStartInSentence,
                                activeWordEndInSentence = activeWordEndInSentence,
                                nextSentenceParagraphIndex = nextSentenceParagraphIndex,
                                nextSentenceIndex = nextSentenceIndex,
                                bookLanguage = reader.book.language,
                                onParagraphTap = onParagraphTap,
                                modifier = Modifier.weight(1f).fillMaxHeight()
                            )
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                } else {
                    SinglePageView(
                        page = activeSpread.leftPage,
                        settings = settings,
                        speechSettings = speechSettings,
                        textColor = textColor,
                        activeParagraphIndex = activeParagraphIndex,
                        activeSentenceIndex = activeSentenceIndex,
                        activeWordStartInSentence = activeWordStartInSentence,
                        activeWordEndInSentence = activeWordEndInSentence,
                        nextSentenceParagraphIndex = nextSentenceParagraphIndex,
                        nextSentenceIndex = nextSentenceIndex,
                        bookLanguage = reader.book.language,
                        onParagraphTap = onParagraphTap,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // Bottom Page Footer
        Surface(
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(onClick = { goPrev() }) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = null)
                    Text("Prev")
                }
                val pageLabel = buildString {
                    val leftNum = (spread?.leftPage?.pageIndex ?: 0) + 1
                    val rightNum = spread?.rightPage?.let { "–${it.pageIndex + 1}" }.orEmpty()
                    append("Page $leftNum$rightNum of ${pages.size}")
                    spread?.leftPage?.sourcePageNumbers?.let { src ->
                        append(" · PDF p.${src.first}")
                        if (src.last != src.first) append("–${src.last}")
                    }
                }
                Text(pageLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { goNext() }) {
                    Text("Next")
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null)
                }
            }
        }
    }
}

@Composable
private fun SinglePageView(
    page: ReaderPage,
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord,
    textColor: Color,
    activeParagraphIndex: Int,
    activeSentenceIndex: Int,
    activeWordStartInSentence: Int,
    activeWordEndInSentence: Int,
    nextSentenceParagraphIndex: Int,
    nextSentenceIndex: Int,
    bookLanguage: String,
    onParagraphTap: (ParagraphRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    SelectionContainer(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = settings.horizontalMarginDp.dp,
                    vertical = settings.verticalMarginDp.dp
                ),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.dp)
        ) {
            page.paragraphs.forEach { p ->
                val isActive = p.paragraphIndex == activeParagraphIndex
                val isNext = p.paragraphIndex == nextSentenceParagraphIndex
                ParagraphBlock(
                    paragraph = p,
                    settings = settings,
                    speechSettings = speechSettings,
                    textColor = textColor,
                    isActiveParagraph = isActive,
                    activeSentenceIndex = if (isActive) activeSentenceIndex else -1,
                    activeWordStartInSentence = if (isActive) activeWordStartInSentence else -1,
                    activeWordEndInSentence = if (isActive) activeWordEndInSentence else -1,
                    nextSentenceIndexInParagraph = if (isNext) nextSentenceIndex else -1,
                    fallbackLanguage = bookLanguage,
                    onClick = { onParagraphTap(p) }
                )
            }
        }
    }
}

@Composable
fun ReaderParagraphBlock(
    paragraph: ParagraphRecord,
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord = SpeechSettingsRecord(),
    textColor: Color,
    isActiveParagraph: Boolean,
    activeSentenceIndex: Int,
    activeWordStartInSentence: Int = -1,
    activeWordEndInSentence: Int = -1,
    nextSentenceIndexInParagraph: Int = -1,
    fallbackLanguage: String,
    onClick: () -> Unit
) {
    val defaultSentenceBase = MaterialTheme.colorScheme.primary
    val defaultWordBase = MaterialTheme.colorScheme.secondary
    val sentenceColor = if (speechSettings.sentenceHighlightColor != 0L) Color(speechSettings.sentenceHighlightColor.toInt()) else defaultSentenceBase
    val wordColor = if (speechSettings.wordHighlightColor != 0L) Color(speechSettings.wordHighlightColor.toInt()) else defaultWordBase
    val paragraphTint = if (isActiveParagraph && speechSettings.highlightSentenceEnabled) {
        sentenceColor.copy(alpha = (speechSettings.sentenceHighlightOpacity * 0.25f).coerceIn(0f, 0.12f))
    } else {
        Color.Transparent
    }

    val sizeScale = if (!settings.preserveOriginalStyles) {
        1.0f
    } else {
        when (paragraph.kind) {
            ParagraphKind.HEADING_1 -> 1.45f
            ParagraphKind.HEADING_2 -> 1.25f
            ParagraphKind.HEADING_3 -> 1.12f
            else -> 1.0f
        }
    }
    val weight = if (settings.preserveOriginalStyles &&
        (paragraph.kind == ParagraphKind.HEADING_1 || paragraph.kind == ParagraphKind.HEADING_2 || paragraph.kind == ParagraphKind.HEADING_3)
    ) {
        FontWeight.Bold
    } else {
        FontWeight(settings.fontWeight.coerceIn(300, 700))
    }
    val align = when (settings.textAlignment) {
        TextAlignChoice.START -> TextAlign.Start
        TextAlignChoice.JUSTIFY -> TextAlign.Justify
        TextAlignChoice.CENTER -> TextAlign.Center
    }
    val resolvedCustomFont = rememberCustomFontFamily(settings.fontFamily, settings.customFontPath)
    val fontFamily = if (settings.preserveOriginalStyles && paragraph.kind == ParagraphKind.CODE) {
        androidx.compose.ui.text.font.FontFamily.Monospace
    } else {
        resolvedCustomFont
    }
    val indent = if (paragraph.kind == ParagraphKind.BODY && settings.firstLineIndentDp > 0f) {
        TextIndent(firstLine = settings.firstLineIndentDp.sp)
    } else {
        TextIndent.None
    }

    val style = TextStyle(
        fontFamily = fontFamily,
        fontSize = (settings.fontSizeSp * sizeScale).sp,
        fontWeight = weight,
        fontStyle = if (settings.preserveOriginalStyles && paragraph.kind == ParagraphKind.QUOTE) FontStyle.Italic else FontStyle.Normal,
        lineHeight = (settings.fontSizeSp * sizeScale * settings.lineHeightMultiplier).sp,
        letterSpacing = settings.letterSpacingSp.sp,
        textAlign = align,
        textIndent = indent,
        hyphens = if (settings.hyphenationEnabled) Hyphens.Auto else Hyphens.None,
        color = textColor
    )

    // Cache sentence segmentation keyed properly so inactive paragraphs promoted to active compute sentences cleanly
    val needsSentences = isActiveParagraph || nextSentenceIndexInParagraph >= 0
    val paragraphSentences = remember(paragraph.text, fallbackLanguage, needsSentences) {
        if (needsSentences) {
            SentenceSplitter.split(paragraph.text, fallbackLanguage)
        } else {
            emptyList()
        }
    }

    val activeSentenceRange = remember(paragraphSentences, isActiveParagraph, activeSentenceIndex, paragraph.text.length) {
        if (isActiveParagraph && activeSentenceIndex >= 0) {
            val target = paragraphSentences.getOrNull(activeSentenceIndex)
            if (target != null) {
                val s = target.startOffset.coerceIn(0, paragraph.text.length)
                val e = target.endOffset.coerceIn(s, paragraph.text.length)
                if (e > s) s to e else null
            } else null
        } else null
    }

    val nextSentenceRange = remember(
        paragraphSentences,
        nextSentenceIndexInParagraph,
        speechSettings.highlightNextSentenceInAdvance,
        paragraph.text.length
    ) {
        if (speechSettings.highlightNextSentenceInAdvance && nextSentenceIndexInParagraph >= 0) {
            val target = paragraphSentences.getOrNull(nextSentenceIndexInParagraph)
            if (target != null) {
                val s = target.startOffset.coerceIn(0, paragraph.text.length)
                val e = target.endOffset.coerceIn(s, paragraph.text.length)
                if (e > s) s to e else null
            } else null
        } else null
    }

    val wordRange = remember(
        activeSentenceRange,
        activeWordStartInSentence,
        activeWordEndInSentence,
        speechSettings.highlightSpokenWords
    ) {
        if (speechSettings.highlightSpokenWords &&
            activeSentenceRange != null &&
            activeWordStartInSentence >= 0 &&
            activeWordEndInSentence > activeWordStartInSentence
        ) {
            val s = (activeSentenceRange.first + activeWordStartInSentence).coerceIn(activeSentenceRange.first, activeSentenceRange.second)
            val e = (activeSentenceRange.first + activeWordEndInSentence).coerceIn(s, activeSentenceRange.second)
            if (e > s) s to e else null
        } else null
    }

    val contrastBoost = speechSettings.highlightTextContrast.coerceIn(0f, 1f)
    val wordEmphasisWeight = when {
        contrastBoost >= 0.7f -> FontWeight.SemiBold
        contrastBoost >= 0.3f -> FontWeight.Medium
        else -> null
    }

    val annotatedText: AnnotatedString = remember(
        paragraph.text,
        settings.boldReadingMode,
        activeSentenceRange,
        wordRange,
        contrastBoost
    ) {
        buildAnnotatedString {
            append(paragraph.text)
            if (settings.boldReadingMode) {
                var idx = 0
                val text = paragraph.text
                while (idx < text.length) {
                    while (idx < text.length && !text[idx].isLetterOrDigit()) idx++
                    val start = idx
                    while (idx < text.length && text[idx].isLetterOrDigit()) idx++
                    val len = idx - start
                    if (len >= 2) {
                        val boldLen = ((len + 1) / 2).coerceIn(1, 5)
                        addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, start + boldLen)
                    }
                }
            }
            if (contrastBoost > 0.05f && activeSentenceRange != null) {
                addStyle(
                    SpanStyle(color = textColor.copy(alpha = 1f), fontWeight = if (contrastBoost > 0.45f) FontWeight.Medium else null),
                    activeSentenceRange.first,
                    activeSentenceRange.second
                )
            }
            if (contrastBoost > 0.05f && wordRange != null && wordEmphasisWeight != null) {
                addStyle(
                    SpanStyle(color = textColor.copy(alpha = 1f), fontWeight = wordEmphasisWeight),
                    wordRange.first,
                    wordRange.second
                )
            }
        }
    }

    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    val animDuration = if (speechSettings.highlightAnimationEnabled) 85 else 0
    val animatedWordAlpha by animateFloatAsState(
        targetValue = if (wordRange != null) speechSettings.wordHighlightOpacity.coerceIn(0.05f, 0.90f) else 0f,
        animationSpec = tween(durationMillis = animDuration),
        label = "wordAlpha"
    )
    val animatedSentenceAlpha by animateFloatAsState(
        targetValue = if (activeSentenceRange != null && speechSettings.highlightSentenceEnabled) {
            speechSettings.sentenceHighlightOpacity.coerceIn(0.04f, 0.75f)
        } else 0f,
        animationSpec = tween(durationMillis = if (speechSettings.highlightAnimationEnabled) 130 else 0),
        label = "sentenceAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(paragraphTint, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = if (isActiveParagraph) 6.dp else 0.dp, vertical = 2.dp)
    ) {
        Text(
            text = annotatedText,
            style = style,
            onTextLayout = { textLayoutResult = it },
            modifier = Modifier.drawBehind {
                val layout = textLayoutResult ?: return@drawBehind
                val radiusPx = speechSettings.highlightCornerRadiusDp.coerceIn(0f, 18f).dp.toPx()
                val corner = CornerRadius(radiusPx, radiusPx)
                val hPad = 2.dp.toPx()

                // Optional Layer 0: Upcoming Next Sentence Advance Preview
                if (nextSentenceRange != null && speechSettings.highlightNextSentenceInAdvance) {
                    val boxes = computeHighlightBoxes(layout, nextSentenceRange.first, nextSentenceRange.second, hPad)
                    val previewColor = sentenceColor.copy(alpha = (speechSettings.sentenceHighlightOpacity * 0.45f).coerceIn(0.04f, 0.22f))
                    boxes.forEach { box ->
                        drawRoundRect(
                            color = previewColor,
                            topLeft = Offset(box.left, box.top),
                            size = Size(box.width, box.height),
                            cornerRadius = corner
                        )
                    }
                }

                // Layer 1: Full Active Sentence Highlight (remains visible underneath word layer)
                if (activeSentenceRange != null && speechSettings.highlightSentenceEnabled && animatedSentenceAlpha > 0f) {
                    val boxes = computeHighlightBoxes(layout, activeSentenceRange.first, activeSentenceRange.second, hPad)
                    val fill = sentenceColor.copy(alpha = animatedSentenceAlpha)
                    boxes.forEach { box ->
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(box.left, box.top),
                            size = Size(box.width, box.height),
                            cornerRadius = corner
                        )
                    }
                }

                // Layer 2: Active Word Highlight (moves word-by-word simultaneously atop sentence layer)
                if (wordRange != null && speechSettings.highlightSpokenWords && animatedWordAlpha > 0f) {
                    val boxes = computeHighlightBoxes(layout, wordRange.first, wordRange.second, hPad)
                    val wordFill = wordColor.copy(alpha = animatedWordAlpha)
                    boxes.forEach { box ->
                        drawRoundRect(
                            color = wordFill,
                            topLeft = Offset(box.left, box.top),
                            size = Size(box.width, box.height),
                            cornerRadius = corner
                        )
                    }
                }
            }
        )
    }
}

private fun computeHighlightBoxes(
    layout: TextLayoutResult,
    startOffset: Int,
    endOffset: Int,
    horizontalPadPx: Float
): List<Rect> {
    if (endOffset <= startOffset || layout.layoutInput.text.isEmpty()) return emptyList()
    val maxIdx = layout.layoutInput.text.length
    val safeStart = startOffset.coerceIn(0, maxIdx - 1)
    val safeEnd = endOffset.coerceIn(safeStart + 1, maxIdx)
    val startLine = layout.getLineForOffset(safeStart)
    val endLine = layout.getLineForOffset((safeEnd - 1).coerceAtLeast(safeStart))
    val rects = ArrayList<Rect>(endLine - startLine + 1)

    for (line in startLine..endLine) {
        val lineStartOffset = maxOf(safeStart, layout.getLineStart(line))
        val lineEndOffset = minOf(safeEnd, layout.getLineEnd(line, visibleEnd = true))
        if (lineEndOffset > lineStartOffset) {
            val x1 = layout.getHorizontalPosition(lineStartOffset, usePrimaryDirection = true)
            val x2 = layout.getHorizontalPosition(lineEndOffset, usePrimaryDirection = true)
            val left = (minOf(x1, x2) - horizontalPadPx).coerceAtLeast(0f)
            val right = maxOf(x1, x2) + horizontalPadPx
            val top = layout.getLineTop(line)
            val bottom = layout.getLineBottom(line)
            if (right > left && bottom > top) {
                rects += Rect(left, top, right, bottom)
            }
        }
    }
    return rects
}

@Composable
private fun ParagraphBlock(
    paragraph: ParagraphRecord,
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord,
    textColor: Color,
    isActiveParagraph: Boolean,
    activeSentenceIndex: Int,
    activeWordStartInSentence: Int,
    activeWordEndInSentence: Int,
    nextSentenceIndexInParagraph: Int,
    fallbackLanguage: String,
    onClick: () -> Unit
) = ReaderParagraphBlock(
    paragraph = paragraph,
    settings = settings,
    speechSettings = speechSettings,
    textColor = textColor,
    isActiveParagraph = isActiveParagraph,
    activeSentenceIndex = activeSentenceIndex,
    activeWordStartInSentence = activeWordStartInSentence,
    activeWordEndInSentence = activeWordEndInSentence,
    nextSentenceIndexInParagraph = nextSentenceIndexInParagraph,
    fallbackLanguage = fallbackLanguage,
    onClick = onClick
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ReaderCustomizeSheet(
    settings: ReadingSettingsRecord,
    actions: OneReadActions,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Reader Appearance & Layout", style = MaterialTheme.typography.titleLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        onDismiss()
                        actions.setShowReaderAppearanceScreen(true)
                    }) { Text("Full Studio") }
                    OutlinedButton(onClick = {
                        onDismiss()
                        actions.setShowSpeechSettingsScreen(true)
                    }) { Text("Speech") }
                }
            }

            // Theme
            Text("Theme", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { t ->
                    FilterChip(
                        selected = settings.themeMode == t,
                        onClick = { actions.setThemeMode(t) },
                        label = { Text(t.label) }
                    )
                }
            }

            // Reading Mode + Two-page desktop
            Text("Reading Mode", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadingMode.entries.forEach { mode ->
                    FilterChip(
                        selected = settings.readingMode == mode,
                        onClick = { actions.setReadingMode(mode) },
                        label = { Text(if (mode == ReadingMode.CONTINUOUS) "Continuous" else "Paginated") }
                    )
                }
            }
            if (settings.readingMode == ReadingMode.PAGINATED) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Two-page spread on wide desktop", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = settings.twoPageDesktop,
                        onCheckedChange = { checked -> actions.updateSettings { it.copy(twoPageDesktop = checked) } }
                    )
                }
            }

            // Aspect Ratio Presets
            Text("Viewport Aspect Ratio Preset", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AspectRatioPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = settings.aspectRatioPreset == preset,
                        onClick = { actions.setAspectRatioPreset(preset) },
                        label = { Text(preset.label) }
                    )
                }
            }

            // Font Family
            Text("Font Family", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FontFamilyChoice.entries.forEach { fam ->
                    FilterChip(
                        selected = settings.fontFamily == fam,
                        onClick = { actions.setFontFamily(fam) },
                        label = { Text(fam.label) }
                    )
                }
            }

            // Text Alignment
            Text("Alignment", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextAlignChoice.entries.forEach { al ->
                    FilterChip(
                        selected = settings.textAlignment == al,
                        onClick = { actions.setTextAlign(al) },
                        label = { Text(al.label) }
                    )
                }
            }

            // Sliders
            LabeledSlider("Font Size", "${settings.fontSizeSp.roundToInt()} sp", settings.fontSizeSp, 13f..32f) { v ->
                actions.updateSettings { it.copy(fontSizeSp = v) }
            }
            LabeledSlider("Font Weight", "${settings.fontWeight}", settings.fontWeight.toFloat(), 300f..700f) { v ->
                actions.updateSettings { it.copy(fontWeight = (v / 100f).roundToInt() * 100) }
            }
            LabeledSlider("Line Height", "${((settings.lineHeightMultiplier * 10f).roundToInt() / 10f)}x", settings.lineHeightMultiplier, 1.2f..2.2f) { v ->
                actions.updateSettings { it.copy(lineHeightMultiplier = v) }
            }
            LabeledSlider("Paragraph Spacing", "${settings.paragraphSpacingDp.roundToInt()} dp", settings.paragraphSpacingDp, 4f..32f) { v ->
                actions.updateSettings { it.copy(paragraphSpacingDp = v) }
            }
            LabeledSlider("Letter Spacing", "${((settings.letterSpacingSp * 10f).roundToInt() / 10f)} sp", settings.letterSpacingSp, -0.5f..2.5f) { v ->
                actions.updateSettings { it.copy(letterSpacingSp = v) }
            }
            LabeledSlider("First-line Indent", "${settings.firstLineIndentDp.roundToInt()} dp", settings.firstLineIndentDp, 0f..32f) { v ->
                actions.updateSettings { it.copy(firstLineIndentDp = v) }
            }
            LabeledSlider("Reading Width", "${settings.readingWidthDp} dp", settings.readingWidthDp.toFloat(), 420f..1080f) { v ->
                actions.updateSettings { it.copy(readingWidthDp = v.roundToInt()) }
            }
            LabeledSlider("Horizontal Margins", "${settings.horizontalMarginDp} dp", settings.horizontalMarginDp.toFloat(), 8f..64f) { v ->
                actions.updateSettings { it.copy(horizontalMarginDp = v.roundToInt()) }
            }

            // Reader Colors (Quick paper / ink presets)
            Text("Custom Reader Colors", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = settings.readerBgColor == 0L,
                    onClick = { actions.updateSettings { it.copy(readerBgColor = 0L, readerTextColor = 0L) } },
                    label = { Text("Follow Theme") }
                )
                FilterChip(
                    selected = settings.readerBgColor == 0xFFFDF8EEL,
                    onClick = { actions.updateSettings { it.copy(readerBgColor = 0xFFFDF8EEL, readerTextColor = 0xFF2B2219L) } },
                    label = { Text("Warm Cream") }
                )
                FilterChip(
                    selected = settings.readerBgColor == 0xFF0A0C0EL,
                    onClick = { actions.updateSettings { it.copy(readerBgColor = 0xFF0A0C0EL, readerTextColor = 0xFFD9D6CEL) } },
                    label = { Text("OLED Ink") }
                )
            }

            // Auto-scroll & Keep Screen Awake
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Keep screen awake while reading")
                Switch(
                    checked = settings.keepScreenAwake,
                    onCheckedChange = { c -> actions.updateSettings { it.copy(keepScreenAwake = c) } }
                )
            }
            if (settings.readingMode == ReadingMode.CONTINUOUS) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Automatic scrolling")
                    Switch(
                        checked = settings.autoScrollEnabled,
                        onCheckedChange = { c -> actions.updateSettings { it.copy(autoScrollEnabled = c) } }
                    )
                }
                if (settings.autoScrollEnabled) {
                    LabeledSlider("Auto-scroll Speed", "${((settings.autoScrollSpeed * 10f).roundToInt() / 10f)}x", settings.autoScrollSpeed, 0.4f..3.0f) { v ->
                        actions.updateSettings { it.copy(autoScrollSpeed = v) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range)
    }
}
