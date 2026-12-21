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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadow.githubuploader.upload.ConflictKind
import com.shadow.githubuploader.upload.ItemStatus
import com.shadow.githubuploader.upload.JobStatus
import com.shadow.githubuploader.upload.Resolution
import com.shadow.githubuploader.upload.UploadItem
import com.shadow.githubuploader.upload.UploadJob
import com.shadow.githubuploader.upload.formatSize

private fun statusLabel(s: JobStatus) = when (s) {
    JobStatus.PLANNED, JobStatus.QUEUED -> "Queued"
    JobStatus.RUNNING -> "Uploading"
    JobStatus.PAUSED -> "Paused"
    JobStatus.NEEDS_RESOLUTION -> "Needs your decision"
    JobStatus.COMPLETED -> "Completed"
    JobStatus.FAILED -> "Failed"
    JobStatus.CANCELLED -> "Cancelled"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobList(vm: AppViewModel, jobs: List<UploadJob>, emptyHint: String) {
    if (jobs.isEmpty()) {
        EmptyState(Icons.Filled.History, "No uploads yet", emptyHint)
        return
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(jobs, key = { it.id }) { j ->
            Card(
                onClick = { vm.openJob(j.id) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${j.fullName} @ ${j.branch}", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${j.uploadable.size} file(s) · ${formatSize(j.totalBytes)} · ${statusLabel(j.status)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusIcon(j.status)
                    }
                    if (!j.isFinished) LinearProgressIndicator(progress = { j.overallProgress }, Modifier.fillMaxWidth())
                    j.commitSha?.let { Text("Commit ${it.take(7)}", style = MaterialTheme.typography.labelMedium, color = Good) }
                    j.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2) }
                }
            }
        }
    }
}

