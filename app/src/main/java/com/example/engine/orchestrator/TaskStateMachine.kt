package com.example.engine.orchestrator

import com.example.data.db.ApprovalEntity
import com.example.data.db.TaskStatus
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.math.BigDecimal
import java.security.MessageDigest

/**
 * Explicit finite state machine enforcing legal task lifecycle transitions.
 *
 * M2.1 Security Fix:
 * - Removed direct APPROVED_PENDING_EXECUTION -> COMPLETED transition.
 *   Approval grants permission only; an authorized execution handler must claim
 *   the task (APPROVED_PENDING_EXECUTION -> IN_PROGRESS), execute, verify the
 *   outcome, and only then transition IN_PROGRESS -> COMPLETED.
 */
object TaskStateMachine {

    private val allowedTransitions: Map<TaskStatus, Set<TaskStatus>> = mapOf(
        TaskStatus.CREATED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.QUEUED to setOf(
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.IN_PROGRESS,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.FAILED
        ),
        TaskStatus.WAITING_FOR_DEPENDENCY to setOf(
            TaskStatus.QUEUED,
            TaskStatus.FAILED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED
        ),
        TaskStatus.IN_PROGRESS to setOf(
            TaskStatus.WAITING_FOR_APPROVAL,
            TaskStatus.COMPLETED, // ONLY after verified execution inside IN_PROGRESS
            TaskStatus.FAILED,
            TaskStatus.PAUSED,
            TaskStatus.CANCELLED,
            TaskStatus.QUEUED // safe recovery / bounded retry
        ),
        TaskStatus.WAITING_FOR_APPROVAL to setOf(
            TaskStatus.APPROVED_PENDING_EXECUTION,
            TaskStatus.QUEUED,     // owner requested changes
            TaskStatus.CANCELLED,  // owner rejected
            TaskStatus.FAILED,
            TaskStatus.PAUSED
        ),
        TaskStatus.APPROVED_PENDING_EXECUTION to setOf(
            TaskStatus.IN_PROGRESS,          // MUST pass through authorized handler
            TaskStatus.WAITING_FOR_APPROVAL, // if invalidated, revoked, or re-review needed
            TaskStatus.FAILED,
            TaskStatus.CANCELLED,
            TaskStatus.PAUSED
        ),
        TaskStatus.PAUSED to setOf(
            TaskStatus.QUEUED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.APPROVED_PENDING_EXECUTION,
            TaskStatus.CANCELLED
        ),
        TaskStatus.FAILED to setOf(
            TaskStatus.QUEUED, // explicit bounded retry
            TaskStatus.CANCELLED
        ),
        TaskStatus.COMPLETED to emptySet(), // immutable terminal verified state
        TaskStatus.CANCELLED to emptySet()  // immutable terminal cancelled state
    )

    fun canTransition(from: TaskStatus, to: TaskStatus): Boolean {
        if (from == to) return true
        return allowedTransitions[from]?.contains(to) == true
    }

    fun requireTransition(fromRaw: String, to: TaskStatus): TaskStatus {
        val from = TaskStatus.fromLegacy(fromRaw)
        require(canTransition(from, to)) {
            "Illegal task state transition: $from -> $to"
        }
        return to
    }

    fun isTerminal(statusRaw: String): Boolean {
        val st = TaskStatus.fromLegacy(statusRaw)
        return st == TaskStatus.COMPLETED || st == TaskStatus.CANCELLED
    }

    fun allowedSourceStatesFor(target: TaskStatus): List<String> =
        allowedTransitions.entries
            .filter { target in it.value }
            .map { it.key.name }
}

/**
 * Cryptographic binding helper for Owner Approvals with deterministic JSON canonicalization.
 *
 * Approvals are bound to:
 * - actionType
 * - canonicalized JSON parameters (sorted keys, normalized numbers, escaped strings, nested structures)
 * - requestVersion
 * - taskId (associated task)
 * - companyId (company identity)
 */
object ApprovalIntegrity {

    val EXTERNAL_UNIMPLEMENTED_ACTIONS = setOf(
        "EXTERNAL_EMAIL",
        "PUBLISH_CONTENT",
        "FINANCIAL_TX",
        "PURCHASE",
        "EXTERNAL_ACCOUNT_MOD",
        "DESTRUCTIVE_COMMAND"
    )

    /**
     * Produces deterministic canonical JSON regardless of object key order,
     * whitespace, or equivalent numeric representations (e.g., 10.0 == 10, 1e2 == 100).
     */
    fun canonicalizeJson(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "{}"
        return try {
            val parsed = JSONTokener(trimmed).nextValue()
            // Ensure no trailing garbage after JSON value
            when (parsed) {
                is JSONObject -> canonicalizeObject(parsed)
                is JSONArray -> canonicalizeArray(parsed)
                else -> canonicalizeScalar(parsed)
            }
        } catch (_: Exception) {
            // Non-JSON payload: preserve exact content as canonical quoted JSON string
            quoteJsonString(trimmed)
        }
    }

    private fun canonicalizeObject(obj: JSONObject): String {
        val keys = obj.keys().asSequence().toList().sorted()
        val entries = keys.joinToString(",") { key ->
            val value = obj.opt(key)
            "${quoteJsonString(key)}:${canonicalizeValue(value)}"
        }
        return "{$entries}"
    }

