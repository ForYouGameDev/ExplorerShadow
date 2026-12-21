package com.shadow.githubuploader.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadow.githubuploader.github.GhRepo
import com.shadow.githubuploader.upload.formatSize

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(vm: AppViewModel) {
    val local by vm.local.collectAsStateWithLifecycle()
    val remote by vm.remote.collectAsStateWithLifecycle()
    val auth by vm.auth.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val jobs by vm.jobs.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showRepos by remember { mutableStateOf(false) }
    var showBranches by remember { mutableStateOf(false) }
    var showUpload by remember { mutableStateOf(false) }

    val canGoUp = if (landscape) local.crumbs.size > 1 || remote.path.isNotEmpty()
    else if (tab == 0) local.crumbs.size > 1 else if (tab == 1) remote.path.isNotEmpty() else false
    BackHandler(enabled = canGoUp) {
        if (landscape) { if (!vm.localUp()) vm.remoteUp() }
        else if (tab == 0) vm.localUp() else vm.remoteUp()
    }

    val activeCount = jobs.count { !it.isFinished }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.AccountCircle, null, tint = MaterialTheme.colorScheme.primary)
                        Column {
                            Text(auth.user?.login ?: "GitHub", style = MaterialTheme.typography.titleMedium)
                            Text("Connected", style = MaterialTheme.typography.labelSmall, color = Good)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { vm.go(Screen.HISTORY) }) {
                        BadgedBox(badge = { if (activeCount > 0) Badge { Text("$activeCount") } }) {
                            Icon(Icons.Filled.History, "Uploads and history")
                        }
                    }
                    IconButton(onClick = { vm.go(Screen.SETTINGS) }) { Icon(Icons.Filled.Settings, "Settings") }
                },
            )
        },
        bottomBar = {
            SelectionBar(
                count = local.selFiles, bytes = local.selBytes, computing = local.selComputing,
                hasSelection = local.selected.isNotEmpty(),
                target = remote.repo?.let { "${it.fullName}@${remote.branch ?: "?"}" },
                enabled = local.selected.isNotEmpty() && remote.repo != null && remote.branch != null && busy == null,
                busy = busy,
                onClear = vm::clearSelection,
                onUpload = { showUpload = true },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AssistChip(
                    onClick = { showRepos = true },
                    label = { Text(remote.repo?.fullName ?: "Choose repository", maxLines = 1) },
                    leadingIcon = {
                        Icon(if (remote.repo?.private == true) Icons.Filled.Lock else Icons.Filled.Storage, null, Modifier.size(18.dp))
                    },
                    modifier = Modifier.weight(1f, fill = false),
                )
                AssistChip(
                    onClick = { showBranches = true },
                    enabled = remote.repo != null,
                    label = { Text(remote.branch ?: "Branch", maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.CallSplit, null, Modifier.size(18.dp)) },
                )
            }
            if (landscape) {
                Row(Modifier.fillMaxSize()) {
                    Surface(Modifier.weight(1f).fillMaxSize(), color = MaterialTheme.colorScheme.surface) { LocalPane(vm, local) }
                    VerticalDivider(Modifier.fillMaxHeight())
                    Surface(Modifier.weight(1f).fillMaxSize(), color = MaterialTheme.colorScheme.surface) { RemotePane(vm, remote) }
                }
            } else {
                TabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Files") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("GitHub") })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Queue${if (activeCount > 0) " ($activeCount)" else ""}") })
                }
                Box(Modifier.fillMaxSize()) {
                    when (tab) {
                        0 -> LocalPane(vm, local)
                        1 -> RemotePane(vm, remote)
                        else -> JobList(vm, jobs, emptyHint = "Uploads you start appear here")
                    }
                }
            }
        }
    }

    if (showRepos) RepoPickerDialog(
        repos = remote.repos, loading = remote.reposLoading, selected = remote.repo,
        onPick = { vm.selectRepo(it); showRepos = false },
        onRefresh = vm::refreshRepos,
        onDismiss = { showRepos = false },
    )
    if (showBranches) BranchPickerDialog(
        branches = remote.branches.map { it.name }, selected = remote.branch,
        onPick = { vm.selectBranch(it); showBranches = false },
        onCreate = { vm.createBranch(it); showBranches = false },
        onDismiss = { showBranches = false },
    )
    if (showUpload) UploadDialog(
        count = local.selFiles, bytes = local.selBytes, computing = local.selComputing,
        target = "${remote.repo?.fullName}@${remote.branch}",
        defaultDest = remote.path, defaultGitkeep = settings.addGitkeep,
        onDismiss = { showUpload = false },
        onStart = { dest, msg, newBranch, gitkeep ->
            showUpload = false
            vm.startUpload(dest, msg, newBranch, gitkeep)
        },
    )
}

