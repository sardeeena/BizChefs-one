package com.example.data.comms

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.CommunicationChannel
import com.example.domain.model.MessageDispatchState
import com.example.security.CryptoBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.unifiedInboxDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_unified_inbox"
)

enum class InboxDirection {
    INBOUND,
    OUTBOUND
}

data class UnifiedInboxMessage(
    val id: String,
    val ownerId: String,
    val businessId: String?,
    val channel: CommunicationChannel,
    val direction: InboxDirection,
    val peerLabel: String,
    val body: String,
    val dispatchState: MessageDispatchState,
    val externalMessageId: String = "",
    val failureReason: String = "",
    val timestampEpochMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("ownerId", ownerId)
        put("businessId", businessId ?: JSONObject.NULL)
        put("channel", channel.name)
        put("direction", direction.name)
        put("peerLabel", peerLabel)
        put("body", body)
        put("dispatchState", dispatchState.name)
        put("externalMessageId", externalMessageId)
        put("failureReason", failureReason)
        put("timestampEpochMs", timestampEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): UnifiedInboxMessage? = try {
            val ch = CommunicationChannel.entries.firstOrNull { it.name == obj.optString("channel") }
                ?: return null
            val dir = InboxDirection.entries.firstOrNull { it.name == obj.optString("direction") }
                ?: return null
            val state = MessageDispatchState.entries.firstOrNull { it.name == obj.optString("dispatchState") }
                ?: MessageDispatchState.PREPARED
            UnifiedInboxMessage(
                id = obj.getString("id"),
                ownerId = obj.optString("ownerId"),
                businessId = if (obj.isNull("businessId")) null else obj.optString("businessId").takeIf { it.isNotBlank() },
                channel = ch,
                direction = dir,
                peerLabel = obj.optString("peerLabel", ""),
                body = obj.optString("body", ""),
                dispatchState = state,
                externalMessageId = obj.optString("externalMessageId", ""),
                failureReason = obj.optString("failureReason", ""),
                timestampEpochMs = obj.optLong("timestampEpochMs", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Owner-isolated Unified Communication Inbox encrypted via AndroidKeystore AES-GCM.
 * Distinguishes native handoffs (PREPARED only) from confirmed Telegram Bot API deliveries (DELIVERED/FAILED).
 */
class UnifiedInboxStore(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val dataStore: DataStore<Preferences> = context.unifiedInboxDataStore
) {
    private object Keys {
        val SEALED_MESSAGES = stringPreferencesKey("sealed_unified_inbox_v1")
    }

    fun observeForOwner(ownerId: String): Flow<List<UnifiedInboxMessage>> =
        dataStore.data.map { prefs ->
            if (ownerId.isBlank()) emptyList()
            else readAll(prefs).filter { it.ownerId == ownerId }.sortedByDescending { it.timestampEpochMs }
        }

    suspend fun getMessageById(ownerId: String, id: String): UnifiedInboxMessage? =
        readAll(dataStore.data.first()).firstOrNull { it.ownerId == ownerId && it.id == id }

    suspend fun containsExternalMessage(
        ownerId: String,
        channel: CommunicationChannel,
        externalMessageId: String
    ): Boolean = externalMessageId.isNotBlank() &&
        readAll(dataStore.data.first()).any {
            it.ownerId == ownerId && it.channel == channel && it.externalMessageId == externalMessageId
        }

    suspend fun recordMessage(
        ownerId: String,
        businessId: String?,
        channel: CommunicationChannel,
        direction: InboxDirection,
        peerLabel: String,
        body: String,
        dispatchState: MessageDispatchState,
        externalMessageId: String = "",
        failureReason: String = "",
        timestampEpochMs: Long = System.currentTimeMillis()
    ): UnifiedInboxMessage {
        val entry = UnifiedInboxMessage(
            id = "inb_${UUID.randomUUID().toString().take(8)}",
            ownerId = ownerId,
            businessId = businessId,
            channel = channel,
            direction = direction,
            peerLabel = peerLabel.trim().take(120),
            body = body.trim().take(2000),
            dispatchState = dispatchState,
            externalMessageId = externalMessageId.take(64),
            failureReason = failureReason.take(200),
            timestampEpochMs = timestampEpochMs
        )
        dataStore.edit { prefs ->
            val current = readAll(prefs)
            val deduped = if (externalMessageId.isNotBlank() && direction == InboxDirection.INBOUND) {
                if (current.any { it.ownerId == ownerId && it.channel == channel && it.externalMessageId == externalMessageId }) {
                    current
                } else {
                    (listOf(entry) + current).take(MAX_ITEMS)
                }
            } else {
                (listOf(entry) + current).take(MAX_ITEMS)
            }
            val arr = JSONArray().apply { deduped.forEach { put(it.toJson()) } }
            prefs[Keys.SEALED_MESSAGES] = cryptoBox.encrypt(arr.toString())
        }
        return entry
    }

    suspend fun updateDispatchOutcome(
        ownerId: String,
        messageId: String,
        dispatchState: MessageDispatchState,
        externalMessageId: String = "",
        failureReason: String = ""
    ) {
        dataStore.edit { prefs ->
            val current = readAll(prefs).map { item ->
                if (item.ownerId == ownerId && item.id == messageId) {
                    item.copy(
                        dispatchState = dispatchState,
                        externalMessageId = externalMessageId.ifBlank { item.externalMessageId },
                        failureReason = failureReason.take(200)
                    )
                } else item
            }
            val arr = JSONArray().apply { current.forEach { put(it.toJson()) } }
            prefs[Keys.SEALED_MESSAGES] = cryptoBox.encrypt(arr.toString())
        }
    }

    private fun readAll(prefs: Preferences): List<UnifiedInboxMessage> {
        val sealed = prefs[Keys.SEALED_MESSAGES] ?: return emptyList()
        val raw = cryptoBox.decrypt(sealed) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { UnifiedInboxMessage.fromJson(it) }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val MAX_ITEMS = 200
    }
}
