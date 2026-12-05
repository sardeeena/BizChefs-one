package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.domain.model.*
import com.example.security.AuthorizationGuard

@Entity(tableName = "owner_workspaces")
data class OwnerWorkspaceEntity(
    @PrimaryKey val ownerId: String,
    val ownerName: String,
    val createdAt: Long,
    val updatedAt: Long
)

@Entity(
    tableName = "businesses",
    foreignKeys = [
        ForeignKey(
            entity = OwnerWorkspaceEntity::class,
            parentColumns = ["ownerId"],
            childColumns = ["ownerId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["ownerId", "name"])
    ]
)
data class BusinessEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val name: String,
    val industry: String,
    val currency: String,
    val description: String,
    val active: Boolean,
    val createdAt: Long
)

@Entity(
    tableName = "business_members",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["businessId"])
    ]
)
data class BusinessMemberEntity(
    @PrimaryKey val id: String,
    val businessId: String,
    val fullName: String,
    val email: String,
    val role: String,
    val canApproveAgentActions: Boolean,
    val addedAt: Long
)

@Entity(
    tableName = "ai_agents",
    foreignKeys = [
        ForeignKey(
            entity = OwnerWorkspaceEntity::class,
            parentColumns = ["ownerId"],
            childColumns = ["ownerId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["businessId"])
    ]
)
data class AiAgentEntity(
    @PrimaryKey val id: String,
    val ownerId: String,
    val businessId: String?,
    val name: String,
    val role: String,
    val responsibilities: String,
    val permissionsCsv: String,
    val requireOwnerApproval: Boolean,
    val status: String,
    val lastActiveAt: Long?,
    val createdAt: Long
)

@Entity(
    tableName = "business_tasks",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AiAgentEntity::class,
            parentColumns = ["id"],
            childColumns = ["assignedAgentId"],
            onDelete = ForeignKey.SET_NULL,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["businessId", "status"]),
        Index(value = ["assignedAgentId"])
    ]
)
data class BusinessTaskEntity(
    @PrimaryKey val id: String,
    val businessId: String?,
    val assignedAgentId: String?,
    val title: String,
    val notes: String,
    val status: String,
    val priority: String,
    val dueAt: Long,
    val createdAt: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "approval_requests",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = AiAgentEntity::class,
            parentColumns = ["id"],
            childColumns = ["agentId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["businessId", "status"]),
        Index(value = ["agentId"]),
        Index(value = ["actionId"], unique = true)
    ]
)
data class ApprovalRequestEntity(
    @PrimaryKey val id: String,
    val businessId: String?,
    val agentId: String,
    val agentName: String,
    val actionId: String,
    val actionType: String,
    val summary: String,
    val payloadJson: String,
    val payloadHash: String,
    val status: String,
    val expiresAt: Long,
    val createdAt: Long,
    val resolvedAt: Long?,
    val resolvedBy: String?,
    val executionOutcome: String?
)

@Entity(
    tableName = "financial_records",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["businessId", "recordedAt"]),
        Index(value = ["businessId", "currency"])
    ]
)
data class FinancialRecordEntity(
    @PrimaryKey val id: String,
    val businessId: String,
    val entryType: String,
    val title: String,
    val amountCents: Long,
    val currency: String,
    val verifiedSource: String,
    val recordedAt: Long
)

