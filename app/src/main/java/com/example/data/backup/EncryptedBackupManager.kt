package com.example.data.backup

import android.util.Base64
import androidx.room.withTransaction
import com.example.data.local.*
import com.example.domain.model.UserRole
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupRecordCounts(
    val businesses: Int = 0,
    val members: Int = 0,
    val agents: Int = 0,
    val tasks: Int = 0,
    val approvals: Int = 0,
    val financialRecords: Int = 0,
    val notifications: Int = 0,
    val auditEvents: Int = 0,
    val automationRules: Int = 0,
    val automationLogs: Int = 0,
    val channelConfigs: Int = 0,
    val assistantMessages: Int = 0,
    val legacyQuarantine: Int = 0
) {
    val totalRecords: Int
        get() = businesses + members + agents + tasks + approvals + financialRecords +
            notifications + auditEvents + automationRules + automationLogs +
            channelConfigs + assistantMessages + legacyQuarantine

    fun toJson(): JSONObject = JSONObject().apply {
        put("businesses", businesses)
        put("members", members)
        put("agents", agents)
        put("tasks", tasks)
        put("approvals", approvals)
        put("financialRecords", financialRecords)
        put("notifications", notifications)
        put("auditEvents", auditEvents)
        put("automationRules", automationRules)
        put("automationLogs", automationLogs)
        put("channelConfigs", channelConfigs)
        put("assistantMessages", assistantMessages)
        put("legacyQuarantine", legacyQuarantine)
    }

    companion object {
        fun fromJson(obj: JSONObject): BackupRecordCounts = BackupRecordCounts(
            businesses = obj.optInt("businesses", 0),
            members = obj.optInt("members", 0),
            agents = obj.optInt("agents", 0),
            tasks = obj.optInt("tasks", 0),
            approvals = obj.optInt("approvals", 0),
            financialRecords = obj.optInt("financialRecords", 0),
            notifications = obj.optInt("notifications", 0),
            auditEvents = obj.optInt("auditEvents", 0),
            automationRules = obj.optInt("automationRules", 0),
            automationLogs = obj.optInt("automationLogs", 0),
            channelConfigs = obj.optInt("channelConfigs", 0),
            assistantMessages = obj.optInt("assistantMessages", 0),
            legacyQuarantine = obj.optInt("legacyQuarantine", 0)
        )
    }
}

data class ExportedBackupResult(
    val archiveBytes: ByteArray,
    val archiveSha256: String,
    val counts: BackupRecordCounts,
    val exportedAtEpochMs: Long
)

data class RestorePreview(
    val archiveOwnerId: String,
    val archiveOwnerName: String,
    val archiveOwnerEmail: String,
    val schemaVersion: Int,
    val exportedAtEpochMs: Long,
    val archiveSha256: String,
    val counts: BackupRecordCounts,
    val duplicateExistingIds: Int,
    val protectedNewerFinancialRecords: Int,
    val ownerMismatchWarning: Boolean
)

data class RestoreResult(
    val insertedRecords: Int,
    val skippedDuplicateRecords: Int,
    val protectedNewerFinancialRecords: Int,
    val archiveSha256: String,
    val restoredOwnerId: String
)

internal class DecryptedBackupSnapshot(
    val archiveOwnerId: String,
    val archiveOwnerName: String,
    val archiveOwnerEmail: String,
    val schemaVersion: Int,
    val exportedAtEpochMs: Long,
    val archiveSha256: String,
    val counts: BackupRecordCounts,
    val payload: JSONObject
)

/**
 * Application-level AES-256-GCM encrypted backup and transactional restore engine:
 * - Exports a consistent logical JSON snapshot inside Room's transaction boundary.
 * - Uses PBKDF2-HMAC-SHA256 (210,000 iterations, random 16-byte salt) to wrap a random 256-bit DEK.
 * - Authenticates the archive header as GCM AAD on both DEK wrap and payload encryption.
 * - Rejects wrong passphrases, truncated headers, corrupted ciphertext, or future schema versions.
 * - Protects append-only & newer financial records and detects duplicate primary keys on restore.
 */
