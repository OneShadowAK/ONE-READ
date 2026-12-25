package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.AspectRatioPreset
import com.oneread.database.FontFamilyChoice
import com.oneread.database.ParagraphKind
import com.oneread.database.ParagraphRecord
import com.oneread.database.ReadingMode
import com.oneread.database.ReadingSettingsRecord
import com.oneread.database.SpeechSettingsRecord
import com.oneread.database.TextAlignChoice
import com.oneread.database.ThemeMode
import com.oneread.ui.theme.resolveColorScheme
import kotlin.math.roundToInt

private enum class AppearanceTab(val label: String) {
    COLORS("Colors"),
    MODE("Mode"),
    FONT("Font"),
    TEXT("Text"),
    HIGHLIGHT("Highlight")
}

private val customColorSwatches: List<Triple<String, Long, Long>> = listOf(
    Triple("Warm Cream", 0xFFFBF7EE, 0xFF282018),
    Triple("Parchment", 0xFFF2E6CE, 0xFF332518),
    Triple("Soft Mist", 0xFFECF2F6, 0xFF1A2632),
    Triple("Deep Night", 0xFF0E1117, 0xFFE6EDF3),
    Triple("Pure OLED", 0xFF000000, 0xFFF5F3EC),
    Triple("Forest Ink", 0xFFE8F1EA, 0xFF16281B)
)

