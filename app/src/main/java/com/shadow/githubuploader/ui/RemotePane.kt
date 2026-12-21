package com.shadow.githubuploader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.shadow.githubuploader.github.GhCommitInfo
import com.shadow.githubuploader.upload.formatSize

private fun GhCommitInfo.summary(): String {
    val first = commit.message.lineSequence().firstOrNull().orEmpty()
    val who = commit.author?.name ?: author?.login
    val date = commit.author?.date?.take(10)
    return listOfNotNull(first.ifBlank { null }, who, date).joinToString(" · ")
}

@Composable
fun RemotePane(vm: AppViewModel, s: RemoteUi) {
    Column(Modifier.fillMaxSize()) {
        val repo = s.repo
        if (repo == null) {
            EmptyState(Icons.Filled.Storage, "No repository selected", "Choose a repository above to browse its files and pick the destination folder.")
            return@Column
        }

        // breadcrumbs: repo / folder / sub-folder
        val parts = if (s.path.isEmpty()) emptyList() else s.path.split('/')
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                item { TextButton(onClick = { vm.openRemoteDir("") }, enabled = parts.isNotEmpty()) { Text(repo.name, maxLines = 1) } }
                itemsIndexed(parts) { i, p ->
                    Icon(Icons.Filled.ChevronRight, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(
                        onClick = { vm.openRemoteDir(parts.take(i + 1).joinToString("/")) },
                        enabled = i != parts.lastIndex,
                    ) { Text(p, maxLines = 1) }
                }
            }
            IconButton(onClick = vm::refreshRemote) { Icon(Icons.Filled.Refresh, "Refresh") }
        }
        Text(
            "Uploads go to: ${if (s.path.isEmpty()) "/" else "/${s.path}"}  (tap Upload to change)",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        s.dirCommit?.let {
            Text("Latest: ${it.summary()}", style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        HorizontalDivider()

        Box(Modifier.fillMaxSize()) {
            when {
                s.error != null -> EmptyState(Icons.Filled.Storage, "Something went wrong", s.error, tint = MaterialTheme.colorScheme.error)
                s.entries.isEmpty() && !s.loading -> EmptyState(Icons.Filled.Folder, "This folder is empty")
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    items(s.entries, key = { it.path }) { e ->
                        val isDir = e.type == "dir"
                        LaunchedEffect(e.path) { if (!isDir) vm.ensureEntryCommit(e.path) }
                        val commit = s.entryCommits[e.path]
                        ListItem(
                            leadingContent = {
                                Icon(
                                    if (isDir) Icons.Filled.Folder else Icons.Filled.InsertDriveFile, null,
                                    tint = if (isDir) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                )
                            },
                            headlineContent = { Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            supportingContent = {
                                Text(
                                    if (isDir) "Folder" else listOfNotNull(formatSize(e.size), commit?.summary()).joinToString(" · "),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingContent = { if (isDir) Icon(Icons.Filled.ChevronRight, "Open") },
                            modifier = if (isDir) Modifier.clickableRow { vm.openRemoteDir(e.path) } else Modifier,
                        )
                    }
                    if (s.recent.isNotEmpty() && s.path.isEmpty()) {
                        item { SectionLabel("Recent commits") }
                        items(s.recent.take(10), key = { "c-" + it.sha }) { c ->
                            ListItem(
                                headlineContent = { Text(c.commit.message.lineSequence().first(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                supportingContent = { Text("${c.sha.take(7)} · ${c.commit.author?.name ?: c.author?.login ?: ""} · ${c.commit.author?.date?.take(10) ?: ""}") },
                            )
                        }
                    }
                }
            }
        }
    }
}