@Entity(
    tableName = "notifications",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.SET_NULL,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["businessId", "isRead", "createdAt"])
    ]
)
data class NotificationEntity(
    @PrimaryKey val id: String,
    val businessId: String?,
    val title: String,
    val body: String,
    val severity: String,
    val isRead: Boolean,
    val createdAt: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "audit_events",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["businessId", "timestamp"]),
        Index(value = ["actorId", "timestamp"])
    ]
)
data class AuditEventEntity(
    @PrimaryKey val id: String,
    val actorId: String,
    val actorRole: String,
    val businessId: String?,
    val action: String,
    val outcome: String,
    val details: String,
    val timestamp: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "automation_rules",
    foreignKeys = [
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["businessId", "enabled"])
    ]
)
data class AutomationRuleEntity(
    @PrimaryKey val id: String,
    val businessId: String?,
    val name: String,
    val trigger: String,
    val conditionText: String,
    val action: String,
    val requireApproval: Boolean,
    val enabled: Boolean,
    val maxRetries: Int,
    val lastRunAt: Long?,
    val createdAt: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "automation_logs",
    foreignKeys = [
        ForeignKey(
            entity = AutomationRuleEntity::class,
            parentColumns = ["id"],
            childColumns = ["ruleId"],
            onDelete = ForeignKey.CASCADE,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.RESTRICT,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["ruleId", "timestamp"]),
        Index(value = ["businessId"]),
        Index(value = ["ownerId", "idempotencyKey"])
    ]
)
data class AutomationLogEntity(
    @PrimaryKey val id: String,
    val ruleId: String,
    val ruleName: String,
    val businessId: String?,
    val idempotencyKey: String,
    val outcome: String,
    val attemptCount: Int,
    val succeeded: Boolean,
    val message: String,
    val timestamp: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "channel_configs",
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["ownerId", "channelName"], unique = true)
    ]
)
data class ChannelConfigEntity(
    @PrimaryKey val id: String,
    val ownerId: String?,
    val channelName: String,
    val configuredAccount: String,
    val connected: Boolean,
    val updatedAt: Long
)

@Entity(
    tableName = "assistant_messages",
    foreignKeys = [
        ForeignKey(
            entity = AiAgentEntity::class,
            parentColumns = ["id"],
            childColumns = ["agentId"],
            onDelete = ForeignKey.SET_NULL,
            onUpdate = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = BusinessEntity::class,
            parentColumns = ["id"],
            childColumns = ["businessId"],
            onDelete = ForeignKey.SET_NULL,
            onUpdate = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["conversationKey", "createdAt"]),
        Index(value = ["agentId"]),
        Index(value = ["businessId"])
    ]
)
data class AssistantMessageEntity(
    @PrimaryKey val id: String,
    val conversationKey: String,
    val sender: String,
    val agentId: String?,
    val agentName: String,
    val businessId: String?,
    val text: String,
    val kind: String,
    val actionId: String?,
    val proposedToolName: String?,
    val proposedToolPayload: String?,
    val payloadHash: String?,
    val approvalId: String?,
    val actionResolved: Boolean,
    val createdAt: Long,
    val ownerId: String? = null
)

@Entity(
    tableName = "legacy_quarantine",
    indices = [
        Index(value = ["ownerId"]),
        Index(value = ["sourceTable", "sourceRowId"]),
        Index(value = ["resolution"])
    ]
)
data class LegacyQuarantineEntity(
    @PrimaryKey val id: String,
    val sourceTable: String,
    val sourceRowId: String,
    val missingParentTable: String,
    val missingParentId: String?,
    val resolution: String,
    val reason: String,
    val rawRowPayload: String,
    val quarantinedAt: Long,
    val ownerId: String? = null
)

// Mappers
fun LegacyQuarantineEntity.toDomain() = LegacyQuarantineRecord(
    id = id,
    sourceTable = sourceTable,
    sourceRowId = sourceRowId,
    missingParentTable = missingParentTable,
    missingParentId = missingParentId,
    resolution = QuarantineResolution.entries.firstOrNull { it.name == resolution } ?: QuarantineResolution.QUARANTINED,
    reason = reason,
    rawRowPayload = rawRowPayload,
    quarantinedAt = quarantinedAt
)

fun BusinessEntity.toDomain() = Business(id, ownerId, name, industry, currency, description, active, createdAt)
fun Business.toEntity() = BusinessEntity(id, ownerId, name, industry, currency, description, active, createdAt)

fun BusinessMemberEntity.toDomain() = BusinessMember(
    id = id,
    businessId = businessId,
    fullName = fullName,
    email = email,
    role = UserRole.entries.firstOrNull { it.name == role } ?: UserRole.OPERATOR,
    canApproveAgentActions = canApproveAgentActions,
    addedAt = addedAt
)
fun BusinessMember.toEntity() = BusinessMemberEntity(id, businessId, fullName, email, role.name, canApproveAgentActions, addedAt)

