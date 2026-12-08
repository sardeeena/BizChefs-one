package com.example.data.local

import android.content.Context
import android.os.SystemClock
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.OwnerSession
import com.example.domain.model.UserRole
import com.example.security.CryptoBox
import com.example.security.PinKeyDerivator
import com.example.security.PinVerifierRecord
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.util.UUID

private val Context.vaultDataStore: DataStore<Preferences> by preferencesDataStore(name = "bizchefs_owner_vault")

data class LockoutState(
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val lastFailedElapsedMs: Long = 0L,
    val lockoutDurationMs: Long = 0L
) {
    fun toJson(): String = JSONObject().apply {
        put("failedAttempts", failedAttempts)
        put("lockoutUntilEpochMs", lockoutUntilEpochMs)
        put("lastFailedElapsedMs", lastFailedElapsedMs)
        put("lockoutDurationMs", lockoutDurationMs)
    }.toString()

    companion object {
        fun fromJsonOrNull(raw: String): LockoutState? = try {
            val obj = JSONObject(raw)
            LockoutState(
                failedAttempts = obj.optInt("failedAttempts", 0).coerceAtLeast(0),
                lockoutUntilEpochMs = obj.optLong("lockoutUntilEpochMs", 0L).coerceAtLeast(0L),
                lastFailedElapsedMs = obj.optLong("lastFailedElapsedMs", 0L).coerceAtLeast(0L),
                lockoutDurationMs = obj.optLong("lockoutDurationMs", 0L).coerceAtLeast(0L)
            )
        } catch (_: Exception) {
            null
        }

        fun fromJson(raw: String): LockoutState = fromJsonOrNull(raw) ?: LockoutState()
    }
}

sealed interface UnlockOutcome {
    data class Success(val migratedFromLegacy: Boolean) : UnlockOutcome
    data class InvalidPin(val remainingBeforeLockout: Int, val lockoutAppliedMs: Long) : UnlockOutcome
    data class LockedOut(val remainingMs: Long) : UnlockOutcome
    data object VaultIntegrityError : UnlockOutcome
    data object NotConfigured : UnlockOutcome
}

/**
 * Hardened Owner Vault:
 * - Derives PIN verifiers with PBKDF2-HMAC-SHA256 (120,000 iterations, 16-byte CSPRNG salt).
 * - Seals sensitive vault blobs (verifier metadata, email, lockout state) with AndroidKeyStore AES-GCM.
 * - Keeps session unlock state strictly in-memory so process restarts never inherit an unlocked session.
 * - Persists failed-attempt throttling & exponential lockout across restarts.
 * - Transparently migrates legacy v1 SHA-256 PIN records on successful unlock.
 */
