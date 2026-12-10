package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiRepository
import com.example.data.ai.AiRequestContext
import com.example.data.ai.PlaceholderAiRepository
import com.example.data.local.BizChefsDatabase
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.CloudSyncCoordinator
import com.example.data.voice.VoiceAndSpeechController
import com.example.data.voice.VoiceUiState
import com.example.domain.model.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

data class AssistantUiState(
    val selectedAgent: AiAgent? = null,
    val availableAgents: List<AiAgent> = emptyList(),
    val messages: List<AssistantMessage> = emptyList(),
    val isThinking: Boolean = false,
    val isLiveCloudModel: Boolean = false,
    val providerLabel: String = "",
    val ttsEnabled: Boolean = false,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val voiceState: VoiceUiState = VoiceUiState(),
    val errorBanner: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModel(
    private val repository: BizChefsRepository,
    private val aiRepository: AiRepository,
    private val voiceController: VoiceAndSpeechController,
    private val cloudSyncCoordinator: CloudSyncCoordinator? = null,
    private val database: BizChefsDatabase? = null
) : ViewModel() {

    private val _selectedAgentId = MutableStateFlow<String?>(null)
    private val _isThinking = MutableStateFlow(false)
    private val _errorBanner = MutableStateFlow<String?>(null)

    private val selectedAgentFlow: Flow<AiAgent?> = combine(
        repository.agentsFlow,
        _selectedAgentId
    ) { agents, chosenId ->
        agents.firstOrNull { it.id == chosenId }
            ?: agents.firstOrNull { it.isPersonalOperator }
            ?: agents.firstOrNull()
    }

    private val messagesFlow: Flow<List<AssistantMessage>> = selectedAgentFlow.flatMapLatest { agent ->
        if (agent == null) flowOf(emptyList())
        else repository.observeConversation(PlaceholderAiRepository.conversationKeyFor(agent))
    }

    val uiState: StateFlow<AssistantUiState> = combine(
        selectedAgentFlow,
        repository.agentsFlow,
        messagesFlow,
        _isThinking,
        repository.sessionFlow
    ) { selected, agents, msgs, thinking, session ->
        AssistantUiState(
            selectedAgent = selected,
            availableAgents = agents,
            messages = msgs,
            isThinking = thinking,
            isLiveCloudModel = aiRepository.isLiveCloudModel,
            providerLabel = aiRepository.providerLabel,
            ttsEnabled = session.ttsEnabled,
            language = session.language
        )
    }.combine(voiceController.state) { base, voice ->
        base.copy(voiceState = voice)
    }.combine(_errorBanner) { base, err ->
        base.copy(errorBanner = err)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AssistantUiState(
            isLiveCloudModel = aiRepository.isLiveCloudModel,
            providerLabel = aiRepository.providerLabel
        )
    )

    fun selectAgent(agentId: String) {
        _selectedAgentId.value = agentId
    }

    fun clearError() {
        _errorBanner.value = null
    }

    fun toggleTts(enabled: Boolean) {
        viewModelScope.launch {
            repository.setTtsEnabled(enabled)
            if (!enabled) voiceController.stopSpeaking()
        }
    }

    fun speakMessage(text: String) {
        voiceController.speak(text, uiState.value.language)
    }

    fun sendDirective(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty()) return
        val agent = uiState.value.selectedAgent ?: run {
            _errorBanner.value = "No AI operator is available."
            return
        }

        viewModelScope.launch {
            _errorBanner.value = null
            repository.recordUserActivity()
            val convKey = PlaceholderAiRepository.conversationKeyFor(agent)
            val userMsg = AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.USER,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = text,
                kind = AssistantResponseKind.ANSWER,
                createdAt = System.currentTimeMillis()
            )
            repository.saveAssistantMessage(userMsg)

            _isThinking.value = true
            try {
                val businesses = repository.businessesFlow.first()
                val tasks = repository.tasksFlow.first()
                val approvals = repository.approvalsFlow.first()
                val session = repository.sessionFlow.first()
                val activeBiz = session.selectedBusinessId?.let { id -> businesses.firstOrNull { it.id == id } }

                val scopedOpenTasks = if (agent.businessId != null) {
                    tasks.count { it.businessId == agent.businessId && it.status != TaskStatus.COMPLETED }
                } else {
                    tasks.count { it.status != TaskStatus.COMPLETED }
                }

                val scopedPendingApprovals = if (agent.businessId != null) {
                    approvals.count { it.businessId == agent.businessId && it.status == ApprovalStatus.PENDING }
                } else {
                    approvals.count { it.status == ApprovalStatus.PENDING }
                }

                val reply = aiRepository.processDirective(
                    AiRequestContext(
                        prompt = text,
                        agent = agent,
                        activeBusiness = activeBiz,
                        allBusinesses = businesses,
                        openTaskCount = scopedOpenTasks,
                        pendingApprovalCount = scopedPendingApprovals,
                        language = session.language
                    )
                )
                repository.saveAssistantMessage(reply)

                if (reply.kind == AssistantResponseKind.APPROVAL_REQUIRED && reply.approvalId != null && session.ownerId.isNotBlank()) {
                    val approval = database?.approvalRequestDao()?.getByIdForOwner(reply.approvalId, session.ownerId)
                    if (approval != null) {
                        cloudSyncCoordinator?.enqueueLocalMutation(
                            ownerId = session.ownerId,
                            entityTable = "approval_requests",
                            entityId = approval.id,
                            payloadJson = JSONObject().apply {
                                put("id", approval.id)
                                put("business_id", approval.businessId ?: JSONObject.NULL)
                                put("agent_id", approval.agentId)
                                put("agent_name", approval.agentName)
                                put("action_id", approval.actionId)
                                put("action_type", approval.actionType)
                                put("summary", approval.summary)
                                put("payload_json", approval.payloadJson)
                                put("payload_hash", approval.payloadHash)
                                put("status", approval.status)
                                put("expires_at", approval.expiresAt)
                                put("created_at", approval.createdAt)
                                put("resolved_at", approval.resolvedAt ?: JSONObject.NULL)
                                put("resolved_by", approval.resolvedBy ?: JSONObject.NULL)
                                put("execution_outcome", approval.executionOutcome ?: JSONObject.NULL)
                                put("updated_at", approval.createdAt)
                            }.toString()
                        )
                    }
                }

                if (session.ttsEnabled) {
                    voiceController.speak(reply.text, session.language)
                }
            } catch (e: Exception) {
                _errorBanner.value = e.message ?: "Failed to process AI directive."
            } finally {
                _isThinking.value = false
            }
        }
    }

    fun confirmPreparedAction(message: AssistantMessage) {
        val agent = uiState.value.availableAgents.firstOrNull { it.id == message.agentId }
            ?: uiState.value.selectedAgent
            ?: return
        viewModelScope.launch {
            _isThinking.value = true
            try {
                val businesses = repository.businessesFlow.first()
                val session = repository.sessionFlow.first()
                val activeBiz = session.selectedBusinessId?.let { id -> businesses.firstOrNull { it.id == id } }
                val outcome = aiRepository.executePreparedTool(message, agent, activeBiz)
                repository.saveAssistantMessage(outcome)
                if (outcome.kind == AssistantResponseKind.ACTION_EXECUTED &&
                    outcome.actionId != null &&
                    session.ownerId.isNotBlank()
                ) {
                    val createdTask = database?.businessTaskDao()?.observeTasksForOwner(session.ownerId)
                        ?.firstOrNull()
                        ?.firstOrNull { it.notes.contains("actionId=${outcome.actionId}") }
                    if (createdTask != null) {
                        cloudSyncCoordinator?.enqueueLocalMutation(
                            ownerId = session.ownerId,
                            entityTable = "business_tasks",
                            entityId = createdTask.id,
                            payloadJson = JSONObject().apply {
                                put("id", createdTask.id)
                                put("business_id", createdTask.businessId ?: JSONObject.NULL)
                                put("assigned_agent_id", createdTask.assignedAgentId ?: JSONObject.NULL)
                                put("title", createdTask.title)
                                put("notes", createdTask.notes)
                                put("status", createdTask.status)
                                put("priority", createdTask.priority)
                                put("due_at", createdTask.dueAt)
                                put("created_at", createdTask.createdAt)
                                put("updated_at", createdTask.createdAt)
                            }.toString()
                        )
                    }
                }
            } finally {
                _isThinking.value = false
            }
        }
    }

    fun declinePreparedAction(message: AssistantMessage) {
        viewModelScope.launch {
            val res = repository.declinePreparedAssistantAction(message)
            res.onFailure { _errorBanner.value = it.message }
        }
    }

    fun startVoiceInput() {
        val lang = uiState.value.language
        repository.suppressNextBackgroundLockForSystemIntent()
        voiceController.startListening(
            language = lang,
            onResultText = { spoken -> sendDirective(spoken) },
            onErrorMsg = { err -> _errorBanner.value = err }
        )
    }

    fun stopVoiceInput() {
        voiceController.stopListening()
    }

    fun clearConversation() {
        val agent = uiState.value.selectedAgent ?: return
        viewModelScope.launch {
            repository.clearConversation(PlaceholderAiRepository.conversationKeyFor(agent))
        }
    }
}
