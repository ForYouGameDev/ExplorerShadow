package com.shadow.githubuploader.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun LoginScreen(vm: AppViewModel) {
    val auth by vm.auth.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var clientId by remember(settings.clientIdOverride) { mutableStateOf(settings.clientIdOverride) }
    val builtIn = com.shadow.githubuploader.BuildConfig.GITHUB_CLIENT_ID

    fun openBrowser(url: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            vm.toast("No browser found. Open $url manually.")
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Filled.CloudUpload, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        Text("Shadow GitHub Uploader", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Text(
            "Browse your phone, pick files and folders, and push them to any repository in a single commit.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )

        val code = auth.deviceCode
        if (code == null) {
            if (builtIn.isBlank() || settings.clientIdOverride.isNotBlank()) {
                OutlinedTextField(
                    value = clientId, onValueChange = { clientId = it },
                    label = { Text("OAuth App Client ID") },
                    supportingText = { Text("Public identifier of your GitHub OAuth App (Device Flow enabled). Not a secret.") },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
            }
            Button(
                onClick = {
                    if (clientId.isNotBlank() && clientId != settings.clientIdOverride) vm.saveClientId(clientId)
                    vm.startLogin()
                },
                enabled = !auth.busy, modifier = Modifier.fillMaxWidth(),
            ) {
                if (auth.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Sign in with GitHub")
            }
            auth.error?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
            Text(
                "No Google account and no personal access token needed. You approve access on github.com with a short code.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
            )
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("1. Open", style = MaterialTheme.typography.labelLarge)
                    Text(code.verificationUri, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
                    Text("2. Enter this code", style = MaterialTheme.typography.labelLarge)
                    Text(
                        code.userCode, fontSize = 34.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(code.userCode)); vm.toast("Code copied") }) { Text("Copy code") }
                        Button(onClick = { openBrowser(code.verificationUri) }) { Text("Open GitHub") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text("Waiting for you to authorize…", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            TextButton(onClick = { vm.cancelLogin() }) { Text("Cancel") }
        }
    }
}
