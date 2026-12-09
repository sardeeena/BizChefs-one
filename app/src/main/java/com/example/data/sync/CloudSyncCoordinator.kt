package com.example.data.sync

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.withTransaction
import com.example.data.local.BizChefsDatabase
import com.example.security.CryptoBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

private val Context.syncOutboxDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_sync_outbox"
)

enum class SyncBackendStatus {
    LOCAL_ONLY_UNCONFIGURED,
    READY_IDLE,
    PENDING_CHANGES,
    SYNCED,
    ERROR_RETRYABLE
}

enum class OutboxStatus {
    PENDING,
    SYNCED,
    FAILED,
    CONFLICT_PROTECTED
}

data class SyncEndpointConfig(
    val supabaseUrl: String = "",
    val supabaseAnonKey: String = "",
    val userAccessToken: String = "",
    val enabled: Boolean = false,
    val lastSyncedEpochMs: Long? = null,
    val lastSyncNote: String = "Local-first vault active (no remote Supabase URL configured)."
) {
    val isConfigured: Boolean
        get() = enabled &&
            supabaseUrl.startsWith("https://", ignoreCase = true) &&
            supabaseAnonKey.isNotBlank() &&
            userAccessToken.isNotBlank()
}

data class SyncOutboxItem(
    val id: String,
    val ownerId: String,
    val entityTable: String,
    val entityId: String,
    val operation: String, // "UPSERT" or "INSERT_ONLY"
    val payloadJson: String,
    val idempotencyKey: String,
    val attemptCount: Int,
    val status: OutboxStatus,
    val lastError: String = "",
    val createdAtEpochMs: Long
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("ownerId", ownerId)
        put("entityTable", entityTable)
        put("entityId", entityId)
        put("operation", operation)
        put("payloadJson", payloadJson)
        put("idempotencyKey", idempotencyKey)
        put("attemptCount", attemptCount)
        put("status", status.name)
        put("lastError", lastError)
        put("createdAtEpochMs", createdAtEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): SyncOutboxItem? = try {
            val status = OutboxStatus.entries.firstOrNull { it.name == obj.optString("status") }
                ?: OutboxStatus.PENDING
            SyncOutboxItem(
                id = obj.getString("id"),
                ownerId = obj.getString("ownerId"),
                entityTable = obj.getString("entityTable"),
                entityId = obj.getString("entityId"),
                operation = obj.optString("operation", "UPSERT"),
                payloadJson = obj.optString("payloadJson", "{}"),
                idempotencyKey = obj.optString("idempotencyKey"),
                attemptCount = obj.optInt("attemptCount", 0),
                status = status,
                lastError = obj.optString("lastError", ""),
                createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }
}

data class SyncFlushResult(
    val backendStatus: SyncBackendStatus,
    val pushedCount: Int,
    val skippedProtectedCount: Int,
    val failedCount: Int,
    val summary: String
)

data class SyncPullResult(
    val backendStatus: SyncBackendStatus,
    val pulledInsertedCount: Int,
    val pulledUpdatedCount: Int,
    val protectedLocalPendingCount: Int,
    val failedTablesCount: Int,
    val summary: String
)

data class BidirectionalSyncResult(
    val pushResult: SyncFlushResult,
    val pullResult: SyncPullResult
) {
    val backendStatus: SyncBackendStatus
        get() = when {
            pushResult.backendStatus == SyncBackendStatus.ERROR_RETRYABLE ||
                pullResult.backendStatus == SyncBackendStatus.ERROR_RETRYABLE -> SyncBackendStatus.ERROR_RETRYABLE
            pushResult.backendStatus == SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED &&
                pullResult.backendStatus == SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED -> SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED
            else -> SyncBackendStatus.SYNCED
        }

    val summary: String
        get() = if (backendStatus == SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED) {
            pushResult.summary
        } else {
            "Push: ${pushResult.summary} | Pull: ${pullResult.summary}"
        }
}

data class SyncHttpResponse(
    val statusCode: Int,
    val body: String
)

interface SyncHttpTransport {
    suspend fun pushOutboxRecord(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        insertOnly: Boolean,
        payloadJson: String
    ): SyncHttpResponse

    suspend fun fetchTableRows(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        limit: Int = 500
    ): SyncHttpResponse = SyncHttpResponse(200, "[]")
}

class HttpUrlConnectionSyncTransport(
    private val allowInsecureForTests: Boolean = false
) : SyncHttpTransport {
    override suspend fun pushOutboxRecord(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        insertOnly: Boolean,
        payloadJson: String
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val endpoint = "$cleanBase/rest/v1/$table"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 15_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
            // Append-only ledger, audit & automation log tables strictly reject overwrite conflicts via ignore-duplicates
            setRequestProperty(
                "Prefer",
                if (insertOnly) "resolution=ignore-duplicates,return=minimal" else "resolution=merge-duplicates,return=minimal"
            )
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payloadJson) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            SyncHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }

    override suspend fun fetchTableRows(
        supabaseUrl: String,
        anonKey: String,
        accessToken: String,
        table: String,
        limit: Int
    ): SyncHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !supabaseUrl.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Supabase endpoint.")
        }
        val cleanBase = supabaseUrl.trimEnd('/')
        val safeLimit = limit.coerceIn(1, 1000)
        val endpoint = "$cleanBase/rest/v1/$table?select=*&limit=$safeLimit"
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("apikey", anonKey)
            setRequestProperty("Authorization", "Bearer $accessToken")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            SyncHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