class VaultPreferences(
    private val context: Context,
    private val uiPreferences: UiPreferences,
    private val cryptoBox: CryptoBox,
    private val pbkdf2Iterations: Int = PinKeyDerivator.DEFAULT_ITERATIONS,
    private val clockEpochMs: () -> Long = { System.currentTimeMillis() },
    private val clockElapsedMs: () -> Long = { SystemClock.elapsedRealtime() },
    private val dataStore: DataStore<Preferences> = context.vaultDataStore
) {
    private object Keys {
        val OWNER_ID = stringPreferencesKey("owner_id")
        val OWNER_NAME = stringPreferencesKey("owner_name")
        val OWNER_EMAIL_SEALED = stringPreferencesKey("owner_email_sealed")
        val PIN_VERIFIER_SEALED = stringPreferencesKey("pin_verifier_sealed")
        val LOCKOUT_SEALED = stringPreferencesKey("lockout_sealed")

        // Legacy v1 keys (read-only migration, cleared after upgrade)
        val LEGACY_OWNER_EMAIL = stringPreferencesKey("owner_email")
        val LEGACY_PIN_HASH = stringPreferencesKey("pin_hash")
        val LEGACY_PIN_SALT = stringPreferencesKey("pin_salt")
        val LEGACY_IS_UNLOCKED = booleanPreferencesKey("is_unlocked")
        val LEGACY_LANGUAGE = stringPreferencesKey("language")
        val LEGACY_TTS_ENABLED = booleanPreferencesKey("tts_enabled")
    }

    private val authMutex = Mutex()
    private val isUnlockedState = MutableStateFlow(false)
    @Volatile
    private var lastActivityElapsedMs: Long = clockElapsedMs()
    @Volatile
    private var suppressNextBackgroundLockOnce: Boolean = false

    val sessionFlow: Flow<OwnerSession> = combine(
        dataStore.data,
        uiPreferences.settingsFlow,
        isUnlockedState
    ) { prefs, ui, unlocked ->
        val ownerId = prefs[Keys.OWNER_ID].orEmpty()
        val hasV2 = !prefs[Keys.PIN_VERIFIER_SEALED].isNullOrBlank()
        val hasV1 = !prefs[Keys.LEGACY_PIN_HASH].isNullOrBlank() && !prefs[Keys.LEGACY_PIN_SALT].isNullOrBlank()
        val verifier = prefs[Keys.PIN_VERIFIER_SEALED]?.let { sealed ->
            cryptoBox.decrypt(sealed)?.let { PinVerifierRecord.fromJson(it) }
        }
        val lockout = readLockoutState(prefs)
        val email = prefs[Keys.OWNER_EMAIL_SEALED]?.let { cryptoBox.decrypt(it) }
            ?: prefs[Keys.LEGACY_OWNER_EMAIL].orEmpty()

        OwnerSession(
            isConfigured = ownerId.isNotBlank() && (hasV2 || hasV1),
            isUnlocked = unlocked && ownerId.isNotBlank() && (hasV2 || hasV1),
            ownerId = ownerId,
            ownerName = prefs[Keys.OWNER_NAME].orEmpty(),
            ownerEmail = email,
            role = UserRole.OWNER,
            language = ui.language,
            ttsEnabled = ui.ttsEnabled,
            selectedBusinessId = ui.selectedBusinessId,
            authAlgorithm = verifier?.algorithm ?: if (hasV1) "SHA256-v1 (Migration Pending)" else "",
            failedAttempts = lockout.failedAttempts,
            lockoutUntilEpochMs = lockout.lockoutUntilEpochMs,
            inactivityTimeoutMs = ui.inactivityTimeoutMs,
            lockOnBackground = ui.lockOnBackground,
            themeMode = ui.themeMode
        )
    }

    suspend fun initializeOwner(name: String, email: String, pinChars: CharArray): Result<OwnerSession> {
        return authMutex.withLock {
            try {
                val existing = dataStore.data.first()
                val alreadyConfigured = !existing[Keys.OWNER_ID].isNullOrBlank() &&
                    (!existing[Keys.PIN_VERIFIER_SEALED].isNullOrBlank() || !existing[Keys.LEGACY_PIN_HASH].isNullOrBlank())
                if (alreadyConfigured) {
                    return@withLock Result.failure(
                        IllegalStateException("Owner workspace is already initialized. Re-initialization is blocked.")
                    )
                }

                val cleanName = name.trim()
                val ownerId = "owner_${UUID.randomUUID().toString().take(8)}"
                val verifierRecord = PinKeyDerivator.createVerifier(
                    pin = pinChars,
                    iterations = pbkdf2Iterations
                )
                val sealedVerifier = cryptoBox.encrypt(verifierRecord.toJson())
                val sealedEmail = cryptoBox.encrypt(email.trim())
                val sealedLockout = cryptoBox.encrypt(LockoutState().toJson())

                dataStore.edit { prefs ->
                    prefs[Keys.OWNER_ID] = ownerId
                    prefs[Keys.OWNER_NAME] = cleanName
                    prefs[Keys.OWNER_EMAIL_SEALED] = sealedEmail
                    prefs[Keys.PIN_VERIFIER_SEALED] = sealedVerifier
                    prefs[Keys.LOCKOUT_SEALED] = sealedLockout
                    prefs.remove(Keys.LEGACY_IS_UNLOCKED)
                }
                lastActivityElapsedMs = clockElapsedMs()
                isUnlockedState.value = true
                Result.success(sessionFlow.first())
            } finally {
                pinChars.fill('\u0000')
            }
        }
    }

    /**
     * Binds a clean, unconfigured installation to a restored owner workspace identity using a
     * newly chosen destination-device PIN wrapped in the destination device's AndroidKeyStore.
     */
    suspend fun initializeRestoredOwner(
        ownerId: String,
        name: String,
        email: String,
        pinChars: CharArray
    ): Result<OwnerSession> {
        return authMutex.withLock {
            try {
                val existing = dataStore.data.first()
                val alreadyConfigured = !existing[Keys.OWNER_ID].isNullOrBlank() &&
                    (!existing[Keys.PIN_VERIFIER_SEALED].isNullOrBlank() || !existing[Keys.LEGACY_PIN_HASH].isNullOrBlank())
                if (alreadyConfigured) {
                    return@withLock Result.failure(
                        IllegalStateException("Owner workspace is already initialized. Unlock your workspace to restore into it.")
                    )
                }
                val cleanOwnerId = ownerId.trim()
                require(cleanOwnerId.isNotBlank()) { "Restored backup is missing ownerId." }
                val cleanName = name.trim().ifBlank { "Owner" }
                val verifierRecord = PinKeyDerivator.createVerifier(
                    pin = pinChars,
                    iterations = pbkdf2Iterations
                )
                val sealedVerifier = cryptoBox.encrypt(verifierRecord.toJson())
                val sealedEmail = cryptoBox.encrypt(email.trim())
                val sealedLockout = cryptoBox.encrypt(LockoutState().toJson())

                dataStore.edit { prefs ->
                    prefs[Keys.OWNER_ID] = cleanOwnerId
                    prefs[Keys.OWNER_NAME] = cleanName
                    prefs[Keys.OWNER_EMAIL_SEALED] = sealedEmail
                    prefs[Keys.PIN_VERIFIER_SEALED] = sealedVerifier
                    prefs[Keys.LOCKOUT_SEALED] = sealedLockout
                    prefs.remove(Keys.LEGACY_IS_UNLOCKED)
                }
                lastActivityElapsedMs = clockElapsedMs()
                isUnlockedState.value = true
                Result.success(sessionFlow.first())
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                pinChars.fill('\u0000')
            }
        }
    }

    suspend fun unlockWithPin(pinChars: CharArray): UnlockOutcome {
        return authMutex.withLock {
            try {
                val prefs = dataStore.data.first()
                val ownerId = prefs[Keys.OWNER_ID].orEmpty()
                if (ownerId.isBlank()) return@withLock UnlockOutcome.NotConfigured

                val nowEpoch = clockEpochMs()
                val nowElapsed = clockElapsedMs()

                val v2Sealed = prefs[Keys.PIN_VERIFIER_SEALED]
                val v2Record = if (!v2Sealed.isNullOrBlank()) {
                    cryptoBox.decrypt(v2Sealed)?.let { PinVerifierRecord.fromJson(it) }
                        ?: return@withLock UnlockOutcome.VaultIntegrityError
                } else {
                    null
                }

                val sealedLockout = prefs[Keys.LOCKOUT_SEALED]
                var currentLockout = if (sealedLockout == null) {
                    LockoutState()
                } else {
                    val decryptedLockout = cryptoBox.decrypt(sealedLockout)
                    val parsedLockout = decryptedLockout?.let { LockoutState.fromJsonOrNull(it) }
                    if (parsedLockout == null) {
                        val penaltyMs = lockoutPenaltyForAttempts(FREE_ATTEMPTS + 1).coerceAtLeast(30_000L)
                        val failClosedLockout = LockoutState(
                            failedAttempts = FREE_ATTEMPTS + 1,
                            lockoutUntilEpochMs = nowEpoch + penaltyMs,
                            lastFailedElapsedMs = nowElapsed,
                            lockoutDurationMs = penaltyMs
                        )
                        val reSealed = cryptoBox.encrypt(failClosedLockout.toJson())
                        dataStore.edit { it[Keys.LOCKOUT_SEALED] = reSealed }
                        return@withLock UnlockOutcome.LockedOut(penaltyMs)
                    }
                    parsedLockout
                }

                // elapsedRealtime() resets at device reboot. If the stored monotonic timestamp
                // is now in the future, conservatively restart the full active penalty from this
                // boot and persist the new baseline. This prevents a reboot plus wall-clock jump
                // from bypassing the remaining lockout.
                if (
                    currentLockout.lockoutDurationMs > 0L &&
                    currentLockout.lastFailedElapsedMs > 0L &&
                    nowElapsed < currentLockout.lastFailedElapsedMs
                ) {
                    currentLockout = currentLockout.copy(
                        lockoutUntilEpochMs = nowEpoch + currentLockout.lockoutDurationMs,
                        lastFailedElapsedMs = nowElapsed
                    )
                    val rebasedLockout = cryptoBox.encrypt(currentLockout.toJson())
                    dataStore.edit { it[Keys.LOCKOUT_SEALED] = rebasedLockout }
                }
                val activeRemaining = computeEffectiveLockoutRemainingMs(currentLockout, nowEpoch, nowElapsed)
                if (activeRemaining > 0L) {
                    return@withLock UnlockOutcome.LockedOut(activeRemaining)
                }

                val (matched, migratedFromLegacy) = when {
                    v2Record != null -> PinKeyDerivator.verifyPbkdf2(pinChars, v2Record) to false
                    !prefs[Keys.LEGACY_PIN_HASH].isNullOrBlank() && !prefs[Keys.LEGACY_PIN_SALT].isNullOrBlank() -> {
                        val ok = PinKeyDerivator.verifyLegacySha256(
                            pin = pinChars,
                            saltB64 = prefs[Keys.LEGACY_PIN_SALT]!!,
                            expectedHashB64 = prefs[Keys.LEGACY_PIN_HASH]!!
                        )
                        ok to ok
                    }
                    else -> false to false
                }

                if (matched) {
                    val migratedVerifierSealed = if (migratedFromLegacy) {
                        cryptoBox.encrypt(
                            PinKeyDerivator.createVerifier(pinChars, pbkdf2Iterations).toJson()
                        )
                    } else null
                    val resetLockoutSealed = cryptoBox.encrypt(LockoutState().toJson())

                    dataStore.edit { mutable ->
                        mutable[Keys.LOCKOUT_SEALED] = resetLockoutSealed
                        mutable.remove(Keys.LEGACY_IS_UNLOCKED)
                        if (migratedVerifierSealed != null) {
                            mutable[Keys.PIN_VERIFIER_SEALED] = migratedVerifierSealed
                            val legacyEmail = mutable[Keys.LEGACY_OWNER_EMAIL].orEmpty()
                            if (legacyEmail.isNotBlank() && mutable[Keys.OWNER_EMAIL_SEALED].isNullOrBlank()) {
                                mutable[Keys.OWNER_EMAIL_SEALED] = cryptoBox.encrypt(legacyEmail)
                            }
                            mutable.remove(Keys.LEGACY_OWNER_EMAIL)
                            mutable.remove(Keys.LEGACY_PIN_HASH)
                            mutable.remove(Keys.LEGACY_PIN_SALT)
                        }
                    }

                    // Migrate non-sensitive legacy language/tts preferences if present
                    val legacyLang = prefs[Keys.LEGACY_LANGUAGE]
                    if (!legacyLang.isNullOrBlank()) {
                        uiPreferences.setLanguage(com.example.domain.model.AppLanguage.fromCode(legacyLang))
                    }
                    prefs[Keys.LEGACY_TTS_ENABLED]?.let { uiPreferences.setTtsEnabled(it) }

                    lastActivityElapsedMs = nowElapsed
                    isUnlockedState.value = true
                    UnlockOutcome.Success(migratedFromLegacy = migratedFromLegacy)
                } else {
                    val nextFailed = currentLockout.failedAttempts + 1
                    val penaltyMs = lockoutPenaltyForAttempts(nextFailed)
                    val nextLockout = LockoutState(
                        failedAttempts = nextFailed,
                        lockoutUntilEpochMs = if (penaltyMs > 0L) nowEpoch + penaltyMs else 0L,
                        lastFailedElapsedMs = if (penaltyMs > 0L) nowElapsed else 0L,
                        lockoutDurationMs = penaltyMs
                    )
                    val sealed = cryptoBox.encrypt(nextLockout.toJson())
                    dataStore.edit { mutable ->
                        mutable[Keys.LOCKOUT_SEALED] = sealed
                        mutable.remove(Keys.LEGACY_IS_UNLOCKED)
                    }
                    val remainingFreeAttempts = (FREE_ATTEMPTS - nextFailed).coerceAtLeast(0)
                    UnlockOutcome.InvalidPin(
                        remainingBeforeLockout = remainingFreeAttempts,
                        lockoutAppliedMs = penaltyMs
                    )
                }
            } finally {
                pinChars.fill('\u0000')
            }
        }
    }

    fun lockSession() {
        isUnlockedState.value = false
    }

    fun recordUserActivity() {
        if (isUnlockedState.value) {
            lastActivityElapsedMs = clockElapsedMs()
        }
    }

    fun suppressNextBackgroundLockForSystemIntent() {
        suppressNextBackgroundLockOnce = true
    }

    suspend fun onAppBackgrounded(): Boolean {
        if (suppressNextBackgroundLockOnce) {
            suppressNextBackgroundLockOnce = false
            return false
        }
        val settings = uiPreferences.settingsFlow.first()
        if (settings.lockOnBackground && isUnlockedState.value) {
            isUnlockedState.value = false
            return true
        }
        return false
    }

    suspend fun checkInactivityTimeout(): Boolean {
        if (!isUnlockedState.value) return false
        val settings = uiPreferences.settingsFlow.first()
        val elapsed = clockElapsedMs() - lastActivityElapsedMs
        if (elapsed >= settings.inactivityTimeoutMs) {
            isUnlockedState.value = false
            return true
        }
        return false
    }

    private fun readLockoutState(prefs: Preferences): LockoutState {
        val sealed = prefs[Keys.LOCKOUT_SEALED] ?: return LockoutState()
        val json = cryptoBox.decrypt(sealed)
        val parsed = json?.let { LockoutState.fromJsonOrNull(it) }
        if (parsed != null) return parsed

        val penaltyMs = lockoutPenaltyForAttempts(FREE_ATTEMPTS + 1).coerceAtLeast(30_000L)
        return LockoutState(
            failedAttempts = FREE_ATTEMPTS + 1,
            lockoutUntilEpochMs = clockEpochMs() + penaltyMs,
            lastFailedElapsedMs = clockElapsedMs(),
            lockoutDurationMs = penaltyMs
        )
    }

    private fun computeEffectiveLockoutRemainingMs(
        state: LockoutState,
        nowEpochMs: Long,
        nowElapsedMs: Long
    ): Long {
        val epochRemaining = (state.lockoutUntilEpochMs - nowEpochMs).coerceAtLeast(0L)
        val elapsedRemaining = if (state.lockoutDurationMs > 0L && state.lastFailedElapsedMs > 0L && nowElapsedMs >= state.lastFailedElapsedMs) {
            (state.lockoutDurationMs - (nowElapsedMs - state.lastFailedElapsedMs)).coerceAtLeast(0L)
        } else 0L
        return maxOf(epochRemaining, elapsedRemaining)
    }

    private fun lockoutPenaltyForAttempts(failedAttempts: Int): Long = when {
        failedAttempts <= FREE_ATTEMPTS -> 0L
        failedAttempts == 4 -> 15_000L
        failedAttempts == 5 -> 30_000L
        failedAttempts == 6 -> 60_000L
        failedAttempts == 7 -> 300_000L
        else -> 900_000L
    }

    companion object {
        const val FREE_ATTEMPTS = 3
    }
}
