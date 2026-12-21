package com.shadow.githubuploader.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.shadow.githubuploader.data.ThemeMode

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val auth by vm.auth.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var confirmLogout by remember { mutableStateOf(false) }
    var branch by remember(s.defaultBranch) { mutableStateOf(s.defaultBranch) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { IconButton(onClick = vm::back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState())) {
            SectionLabel("Appearance")
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { m ->
                    FilterChip(selected = s.theme == m, onClick = { vm.setTheme(m) }, label = { Text(m.name.lowercase().replaceFirstChar { it.uppercase() }) })
                }
            }

            SectionLabel("Uploads")
            Column(Modifier.padding(horizontal = 16.dp)) {
                Text("Parallel uploads: ${s.concurrency}")
                Slider(
                    value = s.concurrency.toFloat(), onValueChange = { vm.setConcurrency(it.toInt()) },
                    valueRange = 1f..6f, steps = 4,
                )
            }
            SwitchRow("Wi-Fi only", "Wait for an unmetered connection before uploading", s.wifiOnly, vm::setWifiOnly)
            SwitchRow("Confirm before replacing files", "Ask when a path already exists with different content", s.confirmReplace, vm::setConfirmReplace)
            SwitchRow("Add .gitkeep to empty folders", "Git cannot store empty folders", s.addGitkeep, vm::setAddGitkeep)
            OutlinedTextField(
                value = branch, onValueChange = { branch = it; vm.setDefaultBranch(it) }, singleLine = true,
                label = { Text("Default branch (optional)") },
                supportingText = { Text("Used when you open a repository. Empty = the repository's default branch.") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )

            SectionLabel("Data")
            OutlinedButton(onClick = vm::clearHistory, Modifier.padding(horizontal = 16.dp)) { Text("Clear upload history") }

            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            SectionLabel("Account")
            Text(
                "Signed in as ${auth.user?.login ?: "GitHub user"}.",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyMedium,
            )
            Button(
                onClick = { confirmLogout = true },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.padding(16.dp),
            ) { Text("Log out") }
            Text(
                "Logging out deletes the token stored on this phone. To fully revoke the app's access, open GitHub → Settings → Applications → Authorized OAuth Apps and click Revoke.",
                Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = {
                    runCatching {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/settings/applications")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                modifier = Modifier.padding(horizontal = 8.dp),
            ) { Text("Open GitHub authorized apps") }
            Text("Version ${com.shadow.githubuploader.BuildConfig.VERSION_NAME}", Modifier.padding(16.dp), style = MaterialTheme.typography.labelSmall)
        }
    }

    if (confirmLogout) AlertDialog(
        onDismissRequest = { confirmLogout = false },
        title = { Text("Log out?") },
        text = { Text("Running uploads are paused. You can resume them after signing in again.") },
        confirmButton = { TextButton(onClick = { confirmLogout = false; vm.logout() }) { Text("Log out") } },
        dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("Cancel") } },
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}
