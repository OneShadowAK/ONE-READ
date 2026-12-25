package com.oneread.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oneread.app.AppTab
import com.oneread.app.OneReadActions
import com.oneread.ui.components.FloatingPlaybackOverlay
import com.oneread.ui.components.FullAudiobookPlayerSheet
import com.oneread.ui.components.MiniPlayerBar
import com.oneread.ui.screens.DiagnosticsScreen
import com.oneread.ui.screens.EditorScreen
import com.oneread.ui.screens.HomeScreen
import com.oneread.ui.screens.LibraryScreen
import com.oneread.ui.screens.PronunciationScreen
import com.oneread.ui.screens.ReaderAppearanceScreen
import com.oneread.ui.screens.ReaderScreen
import com.oneread.ui.screens.SettingsScreen
import com.oneread.ui.screens.SpeechSettingsScreen
import com.oneread.ui.screens.VoiceStudioScreen
import com.oneread.ui.theme.OneReadTheme
import com.oneread.update.UpdatePhase

@Composable
fun OneReadApp(actions: OneReadActions) {
    val state by actions.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.statusBanner) {
        val msg = state.statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            actions.dismissBanner()
        }
    }

    val inSubScreen = state.activeReader != null ||
        state.activeEditor != null ||
        state.showSpeechSettingsScreen ||
        state.showReaderAppearanceScreen ||
        state.showPronunciationScreen ||
        state.showDiagnosticsScreen

    OneReadTheme(settings = state.settings) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 780.dp

            Scaffold(
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        MiniPlayerBar(state = state, actions = actions)
                        if (!useRail && !inSubScreen) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                AppTab.entries.forEach { tab ->
                                    NavigationBarItem(
                                        selected = state.currentTab == tab,
                                        onClick = { actions.selectTab(tab) },
                                        icon = { Icon(tabIcon(tab), contentDescription = tab.label) },
                                        label = { Text(tab.label) }
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail && !inSubScreen) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            header = {
                                Text(
                                    "ONE\nREAD",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        ) {
                            AppTab.entries.forEach { tab ->
                                NavigationRailItem(
                                    selected = state.currentTab == tab,
                                    onClick = { actions.selectTab(tab) },
                                    icon = { Icon(tabIcon(tab), contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        when {
                            state.activeEditor != null -> EditorScreen(state = state, actions = actions)
                            state.showSpeechSettingsScreen -> SpeechSettingsScreen(state = state, actions = actions)
                            state.showReaderAppearanceScreen -> ReaderAppearanceScreen(state = state, actions = actions)
                            state.showPronunciationScreen -> PronunciationScreen(state = state, actions = actions)
                            state.showDiagnosticsScreen -> DiagnosticsScreen(state = state, actions = actions)
                            state.activeReader != null -> ReaderScreen(state = state, actions = actions)
                            else -> {
                                Crossfade(targetState = state.currentTab, label = "tabCrossfade") { tab ->
                                    when (tab) {
                                        AppTab.HOME -> HomeScreen(state = state, actions = actions)
                                        AppTab.LIBRARY -> LibraryScreen(state = state, actions = actions)
                                        AppTab.VOICE_STUDIO -> VoiceStudioScreen(state = state, actions = actions)
                                        AppTab.SETTINGS -> SettingsScreen(state = state, actions = actions)
                                    }
                                }
                            }
                        }

                        FloatingPlaybackOverlay(state = state, actions = actions)
                    }
                }
            }

            FullAudiobookPlayerSheet(state = state, actions = actions)

            if (state.showCreateMenu) {
                AlertDialog(
                    onDismissRequest = { actions.setShowCreateMenu(false) },
                    title = { Text("Create or Add Text") },
                    text = {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            OutlinedButton(
                                onClick = {
                                    actions.setShowCreateMenu(false)
                                    actions.createNewTextDocument()
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("1. New Text")
                            }
                            OutlinedButton(
                                onClick = {
                                    actions.setShowCreateMenu(false)
                                    actions.pasteTextIntoNewEditor()
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("2. Paste Text")
                            }
                            OutlinedButton(
                                onClick = {
                                    actions.setShowCreateMenu(false)
                                    actions.importDocumentViaPicker()
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.FileOpen, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("3. Import Document")
                            }
                            OutlinedButton(
                                onClick = {
                                    actions.setShowCreateMenu(false)
                                    actions.createArticleDocument()
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            ) {
                                Icon(Icons.Rounded.Article, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("4. New Article")
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { actions.setShowCreateMenu(false) }) { Text("Close") }
                    }
                )
            }

            state.errorDialogMessage?.let { errMsg ->
                AlertDialog(
                    onDismissRequest = { actions.dismissErrorDialog() },
                    title = { Text("Attention") },
                    text = { Text(errMsg) },
                    confirmButton = {
                        Button(onClick = { actions.dismissErrorDialog() }) { Text("OK") }
                    }
                )
            }

            val us = state.updateState
            val manifest = us.availableManifest
            if (us.promptVisible && manifest != null && us.phase in setOf(
                    UpdatePhase.UPDATE_AVAILABLE,
                    UpdatePhase.DOWNLOADING,
                    UpdatePhase.VERIFYING,
                    UpdatePhase.READY_TO_INSTALL
                )
            ) {
                AlertDialog(
                    onDismissRequest = { actions.dismissUpdatePrompt(skipVersion = false) },
                    title = {
                        Text(
                            if (us.isMandatory) "Required Update: v${manifest.version}"
                            else "Update Available: v${manifest.version}"
                        )
                    },
                    text = {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            Text(
                                "Installed: v${us.currentVersion} → New: v${manifest.version}",
                                style = MaterialTheme.typography.labelLarge
                            )
                            if (us.isMandatory) {
                                Text(
                                    "This update is marked required. You can finish current playback and install when ready.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                            if (manifest.releaseNotes.isNotBlank()) {
                                Text(
                                    manifest.releaseNotes.take(1200),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 8.dp)
                                )
                            }
                            if (us.phase == UpdatePhase.DOWNLOADING || us.phase == UpdatePhase.VERIFYING) {
                                LinearProgressIndicator(
                                    progress = { us.progressFraction.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                                )
                                Text(
                                    if (us.phase == UpdatePhase.VERIFYING) "Verifying SHA-256 checksum..."
                                    else "Downloading ${(us.progressFraction * 100).toInt()}%...",
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                        }
                    },
                    confirmButton = {
                        when (us.phase) {
                            UpdatePhase.READY_TO_INSTALL -> Button(onClick = { actions.installDownloadedUpdate() }) {
                                Text("Install & Restart")
                            }
                            UpdatePhase.DOWNLOADING, UpdatePhase.VERIFYING -> OutlinedButton(onClick = { actions.cancelUpdateDownload() }) {
                                Text("Cancel")
                            }
                            else -> Button(onClick = { actions.downloadAvailableUpdate() }) {
                                Text("Update Now")
                            }
                        }
                    },
                    dismissButton = {
                        Row {
                            if (!us.isMandatory && us.phase == UpdatePhase.UPDATE_AVAILABLE) {
                                TextButton(onClick = { actions.dismissUpdatePrompt(skipVersion = true) }) {
                                    Text("Skip")
                                }
                            }
                            TextButton(onClick = { actions.dismissUpdatePrompt(skipVersion = false) }) {
                                Text("Later")
                            }
                        }
                    }
                )
            }
        }
    }
}

private fun tabIcon(tab: AppTab) = when (tab) {
    AppTab.HOME -> Icons.Rounded.Home
    AppTab.LIBRARY -> Icons.Rounded.LibraryBooks
    AppTab.VOICE_STUDIO -> Icons.Rounded.RecordVoiceOver
    AppTab.SETTINGS -> Icons.Rounded.Settings
}
