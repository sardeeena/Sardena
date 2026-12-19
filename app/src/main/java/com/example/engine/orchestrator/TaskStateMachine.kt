package com.example.engine.orchestrator

import com.example.data.db.ApprovalEntity
import com.example.data.db.TaskStatus
import java.security.MessageDigest

/**
 * Explicit finite state machine enforcing legal task lifecycle transitions.
 * Prevents illegal jumps (e.g., WAITING_FOR_APPROVAL -> COMPLETED without execution,
 * COMPLETED -> IN_PROGRESS, or CANCELLED -> COMPLETED).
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
            TaskStatus.COMPLETED,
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
            TaskStatus.IN_PROGRESS,
            TaskStatus.COMPLETED,  // only after verified local execution
            TaskStatus.WAITING_FOR_APPROVAL, // if invalidated or draft-only re-review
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
            TaskStatus.QUEUED, // explicit retry
            TaskStatus.CANCELLED
        ),
        TaskStatus.COMPLETED to emptySet(), // terminal verified state
        TaskStatus.CANCELLED to emptySet()  // terminal cancelled state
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
}

/**
 * Cryptographic binding helper for Owner Approvals.
 * Ensures an approval is strictly bound to exact actionType + parameters + version.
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

    fun computePayloadHash(actionType: String, payloadJson: String, requestVersion: Int): String {
        val canonical = "$actionType|v$requestVersion|${payloadJson.trim()}"
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun verifyApprovalForExecution(
        approval: ApprovalEntity,
        currentActionType: String,
        currentPayloadJson: String,
        currentVersion: Int,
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
        if (approval.actionType != currentActionType || approval.requestVersion != currentVersion) {
            return ApprovalVerificationResult.Invalid("Action type or version changed after approval.")
        }
        val expectedHash = computePayloadHash(currentActionType, currentPayloadJson, currentVersion)
        if (!MessageDigest.isEqual(expectedHash.toByteArray(Charsets.UTF_8), approval.actionPayloadHash.toByteArray(Charsets.UTF_8))) {
            return ApprovalVerificationResult.Invalid("Action parameters changed after approval (hash mismatch).")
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
