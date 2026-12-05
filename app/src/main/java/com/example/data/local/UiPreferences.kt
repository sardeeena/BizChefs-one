package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLanguage
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.uiDataStore: DataStore<Preferences> by preferencesDataStore(name = "ui_preferences")

data class UiSettings(
    val language: AppLanguage = AppLanguage.ENGLISH,
    val ttsEnabled: Boolean = false,
    val selectedBusinessId: String? = null,
    val inactivityTimeoutMs: Long = DEFAULT_INACTIVITY_TIMEOUT_MS,
    val lockOnBackground: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
) {
    companion object {
        const val DEFAULT_INACTIVITY_TIMEOUT_MS = 5 * 60_000L
    }
}

/**
 * Stores strictly non-sensitive UI preferences (language, theme mode, TTS toggle, inactivity preference).
 * Separated from VaultPreferences so backup_rules.xml can safely back up UI settings without
 * ever exporting authentication verifiers, salts, or private records.
 */
class UiPreferences(
    private val context: Context,
    private val dataStore: DataStore<Preferences> = context.uiDataStore
) {

    private object Keys {
        val LANGUAGE = stringPreferencesKey("language")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val SELECTED_BUSINESS_ID = stringPreferencesKey("selected_business_id")
        val INACTIVITY_TIMEOUT_MS = longPreferencesKey("inactivity_timeout_ms")
        val LOCK_ON_BACKGROUND = booleanPreferencesKey("lock_on_background")
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }

    val settingsFlow: Flow<UiSettings> = dataStore.data.map { prefs ->
        UiSettings(
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: false,
            selectedBusinessId = prefs[Keys.SELECTED_BUSINESS_ID]?.takeIf { it.isNotBlank() },
            inactivityTimeoutMs = (prefs[Keys.INACTIVITY_TIMEOUT_MS] ?: UiSettings.DEFAULT_INACTIVITY_TIMEOUT_MS)
                .coerceIn(60_000L, 30 * 60_000L),
            lockOnBackground = prefs[Keys.LOCK_ON_BACKGROUND] ?: true,
            themeMode = ThemeMode.fromCode(prefs[Keys.THEME_MODE])
        )
    }

    suspend fun setLanguage(language: AppLanguage) {
        dataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { it[Keys.THEME_MODE] = themeMode.code }
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        dataStore.edit { it[Keys.TTS_ENABLED] = enabled }
    }

    suspend fun setSelectedBusinessId(businessId: String?) {
        dataStore.edit { prefs ->
            if (businessId.isNullOrBlank()) {
                prefs.remove(Keys.SELECTED_BUSINESS_ID)
            } else {
                prefs[Keys.SELECTED_BUSINESS_ID] = businessId
            }
        }
    }

    suspend fun setInactivityTimeoutMs(timeoutMs: Long) {
        val bounded = timeoutMs.coerceIn(60_000L, 30 * 60_000L)
        dataStore.edit { it[Keys.INACTIVITY_TIMEOUT_MS] = bounded }
    }

    suspend fun setLockOnBackground(enabled: Boolean) {
        dataStore.edit { it[Keys.LOCK_ON_BACKGROUND] = enabled }
    }
}
