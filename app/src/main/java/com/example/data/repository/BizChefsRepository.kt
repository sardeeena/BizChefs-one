package com.example.data.repository

import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.*
import com.example.domain.model.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

class BizChefsRepository(
    private val db: BizChefsDatabase,
    private val vault: VaultPreferences,
    private val commsRegistry: AndroidCommunicationRegistry
) {
    val sessionFlow: Flow<OwnerSession> = vault.sessionFlow

    val businessesFlow: Flow<List<Business>> =
        db.businessDao().observeBusinesses().map { list -> list.map { it.toDomain() } }

    val agentsFlow: Flow<List<AiAgent>> =
        db.aiAgentDao().observeAllAgents().map { list -> list.map { it.toDomain() } }

    val tasksFlow: Flow<List<BusinessTask>> =
        db.businessTaskDao().observeAllTasks().map { list -> list.map { it.toDomain() } }

    val approvalsFlow: Flow<List<ApprovalRequest>> =
        db.approvalRequestDao().observeAllApprovals().map { list -> list.map { it.toDomain() } }

    val financialRecordsFlow: Flow<List<FinancialRecord>> =
        db.financialRecordDao().observeAllRecords().map { list -> list.map { it.toDomain() } }

    val notificationsFlow: Flow<List<NotificationItem>> =
        db.notificationDao().observeAllNotifications().map { list -> list.map { it.toDomain() } }

    val auditEventsFlow: Flow<List<AuditEvent>> =
        db.auditEventDao().observeRecentEvents().map { list -> list.map { it.toDomain() } }

    val automationRulesFlow: Flow<List<AutomationRule>> =
        db.automationDao().observeRules().map { list -> list.map { it.toDomain() } }

    val automationLogsFlow: Flow<List<AutomationLog>> =
        db.automationDao().observeLogs().map { list -> list.map { it.toDomain() } }

    val communicationsFlow: Flow<List<CommunicationIntegration>> =
        db.channelConfigDao().observeConfigs().map { configs -> commsRegistry.evaluateAll(configs) }

    fun observeMembersForBusiness(businessId: String): Flow<List<BusinessMember>> =
        db.businessMemberDao().observeMembersForBusiness(businessId).map { list -> list.map { it.toDomain() } }

    fun observeConversation(conversationKey: String): Flow<List<AssistantMessage>> =
        db.assistantMessageDao().observeConversation(conversationKey).map { list -> list.map { it.toDomain() } }

    suspend fun initializeOwner(name: String, email: String, pin: String): Result<OwnerSession> {
        val cleanName = name.trim()
        val cleanPin = pin.trim()
        if (cleanName.length < 2) {
            return Result.failure(IllegalArgumentException("Owner name must be at least 2 characters."))
        }
        if (cleanPin.length !in 4..8 || !cleanPin.all { it.isDigit() }) {
            return Result.failure(IllegalArgumentException("Passcode must be 4–8 digits."))
        }
        val session = vault.initializeOwner(cleanName, email.trim(), cleanPin)
        ensureDefaultPersonalOperator(session.ownerId)
        logAudit(
            actorId = session.ownerId,
            actorRole = UserRole.OWNER,
            businessId = null,
            action = "OWNER_WORKSPACE_INITIALIZED",
            outcome = "SUCCESS",
            details = "Local Owner workspace created for ${session.ownerName}"
        )
        return Result.success(session)
    }

    suspend fun unlockWorkspace(pin: String): Boolean {
        val session = vault.sessionFlow.first()
        val ok = vault.unlockWithPin(pin)
        logAudit(
            actorId = session.ownerId.ifBlank { "unknown" },
            actorRole = UserRole.OWNER,
            businessId = null,
            action = "WORKSPACE_UNLOCK",
            outcome = if (ok) "SUCCESS" else "DENIED",
            details = if (ok) "Owner passcode verified" else "Invalid passcode attempt"
        )
        return ok
    }

    suspend fun lockSession() {
        val session = vault.sessionFlow.first()
        vault.lockSession()
        if (session.ownerId.isNotBlank()) {
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "WORKSPACE_LOCKED",
                outcome = "SUCCESS",
                details = "Owner locked session"
            )
        }
    }

    suspend fun setLanguage(language: AppLanguage) {
        vault.setLanguage(language)
    }

    suspend fun setTtsEnabled(enabled: Boolean) {
        vault.setTtsEnabled(enabled)
    }

    suspend fun setSelectedBusinessId(businessId: String?) {
        vault.setSelectedBusinessId(businessId)
    }

    private suspend fun ensureDefaultPersonalOperator(ownerId: String) {
        val existing = db.aiAgentDao().observeAllAgents().first()
        if (existing.none { it.businessId == null }) {
            val now = System.currentTimeMillis()
            db.aiAgentDao().upsert(
                AiAgent(
                    id = "agent_personal_root",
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

    private suspend fun requireOwnerSession(): OwnerSession {
        val session = vault.sessionFlow.first()
        check(session.isConfigured && session.isUnlocked) {
            "Owner session must be unlocked before modifying workspace data."
        }
        return session
    }

    suspend fun createBusiness(
        name: String,
        industry: String,
        currency: String,
        description: String
    ): Result<Business> {
        return try {
            val session = requireOwnerSession()
            require(name.trim().isNotEmpty()) { "Business name is required." }
            val business = Business(
                id = "biz_${UUID.randomUUID().toString().take(8)}",
                ownerId = session.ownerId,
                name = name.trim(),
                industry = industry.trim().ifBlank { "General Operations" },
                currency = currency.trim().uppercase().ifBlank { "USD" },
                description = description.trim(),
                active = true,
                createdAt = System.currentTimeMillis()
            )
            db.businessDao().upsert(business.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = business.id,
                action = "BUSINESS_CREATED",
                outcome = "SUCCESS",
                details = "Created isolated workspace '${business.name}' (${business.currency})"
            )
            Result.success(business)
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
            val session = requireOwnerSession()
            val business = db.businessDao().getById(businessId)
                ?: return Result.failure(IllegalArgumentException("Target business not found."))
            check(business.ownerId == session.ownerId) { "Cross-company access denied." }
            require(fullName.trim().isNotEmpty()) { "Member name is required." }

            val member = BusinessMember(
                id = "mem_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                fullName = fullName.trim(),
                email = email.trim(),
                role = role,
                canApproveAgentActions = canApprove,
                addedAt = System.currentTimeMillis()
            )
            db.businessMemberDao().upsert(member.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = businessId,
                action = "MEMBER_ADDED",
                outcome = "SUCCESS",
                details = "Added ${member.fullName} as ${role.name} in ${business.name}"
            )
            Result.success(Unit)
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
            val session = requireOwnerSession()
            require(name.trim().isNotEmpty()) { "Agent name is required." }

            // Enforce company boundary: Business AI Employees cannot hold CROSS_BUSINESS_READ
            val scopedPermissions = if (businessId != null) {
                val biz = db.businessDao().getById(businessId)
                    ?: return Result.failure(IllegalArgumentException("Assigned business not found."))
                check(biz.ownerId == session.ownerId) { "Cross-company assignment denied." }
                permissions - AgentPermission.CROSS_BUSINESS_READ
            } else {
                permissions
            }

            val agent = AiAgent(
                id = "agent_${UUID.randomUUID().toString().take(8)}",
                ownerId = session.ownerId,
                businessId = businessId,
                name = name.trim(),
                role = role,
                responsibilities = responsibilities.trim().ifBlank { role.defaultResponsibilities },
                permissions = scopedPermissions,
                requireOwnerApproval = requireApproval,
                status = AgentStatus.ACTIVE,
                lastActiveAt = null,
                createdAt = System.currentTimeMillis()
            )
            db.aiAgentDao().upsert(agent.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = businessId,
                action = "AI_AGENT_CREATED",
                outcome = "SUCCESS",
                details = "Created ${agent.role.labelEn} '${agent.name}' (approvalRequired=${agent.requireOwnerApproval})"
            )
            Result.success(agent)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleAgentStatus(agentId: String): Result<Unit> {
        return try {
            val session = requireOwnerSession()
            val agent = db.aiAgentDao().getById(agentId)
                ?: return Result.failure(IllegalArgumentException("Agent not found."))
            val nextStatus = if (agent.status == AgentStatus.ACTIVE.name) AgentStatus.SUSPENDED else AgentStatus.ACTIVE
            db.aiAgentDao().updateStatus(agentId, nextStatus.name)
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = agent.businessId,
                action = if (nextStatus == AgentStatus.SUSPENDED) "AI_AGENT_SUSPENDED" else "AI_AGENT_ACTIVATED",
                outcome = "SUCCESS",
                details = "Updated status of '${agent.name}' to ${nextStatus.name}"
            )
            Result.success(Unit)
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
            val session = requireOwnerSession()
            require(title.trim().isNotEmpty()) { "Task title is required." }

            if (assignedAgentId != null) {
                val agent = db.aiAgentDao().getById(assignedAgentId)
                if (agent != null && agent.businessId != null && agent.businessId != businessId) {
                    return Result.failure(
                        SecurityException("Cross-company isolation violation: Agent belongs to a different business.")
                    )
                }
            }

            val task = BusinessTask(
                id = "task_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                assignedAgentId = assignedAgentId,
                title = title.trim(),
                notes = notes.trim(),
                status = TaskStatus.PENDING,
                priority = priority,
                dueAt = dueAt,
                createdAt = System.currentTimeMillis()
            )
            db.businessTaskDao().upsert(task.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = businessId,
                action = "TASK_CREATED",
                outcome = "SUCCESS",
                details = "Task '${task.title}' created (${task.priority.name})"
            )
            Result.success(task)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun updateTaskStatus(taskId: String, status: TaskStatus): Result<Unit> {
        return try {
            val session = requireOwnerSession()
            db.businessTaskDao().updateStatus(taskId, status.name)
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = null,
                action = "TASK_STATUS_UPDATED",
                outcome = "SUCCESS",
                details = "Task $taskId marked ${status.name}"
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun logFinancialRecord(
        businessId: String,
        entryType: LedgerEntryType,
        title: String,
        amountCents: Long,
        currency: String
    ): Result<Unit> {
        return try {
            val session = requireOwnerSession()
            val biz = db.businessDao().getById(businessId)
                ?: return Result.failure(IllegalArgumentException("Business not found."))
            check(biz.ownerId == session.ownerId) { "Cross-company ledger write denied." }
            require(title.trim().isNotEmpty()) { "Entry title is required." }
            require(amountCents > 0) { "Amount must be greater than zero." }

            val record = FinancialRecord(
                id = "fin_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                entryType = entryType,
                title = title.trim(),
                amountCents = amountCents,
                currency = currency.trim().uppercase().ifBlank { biz.currency },
                verifiedSource = "Owner Manual Entry",
                recordedAt = System.currentTimeMillis()
            )
            db.financialRecordDao().upsert(record.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = businessId,
                action = "FINANCIAL_RECORD_LOGGED",
                outcome = "SUCCESS",
                details = "${entryType.name}: ${record.title} (${record.amountCents / 100.0} ${record.currency})"
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun queueApprovalRequest(
        businessId: String?,
        agent: AiAgent,
        actionType: String,
        summary: String,
        payloadJson: String
    ): ApprovalRequest {
        val req = ApprovalRequest(
            id = "apr_${UUID.randomUUID().toString().take(8)}",
            businessId = businessId,
            agentId = agent.id,
            agentName = agent.name,
            actionType = actionType,
            summary = summary,
            payloadJson = payloadJson,
            status = ApprovalStatus.PENDING,
            createdAt = System.currentTimeMillis()
        )
        db.approvalRequestDao().upsert(req.toEntity())
        db.notificationDao().upsert(
            NotificationItem(
                id = "ntf_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                title = "Approval Required: ${agent.name}",
                body = summary,
                severity = NotificationSeverity.WARNING,
                isRead = false,
                createdAt = System.currentTimeMillis()
            ).toEntity()
        )
        return req
    }

    suspend fun resolveApproval(approvalId: String, approved: Boolean): Result<Unit> {
        return try {
            val session = requireOwnerSession()
            val req = db.approvalRequestDao().getById(approvalId)
                ?: return Result.failure(IllegalArgumentException("Approval request not found."))
            if (req.status != ApprovalStatus.PENDING.name) {
                return Result.failure(IllegalStateException("Approval request already resolved."))
            }
            val next = if (approved) ApprovalStatus.APPROVED else ApprovalStatus.REJECTED
            db.approvalRequestDao().resolve(approvalId, next.name, System.currentTimeMillis())

            // Execute underlying local task creation if approved and actionType == CREATE_TASK
            if (approved && req.actionType == "CREATE_TASK") {
                db.businessTaskDao().upsert(
                    BusinessTask(
                        id = "task_${UUID.randomUUID().toString().take(8)}",
                        businessId = req.businessId,
                        assignedAgentId = req.agentId,
                        title = req.summary.removePrefix("Create task: ").take(120),
                        notes = "Approved from ${req.agentName} request",
                        status = TaskStatus.PENDING,
                        priority = TaskPriority.MEDIUM,
                        dueAt = System.currentTimeMillis() + 86_400_000L,
                        createdAt = System.currentTimeMillis()
                    ).toEntity()
                )
            }

            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = req.businessId,
                action = if (approved) "APPROVAL_GRANTED" else "APPROVAL_REJECTED",
                outcome = "SUCCESS",
                details = "${req.agentName}: ${req.summary}"
            )
            Result.success(Unit)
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
        requireApproval: Boolean
    ): Result<AutomationRule> {
        return try {
            val session = requireOwnerSession()
            require(name.trim().isNotEmpty()) { "Automation name is required." }
            val rule = AutomationRule(
                id = "auto_${UUID.randomUUID().toString().take(8)}",
                businessId = businessId,
                name = name.trim(),
                trigger = trigger,
                conditionText = conditionText.trim().ifBlank { "Always active when enabled" },
                action = action,
                requireApproval = requireApproval,
                enabled = true,
                lastRunAt = null,
                createdAt = System.currentTimeMillis()
            )
            db.automationDao().upsertRule(rule.toEntity())
            logAudit(
                actorId = session.ownerId,
                actorRole = UserRole.OWNER,
                businessId = businessId,
                action = "AUTOMATION_CREATED",
                outcome = "SUCCESS",
                details = "Automation '${rule.name}' (${trigger.labelEn} -> ${action.labelEn})"
            )
            Result.success(rule)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun toggleAutomationRule(ruleId: String, enabled: Boolean) {
        val session = requireOwnerSession()
        db.automationDao().setEnabled(ruleId, enabled)
        logAudit(
            actorId = session.ownerId,
            actorRole = UserRole.OWNER,
            businessId = null,
            action = if (enabled) "AUTOMATION_ENABLED" else "AUTOMATION_DISABLED",
            outcome = "SUCCESS",
            details = "Rule $ruleId enabled=$enabled"
        )
    }

    suspend fun executeAutomationNow(rule: AutomationRule): Result<AutomationLog> {
        return try {
            val session = requireOwnerSession()
            val now = System.currentTimeMillis()
            if (!rule.enabled) {
                val log = AutomationLog(
                    id = "alog_${UUID.randomUUID().toString().take(8)}",
                    ruleId = rule.id,
                    ruleName = rule.name,
                    businessId = rule.businessId,
                    succeeded = false,
                    message = "Skipped execution: Rule is currently disabled.",
                    timestamp = now
                )
                db.automationDao().insertLog(log.toEntity())
                return Result.success(log)
            }

            if (rule.requireApproval) {
                val rootAgent = db.aiAgentDao().observeAllAgents().first().firstOrNull()?.toDomain()
                    ?: AiAgent(
                        id = "agent_personal_root",
                        ownerId = session.ownerId,
                        businessId = rule.businessId,
                        name = "Automation Dispatcher",
                        role = AgentRole.OPERATIONS_MANAGER,
                        responsibilities = "",
                        permissions = setOf(AgentPermission.TRIGGER_AUTOMATION),
                        requireOwnerApproval = true,
                        status = AgentStatus.ACTIVE,
                        lastActiveAt = now,
                        createdAt = now
                    )
                queueApprovalRequest(
                    businessId = rule.businessId,
                    agent = rootAgent,
                    actionType = "AUTOMATION_${rule.action.name}",
                    summary = "Execute automation '${rule.name}' (${rule.action.labelEn})",
                    payloadJson = "{\"ruleId\":\"${rule.id}\"}"
                )
                val log = AutomationLog(
                    id = "alog_${UUID.randomUUID().toString().take(8)}",
                    ruleId = rule.id,
                    ruleName = rule.name,
                    businessId = rule.businessId,
                    succeeded = true,
                    message = "Queued for Owner Approval before executing ${rule.action.labelEn}.",
                    timestamp = now
                )
                db.automationDao().updateLastRun(rule.id, now)
                db.automationDao().insertLog(log.toEntity())
                return Result.success(log)
            }

            // Execute supported local action honestly
            val msg = when (rule.action) {
                AutomationAction.CREATE_TASK -> {
                    createTask(
                        businessId = rule.businessId,
                        assignedAgentId = null,
                        title = "Automated: ${rule.name}",
                        notes = "Triggered via ${rule.trigger.labelEn} (${rule.conditionText})",
                        priority = TaskPriority.MEDIUM
                    )
                    "Created follow-up task in local workspace."
                }
                AutomationAction.NOTIFY_OWNER -> {
                    db.notificationDao().upsert(
                        NotificationItem(
                            id = "ntf_${UUID.randomUUID().toString().take(8)}",
                            businessId = rule.businessId,
                            title = "Automation Alert: ${rule.name}",
                            body = "Condition met: ${rule.conditionText}",
                            severity = NotificationSeverity.INFO,
                            isRead = false,
                            createdAt = now
                        ).toEntity()
                    )
                    "Owner alert recorded in dashboard notifications."
                }
                AutomationAction.GENERATE_BRIEFING -> {
                    db.notificationDao().upsert(
                        NotificationItem(
                            id = "ntf_${UUID.randomUUID().toString().take(8)}",
                            businessId = rule.businessId,
                            title = "Briefing Ready: ${rule.name}",
                            body = "Local workspace operational summary prepared.",
                            severity = NotificationSeverity.INFO,
                            isRead = false,
                            createdAt = now
                        ).toEntity()
                    )
                    "Generated local operational briefing notification."
                }
                AutomationAction.PREPARE_OUTREACH -> {
                    val failLog = AutomationLog(
                        id = "alog_${UUID.randomUUID().toString().take(8)}",
                        ruleId = rule.id,
                        ruleName = rule.name,
                        businessId = rule.businessId,
                        succeeded = false,
                        message = "Failed: External communication transport is not yet connected.",
                        timestamp = now
                    )
                    db.automationDao().insertLog(failLog.toEntity())
                    return Result.success(failLog)
                }
            }

            db.automationDao().updateLastRun(rule.id, now)
            val log = AutomationLog(
                id = "alog_${UUID.randomUUID().toString().take(8)}",
                ruleId = rule.id,
                ruleName = rule.name,
                businessId = rule.businessId,
                succeeded = true,
                message = msg,
                timestamp = now
            )
            db.automationDao().insertLog(log.toEntity())
            Result.success(log)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun saveChannelConfig(channel: CommunicationChannel, account: String, connected: Boolean) {
        val session = requireOwnerSession()
        db.channelConfigDao().upsert(
            ChannelConfigEntity(
                channelName = channel.name,
                configuredAccount = account.trim(),
                connected = connected,
                updatedAt = System.currentTimeMillis()
            )
        )
        logAudit(
            actorId = session.ownerId,
            actorRole = UserRole.OWNER,
            businessId = null,
            action = "COMMS_CHANNEL_UPDATED",
            outcome = "SUCCESS",
            details = "${channel.titleEn} configuration updated (connected=$connected)"
        )
    }

    suspend fun markNotificationRead(id: String) {
        db.notificationDao().markRead(id)
    }

    suspend fun saveAssistantMessage(message: AssistantMessage) {
        db.assistantMessageDao().insert(message.toEntity())
    }

    suspend fun markAssistantActionResolved(messageId: String) {
        db.assistantMessageDao().markActionResolved(messageId)
    }

    suspend fun clearConversation(conversationKey: String) {
        db.assistantMessageDao().clearConversation(conversationKey)
    }

    suspend fun recordAgentUsage(agentId: String) {
        db.aiAgentDao().updateLastActive(agentId, System.currentTimeMillis())
    }

    suspend fun logAudit(
        actorId: String,
        actorRole: UserRole,
        businessId: String?,
        action: String,
        outcome: String,
        details: String
    ) {
        db.auditEventDao().insert(
            AuditEvent(
                id = "aud_${UUID.randomUUID().toString().take(8)}",
                actorId = actorId,
                actorRole = actorRole,
                businessId = businessId,
                action = action,
                outcome = outcome,
                details = details,
                timestamp = System.currentTimeMillis()
            ).toEntity()
        )
    }
}
