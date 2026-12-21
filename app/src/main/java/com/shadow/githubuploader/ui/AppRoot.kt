package com.shadow.githubuploader.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun AppRoot(vm: AppViewModel) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    ShadowTheme(settings.theme) {
        val screen by vm.screen.collectAsStateWithLifecycle()
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(Unit) { vm.messages.collect { snack.showSnackbar(it) } }

        val askedNotifications = rememberSaveable { mutableStateOfFalse() }
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
        LaunchedEffect(screen) {
            if (screen == Screen.DASHBOARD && Build.VERSION.SDK_INT >= 33 && !askedNotifications.value) {
                askedNotifications.value = true
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (screen) {
                Screen.LOGIN -> LoginScreen(vm)
                Screen.DASHBOARD -> DashboardScreen(vm)
                Screen.UPLOAD -> {
                    BackHandler { vm.back() }
                    UploadScreen(vm)
                }
                Screen.CONFLICTS -> {
                    BackHandler { vm.back() }
                    ConflictScreen(vm)
                }
                Screen.SETTINGS -> {
                    BackHandler { vm.back() }
                    SettingsScreen(vm)
                }
                Screen.HISTORY -> {
                    BackHandler { vm.back() }
                    HistoryScreen(vm)
                }
            }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

private fun mutableStateOfFalse() = androidx.compose.runtime.mutableStateOf(false)
