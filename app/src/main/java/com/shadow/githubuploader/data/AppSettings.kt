package com.shadow.githubuploader.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class Settings(
    val theme: ThemeMode = ThemeMode.DARK,
    val concurrency: Int = 3,
    val wifiOnly: Boolean = false,
    val confirmReplace: Boolean = true,
    val defaultBranch: String = "",
    val addGitkeep: Boolean = true,
    val clientIdOverride: String = "",
    val lastRepo: String = "",   // "owner/name"
    val lastBranch: String = "",
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class AppSettings(context: Context) {
    private val store = context.applicationContext.dataStore

    val flow: Flow<Settings> = store.data.map { it.toSettings() }

    suspend fun current(): Settings = flow.first()

    private fun Preferences.toSettings() = Settings(
        theme = this[K_THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.DARK,
        concurrency = (this[K_CONCURRENCY] ?: 3).coerceIn(1, 6),
        wifiOnly = this[K_WIFI] ?: false,
        confirmReplace = this[K_CONFIRM] ?: true,
        defaultBranch = this[K_DEFAULT_BRANCH] ?: "",
        addGitkeep = this[K_GITKEEP] ?: true,
        clientIdOverride = this[K_CLIENT_ID] ?: "",
        lastRepo = this[K_LAST_REPO] ?: "",
        lastBranch = this[K_LAST_BRANCH] ?: "",
    )

    suspend fun setTheme(v: ThemeMode) = store.edit { it[K_THEME] = v.name }
    suspend fun setConcurrency(v: Int) = store.edit { it[K_CONCURRENCY] = v.coerceIn(1, 6) }
    suspend fun setWifiOnly(v: Boolean) = store.edit { it[K_WIFI] = v }
    suspend fun setConfirmReplace(v: Boolean) = store.edit { it[K_CONFIRM] = v }
    suspend fun setDefaultBranch(v: String) = store.edit { it[K_DEFAULT_BRANCH] = v.trim() }
    suspend fun setAddGitkeep(v: Boolean) = store.edit { it[K_GITKEEP] = v }
    suspend fun setClientId(v: String) = store.edit { it[K_CLIENT_ID] = v.trim() }
    suspend fun setLast(repo: String, branch: String) = store.edit {
        it[K_LAST_REPO] = repo
        it[K_LAST_BRANCH] = branch
    }

    private companion object {
        val K_THEME = stringPreferencesKey("theme")
        val K_CONCURRENCY = intPreferencesKey("concurrency")
        val K_WIFI = booleanPreferencesKey("wifi_only")
        val K_CONFIRM = booleanPreferencesKey("confirm_replace")
        val K_DEFAULT_BRANCH = stringPreferencesKey("default_branch")
        val K_GITKEEP = booleanPreferencesKey("add_gitkeep")
        val K_CLIENT_ID = stringPreferencesKey("client_id")
        val K_LAST_REPO = stringPreferencesKey("last_repo")
        val K_LAST_BRANCH = stringPreferencesKey("last_branch")
    }
}
