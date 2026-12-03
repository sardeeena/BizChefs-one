package com.example.domain.model

enum class AppLanguage(val code: String, val displayLabel: String) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

enum class UserRole(val titleEn: String, val titleAr: String) {
    OWNER("Owner", "المالك"),
    MANAGER("Manager", "مدير"),
    OPERATOR("Operator", "مشغّل"),
    VIEWER("Viewer", "مراقب")
}

data class OwnerSession(
    val isConfigured: Boolean = false,
    val isUnlocked: Boolean = false,
    val ownerId: String = "",
    val ownerName: String = "",
    val ownerEmail: String = "",
    val role: UserRole = UserRole.OWNER,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val ttsEnabled: Boolean = false,
    val selectedBusinessId: String? = null
)

data class Business(
    val id: String,
    val ownerId: String,
    val name: String,
    val industry: String,
    val currency: String,
    val description: String,
    val active: Boolean = true,
    val createdAt: Long
)

data class BusinessMember(
    val id: String,
    val businessId: String,
    val fullName: String,
    val email: String,
    val role: UserRole,
    val canApproveAgentActions: Boolean,
    val addedAt: Long
)

enum class AgentRole(val labelEn: String, val labelAr: String, val defaultResponsibilities: String) {
    PERSONAL_ASSISTANT(
        "Personal Assistant",
        "المساعد الشخصي",
        "Executive calendar, personal directives, and cross-business owner coordination"
    ),
    CUSTOMER_SUPPORT(
        "Customer Support Agent",
        "وكيل دعم العملاء",
        "Customer inquiry triage, SLA escalation, and draft response preparation"
    ),
    SALES_AGENT(
        "Sales Agent",
        "وكيل المبيعات",
        "Lead qualification, proposal preparation, and follow-up task scheduling"
    ),
    FINANCE_ASSISTANT(
        "Finance Assistant",
        "مساعد المالية",
        "Ledger entry review, invoice reminders, and owner-approved expense logging"
    ),
    MARKETING_ASSISTANT(
        "Marketing Assistant",
        "مساعد التسويق",
        "Campaign briefs, content drafts, and channel outreach preparation"
    ),
    OPERATIONS_MANAGER(
        "Operations Manager",
        "مدير العمليات",
        "Daily workflow coordination, vendor follow-ups, and blocker escalation"
    ),
    HR_ASSISTANT(
        "HR Assistant",
        "مساعد الموارد البشرية",
        "Staff onboarding checklists, role policies, and internal team coordination"
    )
}

enum class AgentPermission(val labelEn: String, val labelAr: String) {
    READ_TASKS("Read Tasks", "قراءة المهام"),
    CREATE_TASKS("Create Tasks", "إنشاء المهام"),
    DRAFT_COMMS("Prepare Comms Drafts", "تجهيز مسودات التواصل"),
    VIEW_FINANCE("View Financial Ledger", "عرض السجل المالي"),
    LOG_FINANCE("Propose Financial Entry", "اقتراح قيد مالي"),
    TRIGGER_AUTOMATION("Run Automations", "تشغيل الأتمتة"),
    CROSS_BUSINESS_READ("Cross-Business Overview", "قراءة جميع الشركات")
}

enum class AgentStatus {
    ACTIVE,
    SUSPENDED
}

data class AiAgent(
    val id: String,
    val ownerId: String,
    val businessId: String?, // null = Personal AI Operator (Owner Scope)
    val name: String,
    val role: AgentRole,
    val responsibilities: String,
    val permissions: Set<AgentPermission>,
    val requireOwnerApproval: Boolean,
    val status: AgentStatus,
    val lastActiveAt: Long?,
    val createdAt: Long
) {
    val isPersonalOperator: Boolean get() = businessId == null
}

enum class TaskStatus {
    PENDING,
    IN_PROGRESS,
    COMPLETED,
    BLOCKED
}

enum class TaskPriority {
    HIGH,
    MEDIUM,
    LOW
}

data class BusinessTask(
    val id: String,
    val businessId: String?,
    val assignedAgentId: String?,
    val title: String,
    val notes: String,
    val status: TaskStatus,
    val priority: TaskPriority,
    val dueAt: Long,
    val createdAt: Long
)

enum class ApprovalStatus {
    PENDING,
    APPROVED,
    REJECTED
}

