package com.example.data.repository

import androidx.room.withTransaction
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.*
import com.example.domain.model.*
import com.example.security.AuthorizationGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private class AutomationMutexEntry(val mutex: Mutex, var users: Int = 0)

@OptIn(ExperimentalCoroutinesApi::class)
class BizChefsRepository(
    private val db: BizChefsDatabase,
    private val vault: VaultPreferences,
    private val uiPreferences: UiPreferences,
    private val commsRegistry: AndroidCommunicationRegistry
) {
    private val automationMutexes = ConcurrentHashMap<String, AutomationMutexEntry>()

    /**
     * Retains a per-idempotency-key mutex only while callers are waiting or executing.
     * Reference counting under the map monitor prevents removing a lock while another
     * caller has already acquired a reference to it.
     */
    private suspend fun <T> withAutomationIdempotencyLock(
        idempotencyKey: String,
        block: suspend () -> T
    ): T {
        val entry = synchronized(automationMutexes) {
            val current = automationMutexes[idempotencyKey]
            if (current != null) {
                current.users++
                current
            } else {
                AutomationMutexEntry(Mutex(), users = 1).also {
                    automationMutexes[idempotencyKey] = it
                }
            }
        }

        try {
            return entry.mutex.withLock { block() }
        } finally {
            synchronized(automationMutexes) {
                entry.users--
                if (entry.users == 0) {
                    automationMutexes.remove(idempotencyKey, entry)
                }
            }
        }
    }

    internal val automationMutexEntryCountForTesting: Int
        get() = synchronized(automationMutexes) { automationMutexes.size }

    @Volatile
    internal var automationExecutionHookForTesting: (suspend () -> Unit)? = null

    @Volatile
    internal var approvalExecutionHookForTesting: ((ApprovalRequestEntity) -> Unit)? = null

    val sessionFlow: Flow<OwnerSession> = vault.sessionFlow

    val businessesFlow: Flow<List<Business>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) {
            flowOf(emptyList())
        } else {
            db.businessDao().observeBusinessesForOwner(session.ownerId)
                .map { list -> list.map { it.toDomain() } }
        }
    }

    val agentsFlow: Flow<List<AiAgent>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) {
            flowOf(emptyList())
        } else {
            db.aiAgentDao().observeAgentsForOwner(session.ownerId)
                .map { list -> list.map { it.toDomain() } }
        }
    }

    val tasksFlow: Flow<List<BusinessTask>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.businessTaskDao().observeTasksForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    val approvalsFlow: Flow<List<ApprovalRequest>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.approvalRequestDao().observeForOwner(session.ownerId)
            .map { rows -> rows.map { it.toDomain() } }
    }

    val financialRecordsFlow: Flow<List<FinancialRecord>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.financialRecordDao().observeForOwner(session.ownerId)
            .map { rows -> rows.map { it.toDomain() } }
    }

    val notificationsFlow: Flow<List<NotificationItem>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.notificationDao().observeForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    val auditEventsFlow: Flow<List<AuditEvent>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.auditEventDao().observeRecentEventsForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    val automationRulesFlow: Flow<List<AutomationRule>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.automationDao().observeRulesForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    val automationLogsFlow: Flow<List<AutomationLog>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.automationDao().observeLogsForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    /**
     * Only quarantine rows with explicit, verified owner attribution are exposed.
     * Ambiguous legacy snapshots retain ownerId = NULL and remain hidden.
     */
    val legacyQuarantineFlow: Flow<List<LegacyQuarantineRecord>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
        else db.legacyQuarantineDao().observeForOwner(session.ownerId).map { rows -> rows.map { it.toDomain() } }
    }

    val communicationsFlow: Flow<List<CommunicationIntegration>> = sessionFlow.flatMapLatest { session ->
        if (!session.isUnlocked || session.ownerId.isBlank()) {
            flowOf(emptyList())
        } else {
            db.channelConfigDao().observeConfigsForOwner(session.ownerId).map { configs ->
                commsRegistry.evaluateAll(configs)
            }
        }
    }

    fun observeMembersForBusiness(businessId: String): Flow<List<BusinessMember>> =
        sessionFlow.flatMapLatest { session ->
            if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
            else db.businessMemberDao().observeMembersForOwner(businessId, session.ownerId)
                .map { rows -> rows.map { it.toDomain() } }
        }

    fun observeConversation(conversationKey: String): Flow<List<AssistantMessage>> =
        sessionFlow.flatMapLatest { session ->
            if (!session.isUnlocked || session.ownerId.isBlank()) flowOf(emptyList())
            else db.assistantMessageDao()
                .observeConversationForOwner(conversationKey, session.ownerId)
                .map { messages ->
                    messages.filter { message ->
                        val agent = message.agentId?.let { db.aiAgentDao().getByIdForOwner(it, session.ownerId) }
                        agent != null &&
                            (message.businessId == null || db.businessDao().getByIdForOwner(message.businessId, session.ownerId) != null) &&
                            (agent.businessId == null || agent.businessId == message.businessId)
                    }.map { it.toDomain() }
                }
        }

    suspend fun initializeOwner(name: String, email: String, pin: String): Result<OwnerSession> {
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        if (cleanName.length < 2) {
            return Result.failure(IllegalArgumentException("Owner name must be at least 2 characters."))
        }
        if (cleanPin.length !in 4..8 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("Passcode must be 4–8 digits."))
        }
        val cleanEmail = try {
            AuthorizationGuard.validateOptionalEmail(email)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            return Result.failure(e)
        }

        val pinChars = cleanPin.toCharArray()
        val initResult = vault.initializeOwner(cleanName, cleanEmail, pinChars)
        if (initResult.isFailure) {
            return initResult
        }

        val session = initResult.getOrThrow()
        val now = System.currentTimeMillis()
        db.withTransaction {
            db.ownerWorkspaceDao().insertIfAbsent(
                OwnerWorkspaceEntity(
                    ownerId = session.ownerId,
                    ownerName = session.ownerName,
                    createdAt = now,
                    updatedAt = now
                )
            )
            ensureDefaultPersonalOperator(session.ownerId)
            insertAuditInternal(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "OWNER_WORKSPACE_INITIALIZED",
                outcome = "SUCCESS",
                details = "Local Owner workspace initialized using ${session.authAlgorithm}"
            )
        }
        return Result.success(session)
    }

    suspend fun unlockWorkspace(pin: String): UnlockOutcome {
        val preSession = vault.sessionFlow.first()
        val pinChars = pin.trim().toCharArray()
        val outcome = vault.unlockWithPin(pinChars)
        when (outcome) {
            is UnlockOutcome.Success -> {
                val postSession = vault.sessionFlow.first()
                val now = System.currentTimeMillis()
                db.withTransaction {
                    db.ownerWorkspaceDao().insertIfAbsent(
                        OwnerWorkspaceEntity(
                            ownerId = postSession.ownerId,
                            ownerName = postSession.ownerName.ifBlank { "Owner" },
                            createdAt = now,
                            updatedAt = now
                        )
                    )
                    ensureDefaultPersonalOperator(postSession.ownerId)
                    insertAuditInternal(
                        actorId = postSession.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = null,
                        action = if (outcome.migratedFromLegacy) "WORKSPACE_UNLOCK_MIGRATED_PBKDF2" else "WORKSPACE_UNLOCK",
                        outcome = "SUCCESS",
                        details = if (outcome.migratedFromLegacy) {
                            "Owner passcode verified and upgraded to PBKDF2-HMAC-SHA256"
                        } else {
                            "Owner passcode verified locally"
                        }
                    )
                }
            }
            is UnlockOutcome.InvalidPin -> {
                logAudit(
                    actorId = preSession.ownerId.ifBlank { "unknown" },
                    actorRole = UserRole.OWNER,
                    businessId = null,
                    action = "WORKSPACE_UNLOCK",
                    outcome = "DENIED",
                    details = if (outcome.lockoutAppliedMs > 0L) {
                        "Invalid passcode attempt; lockout enforced for ${outcome.lockoutAppliedMs / 1000}s"
                    } else {
                        "Invalid passcode attempt (${outcome.remainingBeforeLockout} before throttling)"
                    }
                )
            }
            is UnlockOutcome.LockedOut -> {
                logAudit(
                    actorId = preSession.ownerId.ifBlank { "unknown" },
                    actorRole = UserRole.OWNER,
                    businessId = null,
                    action = "WORKSPACE_UNLOCK_THROTTLED",
                    outcome = "DENIED",
                    details = "Unlock blocked during active brute-force cooldown"
                )
            }
            UnlockOutcome.VaultIntegrityError -> {
                logAudit(
                    actorId = preSession.ownerId.ifBlank { "unknown" },
                    actorRole = UserRole.OWNER,
                    businessId = null,
                    action = "WORKSPACE_UNLOCK_VAULT_INTEGRITY_ERROR",
                    outcome = "DENIED",
                    details = "Vault cryptographic verifier could not be decrypted by AndroidKeyStore"
                )
            }
            UnlockOutcome.NotConfigured -> Unit
        }
        return outcome
    }

    suspend fun lockSession(reason: String = "Owner locked session") {
        val session = vault.sessionFlow.first()
        val wasUnlocked = session.isUnlocked
        vault.lockSession()
        if (wasUnlocked && session.ownerId.isNotBlank()) {
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "WORKSPACE_LOCKED",
                outcome = "SUCCESS",
                details = reason
            )
        }
    }

    fun recordUserActivity() {
        vault.recordUserActivity()
    }

    fun suppressNextBackgroundLockForSystemIntent() {
        vault.suppressNextBackgroundLockForSystemIntent()
    }

    suspend fun onAppBackgrounded() {
        val session = vault.sessionFlow.first()
        if (vault.onAppBackgrounded() && session.ownerId.isNotBlank()) {
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "WORKSPACE_AUTO_LOCKED_BACKGROUND",
                outcome = "SUCCESS",
                details = "Session automatically locked upon entering background"
            )
        }
    }

    suspend fun checkInactivityTimeout() {
        val session = vault.sessionFlow.first()
        if (vault.checkInactivityTimeout() && session.ownerId.isNotBlank()) {
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "WORKSPACE_AUTO_LOCKED_INACTIVITY",
                outcome = "SUCCESS",
                details = "Session automatically locked after inactivity timeout"
            )
        }
    }

    suspend fun setLanguage(language: AppLanguage) {
        uiPreferences.setLanguage(language)
    }

    suspend fun setThemeMode(themeMode: ThemeMode) {
        uiPreferences.setThemeMode(themeMode)
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        uiPreferences.setTtsEnabled(enabled)
    }

    suspend fun setInactivityTimeoutMs(timeoutMs: Long) {
        AuthorizationGuard.requireUnlockedOwner(vault.sessionFlow.first())
        uiPreferences.setInactivityTimeoutMs(timeoutMs)
    }

    suspend fun setLockOnBackground(enabled: Boolean) {
        AuthorizationGuard.requireUnlockedOwner(vault.sessionFlow.first())
        uiPreferences.setLockOnBackground(enabled)
    }

    suspend fun setSelectedBusinessId(businessId: String?) {
        val session = AuthorizationGuard.requireUnlockedOwner(vault.sessionFlow.first())
        if (businessId != null) {
            AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            )
        }
        uiPreferences.setSelectedBusinessId(businessId)
    }

    private suspend fun ensureDefaultPersonalOperator(ownerId: String) {
        val existing = db.aiAgentDao().observeAgentsForOwner(ownerId).first()
        if (existing.none { it.businessId == null }) {
            val now = System.currentTimeMillis()
            db.aiAgentDao().upsert(
                AiAgent(
                    id = "agent_personal_root_${ownerId.takeLast(6)}",
                    ownerId = ownerId,
                    businessId = null,
                    name = "Aegis Personal Operator",
                    role = AgentRole.PERSONAL_ASSISTANT,
                    responsibilities = "Private owner-level assistant with authorized access across all businesses and executive tools.",
                    permissions = AgentPermission.entries.toSet(),
                    requireOwnerApproval = false,
                    status = AgentStatus.ACTIVE,
                    lastActiveAt = null,
                    createdAt = now
                ).toEntity()
            )
        }
    }

    private suspend fun requireUnlockedSession(): OwnerSession =
        AuthorizationGuard.requireUnlockedOwner(vault.sessionFlow.first())

    suspend fun createBusiness(
        name: String,
        industry: String,
        currency: String,
        description: String
    ): Result<Business> {
        return try {
            val session = requireUnlockedSession()
            val cleanName = name.trim()
            require(cleanName.length in 2..80) { "Business name must be 2–80 characters." }
            val validCurrency = AuthorizationGuard.normalizeAndValidateCurrency(currency.ifBlank { "USD" })
            val business = Business(
                id = "biz_${UUID.randomUUID().toString().take(8)}",
                ownerId = session.ownerId,
                name = cleanName,
                industry = industry.trim().ifBlank { "General Operations" }.take(60),
                currency = validCurrency,
                description = description.trim().take(400),
                active = true,
                createdAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.ownerWorkspaceDao().insertIfAbsent(
                    OwnerWorkspaceEntity(
                        ownerId = session.ownerId,
                        ownerName = session.ownerName.ifBlank { "Owner" },
                        createdAt = business.createdAt,
                        updatedAt = business.createdAt
                    )
                )
                db.businessDao().upsert(business.toEntity())
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = business.id,
                    action = "BUSINESS_CREATED",
                    outcome = "SUCCESS",
                    details = "Created isolated workspace '${business.name}' (${business.currency})"
                )
            }
            Result.success(business)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deactivateBusiness(businessId: String): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val biz = AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            )
            db.withTransaction {
                db.businessDao().deactivate(biz.id, session.ownerId)
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = biz.id,
                    action = "BUSINESS_DEACTIVATED",
                    outcome = "SUCCESS",
                    details = "Soft-deactivated '${biz.name}' while preserving financial & audit history"
                )
            }
            if (uiPreferences.settingsFlow.first().selectedBusinessId == businessId) {
                uiPreferences.setSelectedBusinessId(null)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deleteBusinessIfEmpty(businessId: String): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val biz = AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId),
                allowInactive = true
            )
            val finCount = db.financialRecordDao().countForBusinessForOwner(businessId, session.ownerId)
            val auditCount = db.auditEventDao().countForBusinessForOwner(businessId, session.ownerId)
            val memberCount = db.businessMemberDao().countForBusinessForOwner(businessId, session.ownerId)
            val agentCount = db.aiAgentDao().countForBusinessForOwner(businessId, session.ownerId)
            val taskCount = db.businessTaskDao().countForBusinessForOwner(businessId, session.ownerId)
            val approvalCount = db.approvalRequestDao().countForBusinessForOwner(businessId, session.ownerId)
            val ruleCount = db.automationDao().countRulesForBusinessForOwner(businessId, session.ownerId)
            val logCount = db.automationDao().countLogsForBusinessForOwner(businessId, session.ownerId)
            val totalChildCount = finCount + auditCount + memberCount + agentCount + taskCount + approvalCount + ruleCount + logCount
            if (totalChildCount > 0) {
                logAudit(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "BUSINESS_DELETE_BLOCKED",
                    outcome = "DENIED",
                    details = "Blocked deletion of '${biz.name}': fin=$finCount, audit=$auditCount, members=$memberCount, agents=$agentCount, tasks=$taskCount, approvals=$approvalCount, rules=$ruleCount, logs=$logCount"
                )
                return Result.failure(
                    IllegalStateException("Businesses with existing history, tasks, staff, agents, or automations cannot be deleted. Deactivate instead.")
                )
            }
            db.withTransaction {
                val deleted = db.businessDao().deleteById(businessId, session.ownerId)
                check(deleted == 1) { "Business deletion failed." }
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = null,
                    action = "BUSINESS_DELETED",
                    outcome = "SUCCESS",
                    details = "Deleted empty business workspace '${biz.name}' (${biz.id})"
                )
            }
            if (uiPreferences.settingsFlow.first().selectedBusinessId == businessId) {
                uiPreferences.setSelectedBusinessId(null)
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun addBusinessMember(
        businessId: String,
        fullName: String,
        email: String,
        role: UserRole,
        canApprove: Boolean
    ): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val business = AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            )
            val cleanName = fullName.trim()
            require(cleanName.length in 2..80) { "Member name must be 2–80 characters." }
            val cleanEmail = AuthorizationGuard.validateOptionalEmail(email)

            val member = BusinessMember(
                id = "mem_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                fullName = cleanName,
                email = cleanEmail,
                role = role,
                canApproveAgentActions = canApprove,
                addedAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.businessMemberDao().upsert(member.toEntity())
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "MEMBER_ADDED",
                    outcome = "SUCCESS",
                    details = "Added ${member.fullName} as ${role.name} in ${business.name}"
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createAiAgent(
        businessId: String?,
        name: String,
        role: AgentRole,
        responsibilities: String,
        permissions: Set<AgentPermission>,
        requireApproval: Boolean
    ): Result<AiAgent> {
        return try {
            val session = requireUnlockedSession()
            val cleanName = name.trim()
            require(cleanName.length in 2..80) { "Agent name must be 2–80 characters." }

            val scopedPermissions = if (businessId != null) {
                AuthorizationGuard.requireBusinessOwnedAndActive(
                    session = session,
                    business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
                )
                permissions - AgentPermission.CROSS_BUSINESS_READ
            } else {
                permissions
            }

            val agent = AiAgent(
                id = "agent_${UUID.randomUUID().toString().take(8)}",
                ownerId = session.ownerId,
                businessId = businessId,
                name = cleanName,
                role = role,
                responsibilities = responsibilities.trim().ifBlank { role.defaultResponsibilities }.take(400),
                permissions = scopedPermissions,
                requireOwnerApproval = requireApproval,
                status = AgentStatus.ACTIVE,
                lastActiveAt = null,
                createdAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.aiAgentDao().upsert(agent.toEntity())
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "AI_AGENT_CREATED",
                    outcome = "SUCCESS",
                    details = "Created ${agent.role.labelEn} '${agent.name}' (approvalRequired=${agent.requireOwnerApproval})"
                )
            }
            Result.success(agent)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleAgentStatus(agentId: String): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val agent = db.aiAgentDao().getByIdForOwner(agentId, session.ownerId)
                ?: return Result.failure(IllegalArgumentException("Agent not found."))
            if (agent.ownerId != session.ownerId) {
                logAudit(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = agent.businessId,
                    action = "AI_AGENT_STATUS_DENIED",
                    outcome = "DENIED",
                    details = "Attempted status change on agent belonging to another workspace"
                )
                return Result.failure(SecurityException("Cross-tenant agent modification denied."))
            }
            val nextStatus = if (agent.status == AgentStatus.ACTIVE.name) AgentStatus.SUSPENDED else AgentStatus.ACTIVE
            db.withTransaction {
                val updated = db.aiAgentDao().updateStatus(agentId, session.ownerId, nextStatus.name)
                check(updated == 1) { "Agent status update failed." }
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = agent.businessId,
                    action = if (nextStatus == AgentStatus.SUSPENDED) "AI_AGENT_SUSPENDED" else "AI_AGENT_ACTIVATED",
                    outcome = "SUCCESS",
                    details = "Updated status of '${agent.name}' to ${nextStatus.name}"
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createTask(
        businessId: String?,
        assignedAgentId: String?,
        title: String,
        notes: String,
        priority: TaskPriority,
        dueAt: Long = System.currentTimeMillis() + 86_400_000L
    ): Result<BusinessTask> {
        return try {
            val session = requireUnlockedSession()
            val cleanTitle = title.trim()
            require(cleanTitle.isNotEmpty() && cleanTitle.length <= 160) { "Task title must be 1–160 characters." }

            if (businessId != null) {
                AuthorizationGuard.requireBusinessOwnedAndActive(
                    session = session,
                    business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
                )
            }

            if (assignedAgentId != null) {
                val agentEntity = db.aiAgentDao().getByIdForOwner(assignedAgentId, session.ownerId)
                AuthorizationGuard.requireAgentAuthorized(
                    session = session,
                    agent = agentEntity,
                    targetBusinessId = businessId,
                    requiredPermission = AgentPermission.CREATE_TASKS
                )
            }

            val task = BusinessTask(
                id = "task_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                assignedAgentId = assignedAgentId,
                title = cleanTitle,
                notes = notes.trim().take(500),
                status = TaskStatus.PENDING,
                priority = priority,
                dueAt = dueAt,
                createdAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.businessTaskDao().upsert(task.toEntity(session.ownerId))
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "TASK_CREATED",
                    outcome = "SUCCESS",
                    details = "Task '${task.title}' created (${task.priority.name})"
                )
            }
            Result.success(task)
        } catch (e: SecurityException) {
            vault.sessionFlow.first().ownerId.takeIf { it.isNotBlank() }?.let { ownerId ->
                logAudit(
                    actorId = ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "TASK_CREATE_DENIED",
                    outcome = "DENIED",
                    details = e.message ?: "Authorization denied"
                )
            }
            Result.failure(e)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateTaskStatus(taskId: String, status: TaskStatus): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val task = db.businessTaskDao().getByIdForOwner(taskId, session.ownerId)
                ?: return Result.failure(IllegalArgumentException("Task not found."))
            if (task.businessId != null) {
                AuthorizationGuard.requireBusinessOwnedAndActive(
                    session = session,
                    business = db.businessDao().getByIdForOwner(task.businessId, session.ownerId),
                    allowInactive = true
                )
            }
            if (task.assignedAgentId != null) {
                val assignedAgent = db.aiAgentDao().getByIdForOwner(task.assignedAgentId, session.ownerId)
                    ?: return Result.failure(IllegalStateException("Assigned agent no longer exists."))
                if (assignedAgent.ownerId != session.ownerId) {
                    return Result.failure(SecurityException("Cross-tenant task modification denied."))
                }
                if (assignedAgent.businessId != null && assignedAgent.businessId != task.businessId) {
                    return Result.failure(SecurityException("Task and assigned agent business scopes do not match."))
                }
            }
            db.withTransaction {
                val updated = db.businessTaskDao().updateStatus(taskId, status.name, session.ownerId)
                check(updated == 1) { "Task update failed." }
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = task.businessId,
                    action = "TASK_STATUS_UPDATED",
                    outcome = "SUCCESS",
                    details = "Task '${task.title}' marked ${status.name}"
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logFinancialRecord(
        businessId: String,
        entryType: LedgerEntryType,
        title: String,
        amountText: String,
        currency: String
    ): Result<FinancialRecord> {
        return try {
            val session = requireUnlockedSession()
            val biz = AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            )
            val cleanTitle = title.trim()
            require(cleanTitle.length in 2..120) { "Entry description must be 2–120 characters." }

            val normalizedCurrency = AuthorizationGuard.normalizeAndValidateCurrency(currency.ifBlank { biz.currency })
            if (normalizedCurrency != biz.currency) {
                return Result.failure(
                    IllegalArgumentException(
                        "Currency mismatch: '${biz.name}' ledger uses ${biz.currency}, not $normalizedCurrency."
                    )
                )
            }

            val minorUnits = SupportedCurrency.parseExactMinorUnits(amountText, normalizedCurrency).getOrThrow()

            val record = FinancialRecord(
                id = "fin_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                entryType = entryType,
                title = cleanTitle,
                amountCents = minorUnits,
                currency = normalizedCurrency,
                verifiedSource = "Owner Manual Entry",
                recordedAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.financialRecordDao().insert(record.toEntity())
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "FINANCIAL_RECORD_LOGGED",
                    outcome = "SUCCESS",
                    details = "${entryType.name}: ${record.title} (${SupportedCurrency.formatExactMinorUnits(minorUnits, normalizedCurrency)})"
                )
            }
            Result.success(record)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun queueApprovalRequest(
        businessId: String?,
        agent: AiAgent,
        actionType: String,
        summary: String,
        payloadJson: String,
        actionId: String = "act_${UUID.randomUUID().toString().take(8)}",
        expiresInMs: Long = DEFAULT_APPROVAL_TTL_MS
    ): ApprovalRequest {
        val session = requireUnlockedSession()
        if (businessId != null) {
            AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            )
        }
        val dbAgent = db.aiAgentDao().getByIdForOwner(agent.id, session.ownerId)
        val requiredPerm = requiredPermissionForActionType(actionType)
        val authorizedAgent = AuthorizationGuard.requireAgentAuthorized(
            session = session,
            agent = dbAgent,
            targetBusinessId = businessId,
            requiredPermission = requiredPerm
        )

        val existingByAction = db.approvalRequestDao().getByActionIdForOwner(actionId, session.ownerId)
        if (existingByAction == null && db.approvalRequestDao().actionIdExists(actionId)) {
            throw SecurityException("Approval action identifier is already assigned.")
        }
        if (existingByAction != null) {
            if (existingByAction.agentId != authorizedAgent.id ||
                existingByAction.businessId != businessId
            ) {
                throw SecurityException("Approval action identifier does not match this request.")
            }
            return existingByAction.toDomain()
        }

        val now = System.currentTimeMillis()
        val payloadHash = AuthorizationGuard.sha256Hex(payloadJson)
        val req = ApprovalRequest(
            id = "apr_${UUID.randomUUID().toString().take(8)}",
            businessId = businessId,
            agentId = authorizedAgent.id,
            agentName = authorizedAgent.name,
            actionId = actionId,
            actionType = actionType,
            summary = summary.trim().take(200),
            payloadJson = payloadJson,
            payloadHash = payloadHash,
            status = ApprovalStatus.PENDING,
            expiresAt = now + expiresInMs.coerceAtLeast(1_000L),
            createdAt = now
        )
        db.withTransaction {
            db.approvalRequestDao().insert(req.toEntity())
            db.notificationDao().upsert(
                NotificationItem(
                    id = "ntf_${UUID.randomUUID().toString().take(8)}",
                    businessId = businessId,
                    title = "Approval Required: ${authorizedAgent.name}",
                    body = req.summary,
                    severity = NotificationSeverity.WARNING,
                    isRead = false,
                    createdAt = now
                ).toEntity(session.ownerId)
            )
            insertAuditInternal(
                actorId = authorizedAgent.id,
                actorRole = UserRole.OPERATOR,
                businessId = businessId,
                action = "APPROVAL_QUEUED",
                outcome = "PENDING",
                details = "${authorizedAgent.name} queued $actionType (actionId=$actionId)"
            )
        }
        return req
    }

    suspend fun resolveApproval(
        approvalId: String,
        approved: Boolean,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Result<Unit> {
        var loadedBusinessId: String? = null
        var loadedOwnerId = ""
        return try {
            val session = requireUnlockedSession()
            loadedOwnerId = session.ownerId
            val outcomeError: Exception? = db.withTransaction {
                val req = db.approvalRequestDao().getByIdForOwner(approvalId, session.ownerId)
                    ?: return@withTransaction IllegalArgumentException("Approval request not found.")
                loadedBusinessId = req.businessId
                // A nullable businessId represents an owner-level record, not an unowned
                // approval. Verify its agent before ANY transition (including reject/expire).
                val requestAgent = db.aiAgentDao().getByIdForOwner(req.agentId, session.ownerId)
                if (requestAgent == null || requestAgent.ownerId != session.ownerId) {
                    return@withTransaction SecurityException("Cross-tenant approval access denied.")
                }
                if (req.businessId != null) {
                    try {
                        AuthorizationGuard.requireBusinessOwnedAndActive(
                            session = session,
                            business = db.businessDao().getByIdForOwner(req.businessId, session.ownerId)
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        insertAuditInternal(
                            actorId = session.ownerId,
                            actorRole = UserRole.OWNER,
                            businessId = req.businessId,
                            action = "APPROVAL_ACCESS_DENIED",
                            outcome = "DENIED",
                            details = e.message ?: "Business access denied during approval resolution"
                        )
                        return@withTransaction e
                    }
                }
                if (req.status != ApprovalStatus.PENDING.name) {
                    return@withTransaction IllegalStateException("Approval request is already ${req.status}.")
                }
                if (req.actionId.startsWith("legacy_act_") || req.payloadHash.startsWith("legacy_unhashed_")) {
                    db.approvalRequestDao().resolveIfPendingForOwner(
                        id = approvalId,
                        ownerId = session.ownerId,
                        newStatus = ApprovalStatus.EXPIRED.name,
                        resolvedAt = nowEpochMs,
                        resolvedBy = session.ownerId,
                        executionOutcome = "BLOCKED_UNVERIFIED_LEGACY"
                    )
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_LEGACY_UNVERIFIED_BLOCKED",
                        outcome = "DENIED",
                        details = "Blocked unverified migrated legacy approval $approvalId"
                    )
                    return@withTransaction SecurityException(
                        "Migrated unverified legacy approval cannot be executed and was marked EXPIRED."
                    )
                }
                if (nowEpochMs > req.expiresAt) {
                    db.approvalRequestDao().resolveIfPendingForOwner(
                        id = approvalId,
                        ownerId = session.ownerId,
                        newStatus = ApprovalStatus.EXPIRED.name,
                        resolvedAt = nowEpochMs,
                        resolvedBy = session.ownerId,
                        executionOutcome = "EXPIRED"
                    )
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_EXPIRED",
                        outcome = "DENIED",
                        details = "Approval $approvalId expired before resolution"
                    )
                    return@withTransaction IllegalStateException("Approval request expired before execution.")
                }

                // Strict SHA-256 payload integrity verification (no unhashed bypasses)
                val expectedHash = AuthorizationGuard.sha256Hex(req.payloadJson)
                if (req.payloadHash.isBlank() || req.payloadHash != expectedHash) {
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_INTEGRITY_FAILED",
                        outcome = "DENIED",
                        details = "Payload hash mismatch detected for approval $approvalId"
                    )
                    return@withTransaction SecurityException("Approval payload integrity check failed.")
                }

                if (!approved) {
                    val rows = db.approvalRequestDao().resolveIfPendingForOwner(
                        id = approvalId,
                        ownerId = session.ownerId,
                        newStatus = ApprovalStatus.REJECTED.name,
                        resolvedAt = nowEpochMs,
                        resolvedBy = session.ownerId,
                        executionOutcome = "REJECTED"
                    )
                    if (rows != 1) {
                        return@withTransaction IllegalStateException("Approval request was already resolved concurrently.")
                    }
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_REJECTED",
                        outcome = "SUCCESS",
                        details = "${req.agentName}: ${req.summary}"
                    )
                    return@withTransaction null
                }

                // Re-verify agent status, business isolation, and permission at execution time
                val agentEntity = db.aiAgentDao().getByIdForOwner(req.agentId, session.ownerId)
                val requiredPerm = requiredPermissionForActionType(req.actionType)
                try {
                    AuthorizationGuard.requireAgentAuthorized(
                        session = session,
                        agent = agentEntity,
                        targetBusinessId = req.businessId,
                        requiredPermission = requiredPerm
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_AGENT_DENIED",
                        outcome = "DENIED",
                        details = e.message ?: "Agent authorization failed at approval execution"
                    )
                    return@withTransaction e
                }

                // Ensure the action type is actually supported before transitioning state
                if (!isSupportedApprovalAction(req.actionType)) {
                    insertAuditInternal(
                        actorId = session.ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = req.businessId,
                        action = "APPROVAL_EXECUTION_UNSUPPORTED",
                        outcome = "FAILED",
                        details = "Unsupported action type '${req.actionType}' cannot be executed"
                    )
                    return@withTransaction UnsupportedOperationException(
                        "Action type '${req.actionType}' is not connected to a verified local or transport executor."
                    )
                }

                val rows = db.approvalRequestDao().resolveIfPendingForOwner(
                    id = approvalId,
                    ownerId = session.ownerId,
                    newStatus = ApprovalStatus.APPROVED.name,
                    resolvedAt = nowEpochMs,
                    resolvedBy = session.ownerId,
                    executionOutcome = "EXECUTED"
                )
                if (rows != 1) {
                    return@withTransaction IllegalStateException("Approval request was already resolved concurrently.")
                }

                executeApprovedActionInternal(req, nowEpochMs, session.ownerId)
                approvalExecutionHookForTesting?.invoke(req)

                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = req.businessId,
                    action = "APPROVAL_GRANTED",
                    outcome = "SUCCESS",
                    details = "${req.agentName}: ${req.summary}"
                )
                null
            }
            if (outcomeError != null) Result.failure(outcomeError) else Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            if (loadedOwnerId.isNotBlank()) {
                try {
                    logAudit(
                        actorId = loadedOwnerId,
                        actorRole = UserRole.OWNER,
                        businessId = loadedBusinessId,
                        action = "APPROVAL_EXECUTION_ROLLED_BACK",
                        outcome = "FAILED",
                        details = "Approval $approvalId rolled back due to execution failure: ${e.message ?: "error"}"
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Preserve the original operation failure if audit fallback itself fails.
                }
            }
            Result.failure(e)
        }
    }

    private suspend fun executeApprovedActionInternal(req: ApprovalRequestEntity, now: Long, ownerId: String) {
        when (req.actionType) {
            "CREATE_TASK", "AUTOMATION_CREATE_TASK" -> {
                db.businessTaskDao().upsert(
                    BusinessTask(
                        id = "task_${UUID.randomUUID().toString().take(8)}",
                        businessId = req.businessId,
                        assignedAgentId = req.agentId,
                        title = req.summary.removePrefix("Create task: ").take(120),
                        notes = "Authorized by Owner from ${req.agentName} (actionId=${req.actionId})",
                        status = TaskStatus.PENDING,
                        priority = TaskPriority.MEDIUM,
                        dueAt = now + 86_400_000L,
                        createdAt = now
                    ).toEntity(ownerId)
                )
            }
            "AUTOMATION_NOTIFY_OWNER", "AUTOMATION_GENERATE_BRIEFING" -> {
                db.notificationDao().upsert(
                    NotificationItem(
                        id = "ntf_${UUID.randomUUID().toString().take(8)}",
                        businessId = req.businessId,
                        title = "Approved Execution: ${req.agentName}",
                        body = req.summary,
                        severity = NotificationSeverity.INFO,
                        isRead = false,
                        createdAt = now
                    ).toEntity(ownerId)
                )
            }
            else -> throw UnsupportedOperationException("Unsupported approval action: ${req.actionType}")
        }
    }

    private fun requiredPermissionForActionType(actionType: String): AgentPermission = when {
        actionType == "CREATE_TASK" -> AgentPermission.CREATE_TASKS
        actionType.startsWith("AUTOMATION_") -> AgentPermission.TRIGGER_AUTOMATION
        else -> AgentPermission.CREATE_TASKS
    }

    private fun isSupportedApprovalAction(actionType: String): Boolean = actionType in setOf(
        "CREATE_TASK",
        "AUTOMATION_CREATE_TASK",
        "AUTOMATION_NOTIFY_OWNER",
        "AUTOMATION_GENERATE_BRIEFING"
    )

    suspend fun executePreparedAssistantAction(
        message: AssistantMessage,
        agent: AiAgent,
        activeBusiness: Business?
    ): AssistantMessage {
        val now = System.currentTimeMillis()
        val convKey = message.conversationKey
        return try {
            val session = requireUnlockedSession()
            val dbMsg = db.assistantMessageDao().getByIdForOwner(message.id, session.ownerId)
                ?: return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = agent.businessId ?: activeBusiness?.id,
                    text = "Action failed: Prepared action is not registered in the local workspace.",
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )

            if (dbMsg.agentId != agent.id) {
                throw SecurityException("Prepared action agent identity mismatch.")
            }

            val targetBizId = agent.businessId ?: dbMsg.businessId ?: activeBusiness?.id

            if (dbMsg.proposedToolName != "create_task") {
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = targetBizId,
                    text = "Action failed: Unsupported or unimplemented tool '${dbMsg.proposedToolName}'.",
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }

            if (dbMsg.actionId.isNullOrBlank() || dbMsg.payloadHash.isNullOrBlank()) {
                logAudit(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = targetBizId,
                    action = "ASSISTANT_ACTION_UNVERIFIED",
                    outcome = "DENIED",
                    details = "Blocked assistant action missing actionId or payloadHash (${dbMsg.id})"
                )
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = targetBizId,
                    text = "Action failed: Prepared action lacks verified actionId or payload integrity hash.",
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }

            val payloadText = dbMsg.proposedToolPayload.orEmpty()
            val expectedHash = AuthorizationGuard.sha256Hex("${dbMsg.proposedToolName}:$payloadText")
            val callerTampered = message.proposedToolPayload != dbMsg.proposedToolPayload ||
                message.payloadHash != dbMsg.payloadHash
            if (dbMsg.payloadHash != expectedHash || callerTampered) {
                logAudit(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = targetBizId,
                    action = "ASSISTANT_ACTION_TAMPER_DETECTED",
                    outcome = "DENIED",
                    details = "Payload hash mismatch on message ${dbMsg.id}"
                )
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = targetBizId,
                    text = "Action failed: Prepared action payload integrity verification failed.",
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }

            val txResult = db.withTransaction {
                // Atomic single-execution claim prevents replay/double-click execution
                val claimed = db.assistantMessageDao().markActionResolvedIfUnresolved(dbMsg.id, session.ownerId)
                if (claimed != 1) {
                    throw IllegalStateException("This prepared action has already been executed or cancelled.")
                }

                if (targetBizId != null) {
                    AuthorizationGuard.requireBusinessOwnedAndActive(
                        session = session,
                        business = db.businessDao().getByIdForOwner(targetBizId, session.ownerId)
                    )
                }

                val dbAgent = db.aiAgentDao().getByIdForOwner(agent.id, session.ownerId)
                val authorizedAgent = AuthorizationGuard.requireAgentAuthorized(
                    session = session,
                    agent = dbAgent,
                    targetBusinessId = targetBizId,
                    requiredPermission = AgentPermission.CREATE_TASKS
                )

                val title = payloadText.trim().ifBlank { "Executive Follow-up" }.take(160)
                val task = BusinessTask(
                    id = "task_${UUID.randomUUID().toString().take(8)}",
                    businessId = targetBizId,
                    assignedAgentId = authorizedAgent.id,
                    title = title,
                    notes = "Authorized and executed via ${authorizedAgent.name}",
                    status = TaskStatus.PENDING,
                    priority = TaskPriority.MEDIUM,
                    dueAt = now + 86_400_000L,
                    createdAt = now
                )
                db.businessTaskDao().upsert(task.toEntity(session.ownerId))
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = targetBizId,
                    action = "ASSISTANT_TOOL_EXECUTED",
                    outcome = "SUCCESS",
                    details = "${authorizedAgent.name} created task '$title' (actionId=${dbMsg.actionId})"
                )
                title
            }

            AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = targetBizId,
                text = "Executed: Task '$txResult' has been committed atomically and logged in the audit trail.",
                kind = AssistantResponseKind.ACTION_EXECUTED,
                actionId = dbMsg.actionId,
                createdAt = now
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            try {
                val ownerId = vault.sessionFlow.first().ownerId
                if (ownerId.isNotBlank()) {
                    logAudit(
                        actorId = ownerId,
                        actorRole = UserRole.OWNER,
                        businessId = agent.businessId ?: activeBusiness?.id,
                        action = "ASSISTANT_TOOL_DENIED",
                        outcome = "DENIED",
                        details = e.message ?: "Prepared tool execution rejected"
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Preserve the prepared-action failure if audit fallback itself fails.
            }
            AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId ?: activeBusiness?.id,
                text = "Action failed: ${e.message ?: "Authorization or execution error."}",
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }
    }

    suspend fun declinePreparedAssistantAction(message: AssistantMessage): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val now = System.currentTimeMillis()
            val error: Exception? = db.withTransaction {
                val dbMsg = db.assistantMessageDao().getByIdForOwner(message.id, session.ownerId)
                    ?: return@withTransaction IllegalArgumentException("Prepared action not found.")
                if (dbMsg.kind != AssistantResponseKind.ACTION_PREPARED.name ||
                    dbMsg.actionId.isNullOrBlank() ||
                    dbMsg.payloadHash.isNullOrBlank() ||
                    dbMsg.proposedToolName.isNullOrBlank()
                ) {
                    return@withTransaction SecurityException("Only a verified prepared action can be declined.")
                }
                if (message.conversationKey != dbMsg.conversationKey || message.agentId != dbMsg.agentId) {
                    return@withTransaction SecurityException("Prepared action identity mismatch.")
                }

                val agentId = dbMsg.agentId
                    ?: return@withTransaction SecurityException("Prepared action has no verifiable agent.")
                val agent = db.aiAgentDao().getByIdForOwner(agentId, session.ownerId)
                    ?: return@withTransaction SecurityException("Prepared action agent no longer exists.")
                if (agent.ownerId != session.ownerId) {
                    return@withTransaction SecurityException("Cross-tenant prepared action access denied.")
                }
                if (agent.businessId != null && agent.businessId != dbMsg.businessId) {
                    return@withTransaction SecurityException("Prepared action business scope does not match its agent.")
                }

                val expectedConversationKey = if (agent.businessId == null) {
                    "personal_${agent.id}"
                } else {
                    "biz_${agent.businessId}_${agent.id}"
                }
                if (dbMsg.conversationKey != expectedConversationKey) {
                    return@withTransaction SecurityException("Prepared action conversation scope is invalid.")
                }
                if (dbMsg.businessId != null) {
                    AuthorizationGuard.requireBusinessOwnedAndActive(
                        session = session,
                        business = db.businessDao().getByIdForOwner(dbMsg.businessId, session.ownerId),
                        allowInactive = true
                    )
                }

                val expectedHash = AuthorizationGuard.sha256Hex(
                    "${dbMsg.proposedToolName}:${dbMsg.proposedToolPayload.orEmpty()}"
                )
                if (dbMsg.payloadHash != expectedHash) {
                    return@withTransaction SecurityException("Prepared action payload integrity check failed.")
                }

                val claimed = db.assistantMessageDao().markActionResolvedIfUnresolved(dbMsg.id, session.ownerId)
                if (claimed != 1) {
                    return@withTransaction IllegalStateException("Prepared action already resolved.")
                }
                db.assistantMessageDao().insert(
                    AssistantMessage(
                        id = "msg_${UUID.randomUUID().toString().take(8)}",
                        conversationKey = dbMsg.conversationKey,
                        sender = MessageSender.AI,
                        agentId = dbMsg.agentId,
                        agentName = dbMsg.agentName,
                        businessId = dbMsg.businessId,
                        text = "Action cancelled by Owner. No workspace changes were made.",
                        kind = AssistantResponseKind.ACTION_REJECTED,
                        actionId = dbMsg.actionId,
                        createdAt = now
                    ).toEntity(session.ownerId)
                )
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = dbMsg.businessId,
                    action = "ASSISTANT_ACTION_REJECTED",
                    outcome = "SUCCESS",
                    details = "Owner declined prepared tool '${dbMsg.proposedToolName}'"
                )
                null
            }
            if (error != null) Result.failure(error) else Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createAutomationRule(
        businessId: String?,
        name: String,
        trigger: AutomationTrigger,
        conditionText: String,
        action: AutomationAction,
        requireApproval: Boolean,
        maxRetries: Int = 2
    ): Result<AutomationRule> {
        return try {
            val session = requireUnlockedSession()
            val cleanName = name.trim()
            require(cleanName.length in 2..100) { "Automation title must be 2–100 characters." }
            if (businessId != null) {
                AuthorizationGuard.requireBusinessOwnedAndActive(
                    session = session,
                    business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
                )
            }
            val rule = AutomationRule(
                id = "auto_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                name = cleanName,
                trigger = trigger,
                conditionText = conditionText.trim().ifBlank { "Always active when enabled" }.take(240),
                action = action,
                requireApproval = requireApproval,
                enabled = true,
                maxRetries = maxRetries.coerceIn(0, 5),
                lastRunAt = null,
                createdAt = System.currentTimeMillis()
            )
            db.withTransaction {
                db.automationDao().upsertRule(rule.toEntity(session.ownerId))
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = businessId,
                    action = "AUTOMATION_CREATED",
                    outcome = "SUCCESS",
                    details = "Automation '${rule.name}' (${trigger.labelEn} -> ${action.labelEn})"
                )
            }
            Result.success(rule)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleAutomationRule(ruleId: String, enabled: Boolean): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val rule = db.automationDao().getRuleByIdForOwner(ruleId, session.ownerId)
                ?: return Result.failure(IllegalArgumentException("Automation rule not found."))
            if (rule.businessId != null) {
                AuthorizationGuard.requireBusinessOwnedAndActive(
                    session = session,
                    business = db.businessDao().getByIdForOwner(rule.businessId, session.ownerId),
                    allowInactive = true
                )
            }
            db.withTransaction {
                val updated = db.automationDao().setEnabled(ruleId, enabled, session.ownerId)
                check(updated == 1) { "Automation rule update failed." }
                insertAuditInternal(
                    actorId = session.ownerId,
                    actorRole = UserRole.OWNER,
                    businessId = rule.businessId,
                    action = if (enabled) "AUTOMATION_ENABLED" else "AUTOMATION_DISABLED",
                    outcome = "SUCCESS",
                    details = "Rule '${rule.name}' enabled=$enabled"
                )
            }
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun executeAutomationNow(
        rule: AutomationRule,
        idempotencyKey: String = "idem_${rule.id}_${System.currentTimeMillis() / 5_000L}"
    ): Result<AutomationLog> {
        val session = try {
            requireUnlockedSession()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val cleanIdempotencyKey = idempotencyKey.trim()
        if (cleanIdempotencyKey.isEmpty()) {
            return Result.failure(IllegalArgumentException("Automation idempotency key must not be blank."))
        }
        // Serialize retries only within this owner. Different local workspaces may
        // legitimately reuse the same opaque idempotency key.
        val scopedLockKey = "${session.ownerId.length}:${session.ownerId}:$cleanIdempotencyKey"
        return withAutomationIdempotencyLock(scopedLockKey) {
            try {
                val dbRule = db.automationDao().getRuleByIdForOwner(rule.id, session.ownerId)?.toDomain()
                    ?: return@withAutomationIdempotencyLock Result.failure(IllegalArgumentException("Automation rule not found."))

                // Persisted ownerId is the authoritative scope for both business-level
                // and owner-level rules. Validate a business parent when one is present.
                dbRule.businessId?.let { businessId ->
                    AuthorizationGuard.requireBusinessOwnedAndActive(
                        session = session,
                        business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
                    )
                }

                // Owner-qualified idempotency lookup preserves same-owner cross-rule reuse
                // while preventing a duplicate key from another owner being observed.
                val duplicate = db.automationDao().findLogByIdempotencyKeyForOwner(cleanIdempotencyKey, session.ownerId)
                if (duplicate != null) {
                    duplicate.businessId?.let { businessId ->
                        AuthorizationGuard.requireBusinessOwnedAndActive(
                            session = session,
                            business = db.businessDao().getByIdForOwner(businessId, session.ownerId)
                        )
                    }
                    return@withAutomationIdempotencyLock Result.success(duplicate.toDomain())
                }

                val now = System.currentTimeMillis()
                if (!dbRule.enabled) {
                    val skipped = AutomationLog(
                        id = "alog_${UUID.randomUUID().toString().take(8)}",
                        ruleId = dbRule.id,
                        ruleName = dbRule.name,
                        businessId = dbRule.businessId,
                        idempotencyKey = cleanIdempotencyKey,
                        outcome = AutomationOutcome.SKIPPED,
                        attemptCount = 0,
                        succeeded = false,
                        message = "Skipped: Rule is currently disabled.",
                        timestamp = now
                    )
                    db.automationDao().insertLog(skipped.toEntity(session.ownerId))
                    return@withAutomationIdempotencyLock Result.success(skipped)
                }

                if (dbRule.requireApproval) {
                    val operatorAgent = db.aiAgentDao().observeAgentsForOwner(session.ownerId).first()
                        .firstOrNull { it.businessId == dbRule.businessId && it.status == AgentStatus.ACTIVE.name }
                        ?.toDomain()
                        ?: db.aiAgentDao().observeAgentsForOwner(session.ownerId).first()
                            .firstOrNull { it.businessId == null && it.status == AgentStatus.ACTIVE.name }
                            ?.toDomain()
                        ?: return@withAutomationIdempotencyLock Result.failure(
                            IllegalStateException("No active AI agent available to queue automation approval.")
                        )

                    val actionIdHash = AuthorizationGuard.sha256Hex(scopedLockKey).take(32)
                    queueApprovalRequest(
                        businessId = dbRule.businessId,
                        agent = operatorAgent,
                        actionType = "AUTOMATION_${dbRule.action.name}",
                        summary = "Execute automation '${dbRule.name}' (${dbRule.action.labelEn})",
                        payloadJson = org.json.JSONObject().apply {
                            put("ruleId", dbRule.id)
                            put("idempotencyKey", cleanIdempotencyKey)
                        }.toString(),
                        actionId = "act_auto_$actionIdHash"
                    )
                    val queued = AutomationLog(
                        id = "alog_${UUID.randomUUID().toString().take(8)}",
                        ruleId = dbRule.id,
                        ruleName = dbRule.name,
                        businessId = dbRule.businessId,
                        idempotencyKey = idempotencyKey,
                        outcome = AutomationOutcome.QUEUED,
                        attemptCount = 1,
                        succeeded = true,
                        message = "Queued for Owner Approval before executing ${dbRule.action.labelEn}.",
                        timestamp = now
                    )
                    db.withTransaction {
                        check(db.automationDao().updateLastRun(dbRule.id, now, session.ownerId) == 1) { "Automation rule update failed." }
                        db.automationDao().insertLog(queued.toEntity(session.ownerId))
                    }
                    return@withAutomationIdempotencyLock Result.success(queued)
                }

                // Unsupported external outreach fails honestly without fake success
                if (dbRule.action == AutomationAction.PREPARE_OUTREACH) {
                    val failed = AutomationLog(
                        id = "alog_${UUID.randomUUID().toString().take(8)}",
                        ruleId = dbRule.id,
                        ruleName = dbRule.name,
                        businessId = dbRule.businessId,
                        idempotencyKey = idempotencyKey,
                        outcome = AutomationOutcome.FAILED,
                        attemptCount = 1,
                        succeeded = false,
                        message = "Failed: External communication transport is not connected.",
                        timestamp = now
                    )
                    db.automationDao().insertLog(failed.toEntity(session.ownerId))
                    return@withAutomationIdempotencyLock Result.success(failed)
                }

                // Bounded atomic retry loop for local execution
                val maxAttempts = (dbRule.maxRetries.coerceIn(0, 5)) + 1
                var attempts = 0
                var lastError: Throwable? = null
                var committedLog: AutomationLog? = null
                while (attempts < maxAttempts && committedLog == null) {
                    attempts++
                    try {
                        committedLog = db.withTransaction {
                            automationExecutionHookForTesting?.invoke()
                            val resultMsg = when (dbRule.action) {
                                AutomationAction.CREATE_TASK -> {
                                    db.businessTaskDao().upsert(
                                        BusinessTask(
                                            id = "task_${UUID.randomUUID().toString().take(8)}",
                                            businessId = dbRule.businessId,
                                            assignedAgentId = null,
                                            title = "Automated: ${dbRule.name}",
                                            notes = "Triggered via ${dbRule.trigger.labelEn} (${dbRule.conditionText})",
                                            status = TaskStatus.PENDING,
                                            priority = TaskPriority.MEDIUM,
                                            dueAt = now + 86_400_000L,
                                            createdAt = now
                                        ).toEntity(session.ownerId)
                                    )
                                    "Created follow-up task in local workspace."
                                }
                                AutomationAction.NOTIFY_OWNER -> {
                                    db.notificationDao().upsert(
                                        NotificationItem(
                                            id = "ntf_${UUID.randomUUID().toString().take(8)}",
                                            businessId = dbRule.businessId,
                                            title = "Automation Alert: ${dbRule.name}",
                                            body = "Condition met: ${dbRule.conditionText}",
                                            severity = NotificationSeverity.INFO,
                                            isRead = false,
                                            createdAt = now
                                        ).toEntity(session.ownerId)
                                    )
                                    "Owner alert recorded in dashboard notifications."
                                }
                                AutomationAction.GENERATE_BRIEFING -> {
                                    db.notificationDao().upsert(
                                        NotificationItem(
                                            id = "ntf_${UUID.randomUUID().toString().take(8)}",
                                            businessId = dbRule.businessId,
                                            title = "Briefing Ready: ${dbRule.name}",
                                            body = "Local workspace operational summary prepared.",
                                            severity = NotificationSeverity.INFO,
                                            isRead = false,
                                            createdAt = now
                                        ).toEntity(session.ownerId)
                                    )
                                    "Generated local operational briefing notification."
                                }
                                AutomationAction.PREPARE_OUTREACH -> error("Unreachable")
                            }
                            check(db.automationDao().updateLastRun(dbRule.id, now, session.ownerId) == 1) { "Automation rule update failed." }
                            val executed = AutomationLog(
                                id = "alog_${UUID.randomUUID().toString().take(8)}",
                                ruleId = dbRule.id,
                                ruleName = dbRule.name,
                                businessId = dbRule.businessId,
                                idempotencyKey = idempotencyKey,
                                outcome = AutomationOutcome.EXECUTED,
                                attemptCount = attempts,
                                succeeded = true,
                                message = resultMsg,
                                timestamp = now
                            )
                            db.automationDao().insertLog(executed.toEntity(session.ownerId))
                            executed
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        lastError = e
                    }
                }

                val finalLog = committedLog ?: AutomationLog(
                    id = "alog_${UUID.randomUUID().toString().take(8)}",
                    ruleId = dbRule.id,
                    ruleName = dbRule.name,
                    businessId = dbRule.businessId,
                    idempotencyKey = idempotencyKey,
                    outcome = AutomationOutcome.FAILED,
                    attemptCount = attempts,
                    succeeded = false,
                    message = "Failed after $attempts attempt(s): ${lastError?.message ?: "Unknown error"}",
                    timestamp = now
                ).also { failedLog ->
                    db.automationDao().insertLog(failedLog.toEntity(session.ownerId))
                }
                Result.success(finalLog)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }

    suspend fun saveChannelConfig(channel: CommunicationChannel, account: String, connected: Boolean): Result<Unit> {
        return try {
            val session = requireUnlockedSession()
            val cleanAccount = account.trim().take(240)
            val id = "channel_${session.ownerId}_${channel.name}"
            val dao = db.channelConfigDao()
            val existing = dao.observeConfigsForOwner(session.ownerId).first()
                .firstOrNull { it.channelName == channel.name }
            if (existing == null) {
                dao.insert(
                    ChannelConfigEntity(
                        id = id,
                        ownerId = session.ownerId,
                        channelName = channel.name,
                        configuredAccount = cleanAccount,
                        connected = connected,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            } else {
                check(dao.updateForOwner(
                    id = existing.id,
                    ownerId = session.ownerId,
                    account = cleanAccount,
                    connected = connected,
                    updatedAt = System.currentTimeMillis()
                ) == 1) { "Channel configuration update was not applied to the active owner." }
            }
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "CHANNEL_CONFIG_UPDATED",
                outcome = "SUCCESS",
                details = "Updated local configuration for ${channel.name}"
            )
            Result.success(Unit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun recordNativeHandoffLaunched(channel: CommunicationChannel) {
        val session = requireUnlockedSession()
        logAudit(
            actorId = session.ownerId,
            actorRole = UserRole.OWNER,
            businessId = null,
            action = "COMMS_NATIVE_COMPOSER_OPENED",
            outcome = "PREPARED",
            details = "${channel.titleEn} native Android composer opened (delivery unconfirmed by local app)"
        )
    }

    suspend fun markNotificationRead(id: String) {
        val session = requireUnlockedSession()
        val notif = db.notificationDao().getByIdForOwner(id, session.ownerId) ?: return
        if (notif.businessId != null) {
            AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(notif.businessId, session.ownerId),
                allowInactive = true
            )
        }
        db.notificationDao().markRead(id, session.ownerId)
    }

    suspend fun saveAssistantMessage(message: AssistantMessage) {
        val session = requireUnlockedSession()
        if (message.businessId != null) {
            AuthorizationGuard.requireBusinessOwnedAndActive(
                session = session,
                business = db.businessDao().getByIdForOwner(message.businessId, session.ownerId),
                allowInactive = true
            )
        }
        if (message.agentId != null) {
            val ag = db.aiAgentDao().getByIdForOwner(message.agentId, session.ownerId)
                ?: throw IllegalArgumentException("AI agent not found.")
            if (ag.ownerId != session.ownerId) {
                throw SecurityException("Cross-tenant assistant message write denied.")
            }
            if (ag.businessId != null && ag.businessId != message.businessId) {
                throw SecurityException("Assistant message does not match the agent's business scope.")
            }
            val expectedKey = if (ag.businessId == null) "personal_${ag.id}" else "biz_${ag.businessId}_${ag.id}"
            if (message.conversationKey != expectedKey) {
                throw SecurityException("Assistant message conversation key does not match its agent.")
            }
        } else {
            throw SecurityException("Assistant messages must be associated with an authorized agent.")
        }
        db.assistantMessageDao().insert(message.toEntity(session.ownerId))
    }

    suspend fun clearConversation(conversationKey: String) {
        val session = requireUnlockedSession()
        require(conversationKey.startsWith("personal_") || conversationKey.startsWith("biz_")) {
            "Invalid conversation key."
        }
        db.withTransaction {
            val messages = db.assistantMessageDao().getByConversationForOwner(conversationKey, session.ownerId)
            if (messages.isEmpty()) {
                if (db.assistantMessageDao().hasConversationOutsideOwner(conversationKey, session.ownerId)) {
                    throw SecurityException("Cross-tenant conversation clear denied.")
                }
                return@withTransaction
            }

            // Never parse IDs from the conversation key: generated business IDs themselves
            // contain underscores. Derive authorization from the persisted message relations.
            messages.forEach { message ->
                val agentId = message.agentId
                    ?: throw SecurityException("Conversation ownership cannot be verified.")
                val agent = db.aiAgentDao().getByIdForOwner(agentId, session.ownerId)
                    ?: throw SecurityException("Conversation agent no longer exists.")
                if (agent.ownerId != session.ownerId ||
                    (agent.businessId != null && agent.businessId != message.businessId)
                ) {
                    throw SecurityException("Cross-tenant conversation clear denied.")
                }
                // A personal operator may discuss an owned business while retaining its
                // personal conversation key. A business-scoped agent must match exactly.
                val expectedKey = if (agent.businessId == null) {
                    "personal_${agent.id}"
                } else {
                    "biz_${agent.businessId}_${agent.id}"
                }
                if (message.conversationKey != expectedKey || message.conversationKey != conversationKey) {
                    throw SecurityException("Conversation key does not match its authorized agent scope.")
                }
                if (message.businessId != null) {
                    AuthorizationGuard.requireBusinessOwnedAndActive(
                        session = session,
                        business = db.businessDao().getByIdForOwner(message.businessId, session.ownerId),
                        allowInactive = true
                    )
                }
            }
            db.assistantMessageDao().clearConversationForOwner(conversationKey, session.ownerId)
            insertAuditInternal(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = messages.first().businessId,
                action = "ASSISTANT_CONVERSATION_CLEARED",
                outcome = "SUCCESS",
                details = "Cleared verified conversation '$conversationKey'"
            )
        }
    }

    suspend fun recordAgentUsage(agentId: String) {
        val session = vault.sessionFlow.first()
        if (!session.isUnlocked) return
        val agent = db.aiAgentDao().getByIdForOwner(agentId, session.ownerId) ?: return
        if (agent.ownerId == session.ownerId) {
            db.aiAgentDao().updateLastActive(agentId, session.ownerId, System.currentTimeMillis())
        }
    }

    suspend fun logAudit(
        actorId: String,
        actorRole: UserRole,
        businessId: String?,
        action: String,
        outcome: String,
        details: String
    ) {
        val session = vault.sessionFlow.first()
        when (actorRole) {
            UserRole.OWNER -> {
                val isUnconfiguredUnlockFailure = session.ownerId.isBlank() &&
                    actorId == "unknown" &&
                    action in setOf("WORKSPACE_UNLOCK", "WORKSPACE_UNLOCK_THROTTLED") &&
                    outcome == "DENIED"
                if (!isUnconfiguredUnlockFailure && (session.ownerId.isBlank() || actorId != session.ownerId)) {
                    throw SecurityException("Audit owner identity does not match the local workspace.")
                }
            }
            UserRole.OPERATOR -> {
                AuthorizationGuard.requireUnlockedOwner(session)
                val agent = db.aiAgentDao().getByIdForOwner(actorId, session.ownerId)
                    ?: throw SecurityException("Audit operator identity is not a registered agent.")
                if (agent.ownerId != session.ownerId) {
                    throw SecurityException("Cross-tenant audit actor attribution denied.")
                }
                if (agent.businessId != null && agent.businessId != businessId) {
                    throw SecurityException("Audit business scope does not match the operator.")
                }
            }
            UserRole.MANAGER, UserRole.VIEWER -> {
                throw SecurityException("This local app version does not authorize this audit actor role.")
            }
        }

        // A denied cross-workspace attempt may name a foreign business. Keep the attempt
        // in the scrubbed details, but never attach a foreign business FK to this owner's audit.
        val safeBusinessId = if (businessId == null) {
            null
        } else {
            val target = db.businessDao().getByIdForOwner(businessId, session.ownerId)
            if (target?.ownerId == session.ownerId) businessId
            else if (outcome == "DENIED") null
            else throw SecurityException("Audit event cannot be attached to a foreign business.")
        }
        insertAuditInternal(actorId, actorRole, safeBusinessId, action, outcome, details)
    }

    private suspend fun insertAuditInternal(
        actorId: String,
        actorRole: UserRole,
        businessId: String?,
        action: String,
        outcome: String,
        details: String
    ) {
        // Pre-owner unlock failures cannot be attributed to an owner workspace; retain no
        // unowned audit row rather than making it visible to whichever owner unlocks later.
        val activeOwnerId = vault.sessionFlow.first().takeIf { it.isUnlocked }?.ownerId ?: return
        val ownerId = when (actorRole) {
            UserRole.OWNER -> actorId.takeIf { it == activeOwnerId }
            UserRole.OPERATOR -> activeOwnerId.takeIf { db.aiAgentDao().getByIdForOwner(actorId, it) != null }
            else -> null
        } ?: return
        db.auditEventDao().insert(
            AuditEvent(
                id = "aud_${UUID.randomUUID().toString().take(8)}",
                actorId = actorId,
                actorRole = actorRole,
                businessId = businessId,
                action = action.take(64),
                outcome = outcome.take(32),
                details = AuthorizationGuard.scrubForAudit(details),
                timestamp = System.currentTimeMillis()
            ).toEntity(ownerId)
        )
    }

    companion object {
        const val DEFAULT_APPROVAL_TTL_MS = 24 * 60 * 60_000L
    }
}
