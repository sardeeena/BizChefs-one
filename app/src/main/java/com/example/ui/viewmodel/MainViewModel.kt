package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.comms.AndroidCommunicationRegistry
import com.example.data.local.UnlockOutcome
import com.example.data.repository.BizChefsRepository
import com.example.domain.model.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class DashboardUiState(
    val session: OwnerSession = OwnerSession(),
    val businesses: List<Business> = emptyList(),
    val agents: List<AiAgent> = emptyList(),
    val tasks: List<BusinessTask> = emptyList(),
    val approvals: List<ApprovalRequest> = emptyList(),
    val financialRecords: List<FinancialRecord> = emptyList(),
    val notifications: List<NotificationItem> = emptyList(),
    val auditEvents: List<AuditEvent> = emptyList(),
    val automationRules: List<AutomationRule> = emptyList(),
    val automationLogs: List<AutomationLog> = emptyList(),
    val communications: List<CommunicationIntegration> = emptyList(),
    val statusMessage: String? = null,
    val authError: String? = null
) {
    val selectedBusiness: Business?
        get() = session.selectedBusinessId?.let { id -> businesses.firstOrNull { it.id == id } }

    val scopedTasks: List<BusinessTask>
        get() = session.selectedBusinessId?.let { id -> tasks.filter { it.businessId == id } } ?: tasks

    val scopedApprovals: List<ApprovalRequest>
        get() = (session.selectedBusinessId?.let { id -> approvals.filter { it.businessId == id } } ?: approvals)
            .filter { it.status == ApprovalStatus.PENDING }

    val scopedAgents: List<AiAgent>
        get() = session.selectedBusinessId?.let { id -> agents.filter { it.businessId == id } } ?: agents

    val scopedRecords: List<FinancialRecord>
        get() = session.selectedBusinessId?.let { id -> financialRecords.filter { it.businessId == id } } ?: financialRecords

    val scopedNotifications: List<NotificationItem>
        get() = (session.selectedBusinessId?.let { id -> notifications.filter { it.businessId == id || it.businessId == null } } ?: notifications)
            .filter { !it.isRead }

    val scopedAuditEvents: List<AuditEvent>
        get() = session.selectedBusinessId?.let { id -> auditEvents.filter { it.businessId == id || it.businessId == null } } ?: auditEvents
}

