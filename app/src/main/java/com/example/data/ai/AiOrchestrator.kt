package com.example.data.ai

import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.UUID

/**
 * Provider-agnostic AI Orchestration contract.
 * Designed so Firebase AI Logic (Gemini tool calling + multi-step execution) or any future LLM provider
 * can be swapped in behind this interface without changing ViewModels or Compose UI.
 */
data class AiToolDefinition(
    val name: String,
    val description: String,
    val requiredPermission: AgentPermission
)

data class AiRequestContext(
    val prompt: String,
    val agent: AiAgent,
    val activeBusiness: Business?,
    val allBusinesses: List<Business>,
    val openTaskCount: Int,
    val pendingApprovalCount: Int,
    val language: AppLanguage
)

interface AiRepository {
    val isLiveCloudModel: Boolean
    val providerLabel: String
    val supportedTools: List<AiToolDefinition>

    suspend fun processDirective(context: AiRequestContext): AssistantMessage
    suspend fun executePreparedTool(
        message: AssistantMessage,
        agent: AiAgent,
        activeBusiness: Business?
    ): AssistantMessage
}

class PlaceholderAiRepository(
    private val repository: BizChefsRepository
) : AiRepository {

    override val isLiveCloudModel: Boolean = false
    override val providerLabel: String = "Placeholder AI Engine (Firebase AI Logic Required for Live Gemini)"

    override val supportedTools: List<AiToolDefinition> = listOf(
        AiToolDefinition("create_task", "Create a scoped operational task", AgentPermission.CREATE_TASKS),
        AiToolDefinition("portfolio_briefing", "Summarize businesses, tasks, and pending approvals", AgentPermission.READ_TASKS),
        AiToolDefinition("draft_communication", "Prepare an external outreach draft for Owner review", AgentPermission.DRAFT_COMMS),
        AiToolDefinition("send_external_message", "Send WhatsApp/Email/SMS directly", AgentPermission.DRAFT_COMMS)
    )

    override suspend fun processDirective(context: AiRequestContext): AssistantMessage {
        delay(450)
        val now = System.currentTimeMillis()
        val agent = context.agent
        val convKey = conversationKeyFor(agent)
        val lower = context.prompt.lowercase()
        val isArabic = context.language == AppLanguage.ARABIC

        // 1. Check agent suspension status
        if (agent.status == AgentStatus.SUSPENDED) {
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "تم رفض التنفيذ: الوكيل '${agent.name}' معلّق حالياً من قبل المالك."
                } else {
                    "Execution blocked: Agent '${agent.name}' is currently SUSPENDED by the Owner."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        repository.recordAgentUsage(agent.id)

        // 2. Cross-company isolation check if a business-scoped agent is asked about another business
        if (agent.businessId != null) {
            val foreignBusiness = context.allBusinesses.firstOrNull { biz ->
                biz.id != agent.businessId && lower.contains(biz.name.lowercase())
            }
            if (foreignBusiness != null) {
                repository.logAudit(
                    actorId = agent.id,
                    actorRole = UserRole.OPERATOR,
                    businessId = agent.businessId,
                    action = "CROSS_COMPANY_ACCESS_BLOCKED",
                    outcome = "DENIED",
                    details = "${agent.name} attempted access to '${foreignBusiness.name}'"
                )
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = agent.businessId,
                    text = if (isArabic) {
                        "فشل الإجراء — عزل الشركات: '${agent.name}' مقيد بشركة واحدة ولا يملك صلاحية الوصول إلى '${foreignBusiness.name}'."
                    } else {
                        "Action failed — Company Isolation Enforced: '${agent.name}' is scoped exclusively to its assigned business and cannot access '${foreignBusiness.name}'."
                    },
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }
        }

        // 3. Detect external communication sending intent (honestly fail or prepare handoff)
        if (lower.contains("send whatsapp") || lower.contains("send sms") || lower.contains("send email") || lower.contains("أرسل واتساب") || lower.contains("أرسل رسالة")) {
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "تعذر الإرسال المباشر: قنوات التواصل الخارجية غير متصلة بنقل فعلي بعد. افتح مركز التواصل لاستخدام التطبيق الأصلي على أندرويد."
                } else {
                    "Action failed: Autonomous message delivery is not connected to a live transport yet. Open Communications to hand off a real draft via your native Android app."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        // 4. Detect task creation intent
        if (lower.startsWith("create task") || lower.startsWith("add task") || lower.contains("new task") || lower.contains("مهمة")) {
            if (AgentPermission.CREATE_TASKS !in agent.permissions) {
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = agent.businessId,
                    text = if (isArabic) {
                        "فشل الإجراء: هذا الوكيل لا يملك صلاحية إنشاء المهام (CREATE_TASKS)."
                    } else {
                        "Action failed: '${agent.name}' does not hold CREATE_TASKS permission."
                    },
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }

            val extractedTitle = context.prompt
                .replace(Regex("^(create|add)\\s+(a\\s+)?task[:\\s-]*", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { context.prompt.trim() }
                .take(100)

            val targetBizId = agent.businessId ?: context.activeBusiness?.id
            val scopeName = context.allBusinesses.firstOrNull { it.id == targetBizId }?.name
                ?: if (isArabic) "نطاق المالك الشخصي" else "Personal Owner Scope"

            if (agent.requireOwnerApproval) {
                val approval = repository.queueApprovalRequest(
                    businessId = targetBizId,
                    agent = agent,
                    actionType = "CREATE_TASK",
                    summary = "Create task: $extractedTitle",
                    payloadJson = "{\"title\":\"$extractedTitle\",\"scope\":\"$scopeName\"}"
                )
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = targetBizId,
                    text = if (isArabic) {
                        "[وضع تجريبي] طلب موافقة: جهّز '${agent.name}' مهمة جديدة '$extractedTitle' ضمن ($scopeName) وأرسلها لقائمة موافقات المالك."
                    } else {
                        "[Placeholder AI] Approval required: '${agent.name}' prepared task '$extractedTitle' under $scopeName and queued it for Owner authorization."
                    },
                    kind = AssistantResponseKind.APPROVAL_REQUIRED,
                    proposedToolName = "create_task",
                    proposedToolPayload = extractedTitle,
                    approvalId = approval.id,
                    createdAt = now
                )
            } else {
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = targetBizId,
                    text = if (isArabic) {
                        "[وضع تجريبي] إجراء جاهز: إنشاء المهمة '$extractedTitle' ضمن ($scopeName). اضغط للتنفيذ الفعلي في قاعدة البيانات المحلية."
                    } else {
                        "[Placeholder AI] Action prepared: Create task '$extractedTitle' under $scopeName. Confirm below to commit to your local workspace."
                    },
                    kind = AssistantResponseKind.ACTION_PREPARED,
                    proposedToolName = "create_task",
                    proposedToolPayload = extractedTitle,
                    createdAt = now
                )
            }
        }

        // 5. Portfolio / briefing question (real local counts, never fabricated financials)
        val scopeLabel = if (agent.isPersonalOperator) {
            if (isArabic) "المشغل الشخصي (جميع الشركات: ${context.allBusinesses.size})"
            else "Personal Operator (${context.allBusinesses.size} businesses)"
        } else {
            val bizName = context.allBusinesses.firstOrNull { it.id == agent.businessId }?.name ?: "Scoped Business"
            if (isArabic) "نطاق الشركة: $bizName" else "Business Scope: $bizName"
        }

        val answerText = if (isArabic) {
            "[استجابة نموذج تجريبي — يتطلب Firebase AI Logic للاتصال بـ Gemini]\n\n" +
                "النطاق النشط: $scopeLabel\n" +
                "• المهام المفتوحة الحالية: ${context.openTaskCount}\n" +
                "• الموافقات المعلقة: ${context.pendingApprovalCount}\n\n" +
                "يمكنك كتابة \"مهمة: مراجعة خطة الربع الأول\" لتجهيز إجراء فعلي وتنفيذه."
        } else {
            "[Placeholder AI Response — Enable Firebase AI Logic for Live Gemini]\n\n" +
                "Active Scope: $scopeLabel\n" +
                "• Open tasks in view: ${context.openTaskCount}\n" +
                "• Pending approvals: ${context.pendingApprovalCount}\n" +
                "• Financial telemetry: Only owner-logged entries are shown (no connected bank feeds).\n\n" +
                "Tip: Try \"Create task: Audit Q4 vendor contracts\" to test tool preparation and authorization."
        }

        return AssistantMessage(
            id = "msg_${UUID.randomUUID().toString().take(8)}",
            conversationKey = convKey,
            sender = MessageSender.AI,
            agentId = agent.id,
            agentName = agent.name,
            businessId = agent.businessId,
            text = answerText,
            kind = AssistantResponseKind.ANSWER,
            createdAt = now
        )
    }

    override suspend fun executePreparedTool(
        message: AssistantMessage,
        agent: AiAgent,
        activeBusiness: Business?
    ): AssistantMessage {
        val now = System.currentTimeMillis()
        val convKey = message.conversationKey
        return when (message.proposedToolName) {
            "create_task" -> {
                val title = message.proposedToolPayload.orEmpty().ifBlank { "Executive Follow-up" }
                val targetBizId = agent.businessId ?: activeBusiness?.id
                val result = repository.createTask(
                    businessId = targetBizId,
                    assignedAgentId = agent.id,
                    title = title,
                    notes = "Executed via ${agent.name}",
                    priority = TaskPriority.MEDIUM
                )
                repository.markAssistantActionResolved(message.id)
                if (result.isSuccess) {
                    AssistantMessage(
                        id = "msg_${UUID.randomUUID().toString().take(8)}",
                        conversationKey = convKey,
                        sender = MessageSender.AI,
                        agentId = agent.id,
                        agentName = agent.name,
                        businessId = targetBizId,
                        text = "Executed: Task '$title' has been saved to persistent storage and logged in the audit trail.",
                        kind = AssistantResponseKind.ACTION_EXECUTED,
                        createdAt = now
                    )
                } else {
                    AssistantMessage(
                        id = "msg_${UUID.randomUUID().toString().take(8)}",
                        conversationKey = convKey,
                        sender = MessageSender.AI,
                        agentId = agent.id,
                        agentName = agent.name,
                        businessId = targetBizId,
                        text = "Action failed: ${result.exceptionOrNull()?.message ?: "Unknown execution error."}",
                        kind = AssistantResponseKind.ACTION_FAILED,
                        createdAt = now
                    )
                }
            }
            else -> AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = "Action failed: Unsupported or unimplemented tool '${message.proposedToolName}'.",
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }
    }

    companion object {
        fun conversationKeyFor(agent: AiAgent): String =
            if (agent.businessId == null) "personal_${agent.id}" else "biz_${agent.businessId}_${agent.id}"
    }
}
