package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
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
import com.oneread.database.ModelInstallStatus
import com.oneread.database.PronunciationMatchMode
import com.oneread.database.PronunciationScope
import com.oneread.document.PinyinTestCorpus
import com.oneread.document.PronunciationPipeline

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PronunciationScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableStateOf(0) } // 0 = Dictionary, 1 = Audition & Corpus
    var showAddDialog by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isCompact = maxWidth < 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                if (isCompact) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { actions.setShowPronunciationScreen(false) }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Pronunciation & Pinyin Studio", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Displayed text unchanged · Only TTS input transforms",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(onClick = { actions.importPronunciationDictionary() }) {
                                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Import")
                            }
                            OutlinedButton(onClick = { actions.exportPronunciationDictionary() }) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Export")
                            }
                            Button(onClick = { showAddDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("New Rule")
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { actions.setShowPronunciationScreen(false) }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Pronunciation & Chinese Pinyin Studio", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "Displayed text stays unchanged · Only spoken TTS input transforms",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = { actions.importPronunciationDictionary() }) {
                            Icon(Icons.Rounded.UploadFile, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Import")
                        }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(onClick = { actions.exportPronunciationDictionary() }) {
                            Icon(Icons.Rounded.Download, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text("Export")
                        }
                    }
                }
            }

            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Dictionary (${state.pronunciationEntries.size})") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Pinyin Test Corpus") })
            }

            if (selectedTab == 0) {
                DictionaryManagerBody(
                    state = state,
                    actions = actions,
                    onOpenAddDialog = { showAddDialog = true }
                )
            } else {
                CorpusTestingBody(state = state, actions = actions)
            }
        }
    }

    if (showAddDialog) {
        AddPronunciationEntryDialog(
            activeBookId = state.activeReader?.book?.id,
            installedModels = state.models.filter { it.installStatus.isReady }.map { it.id },
            onDismiss = { showAddDialog = false },
            onSave = { orig, spoken, lang, voiceId, scope, bookId, mode, cs ->
                actions.savePronunciationEntry(
                    originalText = orig,
                    spokenPronunciation = spoken,
                    language = lang,
                    preferredVoiceId = voiceId,
                    scope = scope,
                    bookId = bookId,
                    matchMode = mode,
                    caseSensitive = cs
                )
                showAddDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DictionaryManagerBody(
    state: OneReadUiState,
    actions: OneReadActions,
    onOpenAddDialog: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var auditionSentence by remember { mutableStateOf("Qin Ming and Li Weiyi met Xuanji at Qingshan.") }

    val filtered = remember(state.pronunciationEntries, search) {
        val q = search.trim().lowercase()
        if (q.isBlank()) state.pronunciationEntries
        else state.pronunciationEntries.filter {
            it.originalText.lowercase().contains(q) || it.spokenPronunciation.lowercase().contains(q)
        }
    }

    val transformed = remember(auditionSentence, state.pronunciationEntries, state.pronunciationDictionaries, state.speechSettings) {
        PronunciationPipeline.transformText(
            originalText = auditionSentence,
            bookId = state.activeReader?.book?.id,
            fallbackLanguage = "en",
            activeModelId = state.playback.activeModelId,
            settings = state.speechSettings,
            dictionaries = state.pronunciationDictionaries,
            entries = state.pronunciationEntries
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Original vs. Corrected Audio Audition",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        Button(onClick = onOpenAddDialog) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New Rule")
                        }
                    }
                    OutlinedTextField(
                        value = auditionSentence,
                        onValueChange = { auditionSentence = it },
                        label = { Text("Test Sentence (e.g. Pinyin names or cultivation terms)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Transformed TTS input: ${transformed.spokenText}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { actions.previewPronunciationText(auditionSentence, applyDictionary = false) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play Original")
                        }
                        Button(onClick = {
                            actions.previewPronunciationText(
                                text = auditionSentence,
                                applyDictionary = true,
                                bookId = state.activeReader?.book?.id
                            )
                        }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play Corrected")
                        }
                        if (state.playback.isPreviewGenerating || state.playback.isPreviewPlaying) {
                            OutlinedButton(onClick = { actions.stopVoicePreview() }) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop")
                            }
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Optional Starter Pinyin Audition Templates (Tap to Add)", style = MaterialTheme.typography.labelMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        PinyinTestCorpus.starterTemplates.forEach { (orig, spoken) ->
                            val exists = state.pronunciationEntries.any { it.originalText.equals(orig, ignoreCase = true) }
                            FilterChip(
                                selected = exists,
                                onClick = {
                                    if (!exists) {
                                        actions.savePronunciationEntry(
                                            originalText = orig,
                                            spokenPronunciation = spoken,
                                            language = "en",
                                            scope = PronunciationScope.GLOBAL,
                                            matchMode = PronunciationMatchMode.WHOLE_WORD
                                        )
                                    }
                                },
                                label = { Text("$orig → $spoken") }
                            )
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                label = { Text("Search pronunciation entries") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (filtered.isEmpty()) {
            item {
                Text(
                    "No custom pronunciation entries yet. Tap \"New Rule\" or add one from the templates above.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            items(filtered, key = { it.id }) { entry ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Switch(
                            checked = entry.isEnabled,
                            onCheckedChange = { enabled -> actions.togglePronunciationEntry(entry.id, enabled) }
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "\"${entry.originalText}\"  →  \"${entry.spokenPronunciation}\"",
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                "${entry.scope.label} · ${entry.matchMode.label} · lang=${entry.language}" +
                                    (if (entry.caseSensitive) " · Case-Sensitive" else "") +
                                    (entry.preferredVoiceId?.let { " · voice=$it" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { actions.previewPronunciationText(entry.originalText, applyDictionary = true, bookId = entry.bookId) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Test Pronunciation")
                        }
                        IconButton(onClick = { actions.deletePronunciationEntry(entry.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CorpusTestingBody(
    state: OneReadUiState,
    actions: OneReadActions
) {
    var customSample by remember { mutableStateOf("") }
    var applyDict by remember { mutableStateOf(true) }
    val installedModels = remember(state.models) {
        state.models.filter { it.installStatus.isReady }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Test Mode & Custom Novel Excerpt", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = applyDict, onCheckedChange = { applyDict = it })
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (applyDict) "Testing WITH Dictionary & Normalization Rules" else "Testing RAW Unmodified Model Output",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = customSample,
                            onValueChange = { customSample = it },
                            label = { Text("Add Novel Excerpt to Corpus") },
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = {
                            if (customSample.isNotBlank()) {
                                actions.addCustomCorpusExample(customSample.trim())
                                customSample = ""
                            }
                        }) { Text("Add") }
                    }
                }
            }
        }

        val allItems = PinyinTestCorpus.defaultItems + state.customPinyinCorpusItems.mapIndexed { idx, txt ->
            PinyinTestCorpus.CorpusItem("custom-$idx", "User Novel Example", txt)
        }

        items(allItems, key = { it.id }) { item ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.category, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(item.text, style = MaterialTheme.typography.bodyMedium)
                    HorizontalDivider()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            actions.previewPronunciationText(item.text, applyDictionary = applyDict, bookId = state.activeReader?.book?.id)
                        }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (applyDict) "Speak Corrected" else "Speak Raw")
                        }
                        if (installedModels.isNotEmpty()) {
                            installedModels.take(4).forEach { m ->
                                OutlinedButton(onClick = {
                                    val inputText = if (applyDict) {
                                        PronunciationPipeline.transformText(
                                            originalText = item.text,
                                            bookId = state.activeReader?.book?.id,
                                            fallbackLanguage = m.language,
                                            activeModelId = m.id,
                                            settings = state.speechSettings,
                                            dictionaries = state.pronunciationDictionaries,
                                            entries = state.pronunciationEntries
                                        ).spokenText
                                    } else {
                                        item.text
                                    }
                                    actions.previewModelVoice(m.id, speakerId = 0, sampleOverride = inputText)
                                }) {
                                    Text(m.name.substringBefore('(').trim())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddPronunciationEntryDialog(
    activeBookId: String?,
    installedModels: List<String>,
    onDismiss: () -> Unit,
    onSave: (
        originalText: String,
        spokenPronunciation: String,
        language: String,
        preferredVoiceId: String?,
        scope: PronunciationScope,
        bookId: String?,
        matchMode: PronunciationMatchMode,
        caseSensitive: Boolean
    ) -> Unit
) {
    var orig by remember { mutableStateOf("") }
    var spoken by remember { mutableStateOf("") }
    var scope by remember { mutableStateOf(PronunciationScope.GLOBAL) }
    var matchMode by remember { mutableStateOf(PronunciationMatchMode.WHOLE_WORD) }
    var caseSensitive by remember { mutableStateOf(false) }
    var lang by remember { mutableStateOf("en") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Pronunciation Rule") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = orig,
                    onValueChange = { orig = it },
                    label = { Text("Original Word / Phrase (e.g. Qin Ming)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = spoken,
                    onValueChange = { spoken = it },
                    label = { Text("Spoken Substitution (e.g. Chin Ming)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Text("Scope", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PronunciationScope.entries.forEach { sc ->
                        FilterChip(
                            selected = scope == sc,
                            onClick = { scope = sc },
                            enabled = sc == PronunciationScope.GLOBAL || activeBookId != null,
                            label = { Text(sc.label) }
                        )
                    }
                }
                Text("Match Mode", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PronunciationMatchMode.entries.forEach { mm ->
                        FilterChip(
                            selected = matchMode == mm,
                            onClick = { matchMode = mm },
                            label = { Text(mm.label) }
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = caseSensitive, onCheckedChange = { caseSensitive = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Case-sensitive match", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(
                        orig.trim(),
                        spoken.trim(),
                        lang,
                        installedModels.firstOrNull(),
                        scope,
                        if (scope == PronunciationScope.BOOK) activeBookId else null,
                        matchMode,
                        caseSensitive
                    )
                },
                enabled = orig.isNotBlank() && spoken.isNotBlank()
            ) { Text("Save Rule") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
