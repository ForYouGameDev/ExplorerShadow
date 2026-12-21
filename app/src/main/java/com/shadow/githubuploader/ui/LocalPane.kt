package com.shadow.githubuploader.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shadow.githubuploader.storage.SafLocalFs
import com.shadow.githubuploader.upload.formatSize

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LocalPane(vm: AppViewModel, s: LocalUi) {
    var showNewFolder by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }

    val pickTree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::addTree) }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.addPickedFiles(it) }

    // Opens the system folder picker at a well-known location. Android 11+ refuses to grant the
    // storage root and the Download folder itself; pick a sub-folder or use "Pick files" instead.
    fun launchTree(docId: String?) = pickTree.launch(docId?.let { SafLocalFs.initialUri(it) })

    val visible = s.visible()

    Column(Modifier.fillMaxSize()) {
        // ---- roots
        LazyRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            items(s.roots, key = { it.treeUri }) { r ->
                FilterChip(
                    selected = s.root == r, onClick = { vm.openRoot(r) },
                    label = { Text(r.label, maxLines = 1) },
                )
            }
            item {
                Box {
                    AssistChip(onClick = { addMenu = true }, label = { Text("Add…") }, leadingIcon = { Icon(Icons.Filled.FolderOpen, null, Modifier.size(18.dp)) })
                    DropdownMenu(addMenu, { addMenu = false }) {
                        DropdownMenuItem(text = { Text("Internal storage") }, onClick = { addMenu = false; launchTree("primary:") })
                        DropdownMenuItem(text = { Text("Download folder") }, onClick = { addMenu = false; launchTree("primary:Download") })
                        DropdownMenuItem(text = { Text("Documents folder") }, onClick = { addMenu = false; launchTree("primary:Documents") })
                        DropdownMenuItem(text = { Text("Other folder…") }, onClick = { addMenu = false; launchTree(null) })
                        HorizontalDivider()
                        s.root?.takeIf { !it.isPicked }?.let { cur ->
                            DropdownMenuItem(
                                text = { Text("Remove “${cur.label}” from list") },
                                onClick = { addMenu = false; vm.removeRoot(cur) },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("Pick individual files…") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Filled.NoteAdd, null) },
                            onClick = { addMenu = false; pickFiles.launch(arrayOf("*/*")) },
                        )
                    }
                }
            }
        }

        // ---- breadcrumbs
        if (s.crumbs.isNotEmpty()) {
            LazyRow(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, contentPadding = PaddingValues(horizontal = 8.dp)) {
                itemsIndexed(s.crumbs) { i, c ->
                    if (i > 0) Icon(Icons.Filled.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { vm.goToCrumb(i) }, enabled = i != s.crumbs.lastIndex) { Text(c.name, maxLines = 1) }
                }
            }
        }

        // ---- toolbar: search, sort, view, select, new folder, refresh
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = s.query, onValueChange = vm::setQuery, singleLine = true,
                placeholder = { Text("Search files") }, modifier = Modifier.weight(1f),
                trailingIcon = {
                    if (s.query.isNotBlank()) TextButton(onClick = vm::searchSubfolders) { Text(if (s.searching) "…" else "In subfolders") }
                },
            )
            Box {
                IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, "Sort") }
                DropdownMenu(sortMenu, { sortMenu = false }) {
                    SortField.entries.forEach { f ->
                        DropdownMenuItem(
                            text = { Text(f.name.lowercase().replaceFirstChar { it.uppercase() } + if (s.sort == f) (if (s.ascending) "  ▲" else "  ▼") else "") },
                            onClick = { vm.setSort(f); sortMenu = false },
                        )
                    }
                }
            }
            IconButton(onClick = vm::toggleGrid) {
                Icon(if (s.grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView, "Toggle grid/list")
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = vm::selectAllVisible, enabled = visible.isNotEmpty()) {
                Icon(Icons.Filled.SelectAll, null, Modifier.size(18.dp)); Text(" Select all")
            }
            TextButton(onClick = vm::clearSelection, enabled = s.selected.isNotEmpty()) { Text("Deselect all") }
            Box(Modifier.weight(1f))
            IconButton(onClick = { showNewFolder = true }, enabled = s.root?.isPicked == false) { Icon(Icons.Filled.CreateNewFolder, "New folder") }
            IconButton(onClick = vm::reloadLocal) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        if (s.loading || s.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        HorizontalDivider()

        // ---- listing
        Box(Modifier.fillMaxSize()) {
            when {
                s.error != null -> EmptyState(Icons.Filled.FolderOpen, "Can't open this folder", s.error)
                s.root == null || (s.roots.size == 1 && s.root.isPicked && visible.isEmpty() && !s.loading) ->
                    EmptyState(Icons.Filled.FolderOpen, "Add a folder to start", "Tap “Add…” and grant access to a folder, or pick individual files. Only the folders you choose are readable.")
                visible.isEmpty() && !s.loading -> EmptyState(Icons.Filled.FolderOpen, if (s.query.isBlank()) "This folder is empty" else "No matches")
                s.grid -> LazyVerticalGrid(GridCells.Adaptive(104.dp), contentPadding = PaddingValues(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(visible, key = { it.uri }) { e ->
                        val sel = e.uri in s.selected
                        Card(
                            colors = CardDefaults.cardColors(containerColor = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.combinedClickable(onClick = { if (e.isDir) vm.openFolder(e) else vm.toggleSelect(e) }, onLongClick = { vm.toggleSelect(e) }),
                        ) {
                            Column(Modifier.padding(8.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box {
                                    Icon(iconFor(e), null, Modifier.size(40.dp), tint = if (e.isDir) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
                                }
                                Text(e.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                                Checkbox(sel, { vm.toggleSelect(e) })
                            }
                        }
                    }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(visible, key = { it.uri }) { e ->
                        val sel = e.uri in s.selected
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = if (sel) MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                            leadingContent = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(sel, { vm.toggleSelect(e) })
                                    Icon(iconFor(e), null, tint = if (e.isDir) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary)
                                }
                            },
                            headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(
                                    listOfNotNull(if (e.isDir) "Folder" else formatSize(e.size), formatDate(e.modified).ifBlank { null }).joinToString(" · "),
                                    maxLines = 1,
                                )
                            },
                            trailingContent = {
                                if (s.root?.isPicked == true) TextButton(onClick = { vm.removePicked(e) }) { Text("Remove") }
                                else if (e.isDir) Icon(Icons.Filled.ChevronRight, "Open")
                            },
                            modifier = Modifier.combinedClickable(
                                onClick = { if (e.isDir) vm.openFolder(e) else vm.toggleSelect(e) },
                                onLongClick = { vm.toggleSelect(e) },
                            ),
                        )
                    }
                }
            }
            if (s.loading && s.entries.isEmpty()) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }

    if (showNewFolder) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewFolder = false },
            title = { Text("New folder") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Folder name") }) },
            confirmButton = { TextButton(onClick = { vm.createFolder(name); showNewFolder = false }, enabled = name.isNotBlank()) { Text("Create") } },
            dismissButton = { TextButton(onClick = { showNewFolder = false }) { Text("Cancel") } },
        )
    }
}
