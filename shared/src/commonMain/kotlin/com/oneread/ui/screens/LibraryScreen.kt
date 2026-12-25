package com.oneread.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.oneread.app.LibraryFilter
import com.oneread.app.LibrarySort
import com.oneread.app.OneReadActions
import com.oneread.app.OneReadUiState
import com.oneread.database.BookRecord
import com.oneread.database.LibraryViewMode
import com.oneread.database.ReadingProgressRecord
import com.oneread.ui.components.BookCoverView
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryScreen(
    state: OneReadUiState,
    actions: OneReadActions,
    modifier: Modifier = Modifier
) {
    var showSortMenu by remember { mutableStateOf(false) }
    var showNewCollectionDialog by remember { mutableStateOf(false) }
    var bookToDelete by remember { mutableStateOf<BookRecord?>(null) }
    var bookForCollections by remember { mutableStateOf<BookRecord?>(null) }

    val filteredBooks = remember(
        state.books,
        state.librarySearchQuery,
        state.libraryFilter,
        state.librarySort,
        state.selectedCollectionId,
        state.selectedFormatFilter,
        state.bookCollectionIds,
        state.progressByBookId
    ) {
        val q = state.librarySearchQuery.trim().lowercase()
        state.books
            .filter { book ->
                val matchesSearch = q.isEmpty() ||
                    book.title.lowercase().contains(q) ||
                    (book.author?.lowercase()?.contains(q) == true)
                val matchesFilter = when (state.libraryFilter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.FAVORITES -> book.isFavorite
                    LibraryFilter.ENGLISH -> book.language == "en"
                    LibraryFilter.HINDI -> book.language == "hi"
                    LibraryFilter.IN_PROGRESS -> (state.progressByBookId[book.id]?.progressFraction ?: 0f) in 0.01f..0.99f
                }
                val matchesCollection = state.selectedCollectionId == null ||
                    state.selectedCollectionId in state.bookCollectionIds[book.id].orEmpty()
                val matchesFormat = state.selectedFormatFilter == null || book.format == state.selectedFormatFilter
                matchesSearch && matchesFilter && matchesCollection && matchesFormat
            }
            .let { list ->
                when (state.librarySort) {
                    LibrarySort.RECENTLY_OPENED -> list.sortedByDescending { it.lastOpenedAt ?: it.addedAt }
                    LibrarySort.RECENTLY_ADDED -> list.sortedByDescending { it.addedAt }
                    LibrarySort.TITLE_ASC -> list.sortedBy { it.title.lowercase() }
                    LibrarySort.PROGRESS_DESC -> list.sortedByDescending { state.progressByBookId[it.id]?.progressFraction ?: 0f }
                }
            }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isCompact = maxWidth < 600.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Top Toolbar
            if (isCompact) {
                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Library (${filteredBooks.size})", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { showNewCollectionDialog = true }) {
                                Icon(Icons.Rounded.Add, contentDescription = "New collection")
                            }
                            Box {
                                IconButton(onClick = { showSortMenu = true }) {
                                    Icon(Icons.Rounded.Sort, contentDescription = "Sort")
                                }
                                DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                    LibrarySort.entries.forEach { sortOption ->
                                        DropdownMenuItem(
                                            text = { Text(sortOption.label) },
                                            onClick = {
                                                actions.updateLibrarySort(sortOption)
                                                showSortMenu = false
                                            }
                                        )
                                    }
                                }
                            }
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
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(onClick = { actions.setShowCreateMenu(true) }, enabled = !state.isImporting) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("New / Create (+)")
                        }
                        OutlinedButton(onClick = { actions.importDocumentViaPicker() }, enabled = !state.isImporting) {
                            Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Library (${filteredBooks.size})", style = MaterialTheme.typography.headlineMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showNewCollectionDialog = true }) {
                            Icon(Icons.Rounded.Add, contentDescription = "New collection")
                        }
                        Box {
                            IconButton(onClick = { showSortMenu = true }) {
                                Icon(Icons.Rounded.Sort, contentDescription = "Sort")
                            }
                            DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                                LibrarySort.entries.forEach { sortOption ->
                                    DropdownMenuItem(
                                        text = { Text(sortOption.label) },
                                        onClick = {
                                            actions.updateLibrarySort(sortOption)
                                            showSortMenu = false
                                        }
                                    )
                                }
                            }
                        }
                        IconButton(onClick = {
                            val next = if (state.settings.libraryViewMode == LibraryViewMode.GRID) LibraryViewMode.LIST else LibraryViewMode.GRID
                            actions.setLibraryViewMode(next)
                        }) {
                            Icon(
                                imageVector = if (state.settings.libraryViewMode == LibraryViewMode.GRID) Icons.Rounded.ViewList else Icons.Rounded.GridView,
                                contentDescription = "Toggle Grid/List"
                            )
                        }
                        Button(onClick = { actions.setShowCreateMenu(true) }, enabled = !state.isImporting) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Plus")
                        }
                        Spacer(Modifier.width(6.dp))
                        OutlinedButton(onClick = { actions.importDocumentViaPicker() }, enabled = !state.isImporting) {
                            Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Import")
                        }
                    }
                }
            }

        // Search Bar
        OutlinedTextField(
            value = state.librarySearchQuery,
            onValueChange = { actions.updateLibrarySearch(it) },
            placeholder = { Text("Search by title or author…") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth()
        )

        // Filter Chips
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(LibraryFilter.entries) { filter ->
                FilterChip(
                    selected = state.libraryFilter == filter,
                    onClick = { actions.updateLibraryFilter(filter) },
                    label = { Text(filter.label) }
                )
            }
            items(state.collections, key = { "col_${it.id}" }) { col ->
                FilterChip(
                    selected = state.selectedCollectionId == col.id,
                    onClick = {
                        actions.selectCollectionFilter(if (state.selectedCollectionId == col.id) null else col.id)
                    },
                    label = { Text(col.name) }
                )
            }
        }

        // Book Grid or List
        if (filteredBooks.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("No matching documents", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Try clearing filters or import a document.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (state.settings.libraryViewMode == LibraryViewMode.GRID) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isCompact) 152.dp else 175.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredBooks, key = { it.id }) { book ->
                    LibraryGridCard(
                        book = book,
                        progress = state.progressByBookId[book.id],
                        onOpen = { actions.openBook(book.id) },
                        onFavorite = { actions.toggleFavorite(book.id) },
                        onCollections = { bookForCollections = book },
                        onDelete = { bookToDelete = book },
                        onRelink = { actions.relinkMissingBook(book.id) }
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(filteredBooks, key = { it.id }) { book ->
                    LibraryListCard(
                        book = book,
                        progress = state.progressByBookId[book.id],
                        onOpen = { actions.openBook(book.id) },
                        onFavorite = { actions.toggleFavorite(book.id) },
                        onCollections = { bookForCollections = book },
                        onDelete = { bookToDelete = book },
                        onRelink = { actions.relinkMissingBook(book.id) }
                    )
                }
            }
        }
        }
    }

    // Delete Confirmation Dialog
    bookToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { bookToDelete = null },
            title = { Text("Remove from Library?") },
            text = {
                Text("This removes \"${target.title}\" and its reading progress/bookmarks from ONE READ. Your original source file on disk will NOT be deleted.")
            },
            confirmButton = {
                Button(onClick = {
                    actions.deleteBook(target.id)
                    bookToDelete = null
                }) { Text("Remove Entry") }
            },
            dismissButton = {
                TextButton(onClick = { bookToDelete = null }) { Text("Cancel") }
            }
        )
    }

    // New Collection Dialog
    if (showNewCollectionDialog) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewCollectionDialog = false },
            title = { Text("Create Collection") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Collection name") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    actions.createCollection(name)
                    showNewCollectionDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewCollectionDialog = false }) { Text("Cancel") }
            }
        )
    }

    // Assign Collections Dialog
    bookForCollections?.let { target ->
        val assigned = state.bookCollectionIds[target.id].orEmpty()
        AlertDialog(
            onDismissRequest = { bookForCollections = null },
            title = { Text("Collections for ${target.title}") },
            text = {
                if (state.collections.isEmpty()) {
                    Text("No collections created yet. Tap + in the Library toolbar to add one.")
                } else {
                    Column {
                        state.collections.forEach { col ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { actions.toggleBookInCollection(target.id, col.id) }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = col.id in assigned,
                                    onCheckedChange = { actions.toggleBookInCollection(target.id, col.id) }
                                )
                                Text(col.name, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { bookForCollections = null }) { Text("Done") }
            }
        )
    }
}

@Composable
private fun LibraryGridCard(
    book: BookRecord,
    progress: ReadingProgressRecord?,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onCollections: () -> Unit,
    onDelete: () -> Unit,
    onRelink: () -> Unit
) {
    val pct = ((progress?.progressFraction ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BookCoverView(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
            )
            Text(
                book.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = book.author?.takeIf { it.isNotBlank() } ?: "${book.format.name} · ${book.language.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            LinearProgressIndicator(
                progress = { (progress?.progressFraction ?: 0f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("$pct%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                Row {
                    IconButton(onClick = onFavorite, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = if (book.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "Favorite",
                            tint = if (book.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onCollections, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.CollectionsBookmark, contentDescription = "Collections", modifier = Modifier.size(18.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove from library", modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (book.isMissingSource) {
                OutlinedButton(onClick = onRelink, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Re-link File")
                }
            }
        }
    }
}

@Composable
private fun LibraryListCard(
    book: BookRecord,
    progress: ReadingProgressRecord?,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onCollections: () -> Unit,
    onDelete: () -> Unit,
    onRelink: () -> Unit
) {
    val pct = ((progress?.progressFraction ?: 0f) * 100f).roundToInt().coerceIn(0, 100)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BookCoverView(
                coverPath = book.coverPath,
                title = book.title,
                format = book.format,
                modifier = Modifier.size(width = 56.dp, height = 80.dp)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${book.author ?: "Unknown Author"} · ${book.format.name} · ${book.language.uppercase()} · $pct%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { (progress?.progressFraction ?: 0f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (book.isMissingSource) {
                    TextButton(onClick = onRelink) { Text("Original file needed — Tap to re-link") }
                }
            }
            Row {
                IconButton(onClick = onFavorite) {
                    Icon(
                        imageVector = if (book.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (book.isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onCollections) {
                    Icon(Icons.Rounded.CollectionsBookmark, contentDescription = "Collections")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Remove from library")
                }
            }
        }
    }
}