class MainViewModel(
    private val repository: BizChefsRepository,
    val commsRegistry: AndroidCommunicationRegistry,
    initialThemeMode: ThemeMode = ThemeMode.SYSTEM
) : ViewModel() {

    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _authError = MutableStateFlow<String?>(null)

    private val coreFlows = combine(
        repository.sessionFlow,
        repository.businessesFlow,
        repository.agentsFlow,
        repository.tasksFlow,
        repository.approvalsFlow
    ) { session, businesses, agents, tasks, approvals ->
        DashboardUiState(
            session = session,
            businesses = businesses,
            agents = agents,
            tasks = tasks,
            approvals = approvals
        )
    }

    private val opsFlows = combine(
        repository.financialRecordsFlow,
        repository.notificationsFlow,
        repository.auditEventsFlow,
        repository.automationRulesFlow,
        repository.automationLogsFlow
    ) { records, notifications, audits, rules, logs ->
        OpsTuple(records, notifications, audits, rules, logs)
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        coreFlows,
        opsFlows,
        repository.communicationsFlow,
        _statusMessage,
        _authError
    ) { base, ops, comms, msg, authErr ->
        base.copy(
            financialRecords = ops.records,
            notifications = ops.notifications,
            auditEvents = ops.audits,
            automationRules = ops.rules,
            automationLogs = ops.logs,
            communications = comms,
            statusMessage = msg,
            authError = authErr
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(session = OwnerSession(themeMode = initialThemeMode))
    )

    fun observeMembersForBusiness(businessId: String): Flow<List<BusinessMember>> =
        repository.observeMembersForBusiness(businessId)

    fun clearStatusMessage() {
        _statusMessage.value = null
    }

    fun clearAuthError() {
        _authError.value = null
    }

    private fun localized(en: String, ar: String): String =
        if (uiState.value.session.language == AppLanguage.ARABIC) ar else en

    fun initializeOwner(name: String, email: String, pin: String) {
        viewModelScope.launch {
            val result = repository.initializeOwner(name, email, pin)
            if (result.isFailure) {
                _authError.value = result.exceptionOrNull()?.message
                    ?: localized("Failed to initialize workspace.", "تعذر تهيئة مساحة العمل.")
            } else {
                _authError.value = null
            }
        }
    }

    fun unlockWorkspace(pin: String) {
        viewModelScope.launch {
            when (val outcome = repository.unlockWorkspace(pin)) {
                is UnlockOutcome.Success -> {
                    _authError.value = null
                    if (outcome.migratedFromLegacy) {
                        _statusMessage.value = localized(
                            "Security upgraded to PBKDF2-HMAC-SHA256.",
                            "تمت ترقية الأمان إلى PBKDF2-HMAC-SHA256."
                        )
                    }
                }
                is UnlockOutcome.InvalidPin -> {
                    _authError.value = if (outcome.lockoutAppliedMs > 0L) {
                        val secs = outcome.lockoutAppliedMs / 1000
                        localized(
                            "Too many failed attempts. Locked for ${secs}s.",
                            "محاولات فاشلة كثيرة. تم القفل لمدة ${secs} ثانية."
                        )
                    } else {
                        localized(
                            "Invalid Owner passcode (${outcome.remainingBeforeLockout} attempt(s) before cooldown).",
                            "رمز المالك غير صحيح (متبقي ${outcome.remainingBeforeLockout} محاولة قبل القفل المؤقت)."
                        )
                    }
                }
                is UnlockOutcome.LockedOut -> {
                    val secs = ((outcome.remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    _authError.value = localized(
                        "Vault temporarily locked. Try again in ${secs}s.",
                        "تم قفل الخزنة مؤقتاً. حاول مجدداً بعد ${secs} ثانية."
                    )
                }
                UnlockOutcome.NotConfigured -> {
                    _authError.value = localized(
                        "Owner workspace is not configured yet.",
                        "لم يتم إعداد مساحة عمل المالك بعد."
                    )
                }
                UnlockOutcome.VaultIntegrityError -> {
                    _authError.value = localized(
                        "Security vault cannot be decrypted on this device. Keystore verification failed.",
                        "تعذر فك تشفير خزنة الأمان على هذا الجهاز. فشل التحقق من مخزن المفاتيح."
                    )
                }
            }
        }
    }

    fun lockSession() {
        viewModelScope.launch {
            repository.lockSession()
        }
    }

    fun recordUserActivity() {
        repository.recordUserActivity()
    }

    fun suppressNextBackgroundLockForSystemIntent() {
        repository.suppressNextBackgroundLockForSystemIntent()
    }

    fun onAppBackgrounded() {
        viewModelScope.launch {
            repository.onAppBackgrounded()
        }
    }

    fun checkInactivityTimeout() {
        viewModelScope.launch {
            repository.checkInactivityTimeout()
        }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch {
            repository.setLanguage(language)
        }
    }

    fun setThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(themeMode)
        }
    }

    fun setInactivityTimeoutMs(timeoutMs: Long) {
        viewModelScope.launch {
            repository.setInactivityTimeoutMs(timeoutMs)
            val mins = timeoutMs / 60_000L
            _statusMessage.value = localized(
                "Auto-lock timeout updated (${mins}m).",
                "تم تحديث مهلة القفل التلقائي (${mins} د)."
            )
        }
    }

    fun setLockOnBackground(enabled: Boolean) {
        viewModelScope.launch {
            repository.setLockOnBackground(enabled)
        }
    }

    fun selectBusiness(businessId: String?) {
        viewModelScope.launch {
            repository.setSelectedBusinessId(businessId)
        }
    }

    fun createBusiness(name: String, industry: String, currency: String, description: String) {
        viewModelScope.launch {
            val res = repository.createBusiness(name, industry, currency, description)
            _statusMessage.value = res.fold(
                onSuccess = { biz -> localized("Business '${biz.name}' created.", "تم إنشاء شركة «${biz.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to create business.", "تعذر إنشاء الشركة.") }
            )
        }
    }

    fun deactivateBusiness(businessId: String) {
        viewModelScope.launch {
            val res = repository.deactivateBusiness(businessId)
            _statusMessage.value = res.fold(
                onSuccess = {
                    localized(
                        "Business deactivated while preserving ledger & audit history.",
                        "تم تعطيل الشركة مع الحفاظ على السجل المالي وسجل التدقيق."
                    )
                },
                onFailure = { err -> err.message ?: localized("Unable to deactivate business.", "تعذر تعطيل الشركة.") }
            )
        }
    }

    fun addBusinessMember(
        businessId: String,
        fullName: String,
        email: String,
        role: UserRole,
        canApprove: Boolean
    ) {
        viewModelScope.launch {
            val res = repository.addBusinessMember(businessId, fullName, email, role, canApprove)
            _statusMessage.value = res.fold(
                onSuccess = { localized("Member added to business workspace.", "تمت إضافة العضو إلى مساحة الشركة.") },
                onFailure = { err -> err.message ?: localized("Unable to add member.", "تعذر إضافة العضو.") }
            )
        }
    }

    fun createAiAgent(
        businessId: String?,
        name: String,
        role: AgentRole,
        responsibilities: String,
        permissions: Set<AgentPermission>,
        requireApproval: Boolean
    ) {
        viewModelScope.launch {
            val res = repository.createAiAgent(businessId, name, role, responsibilities, permissions, requireApproval)
            _statusMessage.value = res.fold(
                onSuccess = { agent -> localized("AI Employee '${agent.name}' created.", "تم إنشاء موظف الذكاء «${agent.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to create AI agent.", "تعذر إنشاء وكيل الذكاء.") }
            )
        }
    }

    fun toggleAgentStatus(agentId: String) {
        viewModelScope.launch {
            val res = repository.toggleAgentStatus(agentId)
            res.onFailure { _statusMessage.value = it.message }
        }
    }

    fun createTask(
        businessId: String?,
        assignedAgentId: String?,
        title: String,
        notes: String,
        priority: TaskPriority
    ) {
        viewModelScope.launch {
            val res = repository.createTask(businessId, assignedAgentId, title, notes, priority)
            _statusMessage.value = res.fold(
                onSuccess = { localized("Task created.", "تم إنشاء المهمة.") },
                onFailure = { err -> err.message ?: localized("Unable to create task.", "تعذر إنشاء المهمة.") }
            )
        }
    }

    fun cycleTaskStatus(task: BusinessTask) {
        val next = when (task.status) {
            TaskStatus.PENDING -> TaskStatus.IN_PROGRESS
            TaskStatus.IN_PROGRESS -> TaskStatus.COMPLETED
            TaskStatus.COMPLETED -> TaskStatus.PENDING
            TaskStatus.BLOCKED -> TaskStatus.IN_PROGRESS
        }
        viewModelScope.launch {
            val res = repository.updateTaskStatus(task.id, next)
            res.onFailure { _statusMessage.value = it.message }
        }
    }

    fun resolveApproval(approvalId: String, approved: Boolean) {
        viewModelScope.launch {
            val res = repository.resolveApproval(approvalId, approved)
            _statusMessage.value = res.fold(
                onSuccess = {
                    if (approved) localized("Action approved and executed.", "تمت الموافقة وتنفيذ الإجراء.")
                    else localized("Action rejected.", "تم رفض الإجراء.")
                },
                onFailure = { err -> err.message ?: localized("Unable to resolve approval.", "تعذر البت في طلب الموافقة.") }
            )
        }
    }

    fun logFinancialRecord(
        businessId: String,
        entryType: LedgerEntryType,
        title: String,
        amountText: String,
        currency: String
    ) {
        viewModelScope.launch {
            val res = repository.logFinancialRecord(businessId, entryType, title, amountText, currency)
            _statusMessage.value = res.fold(
                onSuccess = { localized("Verified ledger entry recorded.", "تم تسجيل القيد المالي الموثق.") },
                onFailure = { err -> err.message ?: localized("Unable to record entry.", "تعذر تسجيل القيد.") }
            )
        }
    }

    fun createAutomationRule(
        businessId: String?,
        name: String,
        trigger: AutomationTrigger,
        conditionText: String,
        action: AutomationAction,
        requireApproval: Boolean
    ) {
        viewModelScope.launch {
            val res = repository.createAutomationRule(businessId, name, trigger, conditionText, action, requireApproval)
            _statusMessage.value = res.fold(
                onSuccess = { localized("Automation '${it.name}' saved.", "تم حفظ الأتمتة «${it.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to save automation.", "تعذر حفظ الأتمتة.") }
            )
        }
    }

    fun toggleAutomationRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            val res = repository.toggleAutomationRule(ruleId, enabled)
            res.onFailure { _statusMessage.value = it.message }
        }
    }

    fun executeAutomationNow(rule: AutomationRule) {
        viewModelScope.launch {
            val res = repository.executeAutomationNow(rule)
            _statusMessage.value = res.fold(
                onSuccess = { it.message },
                onFailure = { err -> err.message ?: localized("Automation dispatch failed.", "تعذر تشغيل الأتمتة.") }
            )
        }
    }

    fun saveChannelConfig(channel: CommunicationChannel, account: String, connected: Boolean) {
        viewModelScope.launch {
            val res = repository.saveChannelConfig(channel, account, connected)
            val title = if (uiState.value.session.language == AppLanguage.ARABIC) channel.titleAr else channel.titleEn
            _statusMessage.value = res.fold(
                onSuccess = { localized("$title configuration updated.", "تم تحديث إعدادات $title.") },
                onFailure = { err -> err.message ?: localized("Unable to update channel configuration.", "تعذر تحديث إعدادات القناة.") }
            )
        }
    }

    fun recordNativeHandoffLaunched(channel: CommunicationChannel) {
        viewModelScope.launch {
            repository.recordNativeHandoffLaunched(channel)
            val title = if (uiState.value.session.language == AppLanguage.ARABIC) channel.titleAr else channel.titleEn
            _statusMessage.value = localized(
                "$title composer opened (delivery unconfirmed by local app).",
                "تم فتح تطبيق $title (التسليم غير مؤكد من التطبيق المحلي)."
            )
        }
    }

    fun markNotificationRead(id: String) {
        viewModelScope.launch {
            repository.markNotificationRead(id)
        }
    }

    private data class OpsTuple(
        val records: List<FinancialRecord>,
        val notifications: List<NotificationItem>,
        val audits: List<AuditEvent>,
        val rules: List<AutomationRule>,
        val logs: List<AutomationLog>
    )
}
