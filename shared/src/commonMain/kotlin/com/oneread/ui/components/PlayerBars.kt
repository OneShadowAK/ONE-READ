package com.oneread.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.oneread.app.AppTab
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.PlaybackPanelMode
import com.oneread.database.RepeatMode
import com.oneread.database.SpeechProvider
import com.oneread.database.VoiceGender
import com.oneread.models.VerifiedModelCatalog
import com.oneread.speech.AlignmentSource
import com.oneread.speech.PlaybackLifecycleState
import kotlin.math.roundToInt

/**
 * Persistent mini-player bar synchronized with the authoritative [PlaybackLifecycleState].
 */
@Composable
fun MiniPlayerBar(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val pb = state.playback
    if (!pb.isActive) return
    val panelMode = state.speechSettings.playbackPanelMode
    if (panelMode == PlaybackPanelMode.FLOATING) return

    val queueFrac = if (pb.totalQueuedSentences > 0) {
        ((pb.currentQueueIndex + 1).toFloat() / pb.totalQueuedSentences).coerceIn(0f, 1f)
    } else 0f

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val isNarrow = maxWidth < 460.dp
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (isNarrow) 8.dp else 12.dp, vertical = 6.dp)
                .clickable { actions.setFullPlayerOpen(true) },
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            tonalElevation = 2.dp
        ) {
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = if (isNarrow) 8.dp else 12.dp, vertical = if (panelMode == PlaybackPanelMode.COMPACT) 4.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isNarrow) {
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = pb.bookTitle,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (panelMode != PlaybackPanelMode.COMPACT) {
                            val alignTag = if (state.speechSettings.highlightSpokenWords && pb.alignmentSource != null) {
                                if (pb.alignmentSource == AlignmentSource.EXACT_TIMESTAMPS) " · Word sync" else " · Word sync (approx)"
                            } else ""
                            val voiceTag = pb.activeSpeakerName?.takeIf { it.isNotBlank() } ?: pb.narratorLabel
                            val subtitle = when {
                                pb.unavailableVoiceReason != null -> pb.unavailableVoiceReason!!
                                pb.playbackState == PlaybackLifecycleState.LOADING -> "Loading voice engine…"
                                pb.playbackState == PlaybackLifecycleState.BUFFERING || pb.isSynthesizing -> "Synthesizing ($voiceTag)…"
                                else -> "${pb.chapterTitle} · $voiceTag · ${formatRate(pb.speed)}$alignTag"
                            }
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pb.unavailableVoiceReason != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (!isNarrow && panelMode != PlaybackPanelMode.COMPACT) {
                        IconButton(onClick = { actions.previousSentence() }) {
                            Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous sentence")
                        }
                    }
                    FilledIconButton(onClick = { actions.togglePlayPause() }) {
                        Icon(
                            imageVector = if (pb.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (pb.isPlaying) "Pause" else "Play"
                        )
                    }
                    IconButton(onClick = { actions.nextSentence() }) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next sentence")
                    }
                    if (!isNarrow && panelMode != PlaybackPanelMode.COMPACT && pb.bookId != null) {
                        IconButton(onClick = {
                            actions.addBookmark(
                                label = "Sentence ${pb.sentenceIndex + 1}",
                                paragraphIndex = pb.paragraphIndex.coerceAtLeast(0),
                                sentenceIndex = pb.sentenceIndex.coerceAtLeast(0)
                            )
                        }) {
                            Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Bookmark current sentence")
                        }
                    }
                    IconButton(onClick = { actions.setFullPlayerOpen(true) }) {
                        Icon(Icons.Rounded.ExpandLess, contentDescription = "Expand player")
                    }
                    IconButton(onClick = { actions.stopPlayback() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Stop")
                    }
                }
                LinearProgressIndicator(
                    progress = { queueFrac },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

/**
 * Draggable in-app Floating Overlay Playback Widget when FLOATING mode is active.
 */
@Composable
fun FloatingPlaybackOverlay(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val pb = state.playback
    if (!pb.isActive || state.speechSettings.playbackPanelMode != PlaybackPanelMode.FLOATING) return

    var offsetX by remember { mutableStateOf(24f) }
    var offsetY by remember { mutableStateOf(96f) }

    Surface(
        modifier = modifier
            .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    offsetX += dragAmount.x
                    offsetY += dragAmount.y
                }
            },
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
        tonalElevation = 6.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(Icons.Rounded.DragIndicator, contentDescription = "Drag", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            IconButton(onClick = { actions.previousSentence() }) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Prev")
            }
            FilledIconButton(onClick = { actions.togglePlayPause() }) {
                Icon(if (pb.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = "Play/Pause")
            }
            IconButton(onClick = { actions.nextSentence() }) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next")
            }
            IconButton(onClick = {
                actions.addBookmark("Sentence ${pb.sentenceIndex + 1}", pb.paragraphIndex.coerceAtLeast(0), pb.sentenceIndex.coerceAtLeast(0))
            }) {
                Icon(Icons.Rounded.BookmarkAdd, contentDescription = "Bookmark")
            }
            IconButton(onClick = { actions.setFullPlayerOpen(true) }) {
                Icon(Icons.Rounded.ExpandLess, contentDescription = "Expand")
            }
            IconButton(onClick = { actions.stopPlayback() }) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FullAudiobookPlayerSheet(
    state: OneReadUiState,
    actions: OneReadActions
) {
    if (!state.isFullPlayerOpen) return
    val pb = state.playback
    var showChapterPicker by remember { mutableStateOf(false) }

    val activeLanguage = pb.language.ifBlank { state.settings.defaultLanguage }
    val readyModels = remember(state.models, activeLanguage) {
        state.models.filter { m ->
            m.installStatus.isReady && (VerifiedModelCatalog.findSpec(m.id)?.supportsLanguage(activeLanguage) ?: (m.language == activeLanguage))
        }.ifEmpty {
            state.models.filter { it.installStatus.isReady }
        }
    }

    var modelMenuOpen by remember { mutableStateOf(false) }
    var voiceMenuOpen by remember { mutableStateOf(false) }
    var sysEngineMenuOpen by remember { mutableStateOf(false) }
    var sysVoiceMenuOpen by remember { mutableStateOf(false) }
    val usingSystemTts = state.speechSettings.speechProvider == SpeechProvider.ANDROID_SYSTEM_TTS && state.systemTtsSupported
    var saveForCurrentBook by remember(pb.bookId, pb.isPerBookVoiceOverride) {
        mutableStateOf(pb.isPerBookVoiceOverride)
    }

    val currentModelId = pb.activeModelId ?: readyModels.firstOrNull()?.id
    val currentModel = readyModels.firstOrNull { it.id == currentModelId }
    val currentModelSpec = currentModelId?.let { VerifiedModelCatalog.findSpec(it) }
    val availableSpeakers = remember(currentModelId) {
        if (currentModelId == null) emptyList() else VerifiedModelCatalog.speakerOptionsFor(currentModelId)
    }
    val selectedSpeaker = availableSpeakers.firstOrNull { it.speakerId == pb.activeSpeakerId }
        ?: availableSpeakers.firstOrNull()

    // Auto-select sole voice when a single-speaker Sherpa model becomes active
    LaunchedEffect(currentModelId, availableSpeakers.size, usingSystemTts) {
        if (!usingSystemTts && currentModelId != null && availableSpeakers.size == 1 && pb.activeSpeakerId != availableSpeakers[0].speakerId) {
            actions.switchActiveVoice(currentModelId, availableSpeakers[0].speakerId, saveForCurrentBook)
        }
    }

    ModalBottomSheet(
        onDismissRequest = { actions.setFullPlayerOpen(false) },
        containerColor = MaterialTheme.colorScheme.surface
    ) {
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pb.bookTitle.ifBlank { "Audiobook Player" },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${pb.chapterTitle} · Sentence ${pb.currentQueueIndex + 1}/${pb.totalQueuedSentences.coerceAtLeast(1)} · ${pb.playbackState.name}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = {
                    actions.setFullPlayerOpen(false)
                    actions.setShowSpeechSettingsScreen(true)
                }) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Speech Settings")
                }
                TextButton(onClick = { showChapterPicker = !showChapterPicker }) {
                    Text("Chapters")
                }
            }

            if (showChapterPicker && state.activeReader != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        state.activeReader.chapters.take(10).forEach { ch ->
                            TextButton(
                                onClick = {
                                    actions.selectChapter(ch.chapterIndex)
                                    showChapterPicker = false
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = ch.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (ch.chapterIndex == state.activeReader.currentChapterIndex) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }

            if (pb.unavailableVoiceReason != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = pb.unavailableVoiceReason!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = {
                            actions.setFullPlayerOpen(false)
                            actions.closeReader()
                            actions.selectTab(AppTab.VOICE_STUDIO)
                        }) {
                            Text("Open Voice Studio")
                        }
                    }
                }
            }

            if (state.ttsDiagnostics.isSlowerThanRealtime && !state.ttsDiagnostics.performanceWarning.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.ttsDiagnostics.performanceWarning!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            val posSec = pb.positionMs / 1000L
            val durSec = pb.durationMs / 1000L
            Column {
                LinearProgressIndicator(
                    progress = {
                        if (pb.totalQueuedSentences > 0) {
                            (pb.currentQueueIndex + 1).toFloat() / pb.totalQueuedSentences
                        } else 0f
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when (pb.playbackState) {
                            PlaybackLifecycleState.LOADING -> "Loading engine…"
                            PlaybackLifecycleState.BUFFERING -> "Synthesizing…"
                            else -> "${posSec}s / ${durSec}s · ${pb.prebufferedSentenceCount} queued ahead"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    pb.lastSynthesisLatencyMs?.let { ms ->
                        Text(
                            text = "Synth ${ms}ms · ${pb.language.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Primary Transport Controls
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { actions.previousSentence() }) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous sentence", modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = { actions.rewind10s() }) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "Rewind 10s", modifier = Modifier.size(30.dp))
                }
                FilledIconButton(
                    onClick = { actions.togglePlayPause() },
                    modifier = Modifier.size(58.dp)
                ) {
                    Icon(
                        imageVector = if (pb.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (pb.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(32.dp)
                    )
                }
                IconButton(onClick = { actions.forward10s() }) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10s", modifier = Modifier.size(30.dp))
                }
                IconButton(onClick = { actions.nextSentence() }) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next sentence", modifier = Modifier.size(30.dp))
                }
            }

            // Dependent Model & Voice Selectors
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.align(Alignment.CenterVertically),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(
                                "Voice & Model Selector",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (!usingSystemTts) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                state.voiceProfiles.forEach { profile ->
                                    FilterChip(
                                        selected = pb.narratorId == profile.id && !pb.isPerBookVoiceOverride,
                                        onClick = { actions.switchNarrator(profile.id) },
                                        label = {
                                            Text(
                                                profile.displayName.removeSuffix(" Narrator"),
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (state.systemTtsSupported) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SpeechProvider.entries.forEach { provider ->
                                FilterChip(
                                    selected = state.speechSettings.speechProvider == provider,
                                    onClick = { actions.switchSpeechProvider(provider) },
                                    label = {
                                        Text(
                                            if (provider == SpeechProvider.SHERPA_ONNX) "Sherpa-ONNX Offline" else "Android System TTS"
                                        )
                                    }
                                )
                            }
                        }
                    }

                    if (usingSystemTts) {
                        val activeSysVoice = state.systemTtsVoices.firstOrNull {
                            it.id.equals(state.speechSettings.systemTtsVoiceId, ignoreCase = true)
                        } ?: state.systemTtsActiveVoice ?: state.systemTtsVoices.firstOrNull()
                        val activeSysEngine = state.systemTtsEngines.firstOrNull {
                            it.packageName == (state.speechSettings.systemTtsEnginePackage ?: activeSysVoice?.enginePackage)
                        }

                        if (state.systemTtsEngines.isNotEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = { sysEngineMenuOpen = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Engine: ${activeSysEngine?.displayName ?: activeSysVoice?.engineName ?: "System Default"}",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        activeSysEngine?.packageName?.let { pkg ->
                                            Text(
                                                text = pkg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose TTS engine")
                                }
                                DropdownMenu(expanded = sysEngineMenuOpen, onDismissRequest = { sysEngineMenuOpen = false }) {
                                    state.systemTtsEngines.forEach { eng ->
                                        DropdownMenuItem(
                                            text = { Text("${eng.displayName} (${eng.packageName})") },
                                            onClick = {
                                                sysEngineMenuOpen = false
                                                actions.refreshSystemTtsCatalog(eng.packageName)
                                                actions.selectSystemTtsVoice(eng.packageName, null, null, null, activateProvider = true)
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        if (state.systemTtsVoices.isEmpty()) {
                            OutlinedButton(
                                onClick = { actions.refreshSystemTtsCatalog(state.speechSettings.systemTtsEnginePackage) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Discover Android System Voices")
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    OutlinedButton(
                                        onClick = { sysVoiceMenuOpen = true },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Voice: ${activeSysVoice?.name ?: "Select System Voice"}",
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            activeSysVoice?.let { sv ->
                                                val genderStr = sv.genderLabel?.let { " · $it" }.orEmpty()
                                                Text(
                                                    text = "${sv.localeTag} · ${sv.offlineLabel}$genderStr · ${sv.id}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose system voice")
                                    }
                                    DropdownMenu(expanded = sysVoiceMenuOpen, onDismissRequest = { sysVoiceMenuOpen = false }) {
                                        state.systemTtsVoices.take(30).forEach { sv ->
                                            val genderStr = sv.genderLabel?.let { " · $it" }.orEmpty()
                                            DropdownMenuItem(
                                                text = {
                                                    Column {
                                                        Text(
                                                            sv.name,
                                                            fontWeight = if (sv.id == activeSysVoice?.id) FontWeight.Bold else FontWeight.Normal
                                                        )
                                                        Text(
                                                            "${sv.engineName} · ${sv.localeTag} · ${sv.offlineLabel}$genderStr",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    sysVoiceMenuOpen = false
                                                    actions.selectSystemTtsVoice(
                                                        enginePackage = sv.enginePackage,
                                                        voiceId = sv.id,
                                                        localeTag = sv.localeTag,
                                                        voiceName = sv.name,
                                                        activateProvider = true
                                                    )
                                                }
                                            )
                                        }
                                    }
                                }
                                activeSysVoice?.let { sv ->
                                    IconButton(onClick = {
                                        actions.previewSystemTtsVoice(sv.enginePackage, sv.id, sv.localeTag)
                                    }) {
                                        Icon(Icons.Rounded.VolumeUp, contentDescription = "Preview system voice")
                                    }
                                }
                            }
                        }
                    } else if (readyModels.isEmpty()) {
                        Text(
                            "No installed voice models ready for '${activeLanguage.uppercase()}'. Download a model in Voice Studio.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        // 1. Model Selector Dropdown (filtered to installed & verified models)
                        Box(modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(
                                onClick = { modelMenuOpen = true },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Model: ${currentModel?.name ?: "Select Installed Model"}",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    currentModelSpec?.let { spec ->
                                        Text(
                                            text = "${spec.family} · ${spec.localeTag} · ${spec.quantization} · ${spec.speakerCount} voice(s)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose model")
                            }
                            DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                                readyModels.forEach { m ->
                                    val spk = VerifiedModelCatalog.findSpec(m.id)
                                    val defaultSid = VerifiedModelCatalog.speakerOptionsFor(m.id).firstOrNull()?.speakerId ?: m.speakerId
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(m.name, fontWeight = if (m.id == currentModelId) FontWeight.Bold else FontWeight.Normal)
                                                Text(
                                                    "${spk?.family ?: m.engineType.name} · ${spk?.localeTag ?: m.language} · ${spk?.speakerCount ?: 1} voice(s)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        },
                                        onClick = {
                                            modelMenuOpen = false
                                            actions.switchActiveVoice(m.id, defaultSid, saveForCurrentBook)
                                        }
                                    )
                                }
                            }
                        }

                        // 2. Dependent Voice / Speaker Selector (dynamically repopulated per model)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                val genderBadge = selectedSpeaker?.gender?.takeIf { it != VoiceGender.MULTI }?.let { " · ${it.name}" }.orEmpty()
                                OutlinedButton(
                                    onClick = { if (availableSpeakers.size > 1) voiceMenuOpen = true },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Voice: ${selectedSpeaker?.name ?: "Default"}$genderBadge",
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (availableSpeakers.size <= 1) "Single built-in voice (auto-selected)" else "${availableSpeakers.size} selectable voices in this model",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (availableSpeakers.size > 1) {
                                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Choose voice")
                                    }
                                }
                                DropdownMenu(expanded = voiceMenuOpen, onDismissRequest = { voiceMenuOpen = false }) {
                                    availableSpeakers.forEach { spk ->
                                        val isCur = spk.speakerId == pb.activeSpeakerId
                                        val gTag = if (spk.gender != VoiceGender.MULTI) " (${spk.gender.name})" else ""
                                        val defaultTag = if (spk.speakerId == (currentModel?.speakerId ?: 0)) " ★ Default" else ""
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = "${spk.name}$gTag$defaultTag",
                                                    fontWeight = if (isCur) FontWeight.Bold else FontWeight.Normal
                                                )
                                            },
                                            onClick = {
                                                voiceMenuOpen = false
                                                if (currentModelId != null) {
                                                    actions.switchActiveVoice(currentModelId, spk.speakerId, saveForCurrentBook)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            if (currentModelId != null) {
                                IconButton(onClick = {
                                    actions.previewModelVoice(currentModelId, selectedSpeaker?.speakerId ?: 0)
                                }) {
                                    Icon(Icons.Rounded.VolumeUp, contentDescription = "Preview selected voice")
                                }
                            }
                        }

                        if (pb.bookId != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Save voice choice for this book only", style = MaterialTheme.typography.bodySmall)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (pb.isPerBookVoiceOverride) {
                                        TextButton(onClick = { actions.clearPerBookVoiceOverride() }) { Text("Reset") }
                                    }
                                    Switch(
                                        checked = saveForCurrentBook,
                                        onCheckedChange = { checked ->
                                            saveForCurrentBook = checked
                                            if (!checked && pb.isPerBookVoiceOverride) {
                                                actions.clearPerBookVoiceOverride()
                                            } else if (checked && currentModelId != null) {
                                                actions.switchActiveVoice(currentModelId, selectedSpeaker?.speakerId ?: 0, saveForBook = true)
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Speed, Pitch & Volume Sliders
            PlayerSliderRow("Speed", formatRate(pb.speed), pb.speed, 0.5f..2.5f) { v ->
                actions.setPlaybackSpeed((v * 20f).roundToInt() / 20f)
            }
            PlayerSliderRow("Pitch", formatRate(pb.pitch), pb.pitch, 0.7f..1.45f) { v ->
                actions.setPlaybackPitch((v * 20f).roundToInt() / 20f)
            }
            PlayerSliderRow("Volume", "${(pb.volume * 100).roundToInt()}%", pb.volume, 0.1f..1.0f) { v ->
                actions.setPlaybackVolume((v * 20f).roundToInt() / 20f)
            }

            // Panel Display Mode Selector
            Text("Panel Mode", style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PlaybackPanelMode.entries.forEach { mode ->
                    FilterChip(
                        selected = state.speechSettings.playbackPanelMode == mode,
                        onClick = { actions.setPlaybackPanelMode(mode) },
                        label = { Text(mode.label) }
                    )
                }
            }

            // Repeat, Sleep Timer, Bookmark, Stop
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = pb.repeatSentence,
                    onClick = { actions.setRepeatSentence(!pb.repeatSentence) },
                    leadingIcon = { Icon(Icons.Rounded.RepeatOne, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Repeat Sentence") }
                )
                FilterChip(
                    selected = state.repeatConfig.repeatMode != RepeatMode.DISABLED,
                    onClick = {
                        val next = when (state.repeatConfig.repeatMode) {
                            RepeatMode.DISABLED -> RepeatMode.CURRENT_CHAPTER
                            RepeatMode.CURRENT_CHAPTER -> RepeatMode.CURRENT_DOCUMENT
                            RepeatMode.CURRENT_DOCUMENT -> RepeatMode.PLAYLIST
                            RepeatMode.PLAYLIST -> RepeatMode.DISABLED
                        }
                        actions.updateRepeatConfig { it.copy(repeatMode = next) }
                    },
                    label = { Text(state.repeatConfig.repeatMode.label) }
                )
                val timerText = pb.sleepTimerRemainingSeconds?.let { sec ->
                    "Sleep: ${sec / 60}m ${sec % 60}s"
                } ?: "Sleep Off"
                AssistChip(
                    onClick = {
                        val nextMin = if (pb.sleepTimerRemainingSeconds == null) state.settings.sleepTimerDefaultMinutes else null
                        actions.setSleepTimer(nextMin)
                    },
                    leadingIcon = { Icon(Icons.Rounded.Timer, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text(timerText) }
                )
                if (pb.bookId != null) {
                    OutlinedButton(onClick = {
                        actions.addBookmark(
                            "Sentence ${pb.sentenceIndex + 1}",
                            pb.paragraphIndex.coerceAtLeast(0),
                            pb.sentenceIndex.coerceAtLeast(0)
                        )
                    }) {
                        Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Bookmark")
                    }
                }
                OutlinedButton(onClick = {
                    actions.stopPlayback()
                    actions.setFullPlayerOpen(false)
                }) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            }

            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Auto-continue to next chapter", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = state.settings.autoNextChapter,
                    onCheckedChange = { enabled ->
                        actions.updateSettings { it.copy(autoNextChapter = enabled) }
                    }
                )
            }
        }
    }
}

@Composable
private fun PlayerSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range
        )
    }
}

private fun formatRate(rate: Float): String {
    val rounded = (rate * 100f).roundToInt() / 100f
    return "${rounded}x"
}