@Composable
private fun SelectionBar(
    count: Int, bytes: Long, computing: Boolean, hasSelection: Boolean, target: String?,
    enabled: Boolean, busy: String?, onClear: () -> Unit, onUpload: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        busy != null -> busy
                        !hasSelection -> "Nothing selected"
                        else -> "$count file${if (count == 1) "" else "s"} · ${formatSize(bytes)}${if (computing) " …" else ""}"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    target?.let { "→ $it" } ?: "Choose a repository",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
            if (hasSelection) TextButton(onClick = onClear) { Text("Clear") }
            Button(onClick = onUpload, enabled = enabled) {
                Icon(Icons.Filled.CloudUpload, null, Modifier.size(18.dp))
                Text("  Upload")
            }
        }
    }
}

@Composable
private fun RepoPickerDialog(
    repos: List<GhRepo>, loading: Boolean, selected: GhRepo?,
    onPick: (GhRepo) -> Unit, onRefresh: () -> Unit, onDismiss: () -> Unit,
) {
    var q by remember { mutableStateOf("") }
    val shown = repos.filter { q.isBlank() || it.fullName.contains(q, ignoreCase = true) || (it.description?.contains(q, true) == true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repositories") },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Search") }, modifier = Modifier.fillMaxWidth())
                if (loading) Text("Loading…", Modifier.padding(8.dp))
                LazyColumn(Modifier.height(360.dp)) {
                    items(shown, key = { it.id }) { repo ->
                        ListItem(
                            headlineContent = { Text(repo.fullName, maxLines = 1) },
                            supportingContent = { Text(repo.description ?: if (repo.private) "Private" else "Public", maxLines = 1) },
                            leadingContent = { Icon(if (repo.private) Icons.Filled.Lock else Icons.Filled.Public, if (repo.private) "Private" else "Public") },
                            trailingContent = { if (repo.permissions?.push == false) Text("read-only", style = MaterialTheme.typography.labelSmall, color = Warn) },
                            modifier = Modifier.clickableRow { onPick(repo) },
                        )
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onRefresh) { Text("Refresh") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun BranchPickerDialog(
    branches: List<String>, selected: String?, onPick: (String) -> Unit, onCreate: (String) -> Unit, onDismiss: () -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (creating) "New branch from ${selected ?: "current"}" else "Branches") },
        text = {
            if (creating) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Branch name") }, modifier = Modifier.fillMaxWidth())
            } else {
                LazyColumn(Modifier.height(320.dp)) {
                    items(branches, key = { it }) { b ->
                        ListItem(
                            headlineContent = { Text(b) },
                            trailingContent = { if (b == selected) Text("current", color = MaterialTheme.colorScheme.primary) },
                            modifier = Modifier.clickableRow { onPick(b) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (creating) TextButton(onClick = { onCreate(name.trim()) }, enabled = name.isNotBlank()) { Text("Create") }
            else TextButton(onClick = { creating = true }) { Icon(Icons.Filled.Add, null); Text(" New branch") }
        },
        dismissButton = { TextButton(onClick = { if (creating) creating = false else onDismiss() }) { Text(if (creating) "Back" else "Close") } },
    )
}

@Composable
private fun UploadDialog(
    count: Int, bytes: Long, computing: Boolean, target: String,
    defaultDest: String, defaultGitkeep: Boolean,
    onDismiss: () -> Unit, onStart: (dest: String, message: String, newBranch: String?, gitkeep: Boolean) -> Unit,
) {
    var dest by remember { mutableStateOf(defaultDest) }
    var message by remember { mutableStateOf("") }
    var newBranch by remember { mutableStateOf(false) }
    var branchName by remember { mutableStateOf("") }
    var gitkeep by remember { mutableStateOf(defaultGitkeep) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Upload to $target") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$count file(s) · ${formatSize(bytes)}${if (computing) " (still counting)" else ""}", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    dest, { dest = it }, singleLine = true, label = { Text("Destination folder") },
                    supportingText = { Text("Empty = repository root. Folder structure is preserved below it.") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    message, { message = it }, label = { Text("Commit message") },
                    placeholder = { Text("Upload files via Shadow GitHub Uploader") }, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Commit to a new branch", Modifier.weight(1f)); Switch(newBranch, { newBranch = it })
                }
                if (newBranch) OutlinedTextField(branchName, { branchName = it }, singleLine = true, label = { Text("New branch name") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Add .gitkeep to empty folders", Modifier.weight(1f)); Switch(gitkeep, { gitkeep = it })
                }
                Text(
                    "Existing files are only replaced after you confirm. Nothing is ever deleted or force-pushed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onStart(dest, message, if (newBranch) branchName else null, gitkeep) },
                enabled = count > 0 && (!newBranch || branchName.isNotBlank()),
            ) { Text("Start upload") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
