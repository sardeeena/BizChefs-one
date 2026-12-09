package com.example.data.ai

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.repository.BizChefsRepository
import com.example.data.sync.SupabaseAuthClient
import com.example.domain.model.*
import com.example.security.AuthorizationGuard
import com.example.security.CryptoBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

private val Context.edgeAiDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "bizchefs_edge_ai_config"
)

data class EdgeAiConfig(
    val edgeFunctionUrl: String = "",
    val bearerJwt: String = "",
    val dailyFreeCap: Int = DEFAULT_DAILY_FREE_CAP,
    val requestsUsedToday: Int = 0,
    val usageDayUtc: String = "",
    val lastStatusNote: String = ""
) {
    val isConfigured: Boolean
        get() = edgeFunctionUrl.startsWith("https://", ignoreCase = true)

    fun maskedJwt(): String = if (bearerJwt.length <= 10) "" else "••••${bearerJwt.takeLast(6)}"

    companion object {
        const val DEFAULT_DAILY_FREE_CAP = 50
    }
}

class EdgeAiConfigStore(
    private val context: Context,
    private val cryptoBox: CryptoBox,
    private val dataStore: DataStore<Preferences> = context.edgeAiDataStore
) {
    private object Keys {
        val SEALED_CONFIG = stringPreferencesKey("sealed_edge_ai_v1")
    }

    val configFlow: Flow<EdgeAiConfig> = dataStore.data.map { prefs ->
        decodeConfig(prefs)
    }

    suspend fun saveEndpoint(
        edgeFunctionUrl: String,
        bearerJwt: String,
        dailyFreeCap: Int = EdgeAiConfig.DEFAULT_DAILY_FREE_CAP
    ): Result<EdgeAiConfig> {
        val cleanUrl = edgeFunctionUrl.trim()
        if (cleanUrl.isNotEmpty() && !cleanUrl.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Edge Function URL must use HTTPS."))
        }
        val cleanCap = dailyFreeCap.coerceIn(1, 500)
        var saved = EdgeAiConfig()
        dataStore.edit { prefs ->
            val current = decodeConfig(prefs)
            val today = currentUtcDay()
            val used = if (current.usageDayUtc == today) current.requestsUsedToday else 0
            val next = current.copy(
                edgeFunctionUrl = cleanUrl,
                bearerJwt = bearerJwt.trim(),
                dailyFreeCap = cleanCap,
                requestsUsedToday = used,
                usageDayUtc = today,
                lastStatusNote = if (cleanUrl.isNotEmpty()) "Configured HTTPS Edge Function" else "Cleared (Local Mode)"
            )
            saved = next
            prefs[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(next))
        }
        return Result.success(saved)
    }

    suspend fun recordUsageAndStatus(incrementRequest: Boolean, statusNote: String) {
        val today = currentUtcDay()
        dataStore.edit { prefs ->
            val current = decodeConfig(prefs)
            val baseCount = if (current.usageDayUtc == today) current.requestsUsedToday else 0
            val next = current.copy(
                requestsUsedToday = if (incrementRequest) baseCount + 1 else baseCount,
                usageDayUtc = today,
                lastStatusNote = statusNote.take(180)
            )
            prefs[Keys.SEALED_CONFIG] = cryptoBox.encrypt(encodeConfig(next))
        }
    }

    private fun decodeConfig(prefs: Preferences): EdgeAiConfig {
        val sealed = prefs[Keys.SEALED_CONFIG] ?: return EdgeAiConfig(usageDayUtc = currentUtcDay())
        val raw = cryptoBox.decrypt(sealed) ?: return EdgeAiConfig(usageDayUtc = currentUtcDay())
        return try {
            val obj = JSONObject(raw)
            val today = currentUtcDay()
            val storedDay = obj.optString("usageDayUtc", today)
            EdgeAiConfig(
                edgeFunctionUrl = obj.optString("edgeFunctionUrl", ""),
                bearerJwt = obj.optString("bearerJwt", ""),
                dailyFreeCap = obj.optInt("dailyFreeCap", EdgeAiConfig.DEFAULT_DAILY_FREE_CAP).coerceIn(1, 500),
                requestsUsedToday = if (storedDay == today) obj.optInt("requestsUsedToday", 0).coerceAtLeast(0) else 0,
                usageDayUtc = today,
                lastStatusNote = obj.optString("lastStatusNote", "")
            )
        } catch (_: Exception) {
            EdgeAiConfig(usageDayUtc = currentUtcDay())
        }
    }

    private fun encodeConfig(config: EdgeAiConfig): String = JSONObject().apply {
        put("edgeFunctionUrl", config.edgeFunctionUrl)
        put("bearerJwt", config.bearerJwt)
        put("dailyFreeCap", config.dailyFreeCap)
        put("requestsUsedToday", config.requestsUsedToday)
        put("usageDayUtc", config.usageDayUtc)
        put("lastStatusNote", config.lastStatusNote)
    }.toString()

    companion object {
        fun currentUtcDay(nowMs: Long = System.currentTimeMillis()): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return sdf.format(Date(nowMs))
        }
    }
}

