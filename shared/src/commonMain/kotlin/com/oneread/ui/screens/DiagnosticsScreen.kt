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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.ModelInstallStatus
import com.oneread.speech.TtsPipelineDiagnostics
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiagnosticsScreen(
    state: OneReadUiState,
    actions: OneReadActions
) {
    val diag = state.ttsDiagnostics
    val pb = state.playback
    val logs = state.ttsDiagnosticLogs.asReversed()
    val clipboard = LocalClipboardManager.current
    var copiedFeedback by remember { mutableStateOf(false) }

    val selectedModel = state.models.firstOrNull { it.id == (diag.selectedModelId ?: pb.activeModelId) }
    val activeDownloads = state.models.filter { m ->
        val dl = state.modelDownloadProgress[m.id]
        val st = dl?.status ?: m.installStatus
        st != ModelInstallStatus.NOT_INSTALLED && (!st.isReady || !m.errorMessage.isNullOrBlank() || dl?.errorMessage != null)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Diagnostics & Engine Health", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { actions.setShowDiagnosticsScreen(false) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Active Voice, ABI & Lifecycle", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        DiagnosticRow("Current ABI", state.deviceAbi.ifBlank { diag.currentAbi })
                        DiagnosticRow("Selected Model", diag.selectedModelId ?: pb.activeModelId ?: "None resolved")
                        DiagnosticRow("Selected Speaker", "${diag.selectedSpeakerName ?: pb.activeSpeakerName ?: "Default"} (sid=${diag.selectedSpeakerId})")
                        DiagnosticRow("Model Install Status", selectedModel?.installStatus?.name ?: "NOT_RESOLVED")
                        DiagnosticRow("Validation Summary", diag.modelValidationSummary ?: "${state.models.count { it.installStatus.isReady }} ready / ${state.models.size} total")
                        DiagnosticRow("Engine Init Status", diag.engineInitStatus.name)
                        DiagnosticRow("Engine Lifecycle", diag.lifecycleState.name)
                        DiagnosticRow(
                            "Preview State",
                            when {
                                pb.isPreviewGenerating -> "SYNTHESIZING (${pb.previewingModelId ?: "?"})"
                                pb.isPreviewPlaying -> "PLAYING (${pb.previewingModelId ?: "?"})"
                                !pb.previewErrorMessage.isNullOrBlank() -> "ERROR (${pb.previewErrorMessage})"
                                else -> diag.previewState
                            }
                        )
                        DiagnosticRow("Playback State", pb.playbackState.name)
                        if (!diag.lastFailedOperation.isNullOrBlank() || !diag.lastExceptionSummary.isNullOrBlank()) {
                            DiagnosticRow("Last Failed Op", diag.lastFailedOperation ?: "—")
                            DiagnosticRow("Last Exception", diag.lastExceptionSummary ?: "—", highlightError = true)
                        }
                    }
                }
            }

            if (activeDownloads.isNotEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Model Downloads & Install Issues", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            activeDownloads.take(8).forEach { m ->
                                val dl = state.modelDownloadProgress[m.id]
                                val st = dl?.status ?: m.installStatus
                                val bytes = dl?.downloadedBytes ?: m.downloadedBytes
                                val total = maxOf(dl?.totalBytes ?: m.sizeBytes, 1L)
                                val pct = ((bytes.toDouble() / total.toDouble()) * 100.0).roundToInt().coerceIn(0, 100)
                                val err = dl?.errorMessage ?: m.errorMessage
                                DiagnosticRow(
                                    label = m.name,
                                    value = buildString {
                                        append("${st.name} ($pct%)")
                                        if (!err.isNullOrBlank()) append(" · $err")
                                    },
                                    highlightError = !err.isNullOrBlank() || st == ModelInstallStatus.ERROR || st == ModelInstallStatus.INCOMPLETE
                                )
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 1.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Live Latency, Callbacks & Queue Telemetry", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        DiagnosticRow("First-Audio Latency", diag.lastFirstAudioLatencyMs?.let { "${it} ms" } ?: "—")
                        DiagnosticRow("Callback Count", diag.lastCallbackCount?.toString() ?: "—")
                        DiagnosticRow("Synthesis Duration (Last / Avg)", "${diag.lastSynthesisDurationMs ?: "—"} / ${diag.avgSynthesisDurationMs ?: "—"} ms")
                        DiagnosticRow("Threads / Workers", "${diag.configuredThreads} CPU thread(s) · ${diag.activeSynthesisWorkers} worker(s)")
                        DiagnosticRow("Init / Load / Warmup", "${diag.lastInitDurationMs ?: "—"} / ${diag.lastModelLoadMs ?: "—"} / ${diag.lastWarmupMs ?: "—"} ms")
                        DiagnosticRow("Audio Duration", diag.lastAudioDurationMs?.let { "${it} ms" } ?: "—")
                        DiagnosticRow("Measured RTF", diag.lastRtf?.let { "${((it * 1000).roundToInt() / 1000.0)}x" } ?: "—")
                        DiagnosticRow("Scheduler State", diag.schedulerState)
                        DiagnosticRow("Pending Synthesis Jobs", "${diag.pendingSynthesisJobs} unsynthesized text item(s)")
                        DiagnosticRow("Currently Synthesizing", "${diag.currentlySynthesizingJobs} active job(s)")
                        DiagnosticRow("Completed Audio Segments", "${diag.completedAudioSegments} cached ahead")
                        DiagnosticRow("Ready-to-Play / Playing", "${diag.readyToPlaySegments} ready · ${diag.currentlyPlayingSegments} playing")
                        DiagnosticRow("Buffered Ready Audio", "${diag.totalBufferedAudioMs} ms (target ${diag.targetBufferLowMs / 1000}–${diag.targetBufferHighMs / 1000}s, max ${diag.targetBufferMaxMs / 1000}s)")
                        DiagnosticRow("Consumption Rate", "${diag.audioConsumptionRateMsPerSec} ms/s")
                        DiagnosticRow("Cache Hit Rate", "${((diag.cacheHitRate * 1000f).roundToInt() / 10f)}% (${diag.cacheHits} hits / ${diag.cacheMisses} misses)")
                        DiagnosticRow("Starvations / HW Underruns", "starved=${diag.queueStarvationEvents} · hwAudio=${diag.audioUnderruns} · late=${diag.synthesizedLateCount}")
                        DiagnosticRow("Total Underrun Duration", "${diag.totalUnderrunDurationMs} ms")
                        DiagnosticRow("Peak Process Memory", diag.peakRssMb?.let { "${((it * 10.0).roundToInt() / 10.0)} MB" } ?: "—")
                        DiagnosticRow("Line Lifecycles", "Opened ${diag.playerOpenCount}x · Reused ${diag.playerReuseCount}x")
                        if (diag.isSlowerThanRealtime && !diag.performanceWarning.isNullOrBlank()) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = diag.performanceWarning!!,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (state.systemTtsSupported || diag.activeSpeechProvider == com.oneread.database.SpeechProvider.ANDROID_SYSTEM_TTS) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 1.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Android System TTS Diagnostics", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            DiagnosticRow("Active Provider", diag.activeSpeechProvider.label)
                            DiagnosticRow("TTS Engine Package", diag.systemTtsEnginePackage ?: "Default / Unset")
                            DiagnosticRow("Selected Voice", diag.systemTtsVoiceName ?: "None selected")
                            DiagnosticRow("Voice Identifier", diag.systemTtsVoiceId ?: "—")
                            DiagnosticRow("Locale / Offline", "${diag.systemTtsLocale ?: "—"} · ${diag.systemTtsOfflineClass ?: "Unknown"}")
                            DiagnosticRow("Engine Init Time", diag.systemTtsInitDurationMs?.let { "$it ms" } ?: "—")
                            DiagnosticRow(
                                "First Utterance Timing",
                                "submit=${diag.systemTtsFirstSubmitMs?.let { "${it}ms" } ?: "—"} · " +
                                    "start=${diag.systemTtsFirstStartMs?.let { "${it}ms" } ?: "—"} · " +
                                    "done=${diag.systemTtsFirstCompleteMs?.let { "${it}ms" } ?: "—"}"
                            )
                            DiagnosticRow("Native Queue Depth", "${diag.systemTtsQueueDepth} queued")
                            DiagnosticRow(
                                "Word Range Sync",
                                when {
                                    diag.systemTtsRangeCallbacksObserved -> "Native onRangeStart Observed (Exact)"
                                    diag.systemTtsRangeCallbacksSupported -> "API Supported (Using Approximate Until Callback)"
                                    else -> "Approximate Timing Fallback"
                                }
                            )
                            DiagnosticRow(
                                "Inter-Utterance Gaps (n=${diag.systemTtsSampleCount})",
                                "avg=${diag.systemTtsAvgInterUtteranceGapMs ?: "—"}ms · " +
                                    "med=${diag.systemTtsMedianInterUtteranceGapMs ?: "—"}ms · " +
                                    "p95=${diag.systemTtsP95InterUtteranceGapMs ?: "—"}ms · " +
                                    "max=${diag.systemTtsMaxInterUtteranceGapMs ?: "—"}ms"
                            )
                            DiagnosticRow(
                                "Latency Separation",
                                "synthAvg=${diag.systemTtsAvgEngineSynthLatencyMs ?: "—"}ms · " +
                                    "paraDelayTotal=${diag.systemTtsArtificialParaDelayMsTotal}ms"
                            )
                            DiagnosticRow(
                                "Errors / Flushes / Interrupts",
                                "err=${diag.systemTtsErrorCount} · flush=${diag.systemTtsFlushCount} · intr=${diag.systemTtsInterruptionCount}"
                            )
                        }
                    }
                }
            }

            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        clipboard.setText(AnnotatedString(TtsPipelineDiagnostics.exportReport()))
                        copiedFeedback = true
                    }) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (copiedFeedback) "Copied" else "Copy Diagnostics")
                    }
                    OutlinedButton(onClick = { actions.exportTtsDiagnosticsLog() }) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Export Diagnostics")
                    }
                    OutlinedButton(onClick = { actions.retryModelValidation() }) {
                        Icon(Icons.Rounded.VerifiedUser, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Retry Model Validation")
                    }
                    OutlinedButton(onClick = { actions.prewarmActiveVoice() }) {
                        Icon(Icons.Rounded.Bolt, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Warm Engine")
                    }
                    if (pb.isPreviewGenerating || pb.isPreviewPlaying) {
                        OutlinedButton(onClick = { actions.stopVoicePreview() }) {
                            Icon(Icons.Rounded.Stop, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Stop Preview")
                        }
                    }
                    OutlinedButton(onClick = {
                        copiedFeedback = false
                        actions.resetTtsDiagnostics()
                    }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Reset Diagnostic Counters")
                    }
                }
            }

            item {
                Text(
                    "Privacy-Safe Event Trace (${logs.size} events — document content omitted)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            items(logs, key = { "${it.monotonicMs}_${it.eventType}_${it.paragraphIndex}_${it.sentenceIndex}" }) { ev ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = ev.toLogLine(),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    highlightError: Boolean = false
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(0.42f)
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = if (highlightError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(0.58f)
            )
        }
        Spacer(Modifier.height(4.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
}