fun AiAgentEntity.toDomain() = AiAgent(
    id = id,
    ownerId = ownerId,
    businessId = businessId,
    name = name,
    role = AgentRole.entries.firstOrNull { it.name == role } ?: AgentRole.PERSONAL_ASSISTANT,
    responsibilities = responsibilities,
    permissions = permissionsCsv.split(",")
        .mapNotNull { token -> AgentPermission.entries.firstOrNull { it.name == token.trim() } }
        .toSet(),
    requireOwnerApproval = requireOwnerApproval,
    status = AgentStatus.entries.firstOrNull { it.name == status } ?: AgentStatus.ACTIVE,
    lastActiveAt = lastActiveAt,
    createdAt = createdAt
)
fun AiAgent.toEntity() = AiAgentEntity(
    id = id,
    ownerId = ownerId,
    businessId = businessId,
    name = name,
    role = role.name,
    responsibilities = responsibilities,
    permissionsCsv = permissions.joinToString(",") { it.name },
    requireOwnerApproval = requireOwnerApproval,
    status = status.name,
    lastActiveAt = lastActiveAt,
    createdAt = createdAt
)

fun BusinessTaskEntity.toDomain() = BusinessTask(
    id = id,
    businessId = businessId,
    assignedAgentId = assignedAgentId,
    title = title,
    notes = notes,
    status = TaskStatus.entries.firstOrNull { it.name == status } ?: TaskStatus.PENDING,
    priority = TaskPriority.entries.firstOrNull { it.name == priority } ?: TaskPriority.MEDIUM,
    dueAt = dueAt,
    createdAt = createdAt
)
fun BusinessTask.toEntity(ownerId: String?) = BusinessTaskEntity(id, businessId, assignedAgentId, title, notes, status.name, priority.name, dueAt, createdAt, ownerId)

fun ApprovalRequestEntity.toDomain() = ApprovalRequest(
    id = id,
    businessId = businessId,
    agentId = agentId,
    agentName = agentName,
    actionId = actionId,
    actionType = actionType,
    summary = summary,
    payloadJson = payloadJson,
    payloadHash = payloadHash,
    status = ApprovalStatus.entries.firstOrNull { it.name == status } ?: ApprovalStatus.PENDING,
    expiresAt = expiresAt,
    createdAt = createdAt,
    resolvedAt = resolvedAt,
    resolvedBy = resolvedBy,
    executionOutcome = executionOutcome
)
fun ApprovalRequest.toEntity() = ApprovalRequestEntity(
    id = id,
    businessId = businessId,
    agentId = agentId,
    agentName = agentName,
    actionId = actionId,
    actionType = actionType,
    summary = summary,
    payloadJson = payloadJson,
    payloadHash = payloadHash.ifBlank { AuthorizationGuard.sha256Hex(payloadJson) },
    status = status.name,
    expiresAt = expiresAt,
    createdAt = createdAt,
    resolvedAt = resolvedAt,
    resolvedBy = resolvedBy,
    executionOutcome = executionOutcome
)

@Suppress("DEPRECATION")
fun FinancialRecordEntity.toDomain() = FinancialRecord(
    id = id,
    businessId = businessId,
    entryType = when (entryType) {
        "INCOME" -> LedgerEntryType.LEGACY_INCOME
        else -> LedgerEntryType.entries.firstOrNull { it.name == entryType }
            ?: LedgerEntryType.LEGACY_UNRECOGNIZED
    },
    title = title,
    amountCents = amountCents,
    currency = currency,
    verifiedSource = verifiedSource,
    recordedAt = recordedAt
)
fun FinancialRecord.toEntity() = FinancialRecordEntity(id, businessId, entryType.name, title, amountCents, currency, verifiedSource, recordedAt)

