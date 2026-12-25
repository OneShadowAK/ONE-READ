package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryBooks
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oneread.app.AppTab
import com.oneread.app.LibraryFilter
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.BookRecord
import com.oneread.database.LibraryViewMode
import com.oneread.database.ReadingProgressRecord
import com.oneread.ui.components.BookCoverView
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    val booksById = state.books.associateBy { it.id }
    val recentOpened = state.books.filter { it.lastOpenedAt != null }
        .sortedByDescending { it.lastOpenedAt ?: 0L }
    val continueBook = recentOpened.firstOrNull() ?: state.books.firstOrNull()
    val favorites = state.books.filter { it.isFavorite }
    val recentlyPlayedBooks = state.playbackHistory
        .mapNotNull { booksById[it.bookId] }
        .distinctBy { it.id }
        .take(6)

    val totalReadingMinutes = state.books.sumOf { it.readingTimeSeconds } / 60L
    val totalWords = state.books.sumOf { it.totalWords }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // Header + View Toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("ONE READ", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Read Your Way. Listen Naturally.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        val next = if (state.settings.libraryViewMode == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
                        actions.setLibraryViewMode(next)
                    }) {
                        Icon(
                            imageVector = if (state.settings.libraryViewMode == LibraryViewMode.GRID) Icons.Rounded.ViewList else Icons.Rounded.GridView,
                            contentDescription = "Toggle Grid/List"
                        )
                    }
                }
            }
        }

        // Quick Actions (Prominent Plus + Create/Import + Shortcuts)
        item {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { actions.setShowCreateMenu(true) },
                    enabled = !state.isImporting
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New / Create (+)")
                }
                OutlinedButton(
                    onClick = { actions.importDocumentViaPicker() },
                    enabled = !state.isImporting
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (state.isImporting) "Importing…" else "Import Document")
                }
                OutlinedButton(
                    onClick = { actions.importFromClipboard() },
                    enabled = !state.isImporting
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("From Clipboard")
                }
                AssistChip(
                    onClick = {
                        actions.updateLibraryFilter(LibraryFilter.ALL)
                        actions.selectTab(AppTab.LIBRARY)
                    },
                    leadingIcon = { Icon(Icons.Rounded.LibraryBooks, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("All Books (${state.books.size})") }
                )
                AssistChip(
                    onClick = {
                        actions.updateLibraryFilter(LibraryFilter.FAVORITES)
                        actions.selectTab(AppTab.LIBRARY)
                    },
                    leadingIcon = { Icon(Icons.Rounded.Favorite, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Favorites (${favorites.size})") }
                )
            }
        }

        // Editor Drafts & Documents
        if (state.editorDocuments.isNotEmpty()) {
            item {
                SectionHeader("Writing & Drafts (${state.editorDocuments.size})")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(state.editorDocuments, key = { it.id }) { doc ->
                        Surface(
                            modifier = Modifier
                                .width(220.dp)
                                .clickable { actions.openEditorDocument(doc.id) },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.EditNote, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(doc.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${doc.language.uppercase()} · Open in Editor",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Continue Reading Hero Card
        if (continueBook != null) {
            item {
                val prog = state.progressByBookId[continueBook.id]
                SectionHeader("Continue Reading")
                Spacer(Modifier.height(8.dp))
                ContinueReadingCard(
                    book = continueBook,
                    progress = prog,
                    onOpen = { actions.openBook(continueBook.id) }
                )
            }
        } else {
            item {
                EmptyLibraryOnboardingCard(onImport = { actions.importDocumentViaPicker() })
            }
        }

        // Reading Statistics
        item {
            SectionHeader("Reading Statistics")
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatCard("Books", state.books.size.toString(), Modifier.weight(1f))
                StatCard("Reading Time", "${totalReadingMinutes}m", Modifier.weight(1f))
                StatCard("Words Indexed", formatCompactNumber(totalWords), Modifier.weight(1f))
            }
        }

        // Recently Opened
        if (recentOpened.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader("Recently Opened")
                    TextButton(onClick = { actions.selectTab(AppTab.LIBRARY) }) { Text("See All") }
                }
                Spacer(Modifier.height(6.dp))
                if (state.settings.libraryViewMode == LibraryViewMode.GRID) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(recentOpened.take(10), key = { it.id }) { book ->
                            CompactBookTile(
                                book = book,
                                progress = state.progressByBookId[book.id],
                                onClick = { actions.openBook(book.id) }
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recentOpened.take(6).forEach { book ->
                            CompactBookRow(
                                book = book,
                                progress = state.progressByBookId[book.id],
                                onClick = { actions.openBook(book.id) }
                            )
                        }
                    }
                }
            }
        }

        // Recently Played Audiobooks
        if (recentlyPlayedBooks.isNotEmpty()) {
            item {
                SectionHeader("Recently Played")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recentlyPlayedBooks, key = { "played_${it.id}" }) { book ->
                        CompactBookTile(
                            book = book,
                            progress = state.progressByBookId[book.id],
                            badgeIcon = Icons.Rounded.Headphones,
                            onClick = { actions.openBook(book.id) }
                        )
                    }
                }
            }
        }

        // Favorites
        if (favorites.isNotEmpty()) {
            item {
                SectionHeader("Favorites")
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(favorites.take(10), key = { "fav_${it.id}" }) { book ->
                        CompactBookTile(
                            book = book,
                            progress = state.progressByBookId[book.id],
                            onClick = { actions.openBook(book.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold
    )
}

@Composable
private fun ContinueReadingCard(
    book: BookRecord,
    progress: ReadingProgressRecord?,
    onOpen: () -> Unit
) {
    val pct = ((progress?.progressFraction ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverView(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format,
                modifier = Modifier.size(width = 78.dp, height = 112.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = book.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!book.author.isNullOrBlank()) {
                    Text(
                        text = book.author!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${book.format.name} · ${book.language.uppercase()} · $pct% read",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                LinearProgressIndicator(
                    progress = { (progress?.progressFraction ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onOpen) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Resume")
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryOnboardingCard(onImport: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Icon(
                Icons.Rounded.AutoStories,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Text("Your personal offline library awaits", style = MaterialTheme.typography.titleLarge)
            Text(
                "Import EPUB, PDF, TXT, Markdown, HTML, DOCX, or clipboard text. Everything stays locally on your device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(onClick = onImport) {
                Text("Import Your First Book")
            }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(value, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun CompactBookTile(
    book: BookRecord,
    progress: ReadingProgressRecord?,
    badgeIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .width(132.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BookCoverView(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(144.dp)
            )
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${((progress?.progressFraction ?: 0f) * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (badgeIcon != null) {
                    Icon(badgeIcon, contentDescription = null, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                }
            }
            LinearProgressIndicator(
                progress = { (progress?.progressFraction ?: 0f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun CompactBookRow(
    book: BookRecord,
    progress: ReadingProgressRecord?,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverView(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format,
                modifier = Modifier.size(width = 48.dp, height = 66.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${book.format.name} · ${book.language.uppercase()} · ${((progress?.progressFraction ?: 0f) * 100f).roundToInt()}%",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { (progress?.progressFraction ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

private fun formatCompactNumber(n: Int): String {
    return when {
        n >= 1_000_000 -> "${(n / 100_000) / 10.0}M"
        n >= 1_000 -> "${(n / 100) / 10.0}K"
        else -> n.toString()
    }
}