    private fun canonicalizeArray(arr: JSONArray): String {
        val items = (0 until arr.length()).joinToString(",") { idx ->
            canonicalizeValue(arr.opt(idx))
        }
        return "[$items]"
    }

    private fun canonicalizeValue(value: Any?): String = when (value) {
        null, JSONObject.NULL -> "null"
        is JSONObject -> canonicalizeObject(value)
        is JSONArray -> canonicalizeArray(value)
        is Boolean -> if (value) "true" else "false"
        is Number -> canonicalizeNumber(value)
        is String -> quoteJsonString(value)
        else -> quoteJsonString(value.toString())
    }

    private fun canonicalizeScalar(value: Any?): String = canonicalizeValue(value)

    private fun canonicalizeNumber(num: Number): String {
        return when (num) {
            is Byte, is Short, is Int, is Long -> num.toLong().toString()
            is Double -> {
                if (num.isNaN() || num.isInfinite()) "null"
                else normalizeDecimal(BigDecimal.valueOf(num))
            }
            is Float -> {
                if (num.isNaN() || num.isInfinite()) "null"
                else normalizeDecimal(BigDecimal.valueOf(num.toDouble()))
            }
            is BigDecimal -> normalizeDecimal(num)
            else -> runCatching { normalizeDecimal(BigDecimal(num.toString())) }.getOrElse { num.toString() }
        }
    }

    private fun normalizeDecimal(bd: BigDecimal): String {
        val stripped = bd.stripTrailingZeros()
        return if (stripped.compareTo(BigDecimal.ZERO) == 0) "0" else stripped.toPlainString()
    }

    private fun quoteJsonString(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        append("\\u%04x".format(ch.code))
                    } else {
                        append(ch)
                    }
                }
            }
        }
        append('"')
    }

    /**
     * Computes SHA-256 over canonical representation bound to actionType, canonical JSON payload,
     * requestVersion, taskId, and companyId.
     */
    fun computePayloadHash(
        actionType: String,
        payloadJson: String,
        requestVersion: Int,
        taskId: String = "",
        companyId: String = ""
    ): String {
        val canonicalPayload = canonicalizeJson(payloadJson)
        val canonicalEnvelope = buildString {
            append("company=").append(companyId.trim())
            append("|task=").append(taskId.trim())
            append("|action=").append(actionType.trim())
            append("|v=").append(requestVersion)
            append("|payload=").append(canonicalPayload)
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(canonicalEnvelope.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyApprovalForExecution(
        approval: ApprovalEntity,
        currentActionType: String,
        currentPayloadJson: String,
        currentVersion: Int,
        currentTaskId: String = approval.relatedTaskId.orEmpty(),
        currentCompanyId: String = approval.companyId,
        nowMs: Long = System.currentTimeMillis()
    ): ApprovalVerificationResult {
        if (approval.status == "REVOKED" || approval.revokedAt != null) {
            return ApprovalVerificationResult.Invalid("Approval has been revoked by the Owner.")
        }
        if (approval.status == "REJECTED") {
            return ApprovalVerificationResult.Invalid("Approval was rejected by the Owner.")
        }
        if (approval.status == "CHANGES_REQUESTED") {
            return ApprovalVerificationResult.Invalid("Owner requested changes; submit a revised draft.")
        }
        if (approval.status != "APPROVED") {
            return ApprovalVerificationResult.Invalid("Approval is not granted (status: ${approval.status}).")
        }
        if (approval.executionStatus == "EXECUTED" || approval.executedAt != null) {
            return ApprovalVerificationResult.Invalid("Approval was already executed (replay prevented).")
        }
        if (approval.executionStatus == "INVALIDATED") {
            return ApprovalVerificationResult.Invalid("Approval was previously invalidated.")
        }
        if (approval.expiresAt != null && nowMs > approval.expiresAt) {
            return ApprovalVerificationResult.Invalid("Approval has expired; request fresh Owner sign-off.")
        }
        if (approval.companyId != currentCompanyId) {
            return ApprovalVerificationResult.Invalid("Company identity mismatch for approval.")
        }
        if (!approval.relatedTaskId.isNullOrBlank() && approval.relatedTaskId != currentTaskId) {
            return ApprovalVerificationResult.Invalid("Task identity mismatch for approval.")
        }
        if (approval.actionType != currentActionType || approval.requestVersion != currentVersion) {
            return ApprovalVerificationResult.Invalid("Action type or version changed after approval.")
        }
        val expectedHash = computePayloadHash(
            actionType = currentActionType,
            payloadJson = currentPayloadJson,
            requestVersion = currentVersion,
            taskId = currentTaskId,
            companyId = currentCompanyId
        )
        val matches = MessageDigest.isEqual(
            expectedHash.toByteArray(Charsets.UTF_8),
            approval.actionPayloadHash.toByteArray(Charsets.UTF_8)
        )
        if (!matches) {
            return ApprovalVerificationResult.Invalid("Action parameters changed after approval (canonical hash mismatch).")
        }
        return ApprovalVerificationResult.Valid(
            isDraftOnly = currentActionType in EXTERNAL_UNIMPLEMENTED_ACTIONS
        )
    }
}

sealed class ApprovalVerificationResult {
    data class Valid(val isDraftOnly: Boolean) : ApprovalVerificationResult()
    data class Invalid(val reason: String) : ApprovalVerificationResult()
}