class EncryptedBackupManager(
    private val db: BizChefsDatabase,
    private val vault: VaultPreferences,
    private val historyStore: BackupHistoryStore,
    private val pbkdf2Iterations: Int = DEFAULT_PBKDF2_ITERATIONS
) {
    private val random = SecureRandom()

    suspend fun exportEncryptedBackup(
        passphraseChars: CharArray,
        fileDisplayName: String = "bizchefs-one-backup.bco"
    ): Result<ExportedBackupResult> = exportInternal(passphraseChars, fileDisplayName)

    private suspend fun getSessionSnapshot(): com.example.domain.model.OwnerSession =
        vault.sessionFlow.first()

    private suspend fun exportInternal(
        passphraseChars: CharArray,
        fileDisplayName: String
    ): Result<ExportedBackupResult> {
        var kekBytes: ByteArray? = null
        var dekBytes: ByteArray? = null
        return try {
            validateRecoveryPassphrase(passphraseChars)
            val session = getSessionSnapshot()
            if (!session.isUnlocked || session.ownerId.isBlank()) {
                return Result.failure(IllegalStateException("Unlock Owner workspace before exporting backup."))
            }

            val exportedAt = System.currentTimeMillis()
            val (payloadJson, counts) = buildConsistentLogicalSnapshot(
                ownerId = session.ownerId,
                ownerName = session.ownerName,
                ownerEmail = session.ownerEmail,
                exportedAtEpochMs = exportedAt
            )

            val compressedPayload = gzip(payloadJson.toString().toByteArray(Charsets.UTF_8))

            val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
            val dekWrapIv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }
            val payloadIv = ByteArray(GCM_IV_BYTES).also { random.nextBytes(it) }

            val keyGen = KeyGenerator.getInstance("AES").apply { init(256, random) }
            val dekKey = keyGen.generateKey()
            dekBytes = dekKey.encoded

            kekBytes = deriveKek(passphraseChars, salt, pbkdf2Iterations)
            val kekKey = SecretKeySpec(kekBytes, "AES")

            // Header metadata authenticated via GCM AAD (contains everything except wrappedDek, or we authenticate canonical pre-header)
            val aadMetadataJson = JSONObject().apply {
                put("magic", MAGIC_TEXT)
                put("formatVersion", FORMAT_VERSION)
                put("cipher", CIPHER_NAME)
                put("kdf", KDF_NAME)
                put("iterations", pbkdf2Iterations)
                put("saltB64", Base64.encodeToString(salt, Base64.NO_WRAP))
                put("dekWrapIvB64", Base64.encodeToString(dekWrapIv, Base64.NO_WRAP))
                put("payloadIvB64", Base64.encodeToString(payloadIv, Base64.NO_WRAP))
                put("schemaVersion", SUPPORTED_SCHEMA_VERSION)
                put("ownerId", session.ownerId)
                put("ownerName", session.ownerName)
                put("exportedAtEpochMs", exportedAt)
                put("counts", counts.toJson())
            }
            val aadBytes = aadMetadataJson.toString().toByteArray(Charsets.UTF_8)

            val wrapCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            wrapCipher.init(Cipher.ENCRYPT_MODE, kekKey, GCMParameterSpec(GCM_TAG_BITS, dekWrapIv))
            wrapCipher.updateAAD(aadBytes)
            val wrappedDek = wrapCipher.doFinal(dekBytes)

            val payloadCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            payloadCipher.init(Cipher.ENCRYPT_MODE, dekKey, GCMParameterSpec(GCM_TAG_BITS, payloadIv))
            payloadCipher.updateAAD(aadBytes)
            val encryptedPayload = payloadCipher.doFinal(compressedPayload)

            val envelopeHeaderJson = JSONObject(aadMetadataJson.toString()).apply {
                put("wrappedDekB64", Base64.encodeToString(wrappedDek, Base64.NO_WRAP))
            }
            val headerBytes = envelopeHeaderJson.toString().toByteArray(Charsets.UTF_8)
            require(headerBytes.size <= MAX_HEADER_BYTES) { "Archive header exceeds safety bound." }

            val out = ByteArrayOutputStream(MAGIC_BYTES.size + 4 + headerBytes.size + encryptedPayload.size)
            out.write(MAGIC_BYTES)
            out.write(ByteBuffer.allocate(4).putInt(headerBytes.size).array())
            out.write(headerBytes)
            out.write(encryptedPayload)

            val archiveBytes = out.toByteArray()
            val archiveSha = sha256BytesHex(archiveBytes)

            historyStore.record(
                ownerId = session.ownerId,
                actionType = BackupActionType.EXPORT,
                fileName = fileDisplayName,
                archiveSha256 = archiveSha,
                totalRecords = counts.totalRecords,
                succeeded = true,
                summary = "Encrypted export (${counts.totalRecords} records)",
                timestampEpochMs = exportedAt
            )
            Result.success(
                ExportedBackupResult(
                    archiveBytes = archiveBytes,
                    archiveSha256 = archiveSha,
                    counts = counts,
                    exportedAtEpochMs = exportedAt
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            passphraseChars.fill('\u0000')
            kekBytes?.fill(0)
            dekBytes?.fill(0)
        }
    }

    suspend fun inspectAndVerifyArchive(
        archiveBytes: ByteArray,
        passphraseChars: CharArray,
        fileDisplayName: String = "backup.bco"
    ): Result<RestorePreview> {
        val currentSession = getSessionSnapshot()
        return try {
            val snapshot = decryptAndValidateSnapshot(archiveBytes, passphraseChars)
            val (dupCount, newerFinCount) = analyzeConflictsAgainstLocalDb(snapshot)
            val ownerMismatch = currentSession.isConfigured &&
                currentSession.ownerId.isNotBlank() &&
                currentSession.ownerId != snapshot.archiveOwnerId

            if (currentSession.isUnlocked && currentSession.ownerId.isNotBlank()) {
                historyStore.record(
                    ownerId = currentSession.ownerId,
                    actionType = BackupActionType.VERIFY,
                    fileName = fileDisplayName,
                    archiveSha256 = snapshot.archiveSha256,
                    totalRecords = snapshot.counts.totalRecords,
                    succeeded = true,
                    summary = "Integrity verified (${snapshot.counts.totalRecords} records)"
                )
            }

            Result.success(
                RestorePreview(
                    archiveOwnerId = snapshot.archiveOwnerId,
                    archiveOwnerName = snapshot.archiveOwnerName,
                    archiveOwnerEmail = snapshot.archiveOwnerEmail,
                    schemaVersion = snapshot.schemaVersion,
                    exportedAtEpochMs = snapshot.exportedAtEpochMs,
                    archiveSha256 = snapshot.archiveSha256,
                    counts = snapshot.counts,
                    duplicateExistingIds = dupCount,
                    protectedNewerFinancialRecords = newerFinCount,
                    ownerMismatchWarning = ownerMismatch
                )
            )
        } catch (e: Exception) {
            if (currentSession.isUnlocked && currentSession.ownerId.isNotBlank()) {
                val sha = if (archiveBytes.isNotEmpty()) sha256BytesHex(archiveBytes) else ""
                historyStore.record(
                    ownerId = currentSession.ownerId,
                    actionType = BackupActionType.VERIFY,
                    fileName = fileDisplayName,
                    archiveSha256 = sha,
                    totalRecords = 0,
                    succeeded = false,
                    summary = e.message ?: "Verification failed"
                )
            }
            Result.failure(e)
        } finally {
            passphraseChars.fill('\u0000')
        }
    }

    /**
     * Restores an encrypted archive into either an already-unlocked matching owner workspace,
     * OR an unconfigured clean installation (binding the destination vault to newDevicePin).
     */
    suspend fun restoreFromArchive(
        archiveBytes: ByteArray,
        passphraseChars: CharArray,
        fileDisplayName: String = "backup.bco",
        newDevicePinChars: CharArray? = null
    ): Result<RestoreResult> {
        return try {
            val snapshot = decryptAndValidateSnapshot(archiveBytes, passphraseChars)
            val preSession = getSessionSnapshot()

            val targetOwnerId = snapshot.archiveOwnerId
            if (preSession.isConfigured) {
                if (!preSession.isUnlocked) {
                    return Result.failure(SecurityException("Owner workspace must be unlocked before restoring."))
                }
                if (preSession.ownerId != targetOwnerId) {
                    return Result.failure(
                        SecurityException(
                            "Backup belongs to owner '${snapshot.archiveOwnerId}' and cannot overwrite workspace '${preSession.ownerId}'."
                        )
                    )
                }
            } else {
                val pin = newDevicePinChars
                    ?: return Result.failure(IllegalArgumentException("Enter a 4–8 digit device PIN to bind your restored vault."))
                val pinStr = String(pin).trim()
                if (pinStr.length !in 4..8 || !pinStr.all { it.isDigit() }) {
                    pin.fill('\u0000')
                    return Result.failure(IllegalArgumentException("Device PIN must be 4–8 digits."))
                }
                val initRes = vault.initializeRestoredOwner(
                    ownerId = snapshot.archiveOwnerId,
                    name = snapshot.archiveOwnerName,
                    email = snapshot.archiveOwnerEmail,
                    pinChars = pin
                )
                if (initRes.isFailure) {
                    return Result.failure(initRes.exceptionOrNull() ?: IllegalStateException("Unable to bind restored workspace."))
                }
            }

            val (_, protectedNewerFin) = analyzeConflictsAgainstLocalDb(snapshot)
            val (inserted, skipped) = applySnapshotTransactionally(snapshot)

            historyStore.record(
                ownerId = targetOwnerId,
                actionType = BackupActionType.RESTORE,
                fileName = fileDisplayName,
                archiveSha256 = snapshot.archiveSha256,
                totalRecords = inserted,
                succeeded = true,
                summary = "Restored $inserted new, skipped $skipped duplicates, protected $protectedNewerFin newer ledger rows"
            )

            Result.success(
                RestoreResult(
                    insertedRecords = inserted,
                    skippedDuplicateRecords = skipped,
                    protectedNewerFinancialRecords = protectedNewerFin,
                    archiveSha256 = snapshot.archiveSha256,
                    restoredOwnerId = targetOwnerId
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            passphraseChars.fill('\u0000')
            newDevicePinChars?.fill('\u0000')
        }
    }

    private suspend fun buildConsistentLogicalSnapshot(
        ownerId: String,
        ownerName: String,
        ownerEmail: String,
        exportedAtEpochMs: Long
    ): Pair<JSONObject, BackupRecordCounts> = db.withTransaction {
        val sdb = db.openHelper.readableDatabase

        val workspaceObj = JSONObject().apply {
            sdb.query("SELECT ownerId, ownerName, createdAt, updatedAt FROM owner_workspaces WHERE ownerId = ? LIMIT 1", arrayOf(ownerId)).use { c ->
                if (c.moveToFirst()) {
                    put("ownerId", c.getString(0))
                    put("ownerName", c.getString(1))
                    put("createdAt", c.getLong(2))
                    put("updatedAt", c.getLong(3))
                } else {
                    put("ownerId", ownerId)
                    put("ownerName", ownerName)
                    put("createdAt", exportedAtEpochMs)
                    put("updatedAt", exportedAtEpochMs)
                }
            }
        }

        val businesses = queryToJsonArray(
            sdb,
            "SELECT id, ownerId, name, industry, currency, description, active, createdAt FROM businesses WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val members = queryToJsonArray(
            sdb,
            """
            SELECT m.id, m.businessId, m.fullName, m.email, m.role, m.canApproveAgentActions, m.addedAt
            FROM business_members m
            INNER JOIN businesses b ON b.id = m.businessId
            WHERE b.ownerId = ?
            ORDER BY m.addedAt ASC
            """.trimIndent(),
            arrayOf(ownerId)
        )
        val agents = queryToJsonArray(
            sdb,
            "SELECT id, ownerId, businessId, name, role, responsibilities, permissionsCsv, requireOwnerApproval, status, lastActiveAt, createdAt FROM ai_agents WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val tasks = queryToJsonArray(
            sdb,
            "SELECT id, businessId, assignedAgentId, title, notes, status, priority, dueAt, createdAt, ownerId FROM business_tasks WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val approvals = queryToJsonArray(
            sdb,
            """
            SELECT ar.id, ar.businessId, ar.agentId, ar.agentName, ar.actionId, ar.actionType, ar.summary, ar.payloadJson, ar.payloadHash, ar.status, ar.expiresAt, ar.createdAt, ar.resolvedAt, ar.resolvedBy, ar.executionOutcome
            FROM approval_requests ar
            INNER JOIN ai_agents a ON a.id = ar.agentId
            WHERE a.ownerId = ?
              AND (ar.businessId IS NULL OR EXISTS (SELECT 1 FROM businesses b WHERE b.id = ar.businessId AND b.ownerId = ?))
            ORDER BY ar.createdAt ASC
            """.trimIndent(),
            arrayOf(ownerId, ownerId)
        )
        val financial = queryToJsonArray(
            sdb,
            """
            SELECT fr.id, fr.businessId, fr.entryType, fr.title, fr.amountCents, fr.currency, fr.verifiedSource, fr.recordedAt
            FROM financial_records fr
            INNER JOIN businesses b ON b.id = fr.businessId
            WHERE b.ownerId = ?
            ORDER BY fr.recordedAt ASC
            """.trimIndent(),
            arrayOf(ownerId)
        )
        val notifications = queryToJsonArray(
            sdb,
            "SELECT id, businessId, title, body, severity, isRead, createdAt, ownerId FROM notifications WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val audits = queryToJsonArray(
            sdb,
            "SELECT id, actorId, actorRole, businessId, action, outcome, details, timestamp, ownerId FROM audit_events WHERE ownerId = ? ORDER BY timestamp ASC",
            arrayOf(ownerId)
        )
        val rules = queryToJsonArray(
            sdb,
            "SELECT id, businessId, name, trigger, conditionText, action, requireApproval, enabled, maxRetries, lastRunAt, createdAt, ownerId FROM automation_rules WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val logs = queryToJsonArray(
            sdb,
            "SELECT id, ruleId, ruleName, businessId, idempotencyKey, outcome, attemptCount, succeeded, message, timestamp, ownerId FROM automation_logs WHERE ownerId = ? ORDER BY timestamp ASC",
            arrayOf(ownerId)
        )
        val channels = queryToJsonArray(
            sdb,
            "SELECT id, ownerId, channelName, configuredAccount, connected, updatedAt FROM channel_configs WHERE ownerId = ? ORDER BY channelName ASC",
            arrayOf(ownerId)
        )
        val messages = queryToJsonArray(
            sdb,
            "SELECT id, conversationKey, sender, agentId, agentName, businessId, text, kind, actionId, proposedToolName, proposedToolPayload, payloadHash, approvalId, actionResolved, createdAt, ownerId FROM assistant_messages WHERE ownerId = ? ORDER BY createdAt ASC",
            arrayOf(ownerId)
        )
        val quarantine = queryToJsonArray(
            sdb,
            "SELECT id, sourceTable, sourceRowId, missingParentTable, missingParentId, resolution, reason, rawRowPayload, quarantinedAt, ownerId FROM legacy_quarantine WHERE ownerId = ? ORDER BY quarantinedAt ASC",
            arrayOf(ownerId)
        )

        val counts = BackupRecordCounts(
            businesses = businesses.length(),
            members = members.length(),
            agents = agents.length(),
            tasks = tasks.length(),
            approvals = approvals.length(),
            financialRecords = financial.length(),
            notifications = notifications.length(),
            auditEvents = audits.length(),
            automationRules = rules.length(),
            automationLogs = logs.length(),
            channelConfigs = channels.length(),
            assistantMessages = messages.length(),
            legacyQuarantine = quarantine.length()
        )

        val payload = JSONObject().apply {
            put("snapshotVersion", 1)
            put("schemaVersion", SUPPORTED_SCHEMA_VERSION)
            put("exportedAtEpochMs", exportedAtEpochMs)
            put("ownerId", ownerId)
            put("ownerName", ownerName)
            put("ownerEmail", ownerEmail)
            put("ownerWorkspace", workspaceObj)
            put("businesses", businesses)
            put("businessMembers", members)
            put("aiAgents", agents)
            put("businessTasks", tasks)
            put("approvalRequests", approvals)
            put("financialRecords", financial)
            put("notifications", notifications)
            put("auditEvents", audits)
            put("automationRules", rules)
            put("automationLogs", logs)
            put("channelConfigs", channels)
            put("assistantMessages", messages)
            put("legacyQuarantine", quarantine)
        }
        payload to counts
    }

    private fun decryptAndValidateSnapshot(
        archiveBytes: ByteArray,
        passphraseChars: CharArray
    ): DecryptedBackupSnapshot {
        if (archiveBytes.size <= MAGIC_BYTES.size + 4 || archiveBytes.size > MAX_ARCHIVE_BYTES) {
            throw IllegalArgumentException("Backup archive is missing, corrupted, or exceeds maximum size.")
        }
        val magic = archiveBytes.copyOfRange(0, MAGIC_BYTES.size)
        if (!magic.contentEquals(MAGIC_BYTES)) {
            throw IllegalArgumentException("Unsupported file format: not a BizChefs One encrypted backup.")
        }
        val headerLength = ByteBuffer.wrap(archiveBytes, MAGIC_BYTES.size, 4).int
        val headerStart = MAGIC_BYTES.size + 4
        if (headerLength <= 0 || headerLength > MAX_HEADER_BYTES || headerStart + headerLength >= archiveBytes.size) {
            throw IllegalArgumentException("Corrupted backup archive header length.")
        }
        val headerBytes = archiveBytes.copyOfRange(headerStart, headerStart + headerLength)
        val encryptedPayload = archiveBytes.copyOfRange(headerStart + headerLength, archiveBytes.size)

        val headerJson = JSONObject(String(headerBytes, Charsets.UTF_8))
        val formatVersion = headerJson.optInt("formatVersion", -1)
        if (formatVersion != FORMAT_VERSION) {
            throw IllegalArgumentException("Unsupported backup archive version: $formatVersion")
        }
        val schemaVersion = headerJson.optInt("schemaVersion", -1)
        if (schemaVersion !in 1..SUPPORTED_SCHEMA_VERSION) {
            throw IllegalArgumentException("Unsupported backup database schema version: $schemaVersion")
        }
        val kdf = headerJson.optString("kdf")
        val cipherName = headerJson.optString("cipher")
        val iterations = headerJson.optInt("iterations", -1)
        if (kdf != KDF_NAME || cipherName != CIPHER_NAME || iterations !in MIN_PBKDF2_ITERATIONS..MAX_PBKDF2_ITERATIONS) {
            throw SecurityException("Unsupported or unsafe cryptographic parameters in archive header.")
        }

        val wrappedDekB64 = headerJson.optString("wrappedDekB64")
        val salt = Base64.decode(headerJson.optString("saltB64"), Base64.NO_WRAP)
        val dekWrapIv = Base64.decode(headerJson.optString("dekWrapIvB64"), Base64.NO_WRAP)
        val payloadIv = Base64.decode(headerJson.optString("payloadIvB64"), Base64.NO_WRAP)
        val wrappedDek = Base64.decode(wrappedDekB64, Base64.NO_WRAP)
        if (salt.size < 16 || dekWrapIv.size != GCM_IV_BYTES || payloadIv.size != GCM_IV_BYTES || wrappedDek.size <= 16) {
            throw IllegalArgumentException("Invalid cryptographic header metadata.")
        }

        // Reconstruct exact pre-wrapped AAD JSON identically to export
        val aadJson = JSONObject(String(headerBytes, Charsets.UTF_8)).apply {
            remove("wrappedDekB64")
        }
        val aadBytes = aadJson.toString().toByteArray(Charsets.UTF_8)

        var kekBytes: ByteArray? = null
        var dekBytes: ByteArray? = null
        try {
            kekBytes = deriveKek(passphraseChars, salt, iterations)
            val kekKey = SecretKeySpec(kekBytes, "AES")
            val unwrapCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            unwrapCipher.init(Cipher.DECRYPT_MODE, kekKey, GCMParameterSpec(GCM_TAG_BITS, dekWrapIv))
            unwrapCipher.updateAAD(aadBytes)
            dekBytes = try {
                unwrapCipher.doFinal(wrappedDek)
            } catch (_: AEADBadTagException) {
                throw SecurityException("Incorrect recovery passphrase or tampered archive header.")
            }

            val dekKey = SecretKeySpec(dekBytes, "AES")
            val payloadCipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            payloadCipher.init(Cipher.DECRYPT_MODE, dekKey, GCMParameterSpec(GCM_TAG_BITS, payloadIv))
            payloadCipher.updateAAD(aadBytes)
            val compressedPayload = try {
                payloadCipher.doFinal(encryptedPayload)
            } catch (_: AEADBadTagException) {
                throw SecurityException("Backup payload integrity verification failed.")
            }

            val rawJson = String(gunzipBounded(compressedPayload), Charsets.UTF_8)
            val payload = JSONObject(rawJson)
            val payloadOwnerId = payload.optString("ownerId").trim()
            val headerOwnerId = headerJson.optString("ownerId").trim()
            if (payloadOwnerId.isBlank() || payloadOwnerId != headerOwnerId) {
                throw SecurityException("Backup owner identity mismatch inside archive.")
            }

            val counts = BackupRecordCounts(
                businesses = payload.optJSONArray("businesses")?.length() ?: 0,
                members = payload.optJSONArray("businessMembers")?.length() ?: 0,
                agents = payload.optJSONArray("aiAgents")?.length() ?: 0,
                tasks = payload.optJSONArray("businessTasks")?.length() ?: 0,
                approvals = payload.optJSONArray("approvalRequests")?.length() ?: 0,
                financialRecords = payload.optJSONArray("financialRecords")?.length() ?: 0,
                notifications = payload.optJSONArray("notifications")?.length() ?: 0,
                auditEvents = payload.optJSONArray("auditEvents")?.length() ?: 0,
                automationRules = payload.optJSONArray("automationRules")?.length() ?: 0,
                automationLogs = payload.optJSONArray("automationLogs")?.length() ?: 0,
                channelConfigs = payload.optJSONArray("channelConfigs")?.length() ?: 0,
                assistantMessages = payload.optJSONArray("assistantMessages")?.length() ?: 0,
                legacyQuarantine = payload.optJSONArray("legacyQuarantine")?.length() ?: 0
            )

            return DecryptedBackupSnapshot(
                archiveOwnerId = payloadOwnerId,
                archiveOwnerName = payload.optString("ownerName").ifBlank { "Owner" },
                archiveOwnerEmail = payload.optString("ownerEmail"),
                schemaVersion = schemaVersion,
                exportedAtEpochMs = payload.optLong("exportedAtEpochMs", 0L),
                archiveSha256 = sha256BytesHex(archiveBytes),
                counts = counts,
                payload = payload
            )
        } finally {
            kekBytes?.fill(0)
            dekBytes?.fill(0)
        }
    }

    private suspend fun analyzeConflictsAgainstLocalDb(
        snapshot: DecryptedBackupSnapshot
    ): Pair<Int, Int> = db.withTransaction {
        val sdb = db.openHelper.readableDatabase
        var duplicateCount = 0

        val idTablePairs = listOf(
            "businesses" to "businesses",
            "businessMembers" to "business_members",
            "aiAgents" to "ai_agents",
            "businessTasks" to "business_tasks",
            "approvalRequests" to "approval_requests",
            "financialRecords" to "financial_records",
            "notifications" to "notifications",
            "auditEvents" to "audit_events",
            "automationRules" to "automation_rules",
            "automationLogs" to "automation_logs",
            "channelConfigs" to "channel_configs",
            "assistantMessages" to "assistant_messages",
            "legacyQuarantine" to "legacy_quarantine"
        )
        for ((jsonKey, table) in idTablePairs) {
            val arr = snapshot.payload.optJSONArray(jsonKey) ?: continue
            for (i in 0 until arr.length()) {
                val id = arr.getJSONObject(i).optString("id")
                if (id.isNotBlank() && rowExistsById(sdb, table, id)) {
                    duplicateCount++
                }
            }
        }

        var newerFinCount = 0
        sdb.query(
            """
            SELECT COUNT(*) FROM financial_records fr
            INNER JOIN businesses b ON b.id = fr.businessId
            WHERE b.ownerId = ? AND fr.recordedAt > ?
            """.trimIndent(),
            arrayOf(snapshot.archiveOwnerId, snapshot.exportedAtEpochMs.toString())
        ).use { c ->
            if (c.moveToFirst()) newerFinCount = c.getInt(0)
        }

        duplicateCount to newerFinCount
    }

    private suspend fun applySnapshotTransactionally(
        snapshot: DecryptedBackupSnapshot
    ): Pair<Int, Int> = db.withTransaction {
        val sdb = db.openHelper.writableDatabase
        val ownerId = snapshot.archiveOwnerId
        var inserted = 0
        var skipped = 0

        val ws = snapshot.payload.optJSONObject("ownerWorkspace")
        val wsCreatedAt = ws?.takeIf { it.has("createdAt") && !it.isNull("createdAt") }?.optLong("createdAt")
            ?: snapshot.exportedAtEpochMs
        val wsUpdatedAt = ws?.takeIf { it.has("updatedAt") && !it.isNull("updatedAt") }?.optLong("updatedAt")
            ?: System.currentTimeMillis()
        sdb.execSQL(
            "INSERT OR IGNORE INTO `owner_workspaces` (`ownerId`, `ownerName`, `createdAt`, `updatedAt`) VALUES (?, ?, ?, ?)",
            arrayOf<Any?>(
                ownerId,
                ws?.optString("ownerName")?.ifBlank { snapshot.archiveOwnerName } ?: snapshot.archiveOwnerName,
                wsCreatedAt,
                wsUpdatedAt
            )
        )

        snapshot.payload.optJSONArray("businesses")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "businesses", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `businesses` (`id`, `ownerId`, `name`, `industry`, `currency`, `description`, `active`, `createdAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, ownerId, o.getString("name"), o.getString("industry"), o.getString("currency"), o.getString("description"), o.getInt("active"), o.getLong("createdAt"))
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("businessMembers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "business_members", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `business_members` (`id`, `businessId`, `fullName`, `email`, `role`, `canApproveAgentActions`, `addedAt`) VALUES (?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("businessId"), o.getString("fullName"), o.getString("email"), o.getString("role"), o.getInt("canApproveAgentActions"), o.getLong("addedAt"))
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("aiAgents")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "ai_agents", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `ai_agents` (`id`, `ownerId`, `businessId`, `name`, `role`, `responsibilities`, `permissionsCsv`, `requireOwnerApproval`, `status`, `lastActiveAt`, `createdAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, ownerId, o.optStringOrNull("businessId"), o.getString("name"), o.getString("role"), o.getString("responsibilities"), o.getString("permissionsCsv"), o.getInt("requireOwnerApproval"), o.getString("status"), o.optLongOrNull("lastActiveAt"), o.getLong("createdAt"))
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("businessTasks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "business_tasks", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `business_tasks` (`id`, `businessId`, `assignedAgentId`, `title`, `notes`, `status`, `priority`, `dueAt`, `createdAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.optStringOrNull("businessId"), o.optStringOrNull("assignedAgentId"), o.getString("title"), o.getString("notes"), o.getString("status"), o.getString("priority"), o.getLong("dueAt"), o.getLong("createdAt"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("approvalRequests")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                val actionId = o.getString("actionId")
                val exists = rowExistsById(sdb, "approval_requests", id) ||
                    rowExistsByColumn(sdb, "approval_requests", "actionId", actionId)
                if (exists) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `approval_requests` (`id`, `businessId`, `agentId`, `agentName`, `actionId`, `actionType`, `summary`, `payloadJson`, `payloadHash`, `status`, `expiresAt`, `createdAt`, `resolvedAt`, `resolvedBy`, `executionOutcome`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.optStringOrNull("businessId"), o.getString("agentId"), o.getString("agentName"), actionId, o.getString("actionType"), o.getString("summary"), o.getString("payloadJson"), o.getString("payloadHash"), o.getString("status"), o.getLong("expiresAt"), o.getLong("createdAt"), o.optLongOrNull("resolvedAt"), o.optStringOrNull("resolvedBy"), o.optStringOrNull("executionOutcome"))
                    )
                    inserted++
                }
            }
        }

        // Financial records are append-only: existing & newer rows are strictly never overwritten.
        snapshot.payload.optJSONArray("financialRecords")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "financial_records", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `financial_records` (`id`, `businessId`, `entryType`, `title`, `amountCents`, `currency`, `verifiedSource`, `recordedAt`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("businessId"), o.getString("entryType"), o.getString("title"), o.getLong("amountCents"), o.getString("currency"), o.getString("verifiedSource"), o.getLong("recordedAt"))
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("notifications")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "notifications", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `notifications` (`id`, `businessId`, `title`, `body`, `severity`, `isRead`, `createdAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.optStringOrNull("businessId"), o.getString("title"), o.getString("body"), o.getString("severity"), o.getInt("isRead"), o.getLong("createdAt"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("auditEvents")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "audit_events", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `audit_events` (`id`, `actorId`, `actorRole`, `businessId`, `action`, `outcome`, `details`, `timestamp`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("actorId"), o.getString("actorRole"), o.optStringOrNull("businessId"), o.getString("action"), o.getString("outcome"), o.getString("details"), o.getLong("timestamp"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("automationRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "automation_rules", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `automation_rules` (`id`, `businessId`, `name`, `trigger`, `conditionText`, `action`, `requireApproval`, `enabled`, `maxRetries`, `lastRunAt`, `createdAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.optStringOrNull("businessId"), o.getString("name"), o.getString("trigger"), o.getString("conditionText"), o.getString("action"), o.getInt("requireApproval"), o.getInt("enabled"), o.getInt("maxRetries"), o.optLongOrNull("lastRunAt"), o.getLong("createdAt"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("automationLogs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                val key = o.getString("idempotencyKey")
                val idempotentDup = sdb.query(
                    "SELECT 1 FROM `automation_logs` WHERE idempotencyKey = ? AND ownerId = ? LIMIT 1",
                    arrayOf(key, ownerId)
                ).use { it.moveToFirst() }
                if (rowExistsById(sdb, "automation_logs", id) || idempotentDup) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `automation_logs` (`id`, `ruleId`, `ruleName`, `businessId`, `idempotencyKey`, `outcome`, `attemptCount`, `succeeded`, `message`, `timestamp`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("ruleId"), o.getString("ruleName"), o.optStringOrNull("businessId"), key, o.getString("outcome"), o.getInt("attemptCount"), o.getInt("succeeded"), o.getString("message"), o.getLong("timestamp"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("channelConfigs")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                val channelName = o.getString("channelName")
                val ownerChannelExists = sdb.query(
                    "SELECT 1 FROM `channel_configs` WHERE ownerId = ? AND channelName = ? LIMIT 1",
                    arrayOf(ownerId, channelName)
                ).use { it.moveToFirst() }
                if (rowExistsById(sdb, "channel_configs", id) || ownerChannelExists) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `channel_configs` (`id`, `ownerId`, `channelName`, `configuredAccount`, `connected`, `updatedAt`) VALUES (?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, ownerId, channelName, o.getString("configuredAccount"), o.getInt("connected"), o.getLong("updatedAt"))
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("assistantMessages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "assistant_messages", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `assistant_messages` (`id`, `conversationKey`, `sender`, `agentId`, `agentName`, `businessId`, `text`, `kind`, `actionId`, `proposedToolName`, `proposedToolPayload`, `payloadHash`, `approvalId`, `actionResolved`, `createdAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("conversationKey"), o.getString("sender"), o.optStringOrNull("agentId"), o.getString("agentName"), o.optStringOrNull("businessId"), o.getString("text"), o.getString("kind"), o.optStringOrNull("actionId"), o.optStringOrNull("proposedToolName"), o.optStringOrNull("proposedToolPayload"), o.optStringOrNull("payloadHash"), o.optStringOrNull("approvalId"), o.getInt("actionResolved"), o.getLong("createdAt"), ownerId)
                    )
                    inserted++
                }
            }
        }

        snapshot.payload.optJSONArray("legacyQuarantine")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.getString("id")
                if (rowExistsById(sdb, "legacy_quarantine", id)) {
                    skipped++
                } else {
                    sdb.execSQL(
                        "INSERT INTO `legacy_quarantine` (`id`, `sourceTable`, `sourceRowId`, `missingParentTable`, `missingParentId`, `resolution`, `reason`, `rawRowPayload`, `quarantinedAt`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                        arrayOf<Any?>(id, o.getString("sourceTable"), o.getString("sourceRowId"), o.getString("missingParentTable"), o.optStringOrNull("missingParentId"), o.getString("resolution"), o.getString("reason"), o.getString("rawRowPayload"), o.getLong("quarantinedAt"), ownerId)
                    )
                    inserted++
                }
            }
        }

        // Record immutable restore audit event inside the same verified transaction
        sdb.execSQL(
            "INSERT INTO `audit_events` (`id`, `actorId`, `actorRole`, `businessId`, `action`, `outcome`, `details`, `timestamp`, `ownerId`) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            arrayOf<Any?>(
                "aud_${UUID.randomUUID().toString().take(8)}",
                ownerId,
                UserRole.OWNER.name,
                null,
                "BACKUP_RESTORED",
                "SUCCESS",
                "Restored $inserted records (skipped $skipped duplicates, archive SHA256 ${snapshot.archiveSha256.take(12)})",
                System.currentTimeMillis(),
                ownerId
            )
        )

        sdb.query("PRAGMA foreign_key_check").use { c ->
            check(!c.moveToFirst()) { "Restored data failed SQLite foreign_key_check." }
        }
        sdb.query("PRAGMA integrity_check").use { c ->
            check(c.moveToFirst() && c.getString(0).equals("ok", ignoreCase = true)) {
                "Restored database failed SQLite integrity_check."
            }
        }

        inserted to skipped
    }

    private fun validateRecoveryPassphrase(passphraseChars: CharArray) {
        val len = passphraseChars.size
        require(len >= MIN_PASSPHRASE_LENGTH) {
            "Recovery passphrase must be at least $MIN_PASSPHRASE_LENGTH characters."
        }
        require(!passphraseChars.all { it.isWhitespace() }) {
            "Recovery passphrase cannot be blank."
        }
    }

    private fun deriveKek(passphrase: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance(KDF_NAME)
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun gzip(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(input) }
        return out.toByteArray()
    }

    private fun gunzipBounded(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        GZIPInputStream(ByteArrayInputStream(input)).use { gz ->
            while (true) {
                val read = gz.read(buf)
                if (read <= 0) break
                total += read
                require(total <= MAX_DECOMPRESSED_BYTES) {
                    "Backup payload exceeds maximum decompressed safety limit."
                }
                out.write(buf, 0, read)
            }
        }
        return out.toByteArray()
    }

    private fun queryToJsonArray(
        sdb: androidx.sqlite.db.SupportSQLiteDatabase,
        sql: String,
        args: Array<String>
    ): JSONArray {
        val arr = JSONArray()
        sdb.query(sql, args).use { c ->
            val colCount = c.columnCount
            while (c.moveToNext()) {
                val obj = JSONObject()
                for (i in 0 until colCount) {
                    val colName = c.getColumnName(i)
                    when (c.getType(i)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> obj.put(colName, JSONObject.NULL)
                        android.database.Cursor.FIELD_TYPE_INTEGER -> obj.put(colName, c.getLong(i))
                        android.database.Cursor.FIELD_TYPE_FLOAT -> obj.put(colName, c.getDouble(i))
                        android.database.Cursor.FIELD_TYPE_STRING -> obj.put(colName, c.getString(i))
                        android.database.Cursor.FIELD_TYPE_BLOB -> obj.put(
                            colName,
                            Base64.encodeToString(c.getBlob(i), Base64.NO_WRAP)
                        )
                    }
                }
                arr.put(obj)
            }
        }
        return arr
    }

    private fun rowExistsById(
        sdb: androidx.sqlite.db.SupportSQLiteDatabase,
        table: String,
        id: String
    ): Boolean = rowExistsByColumn(sdb, table, "id", id)

    private fun rowExistsByColumn(
        sdb: androidx.sqlite.db.SupportSQLiteDatabase,
        table: String,
        col: String,
        value: String
    ): Boolean = sdb.query("SELECT 1 FROM `$table` WHERE `$col` = ? LIMIT 1", arrayOf(value)).use {
        it.moveToFirst()
    }

    private fun sha256BytesHex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key)

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    companion object {
        private val MAGIC_BYTES = "BCO_ENC1".toByteArray(Charsets.US_ASCII)
        private const val MAGIC_TEXT = "BCO_ENC1"
        private const val FORMAT_VERSION = 1
        private const val SUPPORTED_SCHEMA_VERSION = 4
        private const val CIPHER_NAME = "AES-256-GCM"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KDF_NAME = "PBKDF2WithHmacSHA256"
        const val DEFAULT_PBKDF2_ITERATIONS = 210_000
        private const val MIN_PBKDF2_ITERATIONS = 100_000
        private const val MAX_PBKDF2_ITERATIONS = 1_000_000
        private const val MIN_PASSPHRASE_LENGTH = 8
        private const val SALT_BYTES = 16
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val MAX_HEADER_BYTES = 65_536
        private const val MAX_ARCHIVE_BYTES = 50 * 1024 * 1024
        private const val MAX_DECOMPRESSED_BYTES = 100 * 1024 * 1024
    }
}
