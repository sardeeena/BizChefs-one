package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.EdgeAiConfig
import com.example.data.ai.EdgeAiConfigStore
import com.example.data.ai.HybridAiRepository
import com.example.data.backup.*
import com.example.data.comms.*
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
    private val cloudSyncCoordinator: CloudSyncCoordinator? = null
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
        syncOutboxFlow
    ) { arr ->
        @Suppress("UNCHECKED_CAST")
        ServicesTuple(
            backupHistory = arr[0] as List<BackupHistoryEntry>,
            edgeAiConfig = arr[1] as EdgeAiConfig,
            telegramConfig = arr[2] as TelegramSecretConfig,
            inboxMessages = arr[3] as List<UnifiedInboxMessage>,
            syncConfig = arr[4] as SyncEndpointConfig,
            syncOutbox = arr[5] as List<SyncOutboxItem>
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
                cloudSyncCoordinator?.enqueueLocalMutation(
                    ownerId = biz.ownerId,
                    entityTable = "businesses",
                    entityId = biz.id,
                    payloadJson = JSONObject().apply {
                        put("id", biz.id)
                        put("name", biz.name)
                        put("industry", biz.industry)
                        put("currency", biz.currency)
                        put("description", biz.description)
                        put("active", biz.active)
                        put("created_at", biz.createdAt)
                    }.toString()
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.createTask(businessId, assignedAgentId, title, notes, priority)
            res.onSuccess { task ->
                cloudSyncCoordinator?.enqueueLocalMutation(
                    ownerId = ownerId,
                    entityTable = "business_tasks",
                    entityId = task.id,
                    payloadJson = JSONObject().apply {
                        put("id", task.id)
                        put("business_id", task.businessId ?: JSONObject.NULL)
                        put("assigned_agent_id", task.assignedAgentId ?: JSONObject.NULL)
                        put("title", task.title)
                        put("notes", task.notes)
                        put("status", task.status.name)
                        put("priority", task.priority.name)
                        put("due_at", task.dueAt)
                        put("created_at", task.createdAt)
                    }.toString()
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
            val ownerId = uiState.value.session.ownerId
            val res = repository.logFinancialRecord(businessId, entryType, title, amountText, currency)
            res.onSuccess { rec ->
                cloudSyncCoordinator?.enqueueLocalMutation(
                    ownerId = ownerId,
                    entityTable = "financial_records",
                    entityId = rec.id,
                    payloadJson = JSONObject().apply {
                        put("id", rec.id)
                        put("business_id", rec.businessId)
                        put("entry_type", rec.entryType.name)
                        put("title", rec.title)
                        put("amount_cents", rec.amountCents)
                        put("currency", rec.currency)
                        put("verified_source", rec.verifiedSource)
                        put("recorded_at", rec.recordedAt)
                    }.toString()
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
            repository.markNotificationRead(id)
        }
    }

    // --- Phase 4: Encrypted Backup & Restore ---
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

    // --- Phase 6: Telegram Bot API & Unified Inbox ---
    fun saveAndVerifyTelegramBot(botToken: String, chatId: String) {
        val store = channelSecretStore ?: return
        val client = telegramBotClient ?: return
        viewModelScope.launch {
            store.saveTelegramSecret(botToken = botToken, defaultChatId = chatId)
            if (botToken.isBlank()) {
                repository.saveChannelConfig(CommunicationChannel.TELEGRAM, chatId.trim(), false)
                _statusMessage.value = localized("Telegram bot credentials cleared.", "تم مسح بيانات بوت تيليجرام.")
                return@launch
            }
            val verifyRes = client.verifyBotToken(botToken)
            verifyRes.onSuccess { profile ->
                store.updateTelegramVerification(profile.username, System.currentTimeMillis())
                repository.saveChannelConfig(
                    CommunicationChannel.TELEGRAM,
                    "@${profile.username} • ${chatId.trim()}",
                    true
                )
                _statusMessage.value = localized(
                    "Telegram bot @${profile.username} verified.",
                    "تم التحقق من بوت تيليجرام @${profile.username}."
                )
            }.onFailure { err ->
                repository.saveChannelConfig(CommunicationChannel.TELEGRAM, chatId.trim(), false)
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
                    "Configure Telegram Bot token and Chat ID first.",
                    "قم بإعداد رمز بوت تيليجرام ومعرّف المحادثة أولاً."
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
            val sendRes = client.sendMessage(cfg.botToken, cfg.defaultChatId, text)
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
            val sendRes = client.sendMessage(cfg.botToken, existing.peerLabel.ifBlank { cfg.defaultChatId }, existing.body)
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
            if (!cfg.hasToken) {
                _statusMessage.value = localized("Enter a Telegram Bot token first.", "أدخل رمز بوت تيليجرام أولاً.")
                return@launch
            }
            val pollRes = client.fetchUpdates(cfg.botToken, cfg.lastUpdateOffset)
            pollRes.onSuccess { (updates, nextOffset) ->
                store.updateTelegramOffset(nextOffset)
                updates.forEach { msg ->
                    inbox.recordMessage(
                        ownerId = session.ownerId,
                        businessId = session.selectedBusinessId,
                        channel = CommunicationChannel.TELEGRAM,
                        direction = InboxDirection.INBOUND,
                        peerLabel = msg.senderLabel,
                        body = msg.text,
                        dispatchState = MessageDispatchState.DELIVERED,
                        externalMessageId = "${msg.chatId}_${msg.messageId}",
                        timestampEpochMs = msg.timestampEpochMs
                    )
                }
                _statusMessage.value = localized(
                    "Fetched ${updates.size} Telegram message(s).",
                    "تم جلب ${updates.size} رسالة من تيليجرام."
                )
            }.onFailure { err ->
                _statusMessage.value = err.message
            }
        }
    }

    // --- Phase 7: Offline-First Cloud Sync ---
    fun saveSyncConfig(url: String, anonKey: String, accessToken: String, enabled: Boolean) {
        val sync = cloudSyncCoordinator ?: return
        viewModelScope.launch {
            val res = sync.saveSyncConfig(url, anonKey, accessToken, enabled)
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
            val res = sync.flushOutbox(ownerId)
            _statusMessage.value = res.summary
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
        val syncOutbox: List<SyncOutboxItem>
    )
}