data class EdgeHttpResponse(
    val statusCode: Int,
    val body: String
)

interface EdgeHttpTransport {
    suspend fun postJson(
        url: String,
        bearerJwt: String,
        bodyJson: String
    ): EdgeHttpResponse
}

class HttpUrlConnectionEdgeTransport(
    private val allowInsecureForTests: Boolean = false
) : EdgeHttpTransport {
    override suspend fun postJson(
        url: String,
        bearerJwt: String,
        bodyJson: String
    ): EdgeHttpResponse = withContext(Dispatchers.IO) {
        if (!allowInsecureForTests && !url.startsWith("https://", ignoreCase = true)) {
            throw SecurityException("Refusing non-HTTPS Edge AI endpoint.")
        }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            if (bearerJwt.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer $bearerJwt")
            }
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(bodyJson)
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else (conn.errorStream ?: conn.inputStream)
            val body = stream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }.orEmpty()
            EdgeHttpResponse(code, body)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Production AI orchestrator that routes directives to the owner-configured HTTPS Edge Function
 * (backed server-side by free-tier Gemini 2.5 Flash) while strictly enforcing local agent suspension,
 * business isolation, per-agent permissions, daily free-tier cap protection, and owner approval gates.
 * When no Edge Function URL is configured, delegates seamlessly to PlaceholderAiRepository.
 */
class HybridAiRepository(
    private val repository: BizChefsRepository,
    private val configStore: EdgeAiConfigStore,
    private val transport: EdgeHttpTransport = HttpUrlConnectionEdgeTransport(),
    private val supabaseAuthClient: SupabaseAuthClient? = null
) : AiRepository {

    private val localFallback = PlaceholderAiRepository(repository)
    @Volatile
    private var cachedConfigured: Boolean = false

    override val isLiveCloudModel: Boolean
        get() = cachedConfigured

    override val providerLabel: String
        get() = if (cachedConfigured) {
            "Supabase Edge AI (Gemini 2.5 Flash • Function Calling)"
        } else {
            localFallback.providerLabel
        }

    override val supportedTools: List<AiToolDefinition> = localFallback.supportedTools

    suspend fun refreshConfigState(): EdgeAiConfig {
        val cfg = configStore.configFlow.first()
        cachedConfigured = cfg.isConfigured
        return cfg
    }

    override suspend fun processDirective(context: AiRequestContext): AssistantMessage {
        val config = refreshConfigState()
        if (!config.isConfigured) {
            return localFallback.processDirective(context)
        }

        val now = System.currentTimeMillis()
        val agent = context.agent
        val convKey = PlaceholderAiRepository.conversationKeyFor(agent)
        val isArabic = context.language == AppLanguage.ARABIC

        // 1. Enforce suspension locally before any cloud call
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

        // 2. Enforce company isolation before sending any context off-device
        if (agent.businessId != null) {
            val lower = context.prompt.lowercase()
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

        // 3. Enforce client-side daily free-tier cap protection before remote call
        if (config.requestsUsedToday >= config.dailyFreeCap) {
            configStore.recordUsageAndStatus(
                incrementRequest = false,
                statusNote = "Daily free cap reached (${config.requestsUsedToday}/${config.dailyFreeCap}); using local engine"
            )
            return localFallback.processDirective(context).let { fallback ->
                val note = if (isArabic) {
                    "تم الوصول للحد المجاني اليومي (${config.dailyFreeCap} طلب). تم التحويل للمحرك المحلي:\n\n"
                } else {
                    "Daily free-tier AI cap reached (${config.requestsUsedToday}/${config.dailyFreeCap}). Switched to local engine:\n\n"
                }
                fallback.copy(text = note + fallback.text)
            }
        }

        repository.recordAgentUsage(agent.id)

        val scopedBiz = agent.businessId?.let { id -> context.allBusinesses.firstOrNull { it.id == id } }
            ?: context.activeBusiness
        val allowedToolNames = supportedTools
            .filter { it.requiredPermission in agent.permissions }
            .map { it.name }

        val requestPayload = JSONObject().apply {
            put("prompt", context.prompt)
            put("language", context.language.code)
            put("agentId", agent.id)
            put("agentName", agent.name)
            put("agentRole", agent.role.name)
            put("responsibilities", agent.responsibilities)
            put("scopeBusinessId", scopedBiz?.id ?: JSONObject.NULL)
            put("scopeBusinessName", scopedBiz?.name ?: "Personal Owner Scope")
            put("openTaskCount", context.openTaskCount)
            put("pendingApprovalCount", context.pendingApprovalCount)
            put("allowedTools", JSONArray(allowedToolNames))
        }.toString()

        val activeJwt = resolveEdgeBearerJwt(config)
        var response = try {
            transport.postJson(
                url = config.edgeFunctionUrl,
                bearerJwt = activeJwt,
                bodyJson = requestPayload
            )
        } catch (e: Exception) {
            configStore.recordUsageAndStatus(false, "Edge network error: ${e.message ?: "unreachable"}")
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "تعذر الاتصال بخادم الذكاء المجاني (${e.message ?: "خطأ شبكة"}). بقيت بياناتك محلية وآمنة."
                } else {
                    "Unable to reach Edge AI endpoint (${e.message ?: "network error"}). Your workspace remains safely offline."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        if (response.statusCode == 401 && supabaseAuthClient != null) {
            val refreshed = supabaseAuthClient.refreshSession()
            if (refreshed.isSuccess) {
                val nextToken = refreshed.getOrThrow().accessToken
                response = try {
                    transport.postJson(
                        url = config.edgeFunctionUrl,
                        bearerJwt = nextToken,
                        bodyJson = requestPayload
                    )
                } catch (_: Exception) {
                    response
                }
            }
        }

        if (response.statusCode == 429) {
            configStore.recordUsageAndStatus(false, "Edge quota exhausted (HTTP 429)")
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "تم استهلاك الحصة المجانية لـ Gemini مؤقتاً (HTTP 429). حاول لاحقاً أو استخدم الأوامر المحلية."
                } else {
                    "Free-tier Gemini quota reached (HTTP 429). Wait for quota reset or continue using local operator commands."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        if (response.statusCode !in 200..299) {
            configStore.recordUsageAndStatus(false, "Edge error HTTP ${response.statusCode}")
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "فشل طلب الذكاء السحابي (HTTP ${response.statusCode}). تحقق من رابط Edge Function وجلسة المصادقة."
                } else {
                    "Cloud AI request failed (HTTP ${response.statusCode}). Verify your Supabase Edge Function URL and bearer JWT."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        configStore.recordUsageAndStatus(true, "Edge OK (HTTP ${response.statusCode})")
        return parseAndAuthorizeEdgeResponse(response.body, context, scopedBiz, now)
    }

    private suspend fun resolveEdgeBearerJwt(config: EdgeAiConfig): String {
        val authToken = supabaseAuthClient?.getValidAccessToken()?.getOrNull()
        return if (!authToken.isNullOrBlank()) authToken else config.bearerJwt
    }

    private suspend fun parseAndAuthorizeEdgeResponse(
        rawBody: String,
        context: AiRequestContext,
        scopedBiz: Business?,
        now: Long
    ): AssistantMessage {
        val agent = context.agent
        val convKey = PlaceholderAiRepository.conversationKeyFor(agent)
        val isArabic = context.language == AppLanguage.ARABIC
        val obj = try {
            JSONObject(rawBody)
        } catch (_: Exception) {
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = rawBody.ifBlank { "Empty AI response." },
                kind = AssistantResponseKind.ANSWER,
                createdAt = now
            )
        }

        val replyText = obj.optString("replyText").ifBlank { obj.optString("text", "") }
        val proposedTool = obj.optJSONObject("proposedTool")
        if (proposedTool == null) {
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = replyText.ifBlank { "No response text returned." },
                kind = AssistantResponseKind.ANSWER,
                createdAt = now
            )
        }

        val toolName = proposedTool.optString("name").trim()
        val toolDef = supportedTools.firstOrNull { it.name == toolName }
        if (toolDef == null || toolDef.requiredPermission !in agent.permissions) {
            repository.logAudit(
                actorId = agent.id,
                actorRole = UserRole.OPERATOR,
                businessId = agent.businessId,
                action = "CLOUD_TOOL_PERMISSION_DENIED",
                outcome = "DENIED",
                details = "Blocked unauthorized tool '$toolName' proposed for '${agent.name}'"
            )
            return AssistantMessage(
                id = "msg_${UUID.randomUUID().toString().take(8)}",
                conversationKey = convKey,
                sender = MessageSender.AI,
                agentId = agent.id,
                agentName = agent.name,
                businessId = agent.businessId,
                text = if (isArabic) {
                    "تم حظر أداة مقترحة ($toolName): الوكيل '${agent.name}' لا يملك الصلاحية المطلوبة."
                } else {
                    "Blocked proposed tool '$toolName': Agent '${agent.name}' lacks ${toolDef?.requiredPermission?.name ?: "permission"}."
                },
                kind = AssistantResponseKind.ACTION_FAILED,
                createdAt = now
            )
        }

        if (toolName == "create_task") {
            val argsObj = proposedTool.optJSONObject("args")
            val rawTitle = proposedTool.optString("title").ifBlank { argsObj?.optString("title").orEmpty() }
            val title = rawTitle.trim().take(120).ifBlank { context.prompt.take(100) }
            val rawTargetBizId = proposedTool.optString("targetBusinessId")
                .ifBlank { argsObj?.optString("targetBusinessId").orEmpty() }
            val proposedBizId = rawTargetBizId.takeIf { it.isNotBlank() && it != "null" }
            val effectiveBizId = agent.businessId ?: proposedBizId ?: scopedBiz?.id

            if (agent.businessId != null && proposedBizId != null && proposedBizId != agent.businessId) {
                repository.logAudit(
                    actorId = agent.id,
                    actorRole = UserRole.OPERATOR,
                    businessId = agent.businessId,
                    action = "CLOUD_TOOL_SCOPE_VIOLATION",
                    outcome = "DENIED",
                    details = "Blocked cross-business tool target '$proposedBizId' for '${agent.name}'"
                )
                return AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = agent.businessId,
                    text = if (isArabic) {
                        "تم رفض الإجراء: عزل الشركات يمنع استهداف شركة أخرى."
                    } else {
                        "Blocked proposed tool: Company isolation prevents targeting another business."
                    },
                    kind = AssistantResponseKind.ACTION_FAILED,
                    createdAt = now
                )
            }

            val scopeName = context.allBusinesses.firstOrNull { it.id == effectiveBizId }?.name
                ?: if (isArabic) "نطاق المالك الشخصي" else "Personal Owner Scope"
            val actionId = "act_${UUID.randomUUID().toString().take(8)}"

            return if (agent.requireOwnerApproval) {
                val payloadJson = JSONObject().apply {
                    put("actionId", actionId)
                    put("title", title)
                    put("scope", scopeName)
                }.toString()
                val approval = repository.queueApprovalRequest(
                    businessId = effectiveBizId,
                    agent = agent,
                    actionType = "CREATE_TASK",
                    summary = "Create task: $title",
                    payloadJson = payloadJson,
                    actionId = actionId
                )
                AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = effectiveBizId,
                    text = replyText.ifBlank {
                        if (isArabic) "تم إرسال مهمة «$title» لقائمة موافقات المالك."
                        else "Queued task '$title' under $scopeName for Owner approval."
                    },
                    kind = AssistantResponseKind.APPROVAL_REQUIRED,
                    actionId = actionId,
                    proposedToolName = "create_task",
                    proposedToolPayload = title,
                    payloadHash = approval.payloadHash,
                    approvalId = approval.id,
                    createdAt = now
                )
            } else {
                val payloadHash = AuthorizationGuard.sha256Hex("create_task:$title")
                AssistantMessage(
                    id = "msg_${UUID.randomUUID().toString().take(8)}",
                    conversationKey = convKey,
                    sender = MessageSender.AI,
                    agentId = agent.id,
                    agentName = agent.name,
                    businessId = effectiveBizId,
                    text = replyText.ifBlank {
                        if (isArabic) "إجراء جاهز: إنشاء المهمة «$title». اضغط للتأكيد والتنفيذ."
                        else "Action prepared: Create task '$title' under $scopeName. Confirm below to execute."
                    },
                    kind = AssistantResponseKind.ACTION_PREPARED,
                    actionId = actionId,
                    proposedToolName = "create_task",
                    proposedToolPayload = title,
                    payloadHash = payloadHash,
                    createdAt = now
                )
            }
        }

        // Other safe advisory tools remain non-mutating answers
        return AssistantMessage(
            id = "msg_${UUID.randomUUID().toString().take(8)}",
            conversationKey = convKey,
            sender = MessageSender.AI,
            agentId = agent.id,
            agentName = agent.name,
            businessId = agent.businessId,
            text = replyText.ifBlank { "Edge AI briefing completed." },
            kind = AssistantResponseKind.ANSWER,
            createdAt = now
        )
    }

    override suspend fun executePreparedTool(
        message: AssistantMessage,
        agent: AiAgent,
        activeBusiness: Business?
    ): AssistantMessage = repository.executePreparedAssistantAction(message, agent, activeBusiness)
}
