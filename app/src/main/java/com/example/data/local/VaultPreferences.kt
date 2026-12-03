package com.example.data.local

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppLanguage
import com.example.domain.model.OwnerSession
import com.example.domain.model.UserRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "bizchefs_owner_vault")

class VaultPreferences(private val context: Context) {

    private object Keys {
        val OWNER_ID = stringPreferencesKey("owner_id")
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val OWNER_EMAIL = stringPreferencesKey("owner_email")
        val PIN_HASH = stringPreferencesKey("pin_hash")
        val PIN_SALT = stringPreferencesKey("pin_salt")
        val IS_UNLOCKED = booleanPreferencesKey("is_unlocked")
        val LANGUAGE = stringPreferencesKey("language")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val SELECTED_BUSINESS_ID = stringPreferencesKey("selected_business_id")
    }

    val sessionFlow: Flow<OwnerSession> = context.vaultDataStore.data.map { prefs ->
        val ownerId = prefs[Keys.OWNER_ID].orEmpty()
        val hasPin = !prefs[Keys.PIN_HASH].isNullOrBlank()
        OwnerSession(
            isConfigured = ownerId.isNotBlank() && hasPin,
            isUnlocked = prefs[Keys.IS_UNLOCKED] ?: false,
            ownerId = ownerId,
            ownerName = prefs[Keys.OWNER_NAME].orEmpty(),
            ownerEmail = prefs[Keys.OWNER_EMAIL].orEmpty(),
            role = UserRole.OWNER,
            language = AppLanguage.fromCode(prefs[Keys.LANGUAGE]),
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: false,
            selectedBusinessId = prefs[Keys.SELECTED_BUSINESS_ID]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun initializeOwner(name: String, email: String, pin: String): OwnerSession {
        val ownerId = "owner_${UUID.randomUUID().toString().take(8)}"
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        val hash = hashPin(pin, saltB64)

        context.vaultDataStore.edit { prefs ->
            prefs[Keys.OWNER_ID] = ownerId
            prefs[Keys.OWNER_NAME] = name.trim()
            prefs[Keys.OWNER_EMAIL] = email.trim()
            prefs[Keys.PIN_SALT] = saltB64
            prefs[Keys.PIN_HASH] = hash
            prefs[Keys.IS_UNLOCKED] = true
        }
        return sessionFlow.first()
    }

    suspend fun unlockWithPin(pin: String): Boolean {
        val prefs = context.vaultDataStore.data.first()
        val saltB64 = prefs[Keys.PIN_SALT] ?: return false
        val expectedHash = prefs[Keys.PIN_HASH] ?: return false
        val actualHash = hashPin(pin, saltB64)
        val matches = MessageDigest.isEqual(
            expectedHash.toByteArray(Charsets.UTF_8),
            actualHash.toByteArray(Charsets.UTF_8)
        )
        if (matches) {
            context.vaultDataStore.edit { it[Keys.IS_UNLOCKED] = true }
        }
        return matches
    }

    suspend fun lockSession() {
        context.vaultDataStore.edit { it[Keys.IS_UNLOCKED] = false }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.vaultDataStore.edit { it[Keys.LANGUAGE] = language.code }
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        context.vaultDataStore.edit { it[Keys.TTS_ENABLED] = enabled }
    }

    suspend fun setSelectedBusinessId(businessId: String?) {
        context.vaultDataStore.edit { prefs ->
            if (businessId.isNullOrBlank()) {
                prefs.remove(Keys.SELECTED_BUSINESS_ID)
            } else {
                prefs[Keys.SELECTED_BUSINESS_ID] = businessId
            }
        }
    }

    private fun hashPin(pin: String, saltB64: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(saltB64.toByteArray(Charsets.UTF_8))
        val bytes = digest.digest(pin.trim().toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
