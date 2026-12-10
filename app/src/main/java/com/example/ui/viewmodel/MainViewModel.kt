package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.EdgeAiConfig
import com.example.data.ai.EdgeAiConfigStore
import com.example.data.ai.HybridAiRepository
import com.example.data.backup.*
import com.example.data.comms.*
import com.example.data.local.BizChefsDatabase
import com.example.data.local.ChannelSecretStore
import com.example.data.local.TelegramSecretConfig
import com.example.data.local.UnlockOutcome
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.*
import com.example.domain.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONObject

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
    val backupHistory: List<BackupHistoryEntry> = emptyList(),
    val edgeAiConfig: EdgeAiConfig = EdgeAiConfig(),
    val telegramConfig: TelegramSecretConfig = TelegramSecretConfig(),
    val inboxMessages: List<UnifiedInboxMessage> = emptyList(),
    val syncConfig: SyncEndpointConfig = SyncEndpointConfig(),
    val syncOutbox: List<SyncOutboxItem> = emptyList(),
    val supabaseSession: SupabaseAuthSession = SupabaseAuthSession(),
    val cloudBackups: List<CloudBackupItem> = emptyList(),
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

    val pendingSyncCount: Int
        get() = syncOutbox.count { it.status == OutboxStatus.PENDING || it.status == OutboxStatus.FAILED }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val repository: BizChefsRepository,
    val commsRegistry: AndroidCommunicationRegistry,
    initialThemeMode: ThemeMode = ThemeMode.SYSTEM,
    private val backupManager: EncryptedBackupManager? = null,
    private val backupHistoryStore: BackupHistoryStore? = null,
    private val edgeAiConfigStore: EdgeAiConfigStore? = null,
    private val hybridAiRepository: HybridAiRepository? = null,
    private val channelSecretStore: ChannelSecretStore? = null,
    private val telegramBotClient: TelegramBotClient? = null,
    private val unifiedInboxStore: UnifiedInboxStore? = null,
    private val cloudSyncCoordinator: CloudSyncCoordinator? = null,
    private val supabaseAuthClient: SupabaseAuthClient? = null,
    private val cloudBackupStorageClient: CloudBackupStorageClient? = null,
    private val database: BizChefsDatabase? = null,
    private val appContext: Context? = null
) : ViewModel() {

    private val _statusMessage = MutableStateFlow<String?>(null)
    private val _authError = MutableStateFlow<String?>(null)
    private val _cloudBackups = MutableStateFlow<List<CloudBackupItem>>(emptyList())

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

    private val backupHistoryFlow: Flow<List<BackupHistoryEntry>> = repository.sessionFlow.flatMapLatest { s ->
        if (!s.isUnlocked || s.ownerId.isBlank() || backupHistoryStore == null) flowOf(emptyList())
        else backupHistoryStore.observeHistoryForOwner(s.ownerId)
    }

    private val inboxFlow: Flow<List<UnifiedInboxMessage>> = repository.sessionFlow.flatMapLatest { s ->
        if (!s.isUnlocked || s.ownerId.isBlank() || unifiedInboxStore == null) flowOf(emptyList())
        else unifiedInboxStore.observeForOwner(s.ownerId)
    }

    private val syncOutboxFlow: Flow<List<SyncOutboxItem>> = repository.sessionFlow.flatMapLatest { s ->
        if (!s.isUnlocked || s.ownerId.isBlank() || cloudSyncCoordinator == null) flowOf(emptyList())
        else cloudSyncCoordinator.observeOutboxForOwner(s.ownerId)
    }

    private val servicesFlows = combine(
        backupHistoryFlow,
        edgeAiConfigStore?.configFlow ?: flowOf(EdgeAiConfig()),
        channelSecretStore?.telegramSecretFlow ?: flowOf(TelegramSecretConfig()),
        inboxFlow,
        cloudSyncCoordinator?.configFlow ?: flowOf(SyncEndpointConfig()),
        syncOutboxFlow,
        supabaseAuthClient?.sessionFlow ?: flowOf(SupabaseAuthSession()),
        _cloudBackups
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        ServicesTuple(
            backupHistory = arr[0] as List<BackupHistoryEntry>,
            edgeAiConfig = arr[1] as EdgeAiConfig,
            telegramConfig = arr[2] as TelegramSecretConfig,
            inboxMessages = arr[3] as List<UnifiedInboxMessage>,
            syncConfig = arr[4] as SyncEndpointConfig,
            syncOutbox = arr[5] as List<SyncOutboxItem>,
            supabaseSession = arr[6] as SupabaseAuthSession,
            cloudBackups = arr[7] as List<CloudBackupItem>
        )
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        coreFlows,
        opsFlows,
        repository.communicationsFlow,
        servicesFlows,
        _statusMessage,
        _authError
    ) { arr ->
        val base = arr[0] as DashboardUiState
        val ops = arr[1] as OpsTuple
        @Suppress("UNCHECKED_CAST")
        val comms = arr[2] as List<CommunicationIntegration>
        val svc = arr[3] as ServicesTuple
        val msg = arr[4] as String?
        val authErr = arr[5] as String?
        base.copy(
            financialRecords = ops.records,
            notifications = ops.notifications,
            auditEvents = ops.audits,
            automationRules = ops.rules,
            automationLogs = ops.logs,
            communications = comms,
            backupHistory = svc.backupHistory,
            edgeAiConfig = svc.edgeAiConfig,
            telegramConfig = svc.telegramConfig,
            inboxMessages = svc.inboxMessages,
            syncConfig = svc.syncConfig,
            syncOutbox = svc.syncOutbox,
            supabaseSession = svc.supabaseSession,
            cloudBackups = svc.cloudBackups,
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

    private fun scheduleBackgroundSync(ownerId: String) {
        val ctx = appContext ?: return
        val session = uiState.value.supabaseSession
        val syncCfg = uiState.value.syncConfig
        if (!session.isAuthenticated && !syncCfg.isConfigured) return
        try {
            SyncScheduler.enqueueOneTime(ctx, ownerId)
            SyncScheduler.schedulePeriodic(ctx, ownerId)
        } catch (_: Exception) {
            // WorkManager may not be initialized in isolated Robolectric/unit test harnesses
        }
    }

    private suspend fun enqueueMutation(
        ownerId: String,
        table: String,
        entityId: String,
        payload: JSONObject
    ) {
        cloudSyncCoordinator?.enqueueLocalMutation(
            ownerId = ownerId,
            entityTable = table,
            entityId = entityId,
            payloadJson = payload.toString()
        )
        scheduleBackgroundSync(ownerId)
    }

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
                    hybridAiRepository?.refreshConfigState()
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
            res.onSuccess { biz ->
                enqueueMutation(
                    ownerId = biz.ownerId,
                    table = "businesses",
                    entityId = biz.id,
                    payload = JSONObject().apply {
                        put("id", biz.id)
                        put("name", biz.name)
                        put("industry", biz.industry)
                        put("currency", biz.currency)
                        put("description", biz.description)
                        put("active", biz.active)
                        put("created_at", biz.createdAt)
                        put("updated_at", biz.createdAt)
                    }
                )
            }
            _statusMessage.value = res.fold(
                onSuccess = { biz -> localized("Business '${biz.name}' created.", "تم إنشاء شركة «${biz.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to create business.", "تعذر إنشاء الشركة.") }
            )
        }
    }

    fun deactivateBusiness(businessId: String) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val existing = uiState.value.businesses.firstOrNull { it.id == businessId }
            val res = repository.deactivateBusiness(businessId)
            res.onSuccess {
                if (existing != null && ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "businesses",
                        entityId = existing.id,
                        payload = JSONObject().apply {
                            put("id", existing.id)
                            put("name", existing.name)
                            put("industry", existing.industry)
                            put("currency", existing.currency)
                            put("description", existing.description)
                            put("active", false)
                            put("created_at", existing.createdAt)
                            put("updated_at", System.currentTimeMillis())
                        }
                    )
                }
            }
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.addBusinessMember(businessId, fullName, email, role, canApprove)
            res.onSuccess {
                val latest = database?.businessMemberDao()?.observeMembersForOwner(businessId, ownerId)?.firstOrNull()?.firstOrNull()
                if (latest != null && ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "business_members",
                        entityId = latest.id,
                        payload = JSONObject().apply {
                            put("id", latest.id)
                            put("business_id", latest.businessId)
                            put("full_name", latest.fullName)
                            put("email", latest.email)
                            put("role", latest.role)
                            put("can_approve_agent_actions", latest.canApproveAgentActions)
                            put("added_at", latest.addedAt)
                            put("updated_at", latest.addedAt)
                        }
                    )
                }
            }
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
            res.onSuccess { agent ->
                enqueueMutation(
                    ownerId = agent.ownerId,
                    table = "ai_agents",
                    entityId = agent.id,
                    payload = JSONObject().apply {
                        put("id", agent.id)
                        put("business_id", agent.businessId ?: JSONObject.NULL)
                        put("name", agent.name)
                        put("role", agent.role.name)
                        put("responsibilities", agent.responsibilities)
                        put("permissions_csv", agent.permissions.joinToString(",") { it.name })
                        put("require_owner_approval", agent.requireOwnerApproval)
                        put("status", agent.status.name)
                        put("last_active_at", agent.lastActiveAt ?: JSONObject.NULL)
                        put("created_at", agent.createdAt)
                        put("updated_at", agent.createdAt)
                    }
                )
            }
            _statusMessage.value = res.fold(
                onSuccess = { agent -> localized("AI Employee '${agent.name}' created.", "تم إنشاء موظف الذكاء «${agent.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to create AI agent.", "تعذر إنشاء وكيل الذكاء.") }
            )
        }
    }

    fun toggleAgentStatus(agentId: String) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val existing = uiState.value.agents.firstOrNull { it.id == agentId }
            val res = repository.toggleAgentStatus(agentId)
            res.onSuccess {
                if (existing != null && ownerId.isNotBlank()) {
                    val toggled = if (existing.status == AgentStatus.ACTIVE) AgentStatus.SUSPENDED else AgentStatus.ACTIVE
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "ai_agents",
                        entityId = existing.id,
                        payload = JSONObject().apply {
                            put("id", existing.id)
                            put("business_id", existing.businessId ?: JSONObject.NULL)
                            put("name", existing.name)
                            put("role", existing.role.name)
                            put("responsibilities", existing.responsibilities)
                            put("permissions_csv", existing.permissions.joinToString(",") { it.name })
                            put("require_owner_approval", existing.requireOwnerApproval)
                            put("status", toggled.name)
                            put("last_active_at", existing.lastActiveAt ?: JSONObject.NULL)
                            put("created_at", existing.createdAt)
                            put("updated_at", System.currentTimeMillis())
                        }
                    )
                }
            }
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.createTask(businessId, assignedAgentId, title, notes, priority)
            res.onSuccess { task ->
                enqueueMutation(
                    ownerId = ownerId,
                    table = "business_tasks",
                    entityId = task.id,
                    payload = JSONObject().apply {
                        put("id", task.id)
                        put("business_id", task.businessId ?: JSONObject.NULL)
                        put("assigned_agent_id", task.assignedAgentId ?: JSONObject.NULL)
                        put("title", task.title)
                        put("notes", task.notes)
                        put("status", task.status.name)
                        put("priority", task.priority.name)
                        put("due_at", task.dueAt)
                        put("created_at", task.createdAt)
                        put("updated_at", task.createdAt)
                    }
                )
            }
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.updateTaskStatus(task.id, next)
            res.onSuccess {
                if (ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "business_tasks",
                        entityId = task.id,
                        payload = JSONObject().apply {
                            put("id", task.id)
                            put("business_id", task.businessId ?: JSONObject.NULL)
                            put("assigned_agent_id", task.assignedAgentId ?: JSONObject.NULL)
                            put("title", task.title)
                            put("notes", task.notes)
                            put("status", next.name)
                            put("priority", task.priority.name)
                            put("due_at", task.dueAt)
                            put("created_at", task.createdAt)
                            put("updated_at", System.currentTimeMillis())
                        }
                    )
                }
            }
            res.onFailure { _statusMessage.value = it.message }
        }
    }

    fun resolveApproval(approvalId: String, approved: Boolean) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val res = repository.resolveApproval(approvalId, approved)
            res.onSuccess {
                val updated = database?.approvalRequestDao()?.getByIdForOwner(approvalId, ownerId)
                if (updated != null && ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "approval_requests",
                        entityId = updated.id,
                        payload = JSONObject().apply {
                            put("id", updated.id)
                            put("business_id", updated.businessId ?: JSONObject.NULL)
                            put("agent_id", updated.agentId)
                            put("agent_name", updated.agentName)
                            put("action_id", updated.actionId)
                            put("action_type", updated.actionType)
                            put("summary", updated.summary)
                            put("payload_json", updated.payloadJson)
                            put("payload_hash", updated.payloadHash)
                            put("status", updated.status)
                            put("expires_at", updated.expiresAt)
                            put("created_at", updated.createdAt)
                            put("resolved_at", updated.resolvedAt ?: JSONObject.NULL)
                            put("resolved_by", updated.resolvedBy ?: JSONObject.NULL)
                            put("execution_outcome", updated.executionOutcome ?: JSONObject.NULL)
                            put("updated_at", System.currentTimeMillis())
                        }
                    )
                    if (approved) {
                        val spawnedTask = database?.businessTaskDao()?.observeTasksForOwner(ownerId)
                            ?.firstOrNull()
                            ?.firstOrNull { it.notes.contains("actionId=${updated.actionId}") }
                        if (spawnedTask != null) {
                            enqueueMutation(
                                ownerId = ownerId,
                                table = "business_tasks",
                                entityId = spawnedTask.id,
                                payload = JSONObject().apply {
                                    put("id", spawnedTask.id)
                                    put("business_id", spawnedTask.businessId ?: JSONObject.NULL)
                                    put("assigned_agent_id", spawnedTask.assignedAgentId ?: JSONObject.NULL)
                                    put("title", spawnedTask.title)
                                    put("notes", spawnedTask.notes)
                                    put("status", spawnedTask.status)
                                    put("priority", spawnedTask.priority)
                                    put("due_at", spawnedTask.dueAt)
                                    put("created_at", spawnedTask.createdAt)
                                    put("updated_at", spawnedTask.createdAt)
                                }
                            )
                        }
                    }
                }
            }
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.logFinancialRecord(businessId, entryType, title, amountText, currency)
            res.onSuccess { rec ->
                enqueueMutation(
                    ownerId = ownerId,
                    table = "financial_records",
                    entityId = rec.id,
                    payload = JSONObject().apply {
                        put("id", rec.id)
                        put("business_id", rec.businessId)
                        put("entry_type", rec.entryType.name)
                        put("title", rec.title)
                        put("amount_cents", rec.amountCents)
                        put("currency", rec.currency)
                        put("verified_source", rec.verifiedSource)
                        put("recorded_at", rec.recordedAt)
                    }
                )
            }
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.createAutomationRule(businessId, name, trigger, conditionText, action, requireApproval)
            res.onSuccess { rule ->
                if (ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "automation_rules",
                        entityId = rule.id,
                        payload = JSONObject().apply {
                            put("id", rule.id)
                            put("business_id", rule.businessId ?: JSONObject.NULL)
                            put("name", rule.name)
                            put("trigger", rule.trigger.name)
                            put("condition_text", rule.conditionText)
                            put("action", rule.action.name)
                            put("require_approval", rule.requireApproval)
                            put("enabled", rule.enabled)
                            put("max_retries", rule.maxRetries)
                            put("last_run_at", rule.lastRunAt ?: JSONObject.NULL)
                            put("created_at", rule.createdAt)
                            put("updated_at", rule.createdAt)
                        }
                    )
                }
            }
            _statusMessage.value = res.fold(
                onSuccess = { localized("Automation '${it.name}' saved.", "تم حفظ الأتمتة «${it.name}».") },
                onFailure = { err -> err.message ?: localized("Unable to save automation.", "تعذر حفظ الأتمتة.") }
            )
        }
    }

    fun toggleAutomationRule(ruleId: String, enabled: Boolean) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val existing = uiState.value.automationRules.firstOrNull { it.id == ruleId }
            val res = repository.toggleAutomationRule(ruleId, enabled)
            res.onSuccess {
                if (existing != null && ownerId.isNotBlank()) {
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "automation_rules",
                        entityId = existing.id,
                        payload = JSONObject().apply {
                            put("id", existing.id)
                            put("business_id", existing.businessId ?: JSONObject.NULL)
                            put("name", existing.name)
                            put("trigger", existing.trigger.name)
                            put("condition_text", existing.conditionText)
                            put("action", existing.action.name)
                            put("require_approval", existing.requireApproval)
                            put("enabled", enabled)
                            put("max_retries", existing.maxRetries)
                            put("last_run_at", existing.lastRunAt ?: JSONObject.NULL)
                            put("created_at", existing.createdAt)
                            put("updated_at", System.currentTimeMillis())
                        }
                    )
                }
            }
            res.onFailure { _statusMessage.value = it.message }
        }
    }

    fun executeAutomationNow(rule: AutomationRule) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val res = repository.executeAutomationNow(rule)
            res.onSuccess { log ->
                if (ownerId.isNotBlank()) {
                    database?.automationDao()?.getRuleByIdForOwner(rule.id, ownerId)?.let { updatedRule ->
                        enqueueMutation(
                            ownerId = ownerId,
                            table = "automation_rules",
                            entityId = updatedRule.id,
                            payload = JSONObject().apply {
                                put("id", updatedRule.id)
                                put("business_id", updatedRule.businessId ?: JSONObject.NULL)
                                put("name", updatedRule.name)
                                put("trigger", updatedRule.trigger)
                                put("condition_text", updatedRule.conditionText)
                                put("action", updatedRule.action)
                                put("require_approval", updatedRule.requireApproval)
                                put("enabled", updatedRule.enabled)
                                put("max_retries", updatedRule.maxRetries)
                                put("last_run_at", updatedRule.lastRunAt ?: JSONObject.NULL)
                                put("created_at", updatedRule.createdAt)
                                put("updated_at", log.timestamp)
                            }
                        )
                    }
                    if (log.outcome == AutomationOutcome.QUEUED) {
                        val queuedApproval = database?.approvalRequestDao()?.observeForOwner(ownerId)
                            ?.firstOrNull()
                            ?.firstOrNull {
                                it.status == ApprovalStatus.PENDING.name &&
                                    it.actionType == "AUTOMATION_${rule.action.name}" &&
                                    it.createdAt >= (log.timestamp - 5_000L)
                            }
                        if (queuedApproval != null) {
                            enqueueMutation(
                                ownerId = ownerId,
                                table = "approval_requests",
                                entityId = queuedApproval.id,
                                payload = JSONObject().apply {
                                    put("id", queuedApproval.id)
                                    put("business_id", queuedApproval.businessId ?: JSONObject.NULL)
                                    put("agent_id", queuedApproval.agentId)
                                    put("agent_name", queuedApproval.agentName)
                                    put("action_id", queuedApproval.actionId)
                                    put("action_type", queuedApproval.actionType)
                                    put("summary", queuedApproval.summary)
                                    put("payload_json", queuedApproval.payloadJson)
                                    put("payload_hash", queuedApproval.payloadHash)
                                    put("status", queuedApproval.status)
                                    put("expires_at", queuedApproval.expiresAt)
                                    put("created_at", queuedApproval.createdAt)
                                    put("resolved_at", queuedApproval.resolvedAt ?: JSONObject.NULL)
                                    put("resolved_by", queuedApproval.resolvedBy ?: JSONObject.NULL)
                                    put("execution_outcome", queuedApproval.executionOutcome ?: JSONObject.NULL)
                                    put("updated_at", queuedApproval.createdAt)
                                }
                            )
                        }
                    } else if (log.succeeded) {
                        when (rule.action) {
                            AutomationAction.CREATE_TASK -> {
                                val spawnedTask = database?.businessTaskDao()?.observeTasksForOwner(ownerId)
                                    ?.firstOrNull()
                                    ?.firstOrNull { it.createdAt == log.timestamp && it.title == "Automated: ${rule.name}" }
                                if (spawnedTask != null) {
                                    enqueueMutation(
                                        ownerId = ownerId,
                                        table = "business_tasks",
                                        entityId = spawnedTask.id,
                                        payload = JSONObject().apply {
                                            put("id", spawnedTask.id)
                                            put("business_id", spawnedTask.businessId ?: JSONObject.NULL)
                                            put("assigned_agent_id", spawnedTask.assignedAgentId ?: JSONObject.NULL)
                                            put("title", spawnedTask.title)
                                            put("notes", spawnedTask.notes)
                                            put("status", spawnedTask.status)
                                            put("priority", spawnedTask.priority)
                                            put("due_at", spawnedTask.dueAt)
                                            put("created_at", spawnedTask.createdAt)
                                            put("updated_at", spawnedTask.createdAt)
                                        }
                                    )
                                }
                            }
                            AutomationAction.NOTIFY_OWNER,
                            AutomationAction.GENERATE_BRIEFING -> {
                                val spawnedNotif = database?.notificationDao()?.observeForOwner(ownerId)
                                    ?.firstOrNull()
                                    ?.firstOrNull { it.createdAt == log.timestamp }
                                if (spawnedNotif != null) {
                                    enqueueMutation(
                                        ownerId = ownerId,
                                        table = "notifications",
                                        entityId = spawnedNotif.id,
                                        payload = JSONObject().apply {
                                            put("id", spawnedNotif.id)
                                            put("business_id", spawnedNotif.businessId ?: JSONObject.NULL)
                                            put("title", spawnedNotif.title)
                                            put("body", spawnedNotif.body)
                                            put("severity", spawnedNotif.severity)
                                            put("is_read", spawnedNotif.isRead)
                                            put("created_at", spawnedNotif.createdAt)
                                            put("updated_at", spawnedNotif.createdAt)
                                        }
                                    )
                                }
                            }
                            AutomationAction.PREPARE_OUTREACH -> Unit
                        }
                    }
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "automation_logs",
                        entityId = log.id,
                        payload = JSONObject().apply {
                            put("id", log.id)
                            put("rule_id", log.ruleId)
                            put("business_id", log.businessId ?: JSONObject.NULL)
                            put("rule_name", log.ruleName)
                            put("outcome", log.outcome.name)
                            put("attempt_count", log.attemptCount)
                            put("succeeded", log.succeeded)
                            put("message", log.message)
                            put("idempotency_key", log.idempotencyKey)
                            put("timestamp", log.timestamp)
                        }
                    )
                }
            }
            _statusMessage.value = res.fold(
                onSuccess = { it.message },
                onFailure = { err -> err.message ?: localized("Automation dispatch failed.", "تعذر تشغيل الأتمتة.") }
            )
        }
    }

    fun saveChannelConfig(channel: CommunicationChannel, account: String, connected: Boolean) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val res = repository.saveChannelConfig(channel, account, connected)
            res.onSuccess {
                if (ownerId.isNotBlank()) {
                    val channelEntityId = "channel_${ownerId}_${channel.name}"
                    val now = System.currentTimeMillis()
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "channel_configs",
                        entityId = channelEntityId,
                        payload = JSONObject().apply {
                            put("id", channelEntityId)
                            put("channel_name", channel.name)
                            put("configured_account", account.trim())
                            put("connected", connected && account.isNotBlank())
                            put("updated_at", now)
                        }
                    )
                }
            }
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
            val session = uiState.value.session
            if (session.isUnlocked && session.ownerId.isNotBlank()) {
                val cfgAccount = uiState.value.communications.firstOrNull { it.channel == channel }?.configuredAccount.orEmpty()
                unifiedInboxStore?.recordMessage(
                    ownerId = session.ownerId,
                    businessId = session.selectedBusinessId,
                    channel = channel,
                    direction = InboxDirection.OUTBOUND,
                    peerLabel = cfgAccount.ifBlank { channel.titleEn },
                    body = localized("Native Android app handoff opened.", "تم فتح التطبيق الأصلي على أندرويد."),
                    dispatchState = MessageDispatchState.PREPARED
                )
            }
            val title = if (session.language == AppLanguage.ARABIC) channel.titleAr else channel.titleEn
            _statusMessage.value = localized(
                "$title composer opened (delivery unconfirmed by local app).",
                "تم فتح تطبيق $title (التسليم غير مؤكد من التطبيق المحلي)."
            )
        }
    }

    fun markNotificationRead(id: String) {
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val existing = uiState.value.notifications.firstOrNull { it.id == id }
            repository.markNotificationRead(id)
            if (existing != null && ownerId.isNotBlank()) {
                enqueueMutation(
                    ownerId = ownerId,
                    table = "notifications",
                    entityId = existing.id,
                    payload = JSONObject().apply {
                        put("id", existing.id)
                        put("business_id", existing.businessId ?: JSONObject.NULL)
                        put("title", existing.title)
                        put("body", existing.body)
                        put("severity", existing.severity.name)
                        put("is_read", true)
                        put("created_at", existing.createdAt)
                        put("updated_at", System.currentTimeMillis())
                    }
                )
            }
        }
    }

    // --- Phase 4: Portable Encrypted Backup & Cloud .bco Storage ---
    suspend fun exportEncryptedArchiveBytes(
        passphrase: String,
        fileDisplayName: String
    ): Result<ExportedBackupResult> {
        val mgr = backupManager ?: return Result.failure(IllegalStateException("Backup engine unavailable."))
        return mgr.exportEncryptedBackup(passphrase.toCharArray(), fileDisplayName)
    }

    suspend fun inspectBackupArchive(
        archiveBytes: ByteArray,
        passphrase: String,
        fileDisplayName: String
    ): Result<RestorePreview> {
        val mgr = backupManager ?: return Result.failure(IllegalStateException("Backup engine unavailable."))
        return mgr.inspectAndVerifyArchive(archiveBytes, passphrase.toCharArray(), fileDisplayName)
    }

    suspend fun restoreBackupArchive(
        archiveBytes: ByteArray,
        passphrase: String,
        fileDisplayName: String,
        newDevicePin: String? = null
    ): Result<RestoreResult> {
        val mgr = backupManager ?: return Result.failure(IllegalStateException("Backup engine unavailable."))
        val res = mgr.restoreFromArchive(
            archiveBytes = archiveBytes,
            passphraseChars = passphrase.toCharArray(),
            fileDisplayName = fileDisplayName,
            newDevicePinChars = newDevicePin?.trim()?.toCharArray()
        )
        res.onSuccess { restored ->
            _authError.value = null
            _statusMessage.value = localized(
                "Restored ${restored.insertedRecords} records (${restored.skippedDuplicateRecords} duplicates skipped).",
                "تمت استعادة ${restored.insertedRecords} سجل (تم تخطي ${restored.skippedDuplicateRecords} مكرر)."
            )
        }
        return res
    }

    fun uploadEncryptedBackupToCloud(passphrase: String, fileDisplayName: String = "bizchefs-one-cloud.bco") {
        val mgr = backupManager ?: return
        val cloud = cloudBackupStorageClient ?: return
        viewModelScope.launch {
            val exported = mgr.exportEncryptedBackup(passphrase.toCharArray(), fileDisplayName)
            exported.onFailure { err ->
                _statusMessage.value = err.message ?: localized("Unable to export backup.", "تعذر تصدير النسخة الاحتياطية.")
                return@launch
            }
            val res = cloud.uploadEncryptedBackup(exported.getOrThrow().archiveBytes, fileDisplayName)
            res.onSuccess { savedName ->
                refreshCloudBackups()
                _statusMessage.value = localized(
                    "Uploaded encrypted archive '$savedName' to private Supabase vault.",
                    "تم رفع الأرشيف المشفر «$savedName» إلى خزنة Supabase الخاصة."
                )
            }.onFailure { err ->
                _statusMessage.value = err.message ?: localized("Cloud backup upload failed.", "فشل رفع النسخة المشفرة.")
            }
        }
    }

    fun refreshCloudBackups() {
        val cloud = cloudBackupStorageClient ?: return
        viewModelScope.launch {
            cloud.listEncryptedBackups()
                .onSuccess { _cloudBackups.value = it }
                .onFailure { _statusMessage.value = it.message }
        }
    }

    suspend fun downloadCloudBackupArchive(fileName: String): Result<ByteArray> {
        val cloud = cloudBackupStorageClient
            ?: return Result.failure(IllegalStateException("Cloud backup storage unavailable."))
        return cloud.downloadEncryptedBackup(fileName)
    }

    fun notifyStatus(message: String) {
        _statusMessage.value = message
    }

    // --- Phase 5: Free-Tier Edge AI Config ---
    fun saveEdgeAiConfig(url: String, bearerJwt: String, dailyCapText: String) {
        val store = edgeAiConfigStore ?: return
        viewModelScope.launch {
            val cap = dailyCapText.trim().toIntOrNull() ?: EdgeAiConfig.DEFAULT_DAILY_FREE_CAP
            val res = store.saveEndpoint(url, bearerJwt, cap)
            hybridAiRepository?.refreshConfigState()
            _statusMessage.value = res.fold(
                onSuccess = {
                    if (it.isConfigured) localized("Edge AI endpoint saved safely.", "تم حفظ رابط الذكاء السحابي بأمان.")
                    else localized("Edge AI cleared (local engine active).", "تم مسح رابط الذكاء (المحرك المحلي نشط).")
                },
                onFailure = { it.message ?: localized("Invalid Edge AI URL.", "رابط الذكاء غير صالح.") }
            )
        }
    }

    // --- Phase 6: Telegram Bot API (Direct or Server-Side Edge Dispatch) & Unified Inbox ---
    fun saveAndVerifyTelegramBot(
        botToken: String,
        chatId: String,
        allowedChatIdsCsv: String? = null,
        edgeDispatchUrl: String? = null,
        useServerEdgeMode: Boolean? = null
    ) {
        val store = channelSecretStore ?: return
        val client = telegramBotClient ?: return
        viewModelScope.launch {
            try {
                store.saveTelegramSecret(
                    botToken = botToken,
                    defaultChatId = chatId,
                    allowedChatIdsCsv = allowedChatIdsCsv,
                    edgeDispatchUrl = edgeDispatchUrl,
                    useServerEdgeMode = useServerEdgeMode
                )
            } catch (e: Exception) {
                _statusMessage.value = e.message
                return@launch
            }

            val cfg = store.getTelegramSecret()
            val ownerId = uiState.value.session.ownerId
            if (ownerId.isNotBlank() && cfg.allowedChatIds.isNotEmpty()) {
                val now = System.currentTimeMillis()
                cfg.allowedChatIds.forEach { allowedChatId ->
                    enqueueMutation(
                        ownerId = ownerId,
                        table = "authorized_telegram_chats",
                        entityId = allowedChatId,
                        payload = JSONObject().apply {
                            put("chat_id", allowedChatId)
                            put(
                                "chat_label",
                                if (allowedChatId == cfg.defaultChatId) "Primary Owner Chat" else "Authorized Chat"
                            )
                            put("enabled", true)
                            put("created_at", now)
                        }
                    )
                }
            }
            if (cfg.useServerEdgeMode) {
                val jwt = supabaseAuthClient?.getValidAccessToken()?.getOrElse { err ->
                    _statusMessage.value = err.message
                    return@launch
                }.orEmpty()
                val verifyRes = client.verifyBotViaEdge(cfg.edgeDispatchUrl, jwt)
                verifyRes.onSuccess { profile ->
                    store.updateTelegramVerification(profile.username, System.currentTimeMillis())
                    saveChannelConfig(
                        CommunicationChannel.TELEGRAM,
                        "Edge @${profile.username} • ${cfg.defaultChatId}",
                        true
                    )
                    _statusMessage.value = localized(
                        "Server Telegram Edge verified @${profile.username} (bot token stays off-device).",
                        "تم التحقق من بوت تيليجرام السحابي @${profile.username} (الرمز محفوظ على الخادم)."
                    )
                }.onFailure { err ->
                    saveChannelConfig(CommunicationChannel.TELEGRAM, cfg.defaultChatId, false)
                    _statusMessage.value = err.message
                }
                return@launch
            }

            if (botToken.isBlank()) {
                saveChannelConfig(CommunicationChannel.TELEGRAM, chatId.trim(), false)
                _statusMessage.value = localized("Telegram bot credentials cleared.", "تم مسح بيانات بوت تيليجرام.")
                return@launch
            }
            val verifyRes = client.verifyBotToken(botToken)
            verifyRes.onSuccess { profile ->
                store.updateTelegramVerification(profile.username, System.currentTimeMillis())
                saveChannelConfig(
                    CommunicationChannel.TELEGRAM,
                    "@${profile.username} • ${chatId.trim()}",
                    true
                )
                _statusMessage.value = localized(
                    "Telegram bot @${profile.username} verified.",
                    "تم التحقق من بوت تيليجرام @${profile.username}."
                )
            }.onFailure { err ->
                saveChannelConfig(CommunicationChannel.TELEGRAM, chatId.trim(), false)
                _statusMessage.value = err.message
            }
        }
    }

    fun sendTelegramMessage(text: String, businessId: String?) {
        val store = channelSecretStore ?: return
        val client = telegramBotClient ?: return
        val inbox = unifiedInboxStore ?: return
        viewModelScope.launch {
            val session = uiState.value.session
            if (!session.isUnlocked || session.ownerId.isBlank()) return@launch
            val cfg = store.getTelegramSecret()
            if (!cfg.isConfigured) {
                _statusMessage.value = localized(
                    "Configure Telegram Bot token/Edge endpoint and Chat ID first.",
                    "قم بإعداد بوت تيليجرام ومعرّف المحادثة أولاً."
                )
                return@launch
            }
            val record = inbox.recordMessage(
                ownerId = session.ownerId,
                businessId = businessId,
                channel = CommunicationChannel.TELEGRAM,
                direction = InboxDirection.OUTBOUND,
                peerLabel = cfg.defaultChatId,
                body = text,
                dispatchState = MessageDispatchState.SENT
            )
            val sendRes = if (cfg.useServerEdgeMode) {
                val jwt = supabaseAuthClient?.getValidAccessToken()?.getOrElse {
                    inbox.updateDispatchOutcome(
                        ownerId = session.ownerId,
                        messageId = record.id,
                        dispatchState = MessageDispatchState.FAILED,
                        failureReason = it.message ?: "Auth required"
                    )
                    _statusMessage.value = it.message
                    return@launch
                }.orEmpty()
                client.sendMessageViaEdge(cfg.edgeDispatchUrl, jwt, cfg.defaultChatId, text)
            } else {
                client.sendMessage(cfg.botToken, cfg.defaultChatId, text)
            }
            sendRes.onSuccess { result ->
                inbox.updateDispatchOutcome(
                    ownerId = session.ownerId,
                    messageId = record.id,
                    dispatchState = MessageDispatchState.DELIVERED,
                    externalMessageId = result.messageId.toString()
                )
                _statusMessage.value = localized(
                    "Telegram message delivered (ID ${result.messageId}).",
                    "تم تسليم رسالة تيليجرام (معرّف ${result.messageId})."
                )
            }.onFailure { err ->
                inbox.updateDispatchOutcome(
                    ownerId = session.ownerId,
                    messageId = record.id,
                    dispatchState = MessageDispatchState.FAILED,
                    failureReason = err.message ?: "Telegram error"
                )
                _statusMessage.value = err.message
            }
        }
    }

    fun retryInboxMessage(messageId: String) {
        val store = channelSecretStore ?: return
        val client = telegramBotClient ?: return
        val inbox = unifiedInboxStore ?: return
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            val existing = inbox.getMessageById(ownerId, messageId) ?: return@launch
            if (existing.channel != CommunicationChannel.TELEGRAM) return@launch
            val cfg = store.getTelegramSecret()
            val targetChat = existing.peerLabel.ifBlank { cfg.defaultChatId }
            val sendRes = if (cfg.useServerEdgeMode) {
                val jwt = supabaseAuthClient?.getValidAccessToken()?.getOrNull().orEmpty()
                client.sendMessageViaEdge(cfg.edgeDispatchUrl, jwt, targetChat, existing.body)
            } else {
                client.sendMessage(cfg.botToken, targetChat, existing.body)
            }
            sendRes.onSuccess { result ->
                inbox.updateDispatchOutcome(
                    ownerId = ownerId,
                    messageId = existing.id,
                    dispatchState = MessageDispatchState.DELIVERED,
                    externalMessageId = result.messageId.toString()
                )
                _statusMessage.value = localized("Retry delivered.", "نجحت إعادة الإرسال.")
            }.onFailure { err ->
                inbox.updateDispatchOutcome(
                    ownerId = ownerId,
                    messageId = existing.id,
                    dispatchState = MessageDispatchState.FAILED,
                    failureReason = err.message ?: "Retry failed"
                )
                _statusMessage.value = err.message
            }
        }
    }

    fun pollTelegramUpdates() {
        val store = channelSecretStore ?: return
        val client = telegramBotClient ?: return
        val inbox = unifiedInboxStore ?: return
        viewModelScope.launch {
            val session = uiState.value.session
            if (!session.isUnlocked || session.ownerId.isBlank()) return@launch
            val cfg = store.getTelegramSecret()
            if (cfg.useServerEdgeMode) {
                val jwt = supabaseAuthClient?.getValidAccessToken()?.getOrElse {
                    _statusMessage.value = it.message
                    return@launch
                }.orEmpty()
                val edgeRes = client.fetchInboxViaEdge(cfg.edgeDispatchUrl, jwt)
                edgeRes.onSuccess { rawMessages ->
                    val filtered = client.filterAuthorizedUpdates(rawMessages, cfg.allowedChatIds)
                    var recorded = 0
                    filtered.accepted.forEach { msg ->
                        val extId = "${msg.chatId}_${msg.messageId}"
                        if (!inbox.containsExternalMessage(session.ownerId, CommunicationChannel.TELEGRAM, extId)) {
                            inbox.recordMessage(
                                ownerId = session.ownerId,
                                businessId = session.selectedBusinessId,
                                channel = CommunicationChannel.TELEGRAM,
                                direction = InboxDirection.INBOUND,
                                peerLabel = msg.senderLabel,
                                body = msg.text,
                                dispatchState = MessageDispatchState.DELIVERED,
                                externalMessageId = extId,
                                timestampEpochMs = msg.timestampEpochMs
                            )
                            recorded++
                        }
                    }
                    _statusMessage.value = localized(
                        "Synced $recorded Telegram message(s) (rejected ${filtered.rejectedUnauthorizedCount} unlisted).",
                        "تمت مزامنة $recorded رسالة من تيليجرام (تم رفض ${filtered.rejectedUnauthorizedCount} غير مصرح بها)."
                    )
                }.onFailure { _statusMessage.value = it.message }
                return@launch
            }

            if (!cfg.hasToken) {
                _statusMessage.value = localized("Enter a Telegram Bot token first.", "أدخل رمز بوت تيليجرام أولاً.")
                return@launch
            }
            val pollRes = client.fetchUpdates(cfg.botToken, cfg.lastUpdateOffset)
            pollRes.onSuccess { (updates, nextOffset) ->
                store.updateTelegramOffset(nextOffset)
                val filtered = client.filterAuthorizedUpdates(updates, cfg.allowedChatIds)
                var recorded = 0
                filtered.accepted.forEach { msg ->
                    val extId = "${msg.chatId}_${msg.messageId}"
                    if (!inbox.containsExternalMessage(session.ownerId, CommunicationChannel.TELEGRAM, extId)) {
                        inbox.recordMessage(
                            ownerId = session.ownerId,
                            businessId = session.selectedBusinessId,
                            channel = CommunicationChannel.TELEGRAM,
                            direction = InboxDirection.INBOUND,
                            peerLabel = msg.senderLabel,
                            body = msg.text,
                            dispatchState = MessageDispatchState.DELIVERED,
                            externalMessageId = extId,
                            timestampEpochMs = msg.timestampEpochMs
                        )
                        recorded++
                    }
                }
                _statusMessage.value = localized(
                    "Fetched $recorded authorized Telegram message(s) (rejected ${filtered.rejectedUnauthorizedCount} unlisted).",
                    "تم جلب $recorded رسالة مصرح بها من تيليجرام (تم رفض ${filtered.rejectedUnauthorizedCount} غير مصرح بها)."
                )
            }.onFailure { err ->
                _statusMessage.value = err.message
            }
        }
    }

    // --- Phase 7: Supabase Auth + Bidirectional Offline-First Cloud Sync ---
    fun signInSupabase(supabaseUrl: String, anonKey: String, email: String, password: String) {
        val auth = supabaseAuthClient ?: return
        viewModelScope.launch {
            val res = auth.signIn(supabaseUrl, anonKey, email, password)
            res.onSuccess {
                val ownerId = uiState.value.session.ownerId
                if (ownerId.isNotBlank()) {
                    appContext?.let { ctx ->
                        runCatching { SyncScheduler.schedulePeriodic(ctx, ownerId) }
                    }
                }
                refreshCloudBackups()
            }
            _statusMessage.value = res.fold(
                onSuccess = {
                    localized("Signed in to Supabase Auth as ${it.email}.", "تم تسجيل الدخول إلى Supabase باسم ${it.email}.")
                },
                onFailure = { it.message ?: localized("Supabase sign-in failed.", "تعذر تسجيل الدخول في Supabase.") }
            )
        }
    }

    fun signUpSupabase(supabaseUrl: String, anonKey: String, email: String, password: String) {
        val auth = supabaseAuthClient ?: return
        viewModelScope.launch {
            val res = auth.signUp(supabaseUrl, anonKey, email, password)
            res.onSuccess {
                val ownerId = uiState.value.session.ownerId
                if (ownerId.isNotBlank()) {
                    appContext?.let { ctx ->
                        runCatching { SyncScheduler.schedulePeriodic(ctx, ownerId) }
                    }
                }
            }
            _statusMessage.value = res.fold(
                onSuccess = {
                    localized("Supabase account created for ${it.email}.", "تم إنشاء حساب Supabase للبريد ${it.email}.")
                },
                onFailure = { it.message ?: localized("Supabase sign-up failed.", "تعذر إنشاء حساب Supabase.") }
            )
        }
    }

    fun refreshSupabaseSession() {
        val auth = supabaseAuthClient ?: return
        viewModelScope.launch {
            val res = auth.refreshSession()
            _statusMessage.value = res.fold(
                onSuccess = { localized("Supabase JWT refreshed automatically.", "تم تجديد رمز Supabase بنجاح.") },
                onFailure = { it.message ?: localized("Session refresh failed.", "فشل تجديد الجلسة.") }
            )
        }
    }

    fun signOutSupabase() {
        val auth = supabaseAuthClient ?: return
        viewModelScope.launch {
            auth.signOut()
            appContext?.let { ctx -> runCatching { SyncScheduler.cancelPeriodic(ctx) } }
            _cloudBackups.value = emptyList()
            _statusMessage.value = localized("Signed out from Supabase Auth.", "تم تسجيل الخروج من Supabase.")
        }
    }

    fun saveSyncConfig(url: String, anonKey: String, accessToken: String, enabled: Boolean) {
        val sync = cloudSyncCoordinator ?: return
        viewModelScope.launch {
            val res = sync.saveSyncConfig(url, anonKey, accessToken, enabled)
            res.onSuccess { cfg ->
                val ownerId = uiState.value.session.ownerId
                if (cfg.isConfigured && ownerId.isNotBlank()) {
                    scheduleBackgroundSync(ownerId)
                }
            }
            _statusMessage.value = res.fold(
                onSuccess = { it.lastSyncNote },
                onFailure = { it.message ?: localized("Invalid sync endpoint.", "رابط المزامنة غير صالح.") }
            )
        }
    }

    fun flushSyncOutbox() {
        val sync = cloudSyncCoordinator ?: return
        viewModelScope.launch {
            val ownerId = uiState.value.session.ownerId
            if (ownerId.isBlank()) return@launch
            val db = database
            val summary = if (db != null) {
                sync.syncBidirectional(db, ownerId).summary
            } else {
                sync.flushOutbox(ownerId).summary
            }
            _statusMessage.value = summary
        }
    }

    private data class OpsTuple(
        val records: List<FinancialRecord>,
        val notifications: List<NotificationItem>,
        val audits: List<AuditEvent>,
        val rules: List<AutomationRule>,
        val logs: List<AutomationLog>
    )

    private data class ServicesTuple(
        val backupHistory: List<BackupHistoryEntry>,
        val edgeAiConfig: EdgeAiConfig,
        val telegramConfig: TelegramSecretConfig,
        val inboxMessages: List<UnifiedInboxMessage>,
        val syncConfig: SyncEndpointConfig,
        val syncOutbox: List<SyncOutboxItem>,
        val supabaseSession: SupabaseAuthSession,
        val cloudBackups: List<CloudBackupItem>
    )
}
