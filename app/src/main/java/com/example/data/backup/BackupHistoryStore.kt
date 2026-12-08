package com.example.data.backup

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.security.CryptoBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.backupHistoryDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_backup_history"
)

enum class BackupActionType {
    EXPORT,
    VERIFY,
    RESTORE
}

data class BackupHistoryEntry(
    val id: String,
    val ownerId: String,
    val actionType: BackupActionType,
    val fileName: String,
    val archiveSha256: String,
    val totalRecords: Int,
    val succeeded: Boolean,
    val summary: String,
    val timestampEpochMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("ownerId", ownerId)
        put("actionType", actionType.name)
        put("fileName", fileName)
        put("archiveSha256", archiveSha256)
        put("totalRecords", totalRecords)
        put("succeeded", succeeded)
        put("summary", summary)
        put("timestampEpochMs", timestampEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): BackupHistoryEntry? = try {
            val action = BackupActionType.entries.firstOrNull {
                it.name == obj.optString("actionType")
            } ?: return null
            BackupHistoryEntry(
                id = obj.getString("id"),
                ownerId = obj.optString("ownerId"),
                actionType = action,
                fileName = obj.optString("fileName", "backup.bco"),
                archiveSha256 = obj.optString("archiveSha256", ""),
                totalRecords = obj.optInt("totalRecords", 0),
                succeeded = obj.optBoolean("succeeded", false),
                summary = obj.optString("summary", ""),
                timestampEpochMs = obj.optLong("timestampEpochMs", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Persists encrypted backup/verify/restore history metadata (never storing passphrases or keys)
 * sealed via AndroidKeyStore AES-256-GCM.
 */
class BackupHistoryStore(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val dataStore: DataStore<Preferences> = context.backupHistoryDataStore
) {
    private object Keys {
        val SEALED_ENTRIES = stringPreferencesKey("sealed_backup_history_v1")
    }

    fun observeHistoryForOwner(ownerId: String): Flow<List<BackupHistoryEntry>> =
        dataStore.data.map { prefs ->
            if (ownerId.isBlank()) return@map emptyList()
            readAllEntries(prefs).filter { it.ownerId == ownerId }
        }

    suspend fun record(
        ownerId: String,
        actionType: BackupActionType,
        fileName: String,
        archiveSha256: String,
        totalRecords: Int,
        succeeded: Boolean,
        summary: String,
        timestampEpochMs: Long = System.currentTimeMillis()
    ) {
        val entry = BackupHistoryEntry(
            id = "bkp_${UUID.randomUUID().toString().take(8)}",
            ownerId = ownerId,
            actionType = actionType,
            fileName = fileName.take(120),
            archiveSha256 = archiveSha256.take(64),
            totalRecords = totalRecords.coerceAtLeast(0),
            succeeded = succeeded,
            summary = summary.take(240),
            timestampEpochMs = timestampEpochMs
        )
        dataStore.edit { prefs ->
            val current = readAllEntries(prefs)
            val updated = (listOf(entry) + current).take(MAX_HISTORY_ITEMS)
            val arr = JSONArray().apply { updated.forEach { put(it.toJson()) } }
            prefs[Keys.SEALED_ENTRIES] = cryptoBox.encrypt(arr.toString())
        }
    }

    private fun readAllEntries(prefs: Preferences): List<BackupHistoryEntry> {
        val sealed = prefs[Keys.SEALED_ENTRIES] ?: return emptyList()
        val raw = cryptoBox.decrypt(sealed) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { BackupHistoryEntry.fromJson(it) }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val MAX_HISTORY_ITEMS = 50
    }
}
