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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.ModelEngineType
import com.oneread.database.ModelInstallStatus
import com.oneread.database.ModelRegistryRecord
import com.oneread.database.SpeechProvider
import com.oneread.database.VoiceGender
import com.oneread.database.VoiceProfileRecord
import com.oneread.document.PronunciationPipeline
import com.oneread.models.VerifiedModelCatalog
import com.oneread.speech.SystemTtsVoiceInfo
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceStudioScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var langFilter by remember { mutableStateOf("ALL") }
    var genderFilter by remember { mutableStateOf<VoiceGender?>(null) }
    var engineFilter by remember { mutableStateOf<ModelEngineType?>(null) }
    val modelsById = state.models.associateBy { it.id }
    val pb = state.playback

    val filteredModels = remember(
        state.models,
        searchQuery,
        langFilter,
        genderFilter,
        engineFilter,
        state.settings.showExperimentalModels
    ) {
        val q = searchQuery.trim().lowercase()
        state.models.filter { m ->
            val spec = VerifiedModelCatalog.findSpec(m.id)
            if (spec?.isExperimental == true && !state.settings.showExperimentalModels && !m.installStatus.isReady) {
                return@filter false
            }
            val queryOk = q.isEmpty() ||
                m.name.lowercase().contains(q) ||
                m.speakerName.lowercase().contains(q) ||
                m.language.lowercase().contains(q) ||
                (spec?.localeTag?.lowercase()?.contains(q) == true) ||
                (spec?.family?.lowercase()?.contains(q) == true) ||
                m.gender.name.lowercase().contains(q)
            val langOk = when (langFilter) {
                "en" -> m.language == "en" || (spec?.supportedLanguages?.contains("en") == true)
                "hi" -> m.language == "hi" || (spec?.supportedLanguages?.contains("hi") == true)
                "multi" -> m.language == "multi" || m.engineType == ModelEngineType.KOKORO || m.engineType == ModelEngineType.SUPERTONIC || m.id.contains("zh-en") || (spec?.speakerCount ?: 1) > 1
                else -> true
            }
            val genderOk = genderFilter == null || m.gender == genderFilter
            val engineOk = engineFilter == null || m.engineType == engineFilter
            queryOk && langOk && genderOk && engineOk
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isCompact = maxWidth < 600.dp

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                if (isCompact) {
                    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Advanced Voice Studio", style = MaterialTheme.typography.headlineMedium)
                        Text(
                            "Offline Sherpa-ONNX v1.13.8 (Piper, VCTK, Kokoro, Kitten, Matcha, Supertonic 3) · Verified SHA-256",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(onClick = { actions.setShowPronunciationScreen(true) }) {
                                Icon(Icons.Rounded.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pinyin & Rules")
                            }
                            OutlinedButton(onClick = { actions.setShowSpeechSettingsScreen(true) }) {
                                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Speech Settings")
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Advanced Voice Studio", style = MaterialTheme.typography.headlineMedium)
                            Text(
                                "Sherpa-ONNX v1.13.8 (Piper, LibriTTS-R, VCTK, Kokoro, Kitten, Matcha + Vocos, Supertonic 3) · Verified SHA-256",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { actions.setShowPronunciationScreen(true) }) {
                                Icon(Icons.Rounded.Translate, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pinyin & Rules")
                            }
                            OutlinedButton(onClick = { actions.setShowSpeechSettingsScreen(true) }) {
                                Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Speech")
                            }
                        }
                    }
                }
            }

            if (pb.isPreviewGenerating || pb.isPreviewPlaying || !pb.previewErrorMessage.isNullOrBlank()) {
                item {
                    val previewModelName = pb.previewingModelId?.let { modelsById[it]?.name } ?: pb.previewingModelId
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (!pb.previewErrorMessage.isNullOrBlank() && !pb.isPreviewGenerating && !pb.isPreviewPlaying) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
                        } else {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (!pb.previewErrorMessage.isNullOrBlank() && !pb.isPreviewGenerating && !pb.isPreviewPlaying) {
                                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (pb.isPreviewGenerating) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        pb.isPreviewGenerating -> "Generating voice preview…"
                                        pb.isPreviewPlaying -> "Playing preview"
                                        else -> "Preview Error"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = when {
                                        pb.isPreviewGenerating || pb.isPreviewPlaying ->
                                            "${previewModelName ?: "Voice"} (sid=${pb.previewingSpeakerId ?: 0})"
                                        else -> pb.previewErrorMessage.orEmpty()
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (pb.isPreviewGenerating || pb.isPreviewPlaying) {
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

            if (state.systemTtsSupported) {
                item {
                    SystemTtsProviderCard(state = state, actions = actions)
                }
            }

            // Favorite Voices Quick Bar
            if (state.voiceFavorites.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Favorite Voices", style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                state.voiceFavorites.forEach { fav ->
                                    AssistChip(
                                        onClick = { actions.previewModelVoice(fav.modelId, fav.speakerId) },
                                        enabled = !pb.isPreviewGenerating,
                                        leadingIcon = { Icon(Icons.Rounded.Star, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                        label = { Text("${fav.displayName} (${fav.language.uppercase()})") }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Permanent Narrator Profiles (Female & Male)
            item {
                Text("Narrator Profiles", style = MaterialTheme.typography.titleMedium)
            }

            items(state.voiceProfiles, key = { "prof_${it.id}" }) { profile ->
                NarratorProfileCard(
                    profile = profile,
                    modelsById = modelsById,
                    pitch = state.speechSettings.speechPitch,
                    isPreviewGenerating = pb.isPreviewGenerating,
                    isPreviewPlaying = pb.isPreviewPlaying,
                    previewingModelId = pb.previewingModelId,
                    onSpeedChanged = { actions.updateNarratorSpeed(profile.id, it) },
                    onPitchChanged = { p -> actions.setPlaybackPitch(p) },
                    onPreview = { modelId, sid -> actions.previewModelVoice(modelId, sid) },
                    onStopPreview = { actions.stopVoicePreview() }
                )
            }

            // Side-by-side A/B Voice & Pinyin Comparison Tool
            item {
                AbVoiceComparisonCard(state = state, actions = actions)
            }

            // Catalog Header & Filters
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Voice Model Catalog (${filteredModels.size})",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Experimental", style = MaterialTheme.typography.labelSmall)
                            Spacer(Modifier.width(6.dp))
                            Switch(
                                checked = state.settings.showExperimentalModels,
                                onCheckedChange = { c -> actions.updateSettings { it.copy(showExperimentalModels = c) } }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search voices, language, accent, gender…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("ALL" to "All Languages", "en" to "English", "hi" to "Hindi", "multi" to "Multi / Multi-Speaker").forEach { (code, label) ->
                            FilterChip(
                                selected = langFilter == code,
                                onClick = { langFilter = code },
                                label = { Text(label) }
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = genderFilter == null,
                            onClick = { genderFilter = null },
                            label = { Text("All Genders") }
                        )
                        listOf(
                            VoiceGender.FEMALE to "Female",
                            VoiceGender.MALE to "Male",
                            VoiceGender.MULTI to "Multi-Speaker"
                        ).forEach { (g, label) ->
                            FilterChip(
                                selected = genderFilter == g,
                                onClick = { genderFilter = g },
                                label = { Text(label) }
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = engineFilter == null,
                            onClick = { engineFilter = null },
                            label = { Text("All Engines") }
                        )
                        val engineChoices = buildList {
                            add(ModelEngineType.VITS_PIPER to "Piper / VCTK")
                            add(ModelEngineType.KOKORO to "Kokoro")
                            add(ModelEngineType.KITTEN to "Kitten")
                            add(ModelEngineType.MATCHA to "Matcha")
                            add(ModelEngineType.SUPERTONIC to "Supertonic 3")
                            if (state.settings.showExperimentalModels) {
                                add(ModelEngineType.ZIPVOICE to "ZipVoice")
                                add(ModelEngineType.POCKET to "Pocket TTS")
                            }
                        }
                        engineChoices.forEach { (eng, label) ->
                            FilterChip(
                                selected = engineFilter == eng,
                                onClick = { engineFilter = eng },
                                label = { Text(label) }
                            )
                        }
                    }
                }
            }

            items(filteredModels, key = { it.id }) { model ->
                val liveDl = state.modelDownloadProgress[model.id]
                val spec = VerifiedModelCatalog.findSpec(model.id)
                val isFavorite = state.voiceFavorites.any { it.modelId == model.id }
                ModelCatalogCard(
                    model = model,
                    description = spec?.description.orEmpty(),
                    isRecommended = spec?.isDefaultRecommended == true,
                    isFavorite = isFavorite,
                    liveDownloadedBytes = liveDl?.downloadedBytes ?: model.downloadedBytes,
                    liveStatus = liveDl?.status ?: model.installStatus,
                    liveStageDetail = liveDl?.stageDetail ?: model.activeStageDetail,
                    liveError = liveDl?.errorMessage ?: model.errorMessage,
                    isAnyPreviewGenerating = pb.isPreviewGenerating,
                    isThisModelGenerating = pb.isPreviewGenerating && pb.previewingModelId == model.id,
                    isThisModelPlaying = pb.isPreviewPlaying && pb.previewingModelId == model.id,
                    isActivePlaybackModel = pb.activeModelId == model.id && pb.isActive,
                    actions = actions
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AbVoiceComparisonCard(
    state: OneReadUiState,
    actions: OneReadActions
) {
    val installed = remember(state.models) {
        state.models.filter { it.installStatus.isReady }
    }
    var modelA by remember(installed) { mutableStateOf(installed.getOrNull(0)?.id) }
    var modelB by remember(installed) { mutableStateOf(installed.getOrNull(1)?.id ?: installed.getOrNull(0)?.id) }
    var sampleText by remember {
        mutableStateOf("Qin Ming and Li Weiyi met Elder Xuanji in Zhongzhou at 100% focus.")
    }
    var applyDictionary by remember { mutableStateOf(true) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("A/B Voice & Pronunciation Comparison", style = MaterialTheme.typography.titleMedium)
            if (installed.isEmpty()) {
                Text(
                    "Download at least one voice model below to audition voices side-by-side.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                OutlinedTextField(
                    value = sampleText,
                    onValueChange = { sampleText = it },
                    label = { Text("Comparison Sentence (English, Hindi, or Chinese Pinyin)") },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = applyDictionary, onCheckedChange = { applyDictionary = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Apply Pronunciation Dictionary & Text Rules", style = MaterialTheme.typography.bodySmall)
                }

                Text("Voice A", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    installed.forEach { m ->
                        FilterChip(
                            selected = modelA == m.id,
                            onClick = { modelA = m.id },
                            label = { Text(m.name.substringBefore('(').trim()) }
                        )
                    }
                }
                Text("Voice B", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    installed.forEach { m ->
                        FilterChip(
                            selected = modelB == m.id,
                            onClick = { modelB = m.id },
                            label = { Text(m.name.substringBefore('(').trim()) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val id = modelA ?: return@Button
                            val spoken = resolveComparisonText(sampleText, applyDictionary, state, id)
                            val sid = VerifiedModelCatalog.speakerOptionsFor(id).firstOrNull()?.speakerId ?: 0
                            actions.previewModelVoice(id, sid, sampleOverride = spoken)
                        },
                        enabled = modelA != null && !state.playback.isPreviewGenerating
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play Voice A")
                    }
                    OutlinedButton(
                        onClick = {
                            val id = modelB ?: return@OutlinedButton
                            val spoken = resolveComparisonText(sampleText, applyDictionary, state, id)
                            val sid = VerifiedModelCatalog.speakerOptionsFor(id).firstOrNull()?.speakerId ?: 0
                            actions.previewModelVoice(id, sid, sampleOverride = spoken)
                        },
                        enabled = modelB != null && !state.playback.isPreviewGenerating
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play Voice B")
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
}

private fun resolveComparisonText(
    raw: String,
    applyDict: Boolean,
    state: OneReadUiState,
    modelId: String
): String {
    if (!applyDict) return raw
    return PronunciationPipeline.transformText(
        originalText = raw,
        bookId = state.activeReader?.book?.id,
        fallbackLanguage = state.models.find { it.id == modelId }?.language ?: "en",
        activeModelId = modelId,
        settings = state.speechSettings,
        dictionaries = state.pronunciationDictionaries,
        entries = state.pronunciationEntries
    ).spokenText
}

@Composable
private fun NarratorProfileCard(
    profile: VoiceProfileRecord,
    modelsById: Map<String, ModelRegistryRecord>,
    pitch: Float,
    isPreviewGenerating: Boolean,
    isPreviewPlaying: Boolean,
    previewingModelId: String?,
    onSpeedChanged: (Float) -> Unit,
    onPitchChanged: (Float) -> Unit,
    onPreview: (modelId: String, speakerId: Int) -> Unit,
    onStopPreview: () -> Unit
) {
    val enModel = profile.englishModelId?.let { modelsById[it] }
    val hiModel = profile.hindiModelId?.let { modelsById[it] }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(profile.displayName, style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    profile.gender.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LanguageBindingRow(
                langLabel = "English",
                model = enModel,
                speakerId = profile.englishSpeakerId,
                isAnyPreviewGenerating = isPreviewGenerating,
                isThisPlaying = isPreviewPlaying && previewingModelId == enModel?.id,
                onPreview = onPreview,
                onStopPreview = onStopPreview
            )
            LanguageBindingRow(
                langLabel = "Hindi (हिन्दी)",
                model = hiModel,
                speakerId = profile.hindiSpeakerId,
                isAnyPreviewGenerating = isPreviewGenerating,
                isThisPlaying = isPreviewPlaying && previewingModelId == hiModel?.id,
                onPreview = onPreview,
                onStopPreview = onStopPreview
            )

            Column {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Default Speed", style = MaterialTheme.typography.labelMedium)
                    Text("${((profile.speed * 20f).roundToInt() / 20f)}x", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = profile.speed,
                    onValueChange = { onSpeedChanged((it * 20f).roundToInt() / 20f) },
                    valueRange = 0.6f..2.0f
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("DSP Pitch Shift (Duration-Preserving)", style = MaterialTheme.typography.labelMedium)
                    Text("${((pitch * 20f).roundToInt() / 20f)}x", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = pitch.coerceIn(0.7f, 1.45f),
                    onValueChange = { onPitchChanged((it * 20f).roundToInt() / 20f) },
                    valueRange = 0.7f..1.45f
                )
            }
        }
    }
}

@Composable
private fun LanguageBindingRow(
    langLabel: String,
    model: ModelRegistryRecord?,
    speakerId: Int,
    isAnyPreviewGenerating: Boolean,
    isThisPlaying: Boolean,
    onPreview: (String, Int) -> Unit,
    onStopPreview: () -> Unit
) {
    val ready = model?.installStatus?.isReady == true
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(langLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(
                text = when {
                    model == null -> "No model assigned"
                    ready -> "${model.name} (sid=$speakerId) · Ready"
                    else -> "${model.name} · Not installed (${model.installStatus.name})"
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
            )
        }
        if (ready && model != null) {
            if (isThisPlaying) {
                OutlinedButton(onClick = onStopPreview) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Stop")
                }
            } else {
                OutlinedButton(
                    onClick = { onPreview(model.id, speakerId) },
                    enabled = !isAnyPreviewGenerating
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Preview")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCatalogCard(
    model: ModelRegistryRecord,
    description: String,
    isRecommended: Boolean,
    isFavorite: Boolean,
    liveDownloadedBytes: Long,
    liveStatus: ModelInstallStatus,
    liveStageDetail: String?,
    liveError: String?,
    isAnyPreviewGenerating: Boolean,
    isThisModelGenerating: Boolean,
    isThisModelPlaying: Boolean,
    isActivePlaybackModel: Boolean,
    actions: OneReadActions
) {
    val sizeMb = model.sizeBytes / (1024.0 * 1024.0)
    val dlMb = liveDownloadedBytes / (1024.0 * 1024.0)
    val progressFrac = if (model.sizeBytes > 0L) (liveDownloadedBytes.toFloat() / model.sizeBytes).coerceIn(0f, 1f) else 0f
    val spec = VerifiedModelCatalog.findSpec(model.id)
    val speakers = remember(model.id) {
        VerifiedModelCatalog.speakerOptionsFor(model.id)
    }
    var selectedSid by remember(model.id) {
        mutableStateOf(speakers.firstOrNull()?.speakerId ?: model.speakerId)
    }
    var showAllSpeakers by remember(model.id) { mutableStateOf(false) }

    val inProgress = liveStatus in setOf(
        ModelInstallStatus.QUEUED,
        ModelInstallStatus.DOWNLOADING,
        ModelInstallStatus.PAUSED,
        ModelInstallStatus.VERIFYING,
        ModelInstallStatus.EXTRACTING,
        ModelInstallStatus.INSTALLING
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(model.name, style = MaterialTheme.typography.titleMedium)
                    val metaLine = buildString {
                        append(spec?.family ?: model.engineType.name)
                        append(" · ")
                        append(spec?.localeTag ?: model.language.uppercase())
                        append(" · ")
                        append(model.gender.name.lowercase().replaceFirstChar { it.uppercase() })
                        append(" · ")
                        append(spec?.quantization ?: "int8")
                        append(" · ")
                        append("${((sizeMb * 10).roundToInt() / 10.0)} MB")
                        spec?.let { append(" · ~${it.estimatedMemoryMb} MB RAM") }
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (liveStatus.isReady) {
                        IconButton(onClick = {
                            actions.toggleFavoriteVoice(model.id, selectedSid, model.language, model.name)
                        }) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                contentDescription = "Favorite Voice",
                                tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    StatusBadge(status = liveStatus)
                }
            }

            if (description.isNotBlank()) {
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(
                    onClick = { actions.openExternalUrl(model.licenseUrl) },
                    label = { Text("License: ${model.licenseId}") }
                )
                if (isRecommended) {
                    AssistChip(onClick = {}, label = { Text("Recommended") })
                }
                if (spec?.dependencies?.isNotEmpty() == true) {
                    AssistChip(
                        onClick = {},
                        label = { Text("+ Vocoder (${spec.dependencies.first().fileName})") }
                    )
                }
                if (spec?.isExperimental == true) {
                    AssistChip(onClick = {}, label = { Text("Experimental Zero-Shot") })
                }
            }

            if (liveStatus.isReady && speakers.size > 1) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Selectable Voices (${speakers.size} / ${spec?.speakerCount ?: speakers.size})", style = MaterialTheme.typography.labelSmall)
                    if (speakers.size > 10) {
                        TextButton(onClick = { showAllSpeakers = !showAllSpeakers }) {
                            Text(if (showAllSpeakers) "Collapse" else "Show all ${speakers.size}")
                        }
                    }
                }
                val visibleSpeakers = if (showAllSpeakers) speakers else speakers.take(10)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    visibleSpeakers.forEach { opt ->
                        val gLabel = if (opt.gender != VoiceGender.MULTI) " · ${opt.gender.name.lowercase().replaceFirstChar { it.uppercase() }}" else ""
                        FilterChip(
                            selected = selectedSid == opt.speakerId,
                            onClick = { selectedSid = opt.speakerId },
                            label = { Text("${opt.name}$gLabel") }
                        )
                    }
                }
            }

            if (inProgress) {
                LinearProgressIndicator(progress = { progressFrac }, modifier = Modifier.fillMaxWidth())
                val stageText = when (liveStatus) {
                    ModelInstallStatus.QUEUED -> liveStageDetail ?: "Queued for download…"
                    ModelInstallStatus.VERIFYING -> liveStageDetail ?: "Verifying SHA-256 checksum…"
                    ModelInstallStatus.EXTRACTING -> liveStageDetail ?: "Extracting archive safely…"
                    ModelInstallStatus.INSTALLING -> liveStageDetail ?: "Validating files & installing atomically…"
                    ModelInstallStatus.PAUSED -> "Paused: ${((dlMb * 10).roundToInt() / 10.0)} / ${((sizeMb * 10).roundToInt() / 10.0)} MB"
                    else -> "${liveStageDetail ?: "Downloading"}: ${((dlMb * 10).roundToInt() / 10.0)} / ${((sizeMb * 10).roundToInt() / 10.0)} MB (${(progressFrac * 100).roundToInt()}%)"
                }
                Text(text = stageText, style = MaterialTheme.typography.labelSmall)
            }

            if (!liveError.isNullOrBlank()) {
                Text(liveError, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    liveStatus == ModelInstallStatus.NOT_INSTALLED -> {
                        Button(onClick = { actions.downloadOrResumeModel(model.id) }) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Download")
                        }
                    }
                    liveStatus == ModelInstallStatus.QUEUED ||
                        liveStatus == ModelInstallStatus.DOWNLOADING ||
                        liveStatus == ModelInstallStatus.VERIFYING ||
                        liveStatus == ModelInstallStatus.EXTRACTING ||
                        liveStatus == ModelInstallStatus.INSTALLING -> {
                        if (liveStatus == ModelInstallStatus.DOWNLOADING || liveStatus == ModelInstallStatus.QUEUED) {
                            OutlinedButton(onClick = { actions.pauseModelDownload(model.id) }) {
                                Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Pause")
                            }
                        }
                        TextButton(onClick = { actions.cancelModelDownload(model.id) }) {
                            Icon(Icons.Rounded.Cancel, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Cancel")
                        }
                    }
                    liveStatus == ModelInstallStatus.PAUSED -> {
                        Button(onClick = { actions.downloadOrResumeModel(model.id) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Resume")
                        }
                        TextButton(onClick = { actions.cancelModelDownload(model.id) }) { Text("Cancel") }
                    }
                    liveStatus == ModelInstallStatus.ERROR || liveStatus == ModelInstallStatus.INCOMPLETE -> {
                        if (!model.missingDependencies.isNullOrBlank() && liveStatus == ModelInstallStatus.INCOMPLETE) {
                            Button(onClick = { actions.repairModelDependencies(model.id) }) {
                                Icon(Icons.Rounded.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Repair Missing Files")
                            }
                        } else {
                            Button(onClick = { actions.downloadOrResumeModel(model.id) }) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Retry")
                            }
                        }
                        OutlinedButton(onClick = { actions.deleteModel(model.id) }) { Text("Clean Up") }
                    }
                    liveStatus.isReady -> {
                        if (isThisModelPlaying) {
                            Button(onClick = { actions.stopVoicePreview() }) {
                                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Stop")
                            }
                        } else {
                            Button(
                                onClick = { actions.previewModelVoice(model.id, selectedSid) },
                                enabled = !isAnyPreviewGenerating
                            ) {
                                if (isThisModelGenerating) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Loading…")
                                } else {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Preview")
                                }
                            }
                        }
                        if (isActivePlaybackModel) {
                            AssistChip(onClick = {}, label = { Text("Active") })
                        } else {
                            OutlinedButton(onClick = { actions.switchActiveVoice(model.id, selectedSid, saveForBook = false) }) {
                                Text("Use Voice")
                            }
                        }
                        val targetAssignLang = if (spec?.supportedLanguages?.contains("hi") == true && model.language == "hi") "hi" else "en"
                        if (model.gender == VoiceGender.FEMALE || model.gender == VoiceGender.MULTI) {
                            OutlinedButton(onClick = { actions.assignModelToNarrator("female", targetAssignLang, model.id, selectedSid) }) {
                                Text("Set Female")
                            }
                        }
                        if (model.gender == VoiceGender.MALE || model.gender == VoiceGender.MULTI) {
                            OutlinedButton(onClick = { actions.assignModelToNarrator("male", targetAssignLang, model.id, selectedSid) }) {
                                Text("Set Male")
                            }
                        }
                        if (spec?.supportedLanguages?.contains("hi") == true && model.language != "hi") {
                            OutlinedButton(onClick = { actions.assignModelToNarrator("female", "hi", model.id, selectedSid) }) {
                                Text("Set HI Female")
                            }
                            OutlinedButton(onClick = { actions.assignModelToNarrator("male", "hi", model.id, selectedSid) }) {
                                Text("Set HI Male")
                            }
                        }
                        IconButton(onClick = { actions.verifyModel(model.id) }) {
                            Icon(Icons.Rounded.VerifiedUser, contentDescription = "Verify files")
                        }
                        IconButton(onClick = { actions.deleteModel(model.id) }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete model")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBadge(status: ModelInstallStatus) {
    val (label, color) = when (status) {
        ModelInstallStatus.READY, ModelInstallStatus.INSTALLED -> "Ready" to MaterialTheme.colorScheme.secondary
        ModelInstallStatus.QUEUED -> "Queued" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.DOWNLOADING -> "Downloading" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.PAUSED -> "Paused" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.VERIFYING -> "Verifying" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.EXTRACTING -> "Extracting" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.INSTALLING -> "Installing" to MaterialTheme.colorScheme.primary
        ModelInstallStatus.ERROR -> "Error" to MaterialTheme.colorScheme.error
        ModelInstallStatus.INCOMPLETE -> "Incomplete" to MaterialTheme.colorScheme.error
        ModelInstallStatus.NOT_INSTALLED -> "Not Installed" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (status.isReady) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        } else if (status == ModelInstallStatus.ERROR || status == ModelInstallStatus.INCOMPLETE) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemTtsProviderCard(
    state: OneReadUiState,
    actions: OneReadActions
) {
    val sp = state.speechSettings
    val pb = state.playback
    val usingSystem = sp.speechProvider == SpeechProvider.ANDROID_SYSTEM_TTS
    var sysSearch by remember { mutableStateOf("") }
    var offlineOnly by remember { mutableStateOf(true) }
    var showAllVoices by remember { mutableStateOf(false) }

    val filteredSysVoices = remember(state.systemTtsVoices, sysSearch, offlineOnly) {
        val q = sysSearch.trim().lowercase()
        state.systemTtsVoices.filter { v ->
            val offlineOk = !offlineOnly || v.requiresNetwork != true
            val matchQ = q.isEmpty() ||
                v.id.lowercase().contains(q) ||
                v.name.lowercase().contains(q) ||
                v.localeTag.lowercase().contains(q) ||
                v.engineName.lowercase().contains(q)
            offlineOk && matchQ
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, if (usingSystem) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Speech Provider & Android System TTS", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Switch independently between ONE READ Sherpa-ONNX offline models and Android native System TTS engines.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(onClick = { actions.refreshSystemTtsCatalog(sp.systemTtsEnginePackage) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Discover")
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SpeechProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = sp.speechProvider == provider,
                        onClick = { actions.switchSpeechProvider(provider) },
                        label = { Text(provider.label) }
                    )
                }
            }

            if (state.systemTtsInitError != null) {
                Text(
                    state.systemTtsInitError!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (state.systemTtsEngines.isNotEmpty()) {
                Text("Discovered TTS Engines (${state.systemTtsEngines.size})", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.systemTtsEngines.forEach { eng ->
                        val activeEng = (sp.systemTtsEnginePackage ?: state.systemTtsActiveVoice?.enginePackage) == eng.packageName
                        FilterChip(
                            selected = activeEng,
                            onClick = { actions.refreshSystemTtsCatalog(eng.packageName) },
                            label = {
                                Text(
                                    if (eng.isSystemDefault) "${eng.displayName} (Default)" else eng.displayName
                                )
                            }
                        )
                    }
                }
            }

            if (usingSystem || state.systemTtsVoices.isNotEmpty()) {
                OutlinedTextField(
                    value = sysSearch,
                    onValueChange = { sysSearch = it },
                    placeholder = { Text("Search System TTS voice (e.g. en-us-x-tpd-local, en-US)…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Installed Voices (${filteredSysVoices.size} matching)",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Offline preferred", style = MaterialTheme.typography.labelSmall)
                        Spacer(Modifier.width(6.dp))
                        Switch(checked = offlineOnly, onCheckedChange = { offlineOnly = it })
                    }
                }

                val displayList = if (showAllVoices) filteredSysVoices else filteredSysVoices.take(8)
                displayList.forEach { voice ->
                    val isSelected = sp.systemTtsVoiceId.equals(voice.id, ignoreCase = true) ||
                        (sp.systemTtsVoiceId == null && state.systemTtsActiveVoice?.id == voice.id)
                    SystemTtsVoiceRow(
                        voice = voice,
                        isSelected = isSelected && usingSystem,
                        isPreviewing = pb.isPreviewPlaying && pb.previewingModelId == "system_tts:${voice.id}",
                        onPreview = {
                            actions.previewSystemTtsVoice(
                                enginePackage = voice.enginePackage,
                                voiceId = voice.id,
                                localeTag = voice.localeTag
                            )
                        },
                        onStopPreview = { actions.stopVoicePreview() },
                        onUse = {
                            actions.selectSystemTtsVoice(
                                enginePackage = voice.enginePackage,
                                voiceId = voice.id,
                                localeTag = voice.localeTag,
                                voiceName = voice.name,
                                activateProvider = true
                            )
                        }
                    )
                }
                if (filteredSysVoices.size > 8) {
                    TextButton(onClick = { showAllVoices = !showAllVoices }) {
                        Text(if (showAllVoices) "Show top 8 voices" else "Show all ${filteredSysVoices.size} discovered voices")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SystemTtsVoiceRow(
    voice: SystemTtsVoiceInfo,
    isSelected: Boolean,
    isPreviewing: Boolean,
    onPreview: () -> Unit,
    onStopPreview: () -> Unit,
    onUse: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(1.dp, if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(voice.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${voice.engineName} · ${voice.id}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (isSelected) {
                    AssistChip(onClick = {}, label = { Text("Active") })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AssistChip(onClick = {}, label = { Text("Lang: ${voice.language.uppercase()} (${voice.localeTag})") })
                AssistChip(onClick = {}, label = { Text(voice.offlineLabel) })
                voice.genderLabel?.let { g ->
                    AssistChip(onClick = {}, label = { Text(g) })
                }
                if (voice.priorityTier <= 2) {
                    AssistChip(onClick = {}, label = { Text("Recommended Local") })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isPreviewing) {
                    OutlinedButton(onClick = onStopPreview) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Stop")
                    }
                } else {
                    OutlinedButton(onClick = onPreview) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Preview")
                    }
                }
                if (!isSelected) {
                    Button(onClick = onUse) {
                        Icon(Icons.Rounded.RecordVoiceOver, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Use Voice")
                    }
                }
            }
        }
    }
}