@Composable
private fun StatusIcon(s: JobStatus) {
    when (s) {
        JobStatus.COMPLETED -> Icon(Icons.Filled.CheckCircle, "Completed", tint = Good)
        JobStatus.FAILED -> Icon(Icons.Filled.Error, "Failed", tint = Bad)
        JobStatus.CANCELLED -> Icon(Icons.Filled.Block, "Cancelled", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        JobStatus.NEEDS_RESOLUTION -> Icon(Icons.Filled.Error, "Needs decision", tint = Warn)
        JobStatus.PAUSED, JobStatus.PLANNED, JobStatus.QUEUED -> Icon(Icons.Filled.Schedule, "Waiting", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        JobStatus.RUNNING -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(vm: AppViewModel) {
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Uploads & history") },
                navigationIcon = { IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = { TextButton(onClick = { confirmClear = true }, enabled = jobs.any { it.isFinished }) { Text("Clear") } },
            )
        },
    ) { pad -> Box(Modifier.padding(pad)) { JobList(vm, jobs, "Finished and running uploads are listed here") } }
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear upload history?") },
        text = { Text("Finished uploads are removed from this list. Commits on GitHub are not affected.") },
        confirmButton = { TextButton(onClick = { vm.clearHistory(); confirmClear = false }) { Text("Clear") } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadScreen(vm: AppViewModel) {
    val id by vm.activeJobId.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val job = jobs.firstOrNull { it.id == id }
    val ctx = LocalContext.current
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Upload") },
                navigationIcon = { IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        if (job == null) {
            Box(Modifier.padding(pad).fillMaxSize()) { EmptyState(Icons.Filled.History, "This upload no longer exists") }
            return@Scaffold
        }
        Column(Modifier.padding(pad).fillMaxSize()) {
            Card(Modifier.padding(12.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${job.fullName} @ ${job.branch}", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "To /${job.destDir}", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        StatusIcon(job.status)
                    }
                    Text(statusLabel(job.status) + (job.statusNote?.let { " – $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    Text("Overall: ${formatSize(job.doneBytes)} of ${formatSize(job.totalBytes)}", style = MaterialTheme.typography.labelMedium)
                    LinearProgressIndicator(progress = { if (job.status == JobStatus.COMPLETED) 1f else job.overallProgress }, Modifier.fillMaxWidth())
                    job.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    job.warnings.forEach { Text("⚠ $it", color = Warn, style = MaterialTheme.typography.bodySmall) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (job.status) {
                            JobStatus.RUNNING, JobStatus.QUEUED, JobStatus.PLANNED -> {
                                OutlinedButton(onClick = { vm.pause(job.id) }) { Text("Pause") }
                                OutlinedButton(onClick = { vm.cancel(job.id) }) { Text("Cancel") }
                            }
                            JobStatus.PAUSED -> {
                                Button(onClick = { vm.resume(job.id) }) { Text("Resume") }
                                OutlinedButton(onClick = { vm.cancel(job.id) }) { Text("Cancel") }
                            }
                            JobStatus.NEEDS_RESOLUTION -> Button(onClick = { vm.go(Screen.CONFLICTS) }) { Text("Review conflicts") }
                            JobStatus.FAILED -> {
                                Button(onClick = { vm.retryFailed(job.id) }) { Text("Retry") }
                                OutlinedButton(onClick = { vm.cancel(job.id) }) { Text("Discard") }
                            }
                            JobStatus.COMPLETED -> job.commitUrl?.let { url ->
                                Button(onClick = {
                                    runCatching {
                                        ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                                    }
                                }) { Text("View commit ${job.commitSha?.take(7)}") }
                            }
                            JobStatus.CANCELLED -> Unit
                        }
                        if (job.isFinished) TextButton(onClick = { vm.removeJob(job.id) }) { Text("Remove") }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(job.items, key = { it.id }) { item -> ItemRow(item) }
            }
        }
    }
}

@Composable
private fun ItemRow(item: UploadItem) {
    ListItem(
        leadingContent = {
            when (item.status) {
                ItemStatus.DONE -> Icon(Icons.Filled.CheckCircle, "Done", tint = Good)
                ItemStatus.FAILED -> Icon(Icons.Filled.Error, "Failed", tint = Bad)
                ItemStatus.REJECTED -> Icon(Icons.Filled.Block, "Rejected", tint = Bad)
                ItemStatus.SKIPPED -> Icon(Icons.Filled.SkipNext, "Skipped", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                ItemStatus.UPLOADING -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                ItemStatus.PENDING -> Icon(Icons.Filled.Schedule, "Pending", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        headlineContent = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text("${item.remotePath}  ·  ${formatSize(item.size)}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                if (item.status == ItemStatus.UPLOADING && item.size > 0) {
                    LinearProgressIndicator(progress = { (item.bytesDone.toFloat() / item.size).coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(top = 4.dp))
                }
                item.error?.let { Text(it, color = if (item.status == ItemStatus.SKIPPED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConflictScreen(vm: AppViewModel) {
    val id by vm.activeJobId.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val job = jobs.firstOrNull { it.id == id }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Resolve conflicts") },
                navigationIcon = { IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        if (job == null) return@Scaffold
        val pending = job.items.filter { it.conflict != null }
        Column(Modifier.padding(pad).fillMaxSize()) {
            Text(
                "These files already exist on ${job.branch} (or changed there while you were uploading). Nothing is overwritten unless you choose Replace.",
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
            )
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.resolveAll(job.id, Resolution.REPLACE) }) { Text("Replace all") }
                OutlinedButton(onClick = { vm.resolveAll(job.id, Resolution.KEEP_REMOTE) }) { Text("Keep all remote") }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(pending, key = { it.id }) { item ->
                    Card(Modifier.padding(12.dp, 6.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(item.remotePath, style = MaterialTheme.typography.titleSmall)
                            Text(
                                when (item.conflict) {
                                    ConflictKind.REMOTE_MODIFIED -> "Changed on GitHub after your upload started."
                                    else -> "Exists on GitHub with different content."
                                } + "  Local: ${formatSize(item.size)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ResolveButton("Replace", item.resolution == Resolution.REPLACE) { vm.resolve(job.id, item.id, Resolution.REPLACE) }
                                ResolveButton("Keep remote", item.resolution == Resolution.KEEP_REMOTE) { vm.resolve(job.id, item.id, Resolution.KEEP_REMOTE) }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = { vm.continueAfterResolution(job.id) },
                enabled = job.conflicts.isEmpty(),
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            ) { Text(if (job.conflicts.isEmpty()) "Continue upload" else "${job.conflicts.size} undecided") }
        }
    }
}

@Composable
private fun ResolveButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) Button(onClick = onClick) { Text(label) } else OutlinedButton(onClick = onClick) { Text(label) }
}