data class ApprovalRequest(
    val id: String,
    val businessId: String?,
    val agentId: String,
    val agentName: String,
    val actionType: String,
    val summary: String,
    val payloadJson: String,
    val status: ApprovalStatus,
    val createdAt: Long,
    val resolvedAt: Long? = null
)

enum class LedgerEntryType {
    REVENUE,
    EXPENSE,
    INVOICE
}

data class FinancialRecord(
    val id: String,
    val businessId: String,
    val entryType: LedgerEntryType,
    val title: String,
    val amountCents: Long,
    val currency: String,
    val verifiedSource: String,
    val recordedAt: Long
)

enum class NotificationSeverity {
    INFO,
    WARNING,
    CRITICAL
}

data class NotificationItem(
    val id: String,
    val businessId: String?,
    val title: String,
    val body: String,
    val severity: NotificationSeverity,
    val isRead: Boolean,
    val createdAt: Long
)

data class AuditEvent(
    val id: String,
    val actorId: String,
    val actorRole: UserRole,
    val businessId: String?,
    val action: String,
    val outcome: String,
    val details: String,
    val timestamp: Long
)

enum class AutomationTrigger(val labelEn: String, val labelAr: String) {
    TASK_OVERDUE("Task Overdue", "تأخر مهمة"),
    NEW_APPROVAL_NEEDED("Approval Queued", "طلب موافقة جديد"),
    DAILY_BRIEFING("Daily Executive Briefing", "الموجز التنفيذي اليومي"),
    INBOUND_CHANNEL_EVENT("Inbound Comms Event", "حدث تواصل وارد"),
    MANUAL_DISPATCH("Manual Trigger", "تشغيل يدوي")
}

enum class AutomationAction(val labelEn: String, val labelAr: String) {
    GENERATE_BRIEFING("Generate Executive Summary", "إنشاء ملخص تنفيذي"),
    CREATE_TASK("Create Follow-Up Task", "إنشاء مهمة متابعة"),
    NOTIFY_OWNER("Dispatch Owner Alert", "إرسال تنبيه للمالك"),
    PREPARE_OUTREACH("Prepare Channel Draft", "تجهيز مسودة تواصل")
}

data class AutomationRule(
    val id: String,
    val businessId: String?,
    val name: String,
    val trigger: AutomationTrigger,
    val conditionText: String,
    val action: AutomationAction,
    val requireApproval: Boolean,
    val enabled: Boolean,
    val lastRunAt: Long?,
    val createdAt: Long
)

data class AutomationLog(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val businessId: String?,
    val succeeded: Boolean,
    val message: String,
    val timestamp: Long
)

enum class CommunicationChannel(
    val titleEn: String,
    val titleAr: String,
    val packageName: String? = null,
    val transportType: String
) {
    WHATSAPP("WhatsApp", "واتساب", "com.whatsapp", "WhatsApp Cloud API / App Intent"),
    SMS("SMS", "الرسائل النصية", null, "Android Telephony / SMS Intent"),
    TELEGRAM("Telegram", "تيليجرام", "org.telegram.messenger", "Telegram Bot / MTProto"),
    FACEBOOK_MESSENGER("Facebook Messenger", "ماسنجر", "com.facebook.orca", "Meta Graph Messenger API"),
    PHONE_CALLS("Phone Calls", "المكالمات الهاتفية", null, "Android Dialer / TelecomManager"),
    EMAIL("Email", "البريد الإلكتروني", null, "SMTP / OAuth / Mailto Intent")
}

enum class IntegrationStatus {
    CONNECTED,
    NOT_CONNECTED,
    PERMISSION_REQUIRED,
    NOT_YET_IMPLEMENTED
}

data class CommunicationIntegration(
    val channel: CommunicationChannel,
    val status: IntegrationStatus,
    val configuredAccount: String,
    val nativeAppInstalled: Boolean,
    val notes: String,
    val supportsNativeHandoff: Boolean
)

enum class MessageSender {
    USER,
    AI
}

enum class AssistantResponseKind {
    ANSWER,
    ACTION_PREPARED,
    ACTION_EXECUTED,
    APPROVAL_REQUIRED,
    ACTION_FAILED
}

data class AssistantMessage(
    val id: String,
    val conversationKey: String,
    val sender: MessageSender,
    val agentId: String?,
    val agentName: String,
    val businessId: String?,
    val text: String,
    val kind: AssistantResponseKind,
    val proposedToolName: String? = null,
    val proposedToolPayload: String? = null,
    val approvalId: String? = null,
    val actionResolved: Boolean = false,
    val createdAt: Long
)