private val accentSwatches: List<Pair<String, Long>> = listOf(
    "Amber" to 0xFFE6B570,
    "Bronze" to 0xFF8B5A2B,
    "Ocean" to 0xFF285F8A,
    "Pine" to 0xFF386649,
    "Plum" to 0xFF6B4E8D,
    "Rose" to 0xFF8C4658
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReaderAppearanceScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val s = state.settings
    var selectedTab by remember { mutableStateOf(AppearanceTab.COLORS) }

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
                IconButton(onClick = { actions.setShowReaderAppearanceScreen(false) }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text("Reader Appearance Studio", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Themes, typography, layout & live reader preview",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        ScrollableTabRow(selectedTabIndex = selectedTab.ordinal) {
            AppearanceTab.entries.forEach { t ->
                Tab(selected = selectedTab == t, onClick = { selectedTab = t }, text = { Text(t.label) })
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Live Reader Preview pinned first for immediate feedback
            item {
                LiveReaderPreviewCard(settings = s, speechSettings = state.speechSettings)
            }

            when (selectedTab) {
                AppearanceTab.COLORS -> {
                    item {
                        AppearanceCard("Theme Presets (12 Curated Themes + System + Custom)") {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ThemeMode.entries.forEach { mode ->
                                    val scheme = resolveColorScheme(
                                        themeMode = mode,
                                        systemDark = false,
                                        customBgColor = s.readerBgColor,
                                        customTextColor = s.readerTextColor,
                                        customAccentColor = s.readerAccentColor
                                    )
                                    val selected = s.themeMode == mode
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = scheme.background,
                                        border = BorderStroke(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) MaterialTheme.colorScheme.primary else scheme.outline
                                        ),
                                        modifier = Modifier
                                            .clickable { actions.setThemeMode(mode) }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clip(CircleShape)
                                                    .background(scheme.primary)
                                            )
                                            Text(
                                                mode.label,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = scheme.onBackground,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    item {
                        AppearanceCard("Custom Surface, Ink & Accent Colors") {
                            Text("Paper & Ink Pairings", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                customColorSwatches.forEach { (name, bg, fg) ->
                                    OutlinedButton(onClick = {
                                        actions.updateSettings {
                                            it.copy(
                                                themeMode = ThemeMode.CUSTOM,
                                                readerBgColor = bg,
                                                readerTextColor = fg
                                            )
                                        }
                                    }) {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clip(CircleShape)
                                                .background(Color(bg.toInt()))
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(name)
                                    }
                                }
                                OutlinedButton(onClick = {
                                    actions.updateSettings {
                                        it.copy(readerBgColor = 0L, readerTextColor = 0L, readerAccentColor = 0L)
                                    }
                                }) { Text("Clear Custom Overrides") }
                            }
                            Text("Highlight Accent Color", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                accentSwatches.forEach { (name, argb) ->
                                    FilterChip(
                                        selected = s.readerAccentColor == argb,
                                        onClick = {
                                            actions.updateSettings {
                                                it.copy(themeMode = ThemeMode.CUSTOM, readerAccentColor = argb)
                                            }
                                        },
                                        label = { Text(name) }
                                    )
                                }
                            }
                        }
                    }
                }

                AppearanceTab.MODE -> {
                    item {
                        AppearanceCard("Reading Layout & Controls") {
                            Text("Scroll vs. Horizontal Paginated Mode", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ReadingMode.entries.forEach { m ->
                                    FilterChip(
                                        selected = s.readingMode == m,
                                        onClick = { actions.setReadingMode(m) },
                                        label = { Text(if (m == ReadingMode.CONTINUOUS) "Continuous Scroll" else "Horizontal Paginated") }
                                    )
                                }
                            }
                            AppearanceToggle(
                                title = "Two-page spread on wide desktop",
                                subtitle = "Show side-by-side book pages when screen width permits.",
                                checked = s.twoPageDesktop
                            ) { c -> actions.updateSettings { it.copy(twoPageDesktop = c) } }
                            AppearanceToggle(
                                title = "Sentence centering during TTS",
                                subtitle = "Scroll spoken paragraph comfortably near screen center.",
                                checked = s.sentenceCentering
                            ) { c -> actions.updateSettings { it.copy(sentenceCentering = c) } }
                            AppearanceToggle(
                                title = "Simple reading controls",
                                subtitle = "Streamline Reader top bar to essential controls only.",
                                checked = s.simpleControls
                            ) { c -> actions.updateSettings { it.copy(simpleControls = c) } }
                            AppearanceToggle(
                                title = "Full-screen mode by default",
                                subtitle = "Hide top bar for distraction-free reading.",
                                checked = s.fullscreenMode
                            ) { c -> actions.updateSettings { it.copy(fullscreenMode = c) } }
                            AppearanceToggle(
                                title = "Media-style playback notification",
                                subtitle = "Show artwork & skip controls in Android lock-screen media card.",
                                checked = s.mediaStyleNotification
                            ) { c -> actions.updateSettings { it.copy(mediaStyleNotification = c) } }
                        }
                    }
                    item {
                        AppearanceCard("Viewport, Reading Width & Margins") {
                            Text("Aspect Ratio Preset", style = MaterialTheme.typography.labelMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AspectRatioPreset.entries.forEach { p ->
                                    FilterChip(
                                        selected = s.aspectRatioPreset == p,
                                        onClick = { actions.setAspectRatioPreset(p) },
                                        label = { Text(p.label) }
                                    )
                                }
                            }
                            AppearanceSlider("Reading Column Width", "${s.readingWidthDp} dp", s.readingWidthDp.toFloat(), 420f..1080f) { v ->
                                actions.updateSettings { it.copy(readingWidthDp = v.roundToInt()) }
                            }
                            AppearanceSlider("Horizontal Margins", "${s.horizontalMarginDp} dp", s.horizontalMarginDp.toFloat(), 8f..64f) { v ->
                                actions.updateSettings { it.copy(horizontalMarginDp = v.roundToInt()) }
                            }
                            AppearanceSlider("Vertical Margins", "${s.verticalMarginDp} dp", s.verticalMarginDp.toFloat(), 8f..64f) { v ->
                                actions.updateSettings { it.copy(verticalMarginDp = v.roundToInt()) }
                            }
                        }
                    }
                }

                AppearanceTab.FONT -> {
                    item {
                        AppearanceCard("Font Family & File Import (.ttf / .otf)") {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FontFamilyChoice.entries.forEach { f ->
                                    FilterChip(
                                        selected = s.fontFamily == f,
                                        onClick = { actions.setFontFamily(f) },
                                        label = { Text(f.label) }
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Imported Font File", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        s.customFontPath?.substringAfterLast('/') ?: "No custom font imported yet",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Button(onClick = { actions.importCustomFontFile() }) {
                                    Icon(Icons.Rounded.UploadFile, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import Font")
                                }
                            }
                        }
                    }
                    item {
                        AppearanceCard("Size, Weight & Bold Reading Mode") {
                            AppearanceSlider("Font Size", "${s.fontSizeSp.roundToInt()} sp", s.fontSizeSp, 13f..32f) { v ->
                                actions.updateSettings { it.copy(fontSizeSp = v) }
                            }
                            AppearanceSlider("Font Weight", "${s.fontWeight}", s.fontWeight.toFloat(), 300f..700f) { v ->
                                actions.updateSettings { it.copy(fontWeight = (v / 100f).roundToInt() * 100) }
                            }
                            AppearanceToggle(
                                title = "Bold reading mode (Bionic emphasis)",
                                subtitle = "Subtly bold leading word prefixes to anchor eye fixation.",
                                checked = s.boldReadingMode
                            ) { c -> actions.updateSettings { it.copy(boldReadingMode = c) } }
                        }
                    }
                }

                AppearanceTab.TEXT -> {
                    item {
                        AppearanceCard("Spacing, Alignment & Document Styling") {
                            Text("Text Alignment", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextAlignChoice.entries.forEach { a ->
                                    FilterChip(
                                        selected = s.textAlignment == a,
                                        onClick = { actions.setTextAlign(a) },
                                        label = { Text(a.label) }
                                    )
                                }
                            }
                            AppearanceSlider(
                                "Line Spacing",
                                "${((s.lineHeightMultiplier * 10f).roundToInt() / 10f)}x",
                                s.lineHeightMultiplier,
                                1.1f..2.3f
                            ) { v -> actions.updateSettings { it.copy(lineHeightMultiplier = v) } }
                            AppearanceSlider(
                                "Paragraph Spacing",
                                "${s.paragraphSpacingDp.roundToInt()} dp",
                                s.paragraphSpacingDp,
                                4f..32f
                            ) { v -> actions.updateSettings { it.copy(paragraphSpacingDp = v) } }
                            AppearanceSlider(
                                "First-Line Indentation",
                                "${s.firstLineIndentDp.roundToInt()} dp",
                                s.firstLineIndentDp,
                                0f..36f
                            ) { v -> actions.updateSettings { it.copy(firstLineIndentDp = v) } }
                            AppearanceSlider(
                                "Letter Spacing",
                                "${((s.letterSpacingSp * 10f).roundToInt() / 10f)} sp",
                                s.letterSpacingSp,
                                -0.5f..2.5f
                            ) { v -> actions.updateSettings { it.copy(letterSpacingSp = v) } }
                            AppearanceToggle(
                                title = "Automatic hyphenation",
                                subtitle = "Allow soft hyphenation breaks on long words where supported.",
                                checked = s.hyphenationEnabled
                            ) { c -> actions.updateSettings { it.copy(hyphenationEnabled = c) } }
                            AppearanceToggle(
                                title = "Preserve original document styles",
                                subtitle = "Render chapter headings, quotes, and code blocks distinctly.",
                                checked = s.preserveOriginalStyles
                            ) { c -> actions.updateSettings { it.copy(preserveOriginalStyles = c) } }
                        }
                    }
                }

                AppearanceTab.HIGHLIGHT -> {
                    item {
                        DualLayerHighlightSettingsCard(state = state, actions = actions)
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveReaderPreviewCard(
    settings: ReadingSettingsRecord,
    speechSettings: SpeechSettingsRecord
) {
    val bgColor = if (settings.readerBgColor != 0L) Color(settings.readerBgColor.toInt()) else MaterialTheme.colorScheme.background
    val textColor = if (settings.readerTextColor != 0L) Color(settings.readerTextColor.toInt()) else MaterialTheme.colorScheme.onBackground

    val sampleHeading = remember {
        ParagraphRecord("prev-h", "prev", "ch", 0, 0, ParagraphKind.HEADING_2, "Chapter IV · Night Mist at Zhongzhou")
    }
    val sampleBody = remember {
        ParagraphRecord(
            "prev-b", "prev", "ch", 1, 1, ParagraphKind.BODY,
            "Qin Ming looked at Li Weiyi. A cool breeze carried the scent of pine across the courtyard."
        )
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = settings.horizontalMarginDp.coerceAtMost(36).dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(settings.paragraphSpacingDp.coerceAtMost(24f).dp)
        ) {
            Text(
                "LIVE READER PREVIEW (DUAL-LAYER HIGHLIGHT)",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
            ReaderParagraphBlock(
                paragraph = sampleHeading,
                settings = settings,
                speechSettings = speechSettings,
                textColor = textColor,
                isActiveParagraph = false,
                activeSentenceIndex = -1,
                fallbackLanguage = "en",
                onClick = {}
            )
            ReaderParagraphBlock(
                paragraph = sampleBody,
                settings = settings,
                speechSettings = speechSettings,
                textColor = textColor,
                isActiveParagraph = true,
                activeSentenceIndex = 0,
                activeWordStartInSentence = 4,
                activeWordEndInSentence = 8,
                nextSentenceIndexInParagraph = 1,
                fallbackLanguage = "en",
                onClick = {}
            )
        }
    }
}

@Composable
private fun AppearanceCard(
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
private fun AppearanceToggle(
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
private fun AppearanceSlider(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodySmall)
            Text(valueLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onValueChange, valueRange = range)
    }
}
