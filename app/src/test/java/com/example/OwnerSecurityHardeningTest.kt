package com.example

import android.content.Context
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UiPreferences
import com.example.data.local.UnlockOutcome
import com.example.data.local.VaultPreferences
import com.example.security.PinKeyDerivator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OwnerSecurityHardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var dsScope: CoroutineScope
    private lateinit var uiDs: DataStore<Preferences>
    private lateinit var vaultDs: DataStore<Preferences>
    private lateinit var uiPrefs: UiPreferences
    private val cryptoBox = InMemoryAesGcmCryptoBox()
    private var fakeEpochMs = 1_700_000_000_000L
    private var fakeElapsedMs = 10_000L

    private fun newVault(): VaultPreferences = VaultPreferences(
        context = context,
        uiPreferences = uiPrefs,
        cryptoBox = cryptoBox,
        pbkdf2Iterations = 12_000,
        clockEpochMs = { fakeEpochMs },
        clockElapsedMs = { fakeElapsedMs },
        dataStore = vaultDs
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dsScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val runId = UUID.randomUUID().toString()
        uiDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "ui_$runId.preferences_pb")
        }
        vaultDs = PreferenceDataStoreFactory.create(scope = dsScope) {
            File(tempFolder.root, "vault_$runId.preferences_pb")
        }
        uiPrefs = UiPreferences(context, uiDs)
    }

    @After
    fun tearDown() {
        dsScope.cancel()
    }

    @Test
    fun `pbkdf2 produces unique random salts and verifies accurately`() {
        val rec1 = PinKeyDerivator.createVerifier("4821".toCharArray(), iterations = 12_000)
        val rec2 = PinKeyDerivator.createVerifier("4821".toCharArray(), iterations = 12_000)

        assertEquals(PinKeyDerivator.ALGO_PBKDF2_V2, rec1.algorithm)
        assertNotEquals(rec1.saltB64, rec2.saltB64)
        assertNotEquals(rec1.verifierB64, rec2.verifierB64)

        assertTrue(PinKeyDerivator.verifyPbkdf2("4821".toCharArray(), rec1))
        assertFalse(PinKeyDerivator.verifyPbkdf2("9999".toCharArray(), rec1))
    }

    @Test
    fun `concurrent initialization allows only one owner and blocks overwrite`() = runTest {
        val vault = newVault()
        val results = listOf(
            async { vault.initializeOwner("Tariq", "t@bizchefs.example", "4821".toCharArray()) },
            async { vault.initializeOwner("Attacker", "bad@bizchefs.example", "9999".toCharArray()) }
        ).awaitAll()

        assertEquals(1, results.count { it.isSuccess })
        assertEquals(1, results.count { it.isFailure })

        val session = vault.sessionFlow.first()
        assertEquals("Tariq", session.ownerName)

        // Second direct attempt must also be rejected
        val second = vault.initializeOwner("Overwrite", "", "0000".toCharArray())
        assertTrue(second.isFailure)
    }

    @Test
    fun `failed attempt throttling persists across vault instance restart`() = runTest {
        val vault1 = newVault()
        vault1.initializeOwner("Tariq", "", "4821".toCharArray()).getOrThrow()
        vault1.lockSession()

        // 3 free failed attempts
        assertTrue(vault1.unlockWithPin("0001".toCharArray()) is UnlockOutcome.InvalidPin)
        assertTrue(vault1.unlockWithPin("0002".toCharArray()) is UnlockOutcome.InvalidPin)
        val third = vault1.unlockWithPin("0003".toCharArray()) as UnlockOutcome.InvalidPin
        assertEquals(0, third.remainingBeforeLockout)

        // 4th attempt triggers 15s lockout
        val fourth = vault1.unlockWithPin("0004".toCharArray()) as UnlockOutcome.InvalidPin
        assertEquals(15_000L, fourth.lockoutAppliedMs)

        // Simulate app process restart with a fresh VaultPreferences instance over the same persisted file
        val vaultRestarted = newVault()
        val restartedSession = vaultRestarted.sessionFlow.first()
        assertFalse("Fresh process must NEVER start unlocked", restartedSession.isUnlocked)

        // Even the correct PIN must be blocked during active lockout
        val blocked = vaultRestarted.unlockWithPin("4821".toCharArray())
        assertTrue(blocked is UnlockOutcome.LockedOut)

        // Advance both clocks past 15s lockout
        fakeEpochMs += 16_000L
        fakeElapsedMs += 16_000L
        val unlocked = vaultRestarted.unlockWithPin("4821".toCharArray())
        assertTrue(unlocked is UnlockOutcome.Success)
    }

    @Test
    fun `device reboot cannot bypass an active lockout even if wall clock moves forward`() = runTest {
        val vault = newVault()
        vault.initializeOwner("Tariq", "", "4821".toCharArray()).getOrThrow()
        vault.lockSession()

        assertTrue(vault.unlockWithPin("0001".toCharArray()) is UnlockOutcome.InvalidPin)
        assertTrue(vault.unlockWithPin("0002".toCharArray()) is UnlockOutcome.InvalidPin)
        assertTrue(vault.unlockWithPin("0003".toCharArray()) is UnlockOutcome.InvalidPin)
        val fourth = vault.unlockWithPin("0004".toCharArray()) as UnlockOutcome.InvalidPin
        assertEquals(15_000L, fourth.lockoutAppliedMs)

        // Simulate reboot: monotonic time resets, while the user moves wall-clock time forward.
        fakeEpochMs += 24 * 60 * 60 * 1_000L
        fakeElapsedMs = 100L
        val afterReboot = newVault()
        val blocked = afterReboot.unlockWithPin("4821".toCharArray())
        assertTrue(blocked is UnlockOutcome.LockedOut)
        assertEquals(15_000L, (blocked as UnlockOutcome.LockedOut).remainingMs)

        fakeElapsedMs += 15_001L
        fakeEpochMs += 15_001L
        assertTrue(afterReboot.unlockWithPin("4821".toCharArray()) is UnlockOutcome.Success)
    }

    @Test
    fun `background and inactivity auto lock enforce session security`() = runTest {
        val vault = newVault()
        vault.initializeOwner("Tariq", "", "4821".toCharArray()).getOrThrow()
        assertTrue(vault.sessionFlow.first().isUnlocked)

        // Suppress background lock for a single system intent (e.g., native SMS/Dialer handoff)
        vault.suppressNextBackgroundLockForSystemIntent()
        assertFalse(vault.onAppBackgrounded())
        assertTrue(vault.sessionFlow.first().isUnlocked)

        // Normal background transition locks immediately
        assertTrue(vault.onAppBackgrounded())
        assertFalse(vault.sessionFlow.first().isUnlocked)

        // Re-unlock and test inactivity timeout
        assertTrue(vault.unlockWithPin("4821".toCharArray()) is UnlockOutcome.Success)
        uiPrefs.setInactivityTimeoutMs(60_000L)
        fakeElapsedMs += 65_000L
        assertTrue(vault.checkInactivityTimeout())
        assertFalse(vault.sessionFlow.first().isUnlocked)
    }

    @Test
    fun `legacy SHA256 vault migrates transparently to PBKDF2 on valid PIN and resets isUnlocked`() = runTest {
        val salt = "legacy_salt_v1"
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(salt.toByteArray(Charsets.UTF_8))
        val legacyHash = Base64.encodeToString(digest.digest("7319".toCharArray().concatToString().toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

        // Seed legacy v1 keys including stale is_unlocked = true
        val ownerIdKey = stringPreferencesKey("owner_id")
        val ownerNameKey = stringPreferencesKey("owner_name")
        val ownerEmailKey = stringPreferencesKey("owner_email")
        val legacyHashKey = stringPreferencesKey("pin_hash")
        val legacySaltKey = stringPreferencesKey("pin_salt")
        val legacyUnlockedKey = booleanPreferencesKey("is_unlocked")
        vaultDs.edit { prefs ->
            prefs[ownerIdKey] = "owner_legacy_1"
            prefs[ownerNameKey] = "Tariq Legacy"
            prefs[ownerEmailKey] = "tariq@legacy.example"
            prefs[legacyHashKey] = legacyHash
            prefs[legacySaltKey] = salt
            prefs[legacyUnlockedKey] = true
        }

        val vault = newVault()
        val initialSession = vault.sessionFlow.first()
        assertTrue(initialSession.isConfigured)
        assertFalse("Persisted legacy is_unlocked=true must NEVER unlock fresh session", initialSession.isUnlocked)
        assertTrue(initialSession.authAlgorithm.contains("SHA256-v1"))

        val outcome = vault.unlockWithPin("7319".toCharArray())
        assertTrue(outcome is UnlockOutcome.Success && outcome.migratedFromLegacy)

        val upgradedSession = vault.sessionFlow.first()
        assertTrue(upgradedSession.isUnlocked)
        assertEquals("tariq@legacy.example", upgradedSession.ownerEmail)
        assertEquals(PinKeyDerivator.ALGO_PBKDF2_V2, upgradedSession.authAlgorithm)

        // Legacy plaintext keys must be removed from vault DataStore
        val rawPrefs = vaultDs.data.first()
        assertNull(rawPrefs[legacyHashKey])
        assertNull(rawPrefs[legacySaltKey])
        assertNull(rawPrefs[ownerEmailKey])
        assertNull(rawPrefs[legacyUnlockedKey])
    }

    @Test
    fun `progressive lockout escalates from 15s to 30s and AES-GCM rejects tampered ciphertext`() = runTest {
        val sample = "{\"k\":\"secret\"}"
        val encrypted = cryptoBox.encrypt(sample)
        val tampered = encrypted.dropLast(2) + if (encrypted.endsWith("AA")) "BB" else "AA"
        assertNull("Tampered GCM ciphertext must fail authentication tag check", cryptoBox.decrypt(tampered))

        val vault = newVault()
        vault.initializeOwner("Tariq", "", "4821".toCharArray()).getOrThrow()
        vault.lockSession()

        repeat(3) {
            assertTrue(vault.unlockWithPin("0000".toCharArray()) is UnlockOutcome.InvalidPin)
        }
        val fourth = vault.unlockWithPin("0000".toCharArray()) as UnlockOutcome.InvalidPin
        assertEquals(15_000L, fourth.lockoutAppliedMs)

        // Advance past 15s cooldown -> next failure escalates to 30s
        fakeEpochMs += 16_000L
        fakeElapsedMs += 16_000L
        val fifth = vault.unlockWithPin("0000".toCharArray()) as UnlockOutcome.InvalidPin
        assertEquals(30_000L, fifth.lockoutAppliedMs)
    }

    @Test
    fun `corrupted sealed verifier and corrupted lockout state fail closed cleanly`() = runTest {
        val vault = newVault()
        vault.initializeOwner("Tariq", "tariq@bizchefs.example", "4821".toCharArray()).getOrThrow()
        vault.lockSession()

        // 1. Corrupt lockout_sealed ciphertext -> unlock must fail closed with LockedOut and remain locked
        val lockoutSealedKey = stringPreferencesKey("lockout_sealed")
        vaultDs.edit { prefs ->
            prefs[lockoutSealedKey] = "corrupted_unreadable_ciphertext"
        }
        val lockoutOutcome = vault.unlockWithPin("4821".toCharArray())
        assertTrue("Corrupted lockout_sealed must fail closed as LockedOut", lockoutOutcome is UnlockOutcome.LockedOut)
        assertFalse(vault.sessionFlow.first().isUnlocked)

        // Advance clock past defensive 30s lockout -> should now unlock again cleanly
        fakeEpochMs += 31_000L
        fakeElapsedMs += 31_000L
        assertTrue(vault.unlockWithPin("4821".toCharArray()) is UnlockOutcome.Success)
        vault.lockSession()

        // 2. Corrupt pin_verifier_sealed -> must return VaultIntegrityError without incrementing failedAttempts
        val pinVerifierKey = stringPreferencesKey("pin_verifier_sealed")
        vaultDs.edit { prefs ->
            prefs[pinVerifierKey] = "tampered_verifier_ciphertext"
        }
        val verifierOutcome = vault.unlockWithPin("4821".toCharArray())
        assertEquals(UnlockOutcome.VaultIntegrityError, verifierOutcome)
        assertFalse(vault.sessionFlow.first().isUnlocked)
        assertEquals(0, vault.sessionFlow.first().failedAttempts)
    }
}
