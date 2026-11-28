package com.turbodownloader.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "settings")

enum class ThemeMode { SYSTEM, DARK, LIGHT }

data class AppSettings(
    val defaultResolution: Int = 720,
    val defaultMp3Kbps: Int = 192,
    val maxSimultaneous: Int = 3,
    val connectionsPerDownload: Int = 4,
    /** null = default public folders (Movies / Music / Download). */
    val customFolderUri: String? = null,
    val wifiOnly: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.DARK,
    val notifyProgress: Boolean = true,
    val notifyComplete: Boolean = true,
    /** 0 = unlimited, otherwise bytes per second across all downloads. */
    val speedLimitBps: Long = 0,
    val clipboardDetection: Boolean = false,
    val clipboardConsentAsked: Boolean = false,
)

class SettingsRepository(private val context: Context) {
    private object K {
        val RES = intPreferencesKey("default_resolution")
        val MP3 = intPreferencesKey("default_mp3")
        val MAX = intPreferencesKey("max_simultaneous")
        val CONN = intPreferencesKey("connections")
        val FOLDER = stringPreferencesKey("custom_folder")
        val WIFI = booleanPreferencesKey("wifi_only")
        val THEME = stringPreferencesKey("theme")
        val N_PROGRESS = booleanPreferencesKey("notify_progress")
        val N_DONE = booleanPreferencesKey("notify_done")
        val LIMIT = longPreferencesKey("speed_limit")
        val CLIP = booleanPreferencesKey("clipboard")
        val CLIP_ASKED = booleanPreferencesKey("clipboard_asked")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    private fun Preferences.toSettings() = AppSettings(
        defaultResolution = this[K.RES] ?: 720,
        defaultMp3Kbps = this[K.MP3] ?: 192,
        maxSimultaneous = this[K.MAX] ?: 3,
        connectionsPerDownload = this[K.CONN] ?: 4,
        customFolderUri = this[K.FOLDER],
        wifiOnly = this[K.WIFI] ?: false,
        themeMode = runCatching { ThemeMode.valueOf(this[K.THEME] ?: "DARK") }.getOrDefault(ThemeMode.DARK),
        notifyProgress = this[K.N_PROGRESS] ?: true,
        notifyComplete = this[K.N_DONE] ?: true,
        speedLimitBps = this[K.LIMIT] ?: 0L,
        clipboardDetection = this[K.CLIP] ?: false,
        clipboardConsentAsked = this[K.CLIP_ASKED] ?: false,
    )

    suspend fun setDefaultResolution(v: Int) = context.dataStore.edit { it[K.RES] = v }
    suspend fun setDefaultMp3(v: Int) = context.dataStore.edit { it[K.MP3] = v }
    suspend fun setMaxSimultaneous(v: Int) = context.dataStore.edit { it[K.MAX] = v.coerceIn(1, 6) }
    suspend fun setConnections(v: Int) = context.dataStore.edit { it[K.CONN] = v.coerceIn(1, 8) }
    suspend fun setCustomFolder(uri: String?) = context.dataStore.edit {
        if (uri == null) it.remove(K.FOLDER) else it[K.FOLDER] = uri
    }
    suspend fun setWifiOnly(v: Boolean) = context.dataStore.edit { it[K.WIFI] = v }
    suspend fun setTheme(v: ThemeMode) = context.dataStore.edit { it[K.THEME] = v.name }
    suspend fun setNotifyProgress(v: Boolean) = context.dataStore.edit { it[K.N_PROGRESS] = v }
    suspend fun setNotifyComplete(v: Boolean) = context.dataStore.edit { it[K.N_DONE] = v }
    suspend fun setSpeedLimit(v: Long) = context.dataStore.edit { it[K.LIMIT] = v.coerceAtLeast(0) }
    suspend fun setClipboardDetection(v: Boolean) = context.dataStore.edit {
        it[K.CLIP] = v
        it[K.CLIP_ASKED] = true
    }
}
