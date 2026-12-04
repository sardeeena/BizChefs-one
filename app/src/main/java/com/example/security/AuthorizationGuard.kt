package com.example.security

import com.example.data.local.AiAgentEntity
import com.example.data.local.BusinessEntity
import com.example.domain.model.AgentPermission
import com.example.domain.model.AgentStatus
import com.example.domain.model.OwnerSession
import com.example.domain.model.SupportedCurrency
import java.security.MessageDigest

/**
 * Centralized authorization, company-isolation, payload integrity, and audit-scrubbing guard.
 */
object AuthorizationGuard {

    private val EMAIL_REGEX = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
    private val SENSITIVE_KV_REGEX = Regex(
        "(?i)(pin|passcode|password|secret|token|verifier|salt|api[_-]?key)\\s*[:=]\\s*[^\\s,;]+"
    )

    fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun scrubForAudit(raw: String, maxLen: Int = 240): String {
        val redacted = SENSITIVE_KV_REGEX.replace(raw) { match ->
            val key = match.groupValues[1]
            "$key=[REDACTED]"
        }
        return redacted
            .replace("\r", " ")
            .replace("\n", " ")
            .trim()
            .take(maxLen)
    }

    fun requireUnlockedOwner(session: OwnerSession): OwnerSession {
        if (!session.isConfigured || !session.isUnlocked || session.ownerId.isBlank()) {
            throw SecurityException("Owner session is locked or unconfigured.")
        }
        return session
    }

    fun requireBusinessOwnedAndActive(
        session: OwnerSession,
        business: BusinessEntity?,
        allowInactive: Boolean = false
    ): BusinessEntity {
        val biz = business ?: throw IllegalArgumentException("Target business workspace not found.")
        if (biz.ownerId != session.ownerId) {
            throw SecurityException("Cross-tenant access denied for business '${biz.id}'.")
        }
        if (!allowInactive && !biz.active) {
            throw IllegalStateException("Business workspace '${biz.name}' is deactivated.")
        }
        return biz
    }

    fun requireAgentAuthorized(
        session: OwnerSession,
        agent: AiAgentEntity?,
        targetBusinessId: String?,
        requiredPermission: AgentPermission
    ): AiAgentEntity {
        val found = agent ?: throw IllegalArgumentException("AI agent not found.")
        if (found.ownerId != session.ownerId) {
            throw SecurityException("Cross-tenant access denied for agent '${found.id}'.")
        }
        if (found.status != AgentStatus.ACTIVE.name) {
            throw SecurityException("Agent '${found.name}' is suspended and cannot execute actions.")
        }
        if (found.businessId != null && found.businessId != targetBusinessId) {
            throw SecurityException(
                "Cross-company isolation violation: Agent '${found.name}' is scoped to '${found.businessId}'."
            )
        }
        val perms = found.permissionsCsv
            .split(",")
            .mapNotNull { token -> AgentPermission.entries.firstOrNull { it.name == token.trim() } }
            .toSet()
        if (requiredPermission !in perms) {
            throw SecurityException(
                "Permission denied: Agent '${found.name}' lacks ${requiredPermission.name}."
            )
        }
        return found
    }

    fun normalizeAndValidateCurrency(rawCurrency: String): String {
        val normalized = rawCurrency.trim().uppercase()
        if (!SupportedCurrency.isValidCurrencyCode(normalized)) {
            val supported = SupportedCurrency.entries.joinToString(", ") { it.code }
            throw IllegalArgumentException("Unsupported currency. Choose one of: $supported.")
        }
        return normalized
    }

    fun validateOptionalEmail(rawEmail: String): String {
        val clean = rawEmail.trim()
        if (clean.isEmpty()) return ""
        if (!EMAIL_REGEX.matches(clean)) {
            throw IllegalArgumentException("Enter a valid email address.")
        }
        return clean
    }
}
