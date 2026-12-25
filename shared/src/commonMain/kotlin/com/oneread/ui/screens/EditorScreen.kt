package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FindReplace
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatItalic
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditorScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val session = state.activeEditor ?: return
    val activeChapter = session.chapters.getOrNull(session.activeChapterIndex) ?: return

    var title by remember(session.document.id) { mutableStateOf(session.document.title) }
    var author by remember(session.document.id) { mutableStateOf(session.document.author ?: "") }
    var chapterTitle by remember(activeChapter.id) { mutableStateOf(activeChapter.title) }
    var editorField by remember(activeChapter.id, activeChapter.contentMarkdown.length) {
        mutableStateOf(
            TextFieldValue(
                text = activeChapter.contentMarkdown,
                selection = TextRange(activeChapter.contentMarkdown.length)
            )
        )
    }

    val undoStack = remember(activeChapter.id) { mutableStateListOf<String>() }
    val redoStack = remember(activeChapter.id) { mutableStateListOf<String>() }

    var showFindReplace by remember { mutableStateOf(false) }
    var showChaptersPanel by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }

    fun pushUndoAndUpdate(nextField: androidx.compose.ui.text.input.TextFieldValue) {
        if (nextField.text != editorField.text) {
            undoStack += editorField.text
            if (undoStack.size > 60) undoStack.removeAt(0)
            redoStack.clear()
        }
        editorField = nextField
        actions.updateEditorChapterContent(
            chapterIndex = session.activeChapterIndex,
            title = chapterTitle,
            contentMarkdown = nextField.text,
            cursorOffset = nextField.selection.start
        )
    }

    fun applyWrapOrPrefix(prefix: String, suffix: String = "") {
        val text = editorField.text
        val sel = editorField.selection
        val start = minOf(sel.start, sel.end)
        val end = maxOf(sel.start, sel.end)
        val selected = text.substring(start, end)
        val replacement = if (suffix.isEmpty()) {
            "$prefix$selected"
        } else {
            "$prefix${selected.ifEmpty { "text" }}$suffix"
        }
        val nextText = text.substring(0, start) + replacement + text.substring(end)
        val nextCursor = start + replacement.length
        pushUndoAndUpdate(androidx.compose.ui.text.input.TextFieldValue(nextText, TextRange(nextCursor)))
    }

    val wordCount = remember(editorField.text) {
        editorField.text.trim().split(Regex("""\s+""")).count { it.isNotBlank() }
    }
    val charCount = editorField.text.length

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isCompact = maxWidth < 600.dp

        Column(modifier = Modifier.fillMaxSize()) {
            // Top Toolbar
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                    if (isCompact) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                IconButton(onClick = { actions.closeEditor() }) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close Editor")
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(title.ifBlank { "Untitled Document" }, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Ch ${session.activeChapterIndex + 1}/${session.chapters.size} · $wordCount w · $charCount c" +
                                            (if (session.isDirty) " · Saving…" else if (session.lastAutoSavedAt != null) " · Saved" else ""),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OutlinedButton(onClick = { showChaptersPanel = !showChaptersPanel }) {
                                    Text("Chapters (${session.chapters.size})")
                                }
                                OutlinedButton(onClick = { actions.saveEditorToLibrary(openInReaderAfter = false) }) {
                                    Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Save")
                                }
                                Button(onClick = { actions.saveEditorToLibrary(openInReaderAfter = true) }) {
                                    Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Preview Reader")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(onClick = { actions.closeEditor() }) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close Editor")
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(title.ifBlank { "Untitled Document" }, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Chapter ${session.activeChapterIndex + 1}/${session.chapters.size} · $wordCount words · $charCount chars" +
                                        (if (session.isDirty) " · Saving draft…" else if (session.lastAutoSavedAt != null) " · Draft saved" else ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(onClick = { showChaptersPanel = !showChaptersPanel }) {
                                Text("Chapters (${session.chapters.size})")
                            }
                            OutlinedButton(onClick = { actions.saveEditorToLibrary(openInReaderAfter = false) }) {
                                Icon(Icons.Rounded.Save, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Save")
                            }
                            Button(onClick = { actions.saveEditorToLibrary(openInReaderAfter = true) }) {
                                Icon(Icons.AutoMirrored.Rounded.MenuBook, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("Preview Reader")
                            }
                        }
                    }

                    // Formatting + Edit + Speech Toolbar (horizontal scroll on phones so prose keeps maximum height)
                    val formatMod = if (isCompact) {
                        Modifier.fillMaxWidth().padding(top = 4.dp).horizontalScroll(rememberScrollState())
                    } else {
                        Modifier.fillMaxWidth().padding(top = 6.dp)
                    }
                    Row(
                        modifier = formatMod,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                    IconButton(onClick = {
                        if (undoStack.isNotEmpty()) {
                            redoStack += editorField.text
                            val prev = undoStack.removeAt(undoStack.lastIndex)
                            editorField = androidx.compose.ui.text.input.TextFieldValue(prev, TextRange(prev.length))
                            actions.updateEditorChapterContent(session.activeChapterIndex, chapterTitle, prev, prev.length)
                        }
                    }, enabled = undoStack.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = "Undo")
                    }
                    IconButton(onClick = {
                        if (redoStack.isNotEmpty()) {
                            undoStack += editorField.text
                            val next = redoStack.removeAt(redoStack.lastIndex)
                            editorField = androidx.compose.ui.text.input.TextFieldValue(next, TextRange(next.length))
                            actions.updateEditorChapterContent(session.activeChapterIndex, chapterTitle, next, next.length)
                        }
                    }, enabled = redoStack.isNotEmpty()) {
                        Icon(Icons.AutoMirrored.Rounded.Redo, contentDescription = "Redo")
                    }
                    IconButton(onClick = { applyWrapOrPrefix("**", "**") }) {
                        Icon(Icons.Rounded.FormatBold, contentDescription = "Bold")
                    }
                    IconButton(onClick = { applyWrapOrPrefix("*", "*") }) {
                        Icon(Icons.Rounded.FormatItalic, contentDescription = "Italic")
                    }
                    OutlinedButton(onClick = { applyWrapOrPrefix("# ") }) { Text("H1") }
                    OutlinedButton(onClick = { applyWrapOrPrefix("## ") }) { Text("H2") }
                    IconButton(onClick = { applyWrapOrPrefix("- ") }) {
                        Icon(Icons.Rounded.FormatListBulleted, contentDescription = "Bullet List")
                    }
                    IconButton(onClick = { applyWrapOrPrefix("> ") }) {
                        Icon(Icons.Rounded.FormatQuote, contentDescription = "Quote")
                    }
                    IconButton(onClick = {
                        editorField = editorField.copy(selection = TextRange(0, editorField.text.length))
                    }) {
                        Icon(Icons.Rounded.SelectAll, contentDescription = "Select All")
                    }
                    IconButton(onClick = { showFindReplace = !showFindReplace }) {
                        Icon(Icons.Rounded.FindReplace, contentDescription = "Find and Replace")
                    }
                    IconButton(onClick = {
                        actions.splitEditorChapter(session.activeChapterIndex, editorField.selection.start)
                    }) {
                        Icon(Icons.Rounded.CallSplit, contentDescription = "Split Chapter at Cursor")
                    }
                    OutlinedButton(onClick = {
                        val sel = editorField.selection
                        val start = minOf(sel.start, sel.end)
                        val end = maxOf(sel.start, sel.end)
                        val chosen = if (end > start) {
                            editorField.text.substring(start, end)
                        } else {
                            editorField.text.substring(start.coerceIn(0, editorField.text.length))
                        }
                        actions.readEditorText(chosen, title)
                    }) {
                        Icon(Icons.Rounded.Headphones, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text(if (editorField.selection.length > 0) "Read Selected" else "Read from Cursor")
                    }
                    OutlinedButton(onClick = {
                        val cursor = editorField.selection.start.coerceIn(0, editorField.text.length)
                        val text = editorField.text
                        val pStart = text.lastIndexOf("\n\n", (cursor - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 2 }
                        val pEnd = text.indexOf("\n\n", cursor).let { if (it < 0) text.length else it }
                        actions.readEditorText(text.substring(pStart, pEnd), "$chapterTitle · Paragraph")
                    }) {
                        Text("Read Paragraph")
                    }
                    OutlinedButton(onClick = {
                        val allText = session.chapters.joinToString("\n\n") { "${it.title}\n\n${it.contentMarkdown}" }
                        actions.readEditorText(allText, "$title · Full Document")
                    }) {
                        Text("Read Document")
                    }
                }
            }
        }

        // Optional Draft Recovery Banner
        session.recoverableDraft?.let { draft ->
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Unsaved autosave draft recovered.", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { actions.discardDraftForActiveEditor() }) { Text("Discard") }
                        Button(onClick = { actions.recoverDraftForActiveEditor() }) { Text("Restore Draft") }
                    }
                }
            }
        }

        // Optional Find & Replace bar
        if (showFindReplace) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it },
                        label = { Text("Find") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = replaceQuery,
                        onValueChange = { replaceQuery = it },
                        label = { Text("Replace") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        if (findQuery.isNotEmpty()) {
                            val nextText = editorField.text.replace(findQuery, replaceQuery)
                            pushUndoAndUpdate(androidx.compose.ui.text.input.TextFieldValue(nextText, TextRange(0)))
                        }
                    }) { Text("Replace All") }
                }
            }
        }

        // Main Editor Workspace (+ optional inline Chapter Manager panel)
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showChaptersPanel) {
                item {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Chapters", style = MaterialTheme.typography.titleMedium)
                                Button(onClick = { actions.addEditorChapter() }) {
                                    Icon(Icons.Rounded.Add, contentDescription = null)
                                    Text("Add Chapter")
                                }
                            }
                            session.chapters.forEachIndexed { idx, ch ->
                                val active = idx == session.activeChapterIndex
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { actions.selectEditorChapter(idx) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        "${idx + 1}. ${ch.title}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = { actions.moveEditorChapter(idx, idx - 1) }, enabled = idx > 0) {
                                        Icon(Icons.Rounded.ArrowUpward, contentDescription = "Move Up")
                                    }
                                    IconButton(onClick = { actions.moveEditorChapter(idx, idx + 1) }, enabled = idx < session.chapters.lastIndex) {
                                        Icon(Icons.Rounded.ArrowDownward, contentDescription = "Move Down")
                                    }
                                    IconButton(onClick = { actions.mergeEditorChapterWithNext(idx) }, enabled = idx < session.chapters.lastIndex) {
                                        Icon(Icons.Rounded.CallMerge, contentDescription = "Merge with Next")
                                    }
                                    IconButton(onClick = { actions.deleteEditorChapter(idx) }, enabled = session.chapters.size > 1) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete Chapter")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            title = it
                            actions.updateEditorMetadata(it, author.ifBlank { null })
                        },
                        label = { Text("Document Title") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f)
                    )
                    OutlinedTextField(
                        value = author,
                        onValueChange = {
                            author = it
                            actions.updateEditorMetadata(title, it.ifBlank { null })
                        },
                        label = { Text("Author (Optional)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = chapterTitle,
                    onValueChange = {
                        chapterTitle = it
                        actions.updateEditorChapterContent(session.activeChapterIndex, it, editorField.text, editorField.selection.start)
                    },
                    label = { Text("Active Chapter Title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            item {
                OutlinedTextField(
                    value = editorField,
                    onValueChange = { pushUndoAndUpdate(it) },
                    label = { Text("Markdown / Rich Text Body") },
                    minLines = 14,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        }
    }
}
