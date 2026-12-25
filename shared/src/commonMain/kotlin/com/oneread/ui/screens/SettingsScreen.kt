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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oneread.app.AppTab
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.AspectRatioPreset
import com.oneread.database.FontFamilyChoice
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ReadingMode
import com.oneread.database.ThemeMode
import com.oneread.speech.TtsPipelineDiagnostics
import com.oneread.update.UpdateChannel
import com.oneread.update.UpdateConfig
import com.oneread.update.UpdatePhase
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val s = state.settings
    var includeDocsInBackup by remember { mutableStateOf(true) }
    var includeModelsInBackup by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
        }

        // Dedicated Expansion Studios
        item {
            SettingsCard("Dedicated Control Studios") {
                Text(
                    "Open specialized multi-category panels with live previews.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(onClick = { actions.setShowSpeechSettingsScreen(true) }) {
                        Text("Speech & Playback (6 Categories)")
                    }
                    OutlinedButton(onClick = { actions.setShowReaderAppearanceScreen(true) }) {
                        Text("Reader Appearance (12 Themes + Fonts)")
                    }
                    OutlinedButton(onClick = { actions.setShowPronunciationScreen(true) }) {
                        Text("Chinese Pinyin & Pronunciation")
                    }
                }
            }
        }

        // 1. Appearance
        item {
            SettingsCard("1. Appearance") {
                Text("Theme", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = s.themeMode == mode,
                            onClick = { actions.setThemeMode(mode) },
                            label = { Text(mode.label) }
                        )
                    }
                }
            }
        }

        // 2. Reading
        item {
            SettingsCard("2. Reading") {
                Text("Default Reading Mode", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadingMode.entries.forEach { m ->
                        FilterChip(
                            selected = s.readingMode == m,
                            onClick = { actions.setReadingMode(m) },
                            label = { Text(if (m == ReadingMode.CONTINUOUS) "Continuous" else "Paginated") }
                        )
                    }
                }
                Text("Default Viewport Aspect Ratio", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AspectRatioPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = s.aspectRatioPreset == preset,
                            onClick = { actions.setAspectRatioPreset(preset) },
                            label = { Text(preset.label) }
                        )
                    }
                }
                Text("Default Font Family", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FontFamilyChoice.entries.forEach { fam ->
                        FilterChip(
                            selected = s.fontFamily == fam,
                            onClick = { actions.setFontFamily(fam) },
                            label = { Text(fam.label) }
                        )
                    }
                }
                SettingsSliderRow("Default Font Size", "${s.fontSizeSp.roundToInt()} sp", s.fontSizeSp, 13f..32f) { v ->
                    actions.updateSettings { it.copy(fontSizeSp = v) }
                }
                SettingsSliderRow("Default Reading Width", "${s.readingWidthDp} dp", s.readingWidthDp.toFloat(), 420f..1080f) { v ->
                    actions.updateSettings { it.copy(readingWidthDp = v.roundToInt()) }
                }
                SettingsSwitchRow("Keep screen awake while reading", s.keepScreenAwake) { c ->
                    actions.updateSettings { it.copy(keepScreenAwake = c) }
                }
                SettingsSwitchRow("Two-page desktop spread in Paginated mode", s.twoPageDesktop) { c ->
                    actions.updateSettings { it.copy(twoPageDesktop = c) }
                }
            }
        }

        // 3. Audio & Performance
        item {
            SettingsCard("3. Audio & Resource Management") {
                Text("Default Narrator", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.voiceProfiles.forEach { p ->
                        FilterChip(
                            selected = s.defaultNarratorId == p.id,
                            onClick = { actions.switchNarrator(p.id) },
                            label = { Text(p.displayName) }
                        )
                    }
                }
                SettingsSliderRow(
                    "Default Speech Speed",
                    "${((s.defaultSpeechSpeed * 20f).roundToInt() / 20f)}x",
                    s.defaultSpeechSpeed,
                    0.6f..2.0f
                ) { v ->
                    actions.setPlaybackSpeed((v * 20f).roundToInt() / 20f)
                }
                SettingsSliderRow(
                    "Sleep Timer Default",
                    "${s.sleepTimerDefaultMinutes} min",
                    s.sleepTimerDefaultMinutes.toFloat(),
                    5f..90f
                ) { v ->
                    actions.updateSettings { it.copy(sleepTimerDefaultMinutes = v.roundToInt()) }
                }
                SettingsSliderRow(
                    "TTS Inference CPU Threads",
                    "${s.ttsThreads} threads",
                    s.ttsThreads.toFloat(),
                    1f..6f
                ) { v ->
                    actions.updateSettings { it.copy(ttsThreads = v.roundToInt()) }
                }
                SettingsSwitchRow("Auto-continue to next chapter", s.autoNextChapter) { c ->
                    actions.updateSettings { it.copy(autoNextChapter = c) }
                }
                SettingsSwitchRow("Unload TTS model from RAM when stopped", s.unloadUnusedModels) { c ->
                    actions.updateSettings { it.copy(unloadUnusedModels = c) }
                }
                SettingsSwitchRow("Background paragraph pre-synthesis", s.backgroundSynthesisEnabled) { c ->
                    actions.updateSettings { it.copy(backgroundSynthesisEnabled = c) }
                }
                SettingsSwitchRow("Preload next sentence", s.preloadNextSentence) { c ->
                    actions.updateSettings { it.copy(preloadNextSentence = c) }
                }
                SettingsSwitchRow("Preload next paragraph seamlessly", s.preloadNextParagraph) { c ->
                    actions.updateSettings { it.copy(preloadNextParagraph = c) }
                }
                if (s.preloadNextParagraph && !s.lowMemoryMode) {
                    SettingsSliderRow(
                        "Upcoming paragraphs to buffer",
                        "${s.upcomingParagraphCount} paragraph(s)",
                        s.upcomingParagraphCount.toFloat(),
                        1f..5f
                    ) { v ->
                        actions.updateSettings { it.copy(upcomingParagraphCount = v.roundToInt().coerceIn(1, 5)) }
                    }
                }
                SettingsSwitchRow("Low-memory audio synthesis mode", s.lowMemoryMode) { c ->
                    actions.updateSettings { it.copy(lowMemoryMode = c) }
                }
            }
        }

        // 4. Voice Studio
        item {
            SettingsCard("4. Voice Studio") {
                val installedCount = state.models.count { it.installStatus.isReady }
                Text(
                    "$installedCount of ${state.models.size} curated models installed & ready.",
                    style = MaterialTheme.typography.bodyMedium
                )
                SettingsSliderRow(
                    "Max concurrent model downloads",
                    "${s.modelDownloadConcurrency}",
                    s.modelDownloadConcurrency.toFloat(),
                    1f..3f
                ) { v ->
                    actions.updateSettings { it.copy(modelDownloadConcurrency = v.roundToInt().coerceIn(1, 3)) }
                }
                SettingsSwitchRow("Show experimental zero-shot models (ZipVoice / Pocket)", s.showExperimentalModels) { c ->
                    actions.updateSettings { it.copy(showExperimentalModels = c) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { actions.selectTab(AppTab.VOICE_STUDIO) }) {
                        Text("Manage Voice Models")
                    }
                    OutlinedButton(onClick = { actions.retryModelValidation() }) {
                        Text("Retry Model Validation")
                    }
                }
            }
        }

        // 4b. Diagnostics Summary (Phase 4)
        item {
            val diag = state.ttsDiagnostics
            val pb = state.playback
            val clipboard = LocalClipboardManager.current
            val readyCount = state.models.count { it.installStatus.isReady }
            val errorModels = state.models.filter { it.installStatus == ModelInstallStatus.ERROR || it.installStatus == ModelInstallStatus.INCOMPLETE }
            SettingsCard("4b. Engine & Device Diagnostics") {
                Text(
                    "ABI: ${state.deviceAbi.ifBlank { diag.currentAbi }} · Engine: ${diag.lifecycleState.name} (${diag.engineInitStatus.name}) · Preview: ${if (pb.isPreviewGenerating) "SYNTHESIZING" else if (pb.isPreviewPlaying) "PLAYING" else diag.previewState}",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "Selected Model: ${diag.selectedModelId ?: pb.activeModelId ?: "None"} (sid=${diag.selectedSpeakerId}) · First-Audio: ${diag.lastFirstAudioLatencyMs ?: "-"} ms · Callbacks: ${diag.lastCallbackCount ?: "-"} · Synth: ${diag.lastSynthesisDurationMs ?: "-"} ms",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Validation: ${diag.modelValidationSummary ?: "$readyCount ready"}${if (errorModels.isNotEmpty()) " (${errorModels.size} incomplete/error)" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (errorModels.isNotEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!diag.lastExceptionSummary.isNullOrBlank()) {
                    Text(
                        "Last Issue (${diag.lastFailedOperation ?: "op"}): ${diag.lastExceptionSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { actions.setShowDiagnosticsScreen(true) }) {
                        Text("Open Full Diagnostics")
                    }
                    OutlinedButton(onClick = {
                        clipboard.setText(AnnotatedString(TtsPipelineDiagnostics.exportReport()))
                    }) {
                        Text("Copy Diagnostics")
                    }
                    OutlinedButton(onClick = { actions.exportTtsDiagnosticsLog() }) {
                        Text("Export Diagnostics")
                    }
                    OutlinedButton(onClick = { actions.resetTtsDiagnostics() }) {
                        Text("Reset Counters")
                    }
                }
            }
        }

        // 5. Language
        item {
            SettingsCard("5. Language") {
                Text("Default Speech & Reading Language", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("en" to "English", "hi" to "Hindi (हिन्दी)").forEach { (code, label) ->
                        FilterChip(
                            selected = s.defaultLanguage == code,
                            onClick = { actions.updateSettings { it.copy(defaultLanguage = code) } },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // 6. Storage
        item {
            SettingsCard("6. Storage") {
                Text("App Data Directory", style = MaterialTheme.typography.labelMedium)
                Text(state.dataDir, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Text("Voice Models Directory", style = MaterialTheme.typography.labelMedium)
                Text(
                    s.customModelDir ?: state.defaultModelsDir,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { actions.pickCustomModelDirectory() }) {
                    Text("Change Model Storage Folder")
                }

                val cacheMb = state.audioCacheBytes / (1024.0 * 1024.0)
                Text(
                    "Synthesized Audio Cache: ${((cacheMb * 10).roundToInt() / 10.0)} MB / ${s.maxAudioCacheMb} MB max",
                    style = MaterialTheme.typography.bodySmall
                )
                SettingsSliderRow("Max Audio Cache Limit", "${s.maxAudioCacheMb} MB", s.maxAudioCacheMb.toFloat(), 16f..256f) { v ->
                    actions.updateSettings { it.copy(maxAudioCacheMb = v.roundToInt()) }
                }
                OutlinedButton(onClick = { actions.clearAudioCache() }) {
                    Text("Clear Audio Cache")
                }
            }
        }

        // 7. Backup and Restore
        item {
            SettingsCard("7. Backup & Restore (.orbackup)") {
                Text(
                    "Transfer your library metadata, reading progress, bookmarks, notes, collections, and preferences between Android and Linux.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeDocsInBackup, onCheckedChange = { includeDocsInBackup = it })
                    Text("Include imported document files", style = MaterialTheme.typography.bodyMedium)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = includeModelsInBackup, onCheckedChange = { includeModelsInBackup = it })
                    Text("Include downloaded voice models (large archive)", style = MaterialTheme.typography.bodyMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { actions.exportBackup(includeDocsInBackup, includeModelsInBackup) }) {
                        Text("Export Backup")
                    }
                    OutlinedButton(onClick = { actions.pickAndInspectBackup() }) {
                        Text("Import Backup")
                    }
                }
            }
        }

        // 8. Update Center (Ed25519 + SHA-256 Verified Auto-Update)
        item {
            val us = state.updateState
            val selectedChannel = if (s.updateChannel.equals("BETA", ignoreCase = true)) {
                UpdateChannel.BETA
            } else {
                UpdateChannel.STABLE
            }
            SettingsCard("8. Update Center") {
                Text(
                    "Installed: v${us.currentVersion} · Channel: ${selectedChannel.label}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                val statusText = when (us.phase) {
                    UpdatePhase.IDLE -> "Updates are verified with Ed25519 signatures and SHA-256 checksums."
                    UpdatePhase.CHECKING -> "Checking GitHub Releases for signed updates..."
                    UpdatePhase.UP_TO_DATE -> "You are running the latest version (v${us.currentVersion})."
                    UpdatePhase.UPDATE_AVAILABLE -> "Update available: v${us.availableManifest?.version}" +
                        if (us.isMandatory) " (Mandatory security/compatibility update)" else ""
                    UpdatePhase.DOWNLOADING -> "Downloading ${us.selectedAsset?.fileName ?: "update"} (${(us.progressFraction * 100).roundToInt()}%)..."
                    UpdatePhase.VERIFYING -> "Verifying SHA-256 checksum..."
                    UpdatePhase.READY_TO_INSTALL -> "Verified and ready to install: v${us.availableManifest?.version}"
                    UpdatePhase.INSTALLING -> "Launching installer..."
                    UpdatePhase.ERROR -> us.errorMessage ?: "Update check failed."
                }
                Text(
                    statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (us.phase == UpdatePhase.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (us.phase == UpdatePhase.DOWNLOADING || us.phase == UpdatePhase.VERIFYING) {
                    LinearProgressIndicator(
                        progress = { us.progressFraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                us.availableManifest?.takeIf {
                    us.phase == UpdatePhase.UPDATE_AVAILABLE ||
                        us.phase == UpdatePhase.DOWNLOADING ||
                        us.phase == UpdatePhase.READY_TO_INSTALL
                }?.let { manifest ->
                    if (manifest.releaseNotes.isNotBlank()) {
                        Text(
                            manifest.releaseNotes.take(600),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                Text("Update Channel", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UpdateChannel.entries.forEach { ch ->
                        FilterChip(
                            selected = selectedChannel == ch,
                            onClick = { actions.setUpdateChannel(ch) },
                            label = { Text(ch.label) }
                        )
                    }
                }
                SettingsSwitchRow("Auto-check for updates on startup", s.autoCheckUpdates) { checked ->
                    actions.setAutoCheckUpdates(checked)
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (us.phase) {
                        UpdatePhase.CHECKING -> {
                            Button(onClick = {}, enabled = false) { Text("Checking...") }
                        }
                        UpdatePhase.UPDATE_AVAILABLE -> {
                            Button(onClick = { actions.downloadAvailableUpdate() }) {
                                Text("Download v${us.availableManifest?.version ?: ""}")
                            }
                            OutlinedButton(onClick = { actions.checkForUpdates(manual = true) }) {
                                Text("Re-check")
                            }
                        }
                        UpdatePhase.DOWNLOADING -> {
                            OutlinedButton(onClick = { actions.cancelUpdateDownload() }) {
                                Text("Cancel Download")
                            }
                        }
                        UpdatePhase.READY_TO_INSTALL -> {
                            Button(onClick = { actions.installDownloadedUpdate() }) {
                                Text("Install & Restart")
                            }
                        }
                        else -> {
                            Button(onClick = { actions.checkForUpdates(manual = true) }) {
                                Text("Check for Updates")
                            }
                        }
                    }
                    OutlinedButton(onClick = {
                        actions.openExternalUrl(us.availableManifest?.releaseUrl ?: UpdateConfig.DEFAULT_RELEASES_PAGE_URL)
                    }) {
                        Text("GitHub Releases")
                    }
                }
            }
        }

        // 9. About
        item {
            SettingsCard("9. About ONE READ") {
                Text("ONE READ · Version ${UpdateConfig.CURRENT_APP_VERSION}", style = MaterialTheme.typography.titleMedium)
                Text("Tagline: Read Your Way. Listen Naturally.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text(
                    "Platform: ${state.platformName}\nOffline-first personal reader & neural audiobook player. Zero accounts, zero ads, zero telemetry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Licensed under Apache-2.0. Powered by Compose Multiplatform, SQLDelight, Sherpa-ONNX (Apache-2.0), Bouncy Castle (MIT), VITS-Piper (MIT / CC-BY-NC-SA-4.0), and Kokoro (Apache-2.0).",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    // Backup Preview & Restore Confirmation Dialog
    state.backupPreview?.let { preview ->
        var restoreSettings by remember { mutableStateOf(true) }
        var restoreVoices by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { actions.dismissBackupDialogs() },
            title = { Text("Restore Backup Preview") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Source: ${preview.sourcePlatform}", style = MaterialTheme.typography.bodySmall)
                    Text("New books: ${preview.newBooksCount} · Existing matches: ${preview.duplicateBooksCount}")
                    Text("Bookmarks: ${preview.bookmarksCount} · Notes: ${preview.notesCount} · Collections: ${preview.collectionsCount}")
                    Text("Pronunciation rules: ${preview.pronunciationEntriesCount} · Editor docs: ${preview.editorDocumentsCount}")
                    Text("Includes documents: ${if (preview.includesDocuments) "Yes" else "No"}")
                    if (preview.missingSourceNames.isNotEmpty()) {
                        Text(
                            "Books needing original files after restore (${preview.missingSourceNames.size}):",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        preview.missingSourceNames.take(5).forEach { name ->
                            Text("• $name", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = restoreSettings, onCheckedChange = { restoreSettings = it })
                        Text("Restore reading preferences")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = restoreVoices, onCheckedChange = { restoreVoices = it })
                        Text("Restore narrator voice profiles")
                    }
                }
            },
            confirmButton = {
                Button(onClick = { actions.confirmRestoreBackup(restoreSettings, restoreVoices) }) {
                    Text("Confirm Restore")
                }
            },
            dismissButton = {
                TextButton(onClick = { actions.dismissBackupDialogs() }) { Text("Cancel") }
            }
        )
    }

    // Restore Result Summary Dialog
    state.backupRestoreSummary?.let { summary ->
        AlertDialog(
            onDismissRequest = { actions.dismissBackupDialogs() },
            title = { Text("Restore Complete") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Restored ${summary.restoredBooksCount} new books (${summary.updatedDuplicatesCount} existing updated).")
                    Text("Bookmarks: ${summary.restoredBookmarksCount}, Notes: ${summary.restoredNotesCount}, Collections: ${summary.restoredCollectionsCount}")
                    if (summary.booksNeedingOriginalFile.isNotEmpty()) {
                        Text(
                            "Re-link original files in Library for:",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        summary.booksNeedingOriginalFile.take(6).forEach { name ->
                            Text("• $name", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { actions.dismissBackupDialogs() }) { Text("OK") }
            }
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingsSliderRow(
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