private data class ResolvedSyncCredentials(
    val supabaseUrl: String,
    val anonKey: String,
    val accessToken: String,
    val viaAuthSession: Boolean
)

/**
 * Bidirectional, offline-first Cloud Sync Coordinator and Outbox Queue.
 * - Never blocks local Room database writes.
 * - Sorts outbound mutations in strict parent-before-child topological dependency order.
 * - Integrates SupabaseAuthClient for automatic JWT refresh and single retry on 401.
 * - Enforces append-only INSERT_ONLY protection for financial_records, audit_events, and automation_logs.
 * - Protects local unpushed edits during bidirectional inbound pull inside a verified Room transaction.
 */
class CloudSyncCoordinator(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val transport: SyncHttpTransport = HttpUrlConnectionSyncTransport(),
    private val dataStore: DataStore<Preferences> = context.syncOutboxDataStore,
    private val supabaseAuthClient: SupabaseAuthClient? = null
) {
    private object Keys {
        val SEALED_CONFIG = stringPreferencesKey("sealed_sync_config_v1")
        val SEALED_OUTBOX = stringPreferencesKey("sealed_sync_outbox_v1")
    }

    val configFlow: Flow<SyncEndpointConfig> = dataStore.data.map { decodeConfig(it) }

    fun observeOutboxForOwner(ownerId: String): Flow<List<SyncOutboxItem>> =
        dataStore.data.map { prefs ->
            if (ownerId.isBlank()) emptyList()
            else decodeOutbox(prefs).filter { it.ownerId == ownerId }.sortedByDescending { it.createdAtEpochMs }
        }

    suspend fun saveSyncConfig(
        supabaseUrl: String,
        supabaseAnonKey: String,
        userAccessToken: String,
        enabled: Boolean
    ): Result<SyncEndpointConfig> {
        val cleanUrl = supabaseUrl.trim()
        if (enabled && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Supabase URL must start with https://"))
        }
        var next = SyncEndpointConfig()
        dataStore.edit { prefs ->
            val current = decodeConfig(prefs)
            next = current.copy(
                supabaseUrl = cleanUrl,
                supabaseAnonKey = supabaseAnonKey.trim(),
                userAccessToken = userAccessToken.trim(),
                enabled = enabled,
                lastSyncNote = if (enabled && cleanUrl.isNotBlank() && userAccessToken.isNotBlank()) {
                    "Free-tier Supabase sync endpoint configured"
                } else {
                    "Local-first vault active (cloud sync disabled or unconfigured)"
                }
            )
            prefs[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(next))
        }
        return Result.success(next)
    }

    suspend fun enqueueLocalMutation(
        ownerId: String,
        entityTable: String,
        entityId: String,
        payloadJson: String,
        idempotencyKey: String = "${entityTable}:${entityId}:${ownerId}"
    ) {
        if (ownerId.isBlank() || entityId.isBlank()) return
        val operation = if (entityTable in APPEND_ONLY_TABLES) "INSERT_ONLY" else "UPSERT"
        val item = SyncOutboxItem(
            id = "syn_${UUID.randomUUID().toString().take(8)}",
            ownerId = ownerId,
            entityTable = entityTable,
            entityId = entityId,
            operation = operation,
            payloadJson = payloadJson,
            idempotencyKey = idempotencyKey,
            attemptCount = 0,
            status = OutboxStatus.PENDING,
            createdAtEpochMs = System.currentTimeMillis()
        )
        dataStore.edit { prefs ->
            val current = decodeOutbox(prefs)
            // Deduplicate pending items with identical idempotencyKey, but never mutate CONFLICT_PROTECTED or INSERT_ONLY ledger rows
            val filtered = current.filterNot {
                it.ownerId == ownerId &&
                    it.idempotencyKey == idempotencyKey &&
                    it.status == OutboxStatus.PENDING &&
                    it.operation != "INSERT_ONLY"
            }
            val alreadyQueuedInsertOnly = current.any {
                it.ownerId == ownerId && it.idempotencyKey == idempotencyKey && it.operation == "INSERT_ONLY"
            }
            val updated = if (operation == "INSERT_ONLY" && alreadyQueuedInsertOnly) {
                current
            } else {
                (listOf(item) + filtered).take(MAX_OUTBOX_ITEMS)
            }
            val arr = JSONArray().apply { updated.forEach { put(it.toJson()) } }
            prefs[Keys.SEALED_OUTBOX] = cryptoBox.encrypt(arr.toString())
        }
    }

    private suspend fun resolveCredentials(config: SyncEndpointConfig): ResolvedSyncCredentials? {
        val authSession = supabaseAuthClient?.currentSession()
        if (authSession != null && authSession.isAuthenticated) {
            val validToken = supabaseAuthClient.getValidAccessToken().getOrNull()
            if (!validToken.isNullOrBlank()) {
                return ResolvedSyncCredentials(
                    supabaseUrl = authSession.supabaseUrl,
                    anonKey = authSession.supabaseAnonKey,
                    accessToken = validToken,
                    viaAuthSession = true
                )
            }
        }
        return if (config.isConfigured) {
            ResolvedSyncCredentials(
                supabaseUrl = config.supabaseUrl,
                anonKey = config.supabaseAnonKey,
                accessToken = config.userAccessToken,
                viaAuthSession = false
            )
        } else {
            null
        }
    }

    suspend fun flushOutbox(ownerId: String): SyncFlushResult {
        val prefs = dataStore.data.first()
        val config = decodeConfig(prefs)
        // Strict parent-before-child topological ordering, then FIFO createdAtEpochMs
        val pending = decodeOutbox(prefs)
            .filter { it.ownerId == ownerId && (it.status == OutboxStatus.PENDING || it.status == OutboxStatus.FAILED) }
            .sortedWith(
                compareBy<SyncOutboxItem>(
                    { TOPOLOGICAL_RANK[it.entityTable] ?: 99 },
                    { it.createdAtEpochMs }
                )
            )

        val creds: ResolvedSyncCredentials = resolveCredentials(config)
            ?: return SyncFlushResult(
                backendStatus = SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED,
                pushedCount = 0,
                skippedProtectedCount = 0,
                failedCount = 0,
                summary = "Local-first mode: ${pending.size} change(s) retained locally until Supabase Auth or Sync endpoint is configured."
            )
        if (pending.isEmpty()) {
            return SyncFlushResult(
                backendStatus = SyncBackendStatus.READY_IDLE,
                pushedCount = 0,
                skippedProtectedCount = 0,
                failedCount = 0,
                summary = "All local workspace records are already synchronized."
            )
        }

        var activeCreds: ResolvedSyncCredentials = creds
        var pushed = 0
        var protectedConflicts = 0
        var failed = 0
        val updatedStatuses = mutableMapOf<String, SyncOutboxItem>()

        for (item in pending) {
            val isInsertOnly = item.operation == "INSERT_ONLY" || item.entityTable in APPEND_ONLY_TABLES
            val normalizedPayload = sanitizeOutboundPayload(item.payloadJson)
            try {
                var resp = transport.pushOutboxRecord(
                    supabaseUrl = activeCreds.supabaseUrl,
                    anonKey = activeCreds.anonKey,
                    accessToken = activeCreds.accessToken,
                    table = item.entityTable,
                    insertOnly = isInsertOnly,
                    payloadJson = normalizedPayload
                )
                if (resp.statusCode == 401 && activeCreds.viaAuthSession && supabaseAuthClient != null) {
                    val refreshed = supabaseAuthClient.refreshSession()
                    if (refreshed.isSuccess) {
                        activeCreds = activeCreds.copy(accessToken = refreshed.getOrThrow().accessToken)
                        resp = transport.pushOutboxRecord(
                            supabaseUrl = activeCreds.supabaseUrl,
                            anonKey = activeCreds.anonKey,
                            accessToken = activeCreds.accessToken,
                            table = item.entityTable,
                            insertOnly = isInsertOnly,
                            payloadJson = normalizedPayload
                        )
                    }
                }
                when {
                    resp.statusCode in 200..299 -> {
                        pushed++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.SYNCED,
                            attemptCount = item.attemptCount + 1,
                            lastError = ""
                        )
                    }
                    resp.statusCode == 409 && isInsertOnly -> {
                        protectedConflicts++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.CONFLICT_PROTECTED,
                            attemptCount = item.attemptCount + 1,
                            lastError = "Remote append-only record preserved (HTTP 409)"
                        )
                    }
                    else -> {
                        failed++
                        updatedStatuses[item.id] = item.copy(
                            status = OutboxStatus.FAILED,
                            attemptCount = item.attemptCount + 1,
                            lastError = "HTTP ${resp.statusCode}"
                        )
                    }
                }
            } catch (e: Exception) {
                failed++
                updatedStatuses[item.id] = item.copy(
                    status = OutboxStatus.FAILED,
                    attemptCount = item.attemptCount + 1,
                    lastError = e.message ?: "Network error"
                )
            }
        }

        val now = System.currentTimeMillis()
        val finalNote = "Synced $pushed, protected $protectedConflicts, failed $failed"
        dataStore.edit { mutable ->
            val latest = decodeOutbox(mutable).map { updatedStatuses[it.id] ?: it }
            val arr = JSONArray().apply { latest.forEach { put(it.toJson()) } }
            mutable[Keys.SEALED_OUTBOX] = cryptoBox.encrypt(arr.toString())

            val cfg = decodeConfig(mutable).copy(
                lastSyncedEpochMs = if (pushed > 0) now else decodeConfig(mutable).lastSyncedEpochMs,
                lastSyncNote = finalNote
            )
            mutable[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(cfg))
        }

        val status = if (failed > 0) SyncBackendStatus.ERROR_RETRYABLE else SyncBackendStatus.SYNCED
        return SyncFlushResult(
            backendStatus = status,
            pushedCount = pushed,
            skippedProtectedCount = protectedConflicts,
            failedCount = failed,
            summary = finalNote
        )
    }

    suspend fun pullRemoteChanges(db: BizChefsDatabase, localOwnerId: String): SyncPullResult {
        if (localOwnerId.isBlank()) {
            return SyncPullResult(
                backendStatus = SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED,
                pulledInsertedCount = 0,
                pulledUpdatedCount = 0,
                protectedLocalPendingCount = 0,
                failedTablesCount = 0,
                summary = "Unlock Owner workspace before pulling remote updates."
            )
        }
        val prefs = dataStore.data.first()
        val config = decodeConfig(prefs)
        var creds = resolveCredentials(config)
            ?: return SyncPullResult(
                backendStatus = SyncBackendStatus.LOCAL_ONLY_UNCONFIGURED,
                pulledInsertedCount = 0,
                pulledUpdatedCount = 0,
                protectedLocalPendingCount = 0,
                failedTablesCount = 0,
                summary = "Local-first mode: remote pull skipped."
            )

        val pendingKeys = decodeOutbox(prefs)
            .filter { it.ownerId == localOwnerId && (it.status == OutboxStatus.PENDING || it.status == OutboxStatus.FAILED) }
            .map { "${it.entityTable}:${it.entityId}" }
            .toSet()

        val remoteTables = mutableMapOf<String, JSONArray>()
        var failedTables = 0

        for (table in PULL_TABLE_ORDER) {
            try {
                var resp = transport.fetchTableRows(
                    supabaseUrl = creds.supabaseUrl,
                    anonKey = creds.anonKey,
                    accessToken = creds.accessToken,
                    table = table
                )
                if (resp.statusCode == 401 && creds.viaAuthSession && supabaseAuthClient != null) {
                    val refreshed = supabaseAuthClient.refreshSession()
                    if (refreshed.isSuccess) {
                        creds = creds.copy(accessToken = refreshed.getOrThrow().accessToken)
                        resp = transport.fetchTableRows(
                            supabaseUrl = creds.supabaseUrl,
                            anonKey = creds.anonKey,
                            accessToken = creds.accessToken,
                            table = table
                        )
                    }
                }
                if (resp.statusCode in 200..299 && resp.body.trim().startsWith("[")) {
                    remoteTables[table] = JSONArray(resp.body)
                } else if (resp.statusCode !in 200..299) {
                    failedTables++
                }
            } catch (_: Exception) {
                failedTables++
            }
        }

        var inserted = 0
        var updated = 0
        var protectedLocal = 0

        db.withTransaction {
            val sdb = db.openHelper.writableDatabase
            val now = System.currentTimeMillis()
            sdb.execSQL(
                "INSERT OR IGNORE INTO `owner_workspaces` (`ownerId`, `ownerName`, `createdAt`, `updatedAt`) VALUES (?, ?, ?, ?)",
                arrayOf<Any?>(localOwnerId, "Owner", now, now)
            )

            // 1. businesses
            remoteTables["businesses"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    if ("businesses:$id" in pendingKeys) {
                        protectedLocal++
                        continue
                    }
                    val exists = rowExists(sdb, "businesses", id)
                    if (!exists) {
                        sdb.execSQL(
                            "INSERT INTO `businesses` (`id`, `ownerId`, `name`, `industry`, `currency`, `description`, `active`, `createdAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                localOwnerId,
                                o.optString("name", "Workspace"),
                                o.optString("industry", "General"),
                                o.optString("currency", "USD"),
                                o.optString("description", ""),
                                if (o.optBoolean("active", true)) 1 else 0,
                                o.optLong("created_at", now)
                            )
                        )
                        inserted++
                    } else {
                        sdb.execSQL(
                            "UPDATE `businesses` SET `name` = ?, `industry` = ?, `description` = ?, `active` = ? WHERE `id` = ? AND `ownerId` = ?",
                            arrayOf<Any?>(
                                o.optString("name", "Workspace"),
                                o.optString("industry", "General"),
                                o.optString("description", ""),
                                if (o.optBoolean("active", true)) 1 else 0,
                                id,
                                localOwnerId
                            )
                        )
                        updated++
                    }
                }
            }

            // 2. business_members
            remoteTables["business_members"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    val bizId = o.optString("business_id").ifBlank { continue }
                    if (!rowOwnedInBusinesses(sdb, bizId, localOwnerId)) continue
                    if ("business_members:$id" in pendingKeys) {
                        protectedLocal++
                        continue
                    }
                    if (!rowExists(sdb, "business_members", id)) {
                        sdb.execSQL(
                            "INSERT INTO `business_members` (`id`, `businessId`, `fullName`, `email`, `role`, `canApproveAgentActions`, `addedAt`) VALUES (?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                bizId,
                                o.optString("full_name", "Member"),
                                o.optString("email", ""),
                                o.optString("role", "VIEWER"),
                                if (o.optBoolean("can_approve_agent_actions", false)) 1 else 0,
                                o.optLong("added_at", now)
                            )
                        )
                        inserted++
                    }
                }
            }

            // 3. ai_agents
            remoteTables["ai_agents"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    val bizId = o.optNullableText("business_id")
                    if (bizId != null && !rowOwnedInBusinesses(sdb, bizId, localOwnerId)) continue
                    if ("ai_agents:$id" in pendingKeys) {
                        protectedLocal++
                        continue
                    }
                    if (!rowExists(sdb, "ai_agents", id)) {
                        sdb.execSQL(
                            "INSERT INTO `ai_agents` (`id`, `ownerId`, `businessId`, `name`, `role`, `responsibilities`, `permissionsCsv`, `requireOwnerApproval`, `status`, `lastActiveAt`, `createdAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                localOwnerId,
                                bizId,
                                o.optString("name", "AI Operator"),
                                o.optString("role", "OPERATIONS_MANAGER"),
                                o.optString("responsibilities", ""),
                                o.optString("permissions_csv", "READ_TASKS"),
                                if (o.optBoolean("require_owner_approval", true)) 1 else 0,
                                o.optString("status", "ACTIVE"),
                                o.optNullableLong("last_active_at"),
                                o.optLong("created_at", now)
                            )
                        )
                        inserted++
                    } else {
                        sdb.execSQL(
                            "UPDATE `ai_agents` SET `status` = ?, `requireOwnerApproval` = ? WHERE `id` = ? AND `ownerId` = ?",
                            arrayOf<Any?>(
                                o.optString("status", "ACTIVE"),
                                if (o.optBoolean("require_owner_approval", true)) 1 else 0,
                                id,
                                localOwnerId
                            )
                        )
                        updated++
                    }
                }
            }

            // 4. business_tasks
            remoteTables["business_tasks"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    val bizId = o.optNullableText("business_id")
                    val agentId = o.optNullableText("assigned_agent_id")?.takeIf { rowExistsForOwner(sdb, "ai_agents", it, localOwnerId) }
                    if (bizId != null && !rowOwnedInBusinesses(sdb, bizId, localOwnerId)) continue
                    if ("business_tasks:$id" in pendingKeys) {
                        protectedLocal++
                        continue
                    }
                    if (!rowExists(sdb, "business_tasks", id)) {
                        sdb.execSQL(
                            "INSERT INTO `business_tasks` (`id`, `businessId`, `assignedAgentId`, `title`, `notes`, `status`, `priority`, `dueAt`, `createdAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                bizId,
                                agentId,
                                o.optString("title", "Task"),
                                o.optString("notes", ""),
                                o.optString("status", "PENDING"),
                                o.optString("priority", "MEDIUM"),
                                o.optLong("due_at", now + 86_400_000L),
                                o.optLong("created_at", now),
                                localOwnerId
                            )
                        )
                        inserted++
                    } else {
                        sdb.execSQL(
                            "UPDATE `business_tasks` SET `title` = ?, `notes` = ?, `status` = ?, `priority` = ? WHERE `id` = ? AND `ownerId` = ?",
                            arrayOf<Any?>(
                                o.optString("title", "Task"),
                                o.optString("notes", ""),
                                o.optString("status", "PENDING"),
                                o.optString("priority", "MEDIUM"),
                                id,
                                localOwnerId
                            )
                        )
                        updated++
                    }
                }
            }

            // 5. financial_records (STRICTLY INSERT OR IGNORE — never overwrite)
            remoteTables["financial_records"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    val bizId = o.optString("business_id").ifBlank { continue }
                    if (!rowOwnedInBusinesses(sdb, bizId, localOwnerId)) continue
                    if (!rowExists(sdb, "financial_records", id)) {
                        sdb.execSQL(
                            "INSERT OR IGNORE INTO `financial_records` (`id`, `businessId`, `entryType`, `title`, `amountCents`, `currency`, `verifiedSource`, `recordedAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                bizId,
                                o.optString("entry_type", "REVENUE"),
                                o.optString("title", "Ledger Entry"),
                                o.optLong("amount_cents", 100L),
                                o.optString("currency", "USD"),
                                o.optString("verified_source", "Cloud Sync"),
                                o.optLong("recorded_at", now)
                            )
                        )
                        inserted++
                    }
                }
            }

            // 6. audit_events (STRICTLY INSERT OR IGNORE)
            remoteTables["audit_events"]?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val id = o.optString("id").ifBlank { continue }
                    val bizId = o.optNullableText("business_id")
                    if (bizId != null && !rowOwnedInBusinesses(sdb, bizId, localOwnerId)) continue
                    if (!rowExists(sdb, "audit_events", id)) {
                        val rawActorRole = o.optString("actor_role", "OWNER")
                        val rawActorId = o.optString("actor_id", localOwnerId)
                        val actorId = if (rawActorRole == "OWNER") localOwnerId else rawActorId
                        if (rawActorRole == "OPERATOR" && !rowExistsForOwner(sdb, "ai_agents", actorId, localOwnerId)) continue
                        sdb.execSQL(
                            "INSERT OR IGNORE INTO `audit_events` (`id`, `actorId`, `actorRole`, `businessId`, `action`, `outcome`, `details`, `timestamp`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                            arrayOf<Any?>(
                                id,
                                actorId,
                                rawActorRole,
                                bizId,
                                o.optString("action", "REMOTE_EVENT"),
                                o.optString("outcome", "SUCCESS"),
                                o.optString("details", ""),
                                o.optLong("timestamp", now),
                                localOwnerId
                            )
                        )
                        inserted++
                    }
                }
            }

            sdb.query("PRAGMA foreign_key_check").use { c ->
                check(!c.moveToFirst()) { "Inbound remote sync failed SQLite foreign_key_check." }
            }
            sdb.query("PRAGMA integrity_check").use { c ->
                check(c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)) {
                    "Inbound remote sync failed SQLite integrity_check."
                }
            }
        }

        val status = if (failedTables > 0) SyncBackendStatus.ERROR_RETRYABLE else SyncBackendStatus.SYNCED
        return SyncPullResult(
            backendStatus = status,
            pulledInsertedCount = inserted,
            pulledUpdatedCount = updated,
            protectedLocalPendingCount = protectedLocal,
            failedTablesCount = failedTables,
            summary = "Pulled +$inserted / ~$updated ($protectedLocal local pending edits protected)"
        )
    }

    suspend fun syncBidirectional(db: BizChefsDatabase, localOwnerId: String): BidirectionalSyncResult {
        val push = flushOutbox(localOwnerId)
        val pull = pullRemoteChanges(db, localOwnerId)
        return BidirectionalSyncResult(push, pull)
    }

    /**
     * Strips local device `ownerId` / `owner_id` keys when they are not canonical Supabase UUIDs
     * so PostgreSQL `DEFAULT auth.uid()` stamps the authenticated JWT user ID cleanly.
     */
    private fun sanitizeOutboundPayload(rawJson: String): String = try {
        val obj = JSONObject(rawJson)
        listOf("ownerId", "owner_id").forEach { key ->
            val v = obj.optString(key, "")
            if (obj.has(key) && !UUID_REGEX.matches(v)) {
                obj.remove(key)
            }
        }
        obj.toString()
    } catch (_: Exception) {
        rawJson
    }

    private fun rowExists(sdb: androidx.sqlite.db.SupportSQLiteDatabase, table: String, id: String): Boolean =
        sdb.query("SELECT 1 FROM `$table` WHERE `id` = ? LIMIT 1", arrayOf(id)).use { it.moveToFirst() }

    private fun rowExistsForOwner(
        sdb: androidx.sqlite.db.SupportSQLiteDatabase,
        table: String,
        id: String,
        ownerId: String
    ): Boolean = sdb.query("SELECT 1 FROM `$table` WHERE `id` = ? AND `ownerId` = ? LIMIT 1", arrayOf(id, ownerId)).use {
        it.moveToFirst()
    }

    private fun rowOwnedInBusinesses(
        sdb: androidx.sqlite.db.SupportSQLiteDatabase,
        bizId: String,
        ownerId: String
    ): Boolean = rowExistsForOwner(sdb, "businesses", bizId, ownerId)

    private fun JSONObject.optNullableText(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotBlank() && it != "null" }

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun decodeConfig(prefs: Preferences): SyncEndpointConfig {
        val sealed = prefs[Keys.SEALED_CONFIG] ?: return SyncEndpointConfig()
        val raw = cryptoBox.decrypt(sealed) ?: return SyncEndpointConfig()
        return try {
            val o = JSONObject(raw)
            SyncEndpointConfig(
                supabaseUrl = o.optString("supabaseUrl", ""),
                supabaseAnonKey = o.optString("supabaseAnonKey", ""),
                userAccessToken = o.optString("userAccessToken", ""),
                enabled = o.optBoolean("enabled", false),
                lastSyncedEpochMs = if (o.has("lastSyncedEpochMs") && !o.isNull("lastSyncedEpochMs")) {
                    o.optLong("lastSyncedEpochMs")
                } else null,
                lastSyncNote = o.optString("lastSyncNote", "Local-first vault active")
            )
        } catch (_: Exception) {
            SyncEndpointConfig()
        }
    }

    private fun encodeConfig(cfg: SyncEndpointConfig): String = JSONObject().apply {
        put("supabaseUrl", cfg.supabaseUrl)
        put("supabaseAnonKey", cfg.supabaseAnonKey)
        put("userAccessToken", cfg.userAccessToken)
        put("enabled", cfg.enabled)
        if (cfg.lastSyncedEpochMs != null) put("lastSyncedEpochMs", cfg.lastSyncedEpochMs)
        else put("lastSyncedEpochMs", JSONObject.NULL)
        put("lastSyncNote", cfg.lastSyncNote)
    }.toString()

    private fun decodeOutbox(prefs: Preferences): List<SyncOutboxItem> {
        val sealed = prefs[Keys.SEALED_OUTBOX] ?: return emptyList()
        val raw = cryptoBox.decrypt(sealed) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { SyncOutboxItem.fromJson(it) }?.let { add(it) }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        val APPEND_ONLY_TABLES = setOf("financial_records", "audit_events", "automation_logs")
        private const val MAX_OUTBOX_ITEMS = 250
        private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

        val TOPOLOGICAL_RANK = mapOf(
            "owner_workspaces" to 0,
            "businesses" to 1,
            "business_members" to 2,
            "ai_agents" to 3,
            "business_tasks" to 4,
            "approval_requests" to 5,
            "financial_records" to 6,
            "automation_rules" to 7,
            "automation_logs" to 8,
            "channel_configs" to 9,
            "notifications" to 10,
            "assistant_messages" to 11,
            "audit_events" to 12
        )

        val PULL_TABLE_ORDER = listOf(
            "businesses",
            "business_members",
            "ai_agents",
            "business_tasks",
            "financial_records",
            "audit_events"
        )
    }
}
