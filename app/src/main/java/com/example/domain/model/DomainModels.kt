package com.example.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

enum class AppLanguage(val code: String, val displayLabel: String) {
    ENGLISH("en", "English"),
    ARABIC("ar", "العربية");

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: ENGLISH
    }
}

enum class ThemeMode(val code: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark");

    companion object {
        fun fromCode(code: String?): ThemeMode =
            entries.firstOrNull { it.code == code } ?: SYSTEM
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
    val selectedBusinessId: String? = null,
    val authAlgorithm: String = "",
    val failedAttempts: Int = 0,
    val lockoutUntilEpochMs: Long = 0L,
    val inactivityTimeoutMs: Long = 5 * 60_000L,
    val lockOnBackground: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM
) {
    fun lockoutRemainingMs(nowEpochMs: Long = System.currentTimeMillis()): Long =
        (lockoutUntilEpochMs - nowEpochMs).coerceAtLeast(0L)
}

/**
 * Exact currency definitions supporting integer minor-unit arithmetic without floating-point rounding.
 */
enum class SupportedCurrency(val code: String, val minorUnitDigits: Int, val symbol: String) {
    USD("USD", 2, "$"),
    EGP("EGP", 2, "EGP"),
    AED("AED", 2, "AED"),
    SAR("SAR", 2, "SAR"),
    EUR("EUR", 2, "€"),
    GBP("GBP", 2, "£"),
    KWD("KWD", 3, "KWD"),
    JPY("JPY", 0, "¥");

    companion object {
        fun fromCode(code: String): SupportedCurrency? =
            entries.firstOrNull { it.code == code.trim().uppercase() }

        /**
         * True only for currencies whose exact minor-unit precision is explicitly supported here.
         * A three-letter shape alone is not enough: unknown currencies must never silently inherit
         * a two-decimal scale.
         */
        fun isValidCurrencyCode(code: String): Boolean =
            fromCode(code) != null

        fun minorDigitsFor(code: String): Int =
            fromCode(code)?.minorUnitDigits ?: 2

        /**
         * Parses a decimal amount string using BigDecimal into exact minor units (e.g. cents/piastres),
         * rejecting negative, zero, non-numeric, over-scale, or overflowing amounts.
         */
        fun parseExactMinorUnits(rawAmount: String, currencyCode: String): Result<Long> {
            val clean = rawAmount.trim()
            if (clean.isEmpty()) return Result.failure(IllegalArgumentException("Amount is required."))
            val normalizedCode = currencyCode.trim().uppercase()
            if (!isValidCurrencyCode(normalizedCode)) {
                return Result.failure(IllegalArgumentException("Unsupported currency code: $currencyCode. Choose a supported currency."))
            }
            val scale = minorDigitsFor(normalizedCode)
            return try {
                val decimal = BigDecimal(clean)
                if (decimal <= BigDecimal.ZERO) {
                    return Result.failure(IllegalArgumentException("Amount must be greater than zero."))
                }
                if (decimal.scale() > scale) {
                    return Result.failure(
                        IllegalArgumentException("$normalizedCode supports at most $scale decimal places.")
                    )
                }
                val scaled = decimal.movePointRight(scale).setScale(0, RoundingMode.UNNECESSARY)
                val minorUnits = scaled.longValueExact()
                if (minorUnits > MAX_MINOR_UNITS) {
                    return Result.failure(IllegalArgumentException("Amount exceeds safe ledger limit."))
                }
                Result.success(minorUnits)
            } catch (e: ArithmeticException) {
                Result.failure(IllegalArgumentException("Amount precision or size is invalid for $normalizedCode."))
            } catch (_: NumberFormatException) {
                Result.failure(IllegalArgumentException("Enter a valid numeric amount."))
            }
        }

        fun formatExactMinorUnits(minorUnits: Long, currencyCode: String): String {
            val digits = minorDigitsFor(currencyCode)
            val bd = BigDecimal.valueOf(minorUnits, digits)
            return "${currencyCode.trim().uppercase()} ${bd.toPlainString()}"
        }

        const val MAX_MINOR_UNITS = 9_999_999_999_999L
    }
}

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
    REJECTED,
    EXPIRED
}

data class ApprovalRequest(
    val id: String,
    val businessId: String?,
    val agentId: String,
    val agentName: String,
    val actionId: String,
    val actionType: String,
    val summary: String,
    val payloadJson: String,
    val payloadHash: String,
    val status: ApprovalStatus,
    val expiresAt: Long,
    val createdAt: Long,
    val resolvedAt: Long? = null,
    val resolvedBy: String? = null,
    val executionOutcome: String? = null
)

enum class LedgerEntryType {
    REVENUE,
    EXPENSE,
    INVOICE,
    /** Historical v1/v2 value retained for accurate reads; new writes must not use it. */
    @Deprecated("Legacy persisted value; do not create new ledger entries with this type.")
    LEGACY_INCOME,
    /** Unknown historical database value; never silently reinterpret it as revenue. */
    @Deprecated("Legacy persisted value; do not create new ledger entries with this type.")
    LEGACY_UNRECOGNIZED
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

enum class AutomationOutcome {
    QUEUED,
    EXECUTED,
    FAILED,
    SKIPPED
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
    val maxRetries: Int = 2,
    val lastRunAt: Long?,
    val createdAt: Long
)

data class AutomationLog(
    val id: String,
    val ruleId: String,
    val ruleName: String,
    val businessId: String?,
    val idempotencyKey: String,
    val outcome: AutomationOutcome,
    val attemptCount: Int,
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

enum class MessageDispatchState {
    PREPARED,
    SENT,
    DELIVERED,
    FAILED
}

data class CommunicationIntegration(
    val channel: CommunicationChannel,
    val status: IntegrationStatus,
    val configuredAccount: String,
    val nativeAppInstalled: Boolean,
    val notes: String,
    val supportsNativeHandoff: Boolean,
    val lastDispatchState: MessageDispatchState? = null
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
    ACTION_FAILED,
    ACTION_REJECTED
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
    val actionId: String? = null,
    val proposedToolName: String? = null,
    val proposedToolPayload: String? = null,
    val payloadHash: String? = null,
    val approvalId: String? = null,
    val actionResolved: Boolean = false,
    val createdAt: Long
)

enum class QuarantineResolution {
    QUARANTINED,
    REPAIRED_SET_NULL
}

data class LegacyQuarantineRecord(
    val id: String,
    val sourceTable: String,
    val sourceRowId: String,
    val missingParentTable: String,
    val missingParentId: String?,
    val resolution: QuarantineResolution,
    val reason: String,
    val rawRowPayload: String,
    val quarantinedAt: Long
)
