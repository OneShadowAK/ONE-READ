package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.AudioOutputStreamMode
import com.oneread.database.BackgroundMusicBehavior
import com.oneread.database.CustomReadingRule
import com.oneread.database.PlayPauseBehavior
import com.oneread.database.PlaybackPanelMode
import com.oneread.database.RepeatMode
import com.oneread.database.SettingsScope
import com.oneread.document.PronunciationPipeline
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

private enum class SpeechCategory(val title: String) {
    START("A. Start"),
    READING("B. Reading"),
    PAUSES("C. Pauses"),
    REPEAT("D. Repeat"),
    HEADSET("E. Headset"),
    AUDIO("F. Audio")
}

private val customRulesJson = Json { ignoreUnknownKeys = true }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeechSettingsScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val sp = state.speechSettings
    val repeat = state.repeatConfig
    val sleep = state.sleepTimerConfig
    var selectedCategory by remember { mutableStateOf(SpeechCategory.START) }
    var showResetConfirm by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { actions.setShowSpeechSettingsScreen(false) }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Speech & Playback Settings", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "6 control categories · Persisted locally",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { showResetConfirm = true }) {
                    Icon(Icons.Rounded.RestartAlt, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Reset")
                }
            }
        }

        ScrollableTabRow(selectedTabIndex = selectedCategory.ordinal) {
            SpeechCategory.entries.forEach { cat ->
                Tab(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    text = { Text(cat.title) }
                )
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (selectedCategory) {
                SpeechCategory.START -> {
                    item {
                        SpeechSectionCard("Playback Startup & Highlighting") {
                            SpeechToggleRow(
                                title = "Continuous narration mode",
                                subtitle = "Stream sentences gaplessly with zero intra-paragraph delay.",
                                checked = sp.continuousNarrationMode
                            ) { c -> actions.updateSpeechSettings { it.copy(continuousNarrationMode = c) } }
                            SpeechToggleRow(
                                title = "Start speaking immediately",
                                subtitle = "Begin TTS audio right away when starting playback.",
                                checked = sp.speakImmediately
                            ) { c -> actions.updateSpeechSettings { it.copy(speakImmediately = c) } }
                            SpeechToggleRow(
                                title = "Start HTML articles from first heading",
                                subtitle = "Skip top metadata/breadcrumb chrome when reading HTML.",
                                checked = sp.startHtmlFromFirstHeading
                            ) { c -> actions.updateSpeechSettings { it.copy(startHtmlFromFirstHeading = c) } }
                            SpeechToggleRow(
                                title = "Start from first visible sentence if outside viewport",
                                subtitle = "When resuming after manual scrolling, start at visible text.",
                                checked = sp.startFromFirstVisibleIfOutside
                            ) { c -> actions.updateSpeechSettings { it.copy(startFromFirstVisibleIfOutside = c) } }
                        }
                    }
                    item {
                        DualLayerHighlightSettingsCard(state = state, actions = actions)
                    }
                    item {
                        SpeechSectionCard("Gestures, Screen & Overlay Controls") {
                            SpeechToggleRow(
                                title = "Pause speech when screen turns on",
                                subtitle = "Helpful on Android when waking the phone to inspect something.",
                                checked = sp.pauseWhenScreenTurnsOn
                            ) { c -> actions.updateSpeechSettings { it.copy(pauseWhenScreenTurnsOn = c) } }
                            SpeechToggleRow(
                                title = "Horizontal shake gesture toggles speech",
                                subtitle = "Start or pause reading aloud with a crisp horizontal shake.",
                                checked = sp.shakeGestureToggle
                            ) { c -> actions.updateSpeechSettings { it.copy(shakeGestureToggle = c) } }
                            SpeechToggleRow(
                                title = "Continue reading on Back button",
                                subtitle = "Keep audio playing in the background when leaving Reader.",
                                checked = sp.continueOnBackPressed
                            ) { c -> actions.updateSpeechSettings { it.copy(continueOnBackPressed = c) } }
                            SpeechToggleRow(
                                title = "Keep screen awake during playback",
                                subtitle = "Prevent display sleep while listening in Reader.",
                                checked = sp.keepScreenAwakeDuringPlayback
                            ) { c -> actions.updateSpeechSettings { it.copy(keepScreenAwakeDuringPlayback = c) } }
                            SpeechToggleRow(
                                title = "Auto-scroll active sentence into view",
                                subtitle = "Follow active TTS paragraph automatically.",
                                checked = sp.autoScrollActiveSentence
                            ) { c -> actions.updateSpeechSettings { it.copy(autoScrollActiveSentence = c) } }
                            SpeechSliderRow(
                                label = "Reader controls auto-hide timeout",
                                valueLabel = if (sp.controlsAutoHideSeconds == 0) "Never" else "${sp.controlsAutoHideSeconds}s",
                                value = sp.controlsAutoHideSeconds.toFloat(),
                                range = 0f..30f
                            ) { v -> actions.updateSpeechSettings { it.copy(controlsAutoHideSeconds = v.roundToInt()) } }
                            SpeechToggleRow(
                                title = "Floating playback controls",
                                subtitle = if (state.supportsSystemOverlay) {
                                    if (state.hasSystemOverlayPermission) "Enabled with Android overlay permission." else "Overlay permission required for system-wide bubble."
                                } else {
                                    "Show draggable floating player panel inside app window."
                                },
                                checked = sp.floatingControlsEnabled
                            ) { c ->
                                actions.updateSpeechSettings {
                                    it.copy(
                                        floatingControlsEnabled = c,
                                        playbackPanelMode = if (c) PlaybackPanelMode.FLOATING else PlaybackPanelMode.DOCKED
                                    )
                                }
                            }
                            if (state.supportsSystemOverlay && !state.hasSystemOverlayPermission) {
                                OutlinedButton(onClick = { actions.requestSystemOverlayPermission() }) {
                                    Text("Grant Floating Overlay Permission")
                                }
                            }
                        }
                    }
                    item {
                        SpeechSectionCard("Sleep Timer Configuration") {
                            SpeechToggleRow(
                                title = "Enable sleep timer automatically on playback",
                                subtitle = "Fade and stop audio after configured duration.",
                                checked = sleep.enabled
                            ) { c -> actions.updateSleepTimerConfig { it.copy(enabled = c) } }
                            SpeechSliderRow(
                                label = "Sleep duration",
                                valueLabel = "${sleep.durationMinutes} min",
                                value = sleep.durationMinutes.toFloat(),
                                range = 5f..120f
                            ) { v -> actions.updateSleepTimerConfig { it.copy(durationMinutes = v.roundToInt()) } }
                            SpeechToggleRow(
                                title = "Finish current chapter before sleeping",
                                subtitle = "Do not cut off mid-sentence at chapter climax.",
                                checked = sleep.pauseAtChapterEnd
                            ) { c -> actions.updateSleepTimerConfig { it.copy(pauseAtChapterEnd = c) } }
                        }
                    }
                }

                SpeechCategory.READING -> {
                    item {
                        SpeechSectionCard("Speech Rate & Language Speed") {
                            SpeechSliderRow(
                                label = "Default speech speed",
                                valueLabel = "${formatTenths(sp.speechSpeed)}x",
                                value = sp.speechSpeed,
                                range = 0.5f..2.5f
                            ) { v -> actions.updateSpeechSettings { it.copy(speechSpeed = (v * 20f).roundToInt() / 20f) } }
                            SpeechSliderRow(
                                label = "Default speech pitch",
                                valueLabel = "${formatTenths(sp.speechPitch)}x",
                                value = sp.speechPitch,
                                range = 0.7f..1.45f
                            ) { v -> actions.updateSpeechSettings { it.copy(speechPitch = (v * 20f).roundToInt() / 20f) } }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    actions.setShowSpeechSettingsScreen(false)
                                    actions.selectTab(com.oneread.app.AppTab.VOICE_STUDIO)
                                }) {
                                    Text("Per-Language & Per-Voice Speeds in Voice Studio")
                                }
                            }
                        }
                    }
                    item {
                        SpeechSectionCard("Content Filtering & Text Rules") {
                            SpeechToggleRow(
                                title = "Read footnotes",
                                subtitle = "Include bottom footnote paragraphs when speaking.",
                                checked = sp.readFootnotes
                            ) { c -> actions.updateSpeechSettings { it.copy(readFootnotes = c) } }
                            SpeechToggleRow(
                                title = "Skip footnote numbers",
                                subtitle = "Strip bracketed [1] and superscript ¹²³ footnote markers.",
                                checked = sp.skipFootnoteNumbers
                            ) { c -> actions.updateSpeechSettings { it.copy(skipFootnoteNumbers = c) } }
                            SpeechToggleRow(
                                title = "Hide voice-change instructions",
                                subtitle = "Mute tags like [voice:female] or [pause:500ms].",
                                checked = sp.hideVoiceChangeInstructions
                            ) { c -> actions.updateSpeechSettings { it.copy(hideVoiceChangeInstructions = c) } }
                            SpeechToggleRow(
                                title = "Read pronunciation instructions aloud",
                                subtitle = "Speak inline (pronounced ...) hints instead of hiding them.",
                                checked = sp.readPronunciationInstructions
                            ) { c -> actions.updateSpeechSettings { it.copy(readPronunciationInstructions = c) } }
                            SpeechToggleRow(
                                title = "Read chapter headings",
                                subtitle = "Speak H1/H2/H3 heading paragraphs.",
                                checked = sp.readChapterHeadings
                            ) { c -> actions.updateSpeechSettings { it.copy(readChapterHeadings = c) } }
                            SpeechToggleRow(
                                title = "Read lists and quotations",
                                subtitle = "Include bulleted lists and blockquotes in audio stream.",
                                checked = sp.readListsAndQuotes
                            ) { c -> actions.updateSpeechSettings { it.copy(readListsAndQuotes = c) } }
                            SpeechToggleRow(
                                title = "Ignore unwanted HTML elements",
                                subtitle = "Strip boilerplate/script/footer metadata on import & reading.",
                                checked = sp.ignoreUnwantedHtml
                            ) { c -> actions.updateSpeechSettings { it.copy(ignoreUnwantedHtml = c) } }
                            SpeechToggleRow(
                                title = "Ignore navigation menus and ads",
                                subtitle = "Exclude nav bars and ad containers from HTML text extraction.",
                                checked = sp.ignoreNavAndAds
                            ) { c -> actions.updateSpeechSettings { it.copy(ignoreNavAndAds = c) } }
                            SpeechToggleRow(
                                title = "Text normalization (numbers, %, abbreviations)",
                                subtitle = "Expand Dr., Prof., vs., i.e., e.g., km/h, and % naturally.",
                                checked = sp.normalizeTextRules
                            ) { c -> actions.updateSpeechSettings { it.copy(normalizeTextRules = c) } }
                        }
                    }
                    item {
                        CustomRulesAndPreviewCard(state = state, actions = actions)
                    }
                }

                SpeechCategory.PAUSES -> {
                    item {
                        SpeechSectionCard("Transition Delays (Milliseconds & Seconds)") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Intra-paragraph sentence gap", style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        "Fixed at 0 ms in Continuous Narration Mode so sentences never stall.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    "0 ms (0.0 s)",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            SpeechSliderRow(
                                label = "Paragraph Transition Delay",
                                valueLabel = "${sp.paragraphPauseMs} ms (${formatTenths(sp.paragraphPauseMs / 1000f)} s)",
                                value = sp.paragraphPauseMs.toFloat(),
                                range = 0f..3000f,
                                steps = 29
                            ) { v ->
                                val stepped = ((v / 100f).roundToInt() * 100).coerceIn(0, 3000)
                                actions.updateSpeechSettings { it.copy(paragraphPauseMs = stepped) }
                            }
                            SpeechSliderRow(
                                label = "Chapter Transition Delay (Optional)",
                                valueLabel = "${sp.chapterPauseMs} ms (${formatTenths(sp.chapterPauseMs / 1000f)} s)",
                                value = sp.chapterPauseMs.toFloat(),
                                range = 0f..4000f,
                                steps = 39
                            ) { v ->
                                val stepped = ((v / 100f).roundToInt() * 100).coerceIn(0, 4000)
                                actions.updateSpeechSettings { it.copy(chapterPauseMs = stepped) }
                            }
                        }
                    }
                    item {
                        SpeechSectionCard("Chapter Transitions & Interruptions") {
                            SpeechToggleRow(
                                title = "Play short transition chime between chapters",
                                subtitle = "Gentle dual-tone acoustic bell before new chapter starts.",
                                checked = sp.chapterTransitionChime
                            ) { c -> actions.updateSpeechSettings { it.copy(chapterTransitionChime = c) } }
                            SpeechToggleRow(
                                title = "Speak chapter title announcements",
                                subtitle = "Announce the chapter title aloud when entering a new chapter.",
                                checked = sp.announceChapterTitles
                            ) { c -> actions.updateSpeechSettings { it.copy(announceChapterTitles = c) } }
                            SpeechSliderRow(
                                label = "Interruption pause delay",
                                valueLabel = "${sp.interruptionDelayMs} ms",
                                value = sp.interruptionDelayMs.toFloat(),
                                range = 0f..2000f
                            ) { v -> actions.updateSpeechSettings { it.copy(interruptionDelayMs = (v / 50f).roundToInt() * 50) } }
                            SpeechToggleRow(
                                title = "Pause for navigation directions & alerts",
                                subtitle = "Step aside cleanly during turn-by-turn or system alerts.",
                                checked = sp.pauseForNavAndAlerts
                            ) { c -> actions.updateSpeechSettings { it.copy(pauseForNavAndAlerts = c) } }
                            SpeechToggleRow(
                                title = "Audio ducking on transient alerts",
                                subtitle = "Lower volume instead of stopping abruptly where supported.",
                                checked = sp.audioDuckingEnabled
                            ) { c -> actions.updateSpeechSettings { it.copy(audioDuckingEnabled = c) } }
                            SpeechSliderRow(
                                label = "Duck volume during notifications",
                                valueLabel = "${sp.notificationVolumeDuckPercent}%",
                                value = sp.notificationVolumeDuckPercent.toFloat(),
                                range = 10f..100f
                            ) { v -> actions.updateSpeechSettings { it.copy(notificationVolumeDuckPercent = v.roundToInt()) } }
                            SpeechToggleRow(
                                title = "Resume automatically after interruption",
                                subtitle = "Restart speech cleanly once call/navigation focus clears.",
                                checked = sp.resumeAfterInterruption
                            ) { c -> actions.updateSpeechSettings { it.copy(resumeAfterInterruption = c) } }
                        }
                    }
                }

                SpeechCategory.REPEAT -> {
                    item {
                        SpeechSectionCard("Document, Chapter & Playlist Repeat") {
                            Text("Primary Repeat Mode", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RepeatMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = repeat.repeatMode == mode,
                                        onClick = { actions.updateRepeatConfig { it.copy(repeatMode = mode) } },
                                        label = { Text(mode.label) }
                                    )
                                }
                            }
                            SpeechToggleRow(
                                title = "Shuffle playlist",
                                subtitle = "Pick a random next library book when Playlist mode advances.",
                                checked = repeat.shufflePlaylist
                            ) { c -> actions.updateRepeatConfig { it.copy(shufflePlaylist = c) } }
                            SpeechSliderRow(
                                label = "Document / Chapter repeat bound (prevents infinite loop)",
                                valueLabel = "${repeat.documentRepeatCount}x",
                                value = repeat.documentRepeatCount.toFloat(),
                                range = 1f..10f
                            ) { v -> actions.updateRepeatConfig { it.copy(documentRepeatCount = v.roundToInt()) } }
                        }
                    }
                    item {
                        SpeechSectionCard("Sentence & Paragraph Loop Drills") {
                            SpeechToggleRow(
                                title = "Repeat each sentence",
                                subtitle = "Speak each sentence multiple times for language study.",
                                checked = repeat.repeatEachSentence
                            ) { c -> actions.updateRepeatConfig { it.copy(repeatEachSentence = c) } }
                            SpeechSliderRow(
                                label = "Sentence repeat count",
                                valueLabel = "${repeat.sentenceRepeatCount}x",
                                value = repeat.sentenceRepeatCount.toFloat(),
                                range = 1f..10f
                            ) { v -> actions.updateRepeatConfig { it.copy(sentenceRepeatCount = v.roundToInt()) } }
                            SpeechToggleRow(
                                title = "Repeat each paragraph",
                                subtitle = "Replay finished paragraphs up to the configured count.",
                                checked = repeat.repeatEachParagraph
                            ) { c -> actions.updateRepeatConfig { it.copy(repeatEachParagraph = c) } }
                            SpeechSliderRow(
                                label = "Paragraph repeat count",
                                valueLabel = "${repeat.paragraphRepeatCount}x",
                                value = repeat.paragraphRepeatCount.toFloat(),
                                range = 1f..10f
                            ) { v -> actions.updateRepeatConfig { it.copy(paragraphRepeatCount = v.roundToInt()) } }
                        }
                    }
                }

                SpeechCategory.HEADSET -> {
                    item {
                        SpeechSectionCard("Headset Connection & Media Buttons") {
                            SpeechToggleRow(
                                title = "Start reading when headset connects",
                                subtitle = "Resume active book playback upon wired/Bluetooth plug-in.",
                                checked = sp.startOnHeadsetConnect
                            ) { c -> actions.updateSpeechSettings { it.copy(startOnHeadsetConnect = c) } }
                            SpeechToggleRow(
                                title = "Stop / pause reading when headset disconnects",
                                subtitle = "Prevent speaker playback when headphones unplug.",
                                checked = sp.stopOnHeadsetDisconnect
                            ) { c -> actions.updateSpeechSettings { it.copy(stopOnHeadsetDisconnect = c) } }
                            SpeechToggleRow(
                                title = "Wired headset button controls",
                                subtitle = "Accept inline mic play/pause/skip button events.",
                                checked = sp.wiredHeadsetButtons
                            ) { c -> actions.updateSpeechSettings { it.copy(wiredHeadsetButtons = c) } }
                            SpeechToggleRow(
                                title = "Bluetooth media button controls",
                                subtitle = "Accept AVRCP play/pause/next/prev commands via Media3.",
                                checked = sp.bluetoothHeadsetButtons
                            ) { c -> actions.updateSpeechSettings { it.copy(bluetoothHeadsetButtons = c) } }
                            SpeechSliderRow(
                                label = "Sentences skipped per Next / Prev press",
                                valueLabel = "${sp.skipSentenceCount} sentence(s)",
                                value = sp.skipSentenceCount.toFloat(),
                                range = 1f..10f
                            ) { v -> actions.updateSpeechSettings { it.copy(skipSentenceCount = v.roundToInt()) } }
                            Text("Play/Pause Button Behavior", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PlayPauseBehavior.entries.forEach { beh ->
                                    FilterChip(
                                        selected = sp.playPauseBehavior == beh,
                                        onClick = { actions.updateSpeechSettings { it.copy(playPauseBehavior = beh) } },
                                        label = { Text(beh.label) }
                                    )
                                }
                            }
                            SpeechToggleRow(
                                title = "Reverse Previous / Next headset controls",
                                subtitle = "Swap skip direction for inverted earphone button wiring.",
                                checked = sp.reversePrevNext
                            ) { c -> actions.updateSpeechSettings { it.copy(reversePrevNext = c) } }
                            SpeechToggleRow(
                                title = "Assign Bookmark action to headset Next button",
                                subtitle = "Save a bookmark at the current sentence instead of skipping.",
                                checked = sp.headsetBookmarkAction
                            ) { c -> actions.updateSpeechSettings { it.copy(headsetBookmarkAction = c) } }
                        }
                    }
                }

                SpeechCategory.AUDIO -> {
                    item {
                        SpeechSectionCard("Speed & Pitch Memory Scope") {
                            SpeechToggleRow(
                                title = "Remember speech speed and pitch",
                                subtitle = "Persist rate and pitch preferences automatically.",
                                checked = sp.rememberSpeedAndPitch
                            ) { c -> actions.updateSpeechSettings { it.copy(rememberSpeedAndPitch = c) } }
                            Text("Memory Scope", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SettingsScope.entries.forEach { scope ->
                                    FilterChip(
                                        selected = sp.settingsScope == scope,
                                        onClick = { actions.updateSpeechSettings { it.copy(settingsScope = scope) } },
                                        label = { Text(scope.label) }
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SpeechSectionCard("Audio Stream, Focus & Background Mixing") {
                            Text("Audio Output Stream (Android / Media3)", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AudioOutputStreamMode.entries.forEach { stream ->
                                    FilterChip(
                                        selected = sp.audioOutputStream == stream,
                                        onClick = { actions.updateSpeechSettings { it.copy(audioOutputStream = stream) } },
                                        label = { Text(stream.label) }
                                    )
                                }
                            }
                            Text("Background Music Behavior", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                BackgroundMusicBehavior.entries.forEach { b ->
                                    FilterChip(
                                        selected = sp.backgroundMusicBehavior == b,
                                        onClick = { actions.updateSpeechSettings { it.copy(backgroundMusicBehavior = b) } },
                                        label = { Text(b.label) }
                                    )
                                }
                            }
                            SpeechToggleRow(
                                title = "Enable Android Audio Focus management",
                                subtitle = "Respect OS audio focus gain/loss transitions.",
                                checked = sp.audioFocusEnabled
                            ) { c -> actions.updateSpeechSettings { it.copy(audioFocusEnabled = c) } }
                            SpeechToggleRow(
                                title = "Music ducking",
                                subtitle = "Temporarily attenuate background audio on transient interruptions.",
                                checked = sp.musicDucking
                            ) { c -> actions.updateSpeechSettings { it.copy(musicDucking = c) } }
                            SpeechSliderRow(
                                label = "Playback output volume",
                                valueLabel = "${(sp.playbackVolume * 100).roundToInt()}%",
                                value = sp.playbackVolume,
                                range = 0.1f..1.0f
                            ) { v -> actions.setPlaybackVolume(v) }
                        }
                    }
                    item {
                        SpeechSectionCard("Output Device Selection & Audio Diagnostics") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Available Audio Devices", style = MaterialTheme.typography.labelMedium)
                                OutlinedButton(onClick = { actions.refreshAudioDevices() }) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Refresh")
                                }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = sp.preferredOutputDevice == null,
                                    onClick = { actions.selectAudioOutputDevice(null) },
                                    label = { Text("System Default") }
                                )
                                state.availableAudioOutputs.forEach { dev ->
                                    FilterChip(
                                        selected = sp.preferredOutputDevice == dev,
                                        onClick = { actions.selectAudioOutputDevice(dev) },
                                        label = { Text(dev) }
                                    )
                                }
                            }
                            HorizontalDivider()
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = { actions.runAudioDiagnostics() }) {
                                    Icon(Icons.Rounded.GraphicEq, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Play Audio Test Chime")
                                }
                                OutlinedButton(onClick = {
                                    actions.setShowSpeechSettingsScreen(false)
                                    actions.setShowDiagnosticsScreen(true)
                                }) {
                                    Text("Open Live TTS Diagnostics")
                                }
                            }
                            state.audioDiagnosticsResult?.let { res ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Text(
                                        text = res,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Restore Default Speech Settings?") },
            text = { Text("This resets Start, Reading, Pauses, Repeat, Headset, and Audio preferences to safe defaults without deleting your library or custom dictionaries.") },
            confirmButton = {
                Button(onClick = {
                    actions.restoreDefaultSpeechSettings()
                    showResetConfirm = false
                }) { Text("Restore Defaults") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CustomRulesAndPreviewCard(
    state: OneReadUiState,
    actions: OneReadActions
) {
    val sp = state.speechSettings
    val rules = remember(sp.customReadingRulesJson) {
        runCatching { customRulesJson.decodeFromString<List<CustomReadingRule>>(sp.customReadingRulesJson) }
            .getOrDefault(emptyList())
    }
    var newPattern by remember { mutableStateOf("") }
    var newReplacement by remember { mutableStateOf("") }
    var isRegex by remember { mutableStateOf(false) }
    var sampleInput by remember {
        mutableStateOf("Dr. Chen read 15% of Ch. 3[1] [voice:calm] (pronounced Shoo-en-jee) at 40 km/h.")
    }

    val previewResult = remember(
        sampleInput,
        sp,
        rules,
        state.pronunciationDictionaries,
        state.pronunciationEntries
    ) {
        PronunciationPipeline.transformText(
            originalText = sampleInput,
            bookId = state.activeReader?.book?.id,
            fallbackLanguage = state.settings.defaultLanguage,
            activeModelId = state.playback.activeModelId,
            settings = sp,
            dictionaries = state.pronunciationDictionaries,
            entries = state.pronunciationEntries,
            customRules = rules
        )
    }

    SpeechSectionCard("Custom Reading Rules & Transformation Preview") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newPattern,
                onValueChange = { newPattern = it },
                label = { Text("Find / Symbol / Regex") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = newReplacement,
                onValueChange = { newReplacement = it },
                label = { Text("Spoken Form") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    if (newPattern.isNotBlank()) {
                        actions.updateCustomReadingRules(
                            rules + CustomReadingRule(newPattern.trim(), newReplacement.trim(), isRegex = isRegex, enabled = true)
                        )
                        newPattern = ""
                        newReplacement = ""
                    }
                }
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null)
                Text("Add")
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = isRegex, onCheckedChange = { isRegex = it })
            Spacer(Modifier.width(8.dp))
            Text("Treat pattern as Regular Expression", style = MaterialTheme.typography.bodySmall)
        }
        rules.forEachIndexed { idx, r ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${if (r.isRegex) "regex: " else ""}\"${r.pattern}\" → \"${r.replacement}\"",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = {
                    actions.updateCustomReadingRules(rules.filterIndexed { i, _ -> i != idx })
                }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Rule")
                }
            }
        }

        HorizontalDivider()
        Text("Live Reading Transformation Preview", style = MaterialTheme.typography.labelMedium)
        OutlinedTextField(
            value = sampleInput,
            onValueChange = { sampleInput = it },
            label = { Text("Sample Source Text") },
            modifier = Modifier.fillMaxWidth()
        )
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Transformed TTS Input:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                Text(previewResult.spokenText, style = MaterialTheme.typography.bodyMedium)
                if (previewResult.appliedRules.isNotEmpty()) {
                    Text(
                        "Applied: ${previewResult.appliedRules.joinToString { "${it.original}->${it.replacement}" }}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        OutlinedButton(onClick = { actions.readEditorText(previewResult.spokenText, "Speech Rules Test") }) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Speak Transformed Preview")
        }
    }
}

private val highlightColorOptions: List<Pair<String, Long>> = listOf(
    "Theme Default" to 0L,
    "Amber Gold" to 0xFFF4B942,
    "Sky Blue" to 0xFF4BA3E3,
    "Emerald" to 0xFF49B675,
    "Lavender" to 0xFFA584E8,
    "Rose" to 0xFFE56B8B
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DualLayerHighlightSettingsCard(
    state: OneReadUiState,
    actions: OneReadActions
) {
    val sp = state.speechSettings
    val rs = state.settings
    SpeechSectionCard("Dual-Layer Sentence + Word Highlighting") {
        SpeechToggleRow(
            title = "Sentence highlight layer",
            subtitle = "Keep the entire spoken sentence highlighted underneath words.",
            checked = sp.highlightSentenceEnabled
        ) { c -> actions.updateSpeechSettings { it.copy(highlightSentenceEnabled = c) } }

        SpeechToggleRow(
            title = "Word highlight layer (approximate acoustic + phonetic sync)",
            subtitle = "Move a second highlight word-by-word inside the active sentence using PCM energy & phonetic timing.",
            checked = sp.highlightSpokenWords
        ) { c -> actions.updateSpeechSettings { it.copy(highlightSpokenWords = c) } }

        SpeechToggleRow(
            title = "Advance sentence highlight immediately",
            subtitle = "Snap highlight forward without lag as each sentence completes.",
            checked = sp.highlightNextSentenceImmediately
        ) { c -> actions.updateSpeechSettings { it.copy(highlightNextSentenceImmediately = c) } }

        SpeechToggleRow(
            title = "Highlight next sentence in advance",
            subtitle = "Show a subtle preview tint on the upcoming sentence before it begins.",
            checked = sp.highlightNextSentenceInAdvance
        ) { c -> actions.updateSpeechSettings { it.copy(highlightNextSentenceInAdvance = c) } }

        SpeechToggleRow(
            title = "Smooth highlight animation",
            subtitle = "Animate word and sentence highlight transitions during playback.",
            checked = sp.highlightAnimationEnabled
        ) { c -> actions.updateSpeechSettings { it.copy(highlightAnimationEnabled = c) } }

        SpeechToggleRow(
            title = "Automatic scrolling",
            subtitle = "Automatically keep the active spoken sentence in view.",
            checked = sp.autoScrollActiveSentence
        ) { c -> actions.updateSpeechSettings { it.copy(autoScrollActiveSentence = c) } }

        SpeechToggleRow(
            title = "Center active sentence",
            subtitle = "Position the active spoken paragraph comfortably near screen center.",
            checked = rs.sentenceCentering
        ) { c -> actions.updateSettings { it.copy(sentenceCentering = c) } }

        Text("Sentence Highlight Color", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            highlightColorOptions.forEach { (label, argb) ->
                FilterChip(
                    selected = sp.sentenceHighlightColor == argb,
                    onClick = { actions.updateSpeechSettings { it.copy(sentenceHighlightColor = argb) } },
                    label = { Text(label) }
                )
            }
        }

        Text("Word Highlight Color", style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            highlightColorOptions.forEach { (label, argb) ->
                FilterChip(
                    selected = sp.wordHighlightColor == argb,
                    onClick = { actions.updateSpeechSettings { it.copy(wordHighlightColor = argb) } },
                    label = { Text(label) }
                )
            }
        }

        SpeechSliderRow(
            label = "Sentence highlight opacity",
            valueLabel = "${(sp.sentenceHighlightOpacity * 100).roundToInt()}%",
            value = sp.sentenceHighlightOpacity,
            range = 0.05f..0.60f
        ) { v -> actions.updateSpeechSettings { it.copy(sentenceHighlightOpacity = (v * 20f).roundToInt() / 20f) } }

        SpeechSliderRow(
            label = "Word highlight opacity",
            valueLabel = "${(sp.wordHighlightOpacity * 100).roundToInt()}%",
            value = sp.wordHighlightOpacity,
            range = 0.15f..0.85f
        ) { v -> actions.updateSpeechSettings { it.copy(wordHighlightOpacity = (v * 20f).roundToInt() / 20f) } }

        SpeechSliderRow(
            label = "Highlight corner radius",
            valueLabel = "${sp.highlightCornerRadiusDp.roundToInt()} dp",
            value = sp.highlightCornerRadiusDp,
            range = 0f..16f
        ) { v -> actions.updateSpeechSettings { it.copy(highlightCornerRadiusDp = v.roundToInt().toFloat()) } }

        SpeechSliderRow(
            label = "Highlighted text contrast",
            valueLabel = "${(sp.highlightTextContrast * 100).roundToInt()}%",
            value = sp.highlightTextContrast,
            range = 0f..1f
        ) { v -> actions.updateSpeechSettings { it.copy(highlightTextContrast = (v * 10f).roundToInt() / 10f) } }
    }
}

@Composable
private fun SpeechSectionCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SpeechToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SpeechSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            steps = steps
        )
    }
}

private fun formatTenths(v: Float): String {
    val tenths = (v * 10f).roundToInt()
    val whole = tenths / 10
    val frac = kotlin.math.abs(tenths % 10)
    return "$whole.$frac"
}