fun NotificationEntity.toDomain() = NotificationItem(
    id = id,
    businessId = businessId,
    title = title,
    body = body,
    severity = NotificationSeverity.entries.firstOrNull { it.name == severity } ?: NotificationSeverity.INFO,
    isRead = isRead,
    createdAt = createdAt
)
fun NotificationItem.toEntity(ownerId: String?) = NotificationEntity(id, businessId, title, body, severity.name, isRead, createdAt, ownerId)

fun AuditEventEntity.toDomain() = AuditEvent(
    id = id,
    actorId = actorId,
    actorRole = UserRole.entries.firstOrNull { it.name == actorRole } ?: UserRole.OWNER,
    businessId = businessId,
    action = action,
    outcome = outcome,
    details = details,
    timestamp = timestamp
)
fun AuditEvent.toEntity(ownerId: String?) = AuditEventEntity(id, actorId, actorRole.name, businessId, action, outcome, details, timestamp, ownerId)

fun AutomationRuleEntity.toDomain() = AutomationRule(
    id = id,
    businessId = businessId,
    name = name,
    trigger = AutomationTrigger.entries.firstOrNull { it.name == trigger } ?: AutomationTrigger.MANUAL_DISPATCH,
    conditionText = conditionText,
    action = AutomationAction.entries.firstOrNull { it.name == action } ?: AutomationAction.GENERATE_BRIEFING,
    requireApproval = requireApproval,
    enabled = enabled,
    maxRetries = maxRetries,
    lastRunAt = lastRunAt,
    createdAt = createdAt
)
fun AutomationRule.toEntity(ownerId: String?) = AutomationRuleEntity(
    id = id,
    businessId = businessId,
    name = name,
    trigger = trigger.name,
    conditionText = conditionText,
    action = action.name,
    requireApproval = requireApproval,
    enabled = enabled,
    maxRetries = maxRetries,
    lastRunAt = lastRunAt,
    createdAt = createdAt,
    ownerId = ownerId
)

fun AutomationLogEntity.toDomain() = AutomationLog(
    id = id,
    ruleId = ruleId,
    ruleName = ruleName,
    businessId = businessId,
    idempotencyKey = idempotencyKey,
    outcome = AutomationOutcome.entries.firstOrNull { it.name == outcome }
        ?: if (succeeded) AutomationOutcome.EXECUTED else AutomationOutcome.FAILED,
    attemptCount = attemptCount,
    succeeded = succeeded,
    message = message,
    timestamp = timestamp
)
fun AutomationLog.toEntity(ownerId: String?) = AutomationLogEntity(
    id = id,
    ruleId = ruleId,
    ruleName = ruleName,
    businessId = businessId,
    idempotencyKey = idempotencyKey,
    outcome = outcome.name,
    attemptCount = attemptCount,
    succeeded = succeeded,
    message = message,
    timestamp = timestamp,
    ownerId = ownerId
)

fun AssistantMessageEntity.toDomain() = AssistantMessage(
    id = id,
    conversationKey = conversationKey,
    sender = MessageSender.entries.firstOrNull { it.name == sender } ?: MessageSender.USER,
    agentId = agentId,
    agentName = agentName,
    businessId = businessId,
    text = text,
    kind = AssistantResponseKind.entries.firstOrNull { it.name == kind } ?: AssistantResponseKind.ANSWER,
    actionId = actionId,
    proposedToolName = proposedToolName,
    proposedToolPayload = proposedToolPayload,
    payloadHash = payloadHash,
    approvalId = approvalId,
    actionResolved = actionResolved,
    createdAt = createdAt
)
fun AssistantMessage.toEntity(ownerId: String?) = AssistantMessageEntity(
    id = id,
    conversationKey = conversationKey,
    sender = sender.name,
    agentId = agentId,
    agentName = agentName,
    businessId = businessId,
    text = text,
    kind = kind.name,
    actionId = actionId,
    proposedToolName = proposedToolName,
    proposedToolPayload = proposedToolPayload,
    payloadHash = payloadHash,
    approvalId = approvalId,
    actionResolved = actionResolved,
    createdAt = createdAt,
    ownerId = ownerId
)
