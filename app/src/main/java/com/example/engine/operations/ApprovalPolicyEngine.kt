package com.example.engine.operations

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.orchestrator.ApprovalIntegrity
import com.example.engine.orchestrator.ApprovalVerificationResult
import com.example.engine.orchestrator.CapabilityGuard
import java.util.UUID

sealed class PolicyEvaluation {
    data class Allowed(val policy: ApprovalPolicyEntity) : PolicyEvaluation()
    data class NeedsApproval(val policy: ApprovalPolicyEntity, val reason: String) : PolicyEvaluation()
    data class Denied(val reason: String) : PolicyEvaluation()
}

/**
 * M10 persistent approval-policy engine built directly on top of M2/M2.1 ApprovalIntegrity.
 *
 * Guarantees:
 * - High-risk, external, financial, destructive, security, and admin changes always require
 *   explicit human Owner approval.
 * - AI employees (including the CEO) cannot self-approve restricted actions.
 * - Every approval request is cryptographically bound via RFC 8259 canonical JSON + SHA-256.
 * - Tampered, expired, revoked, mismatched, or replayed approvals are rejected.
 */
class ApprovalPolicyEngine(private val db: SardenaDatabase) {

    companion object {
        const val CAT_READ_INTERNAL = "READ_INTERNAL"
        const val CAT_CREATE_INTERNAL_DOC = "CREATE_INTERNAL_DOC"
        const val CAT_MODIFY_RECORD = "MODIFY_RECORD"
        const val CAT_EXTERNAL_COMM = "EXTERNAL_COMM"
        const val CAT_FINANCIAL_TX = "FINANCIAL_TX"
        const val CAT_DELETE_RECORD = "DELETE_RECORD"
        const val CAT_SECURITY_CHANGE = "SECURITY_CHANGE"
        const val CAT_ADMIN_CHANGE = "ADMIN_CHANGE"

        fun defaultPolicies(companyId: String, now: Long = System.currentTimeMillis()): List<ApprovalPolicyEntity> = listOf(
            ApprovalPolicyEntity(
                id = "pol-$companyId-read",
                companyId = companyId,
                actionCategory = CAT_READ_INTERNAL,
                riskLevel = RiskLevel.LOW.name,
                requiresOwnerApproval = false,
                allowedRolesCsv = "OWNER,C_LEVEL,DIRECTOR,MANAGER,SENIOR,SPECIALIST",
                expirationMinutes = 1440,
                description = "Reading authorized internal knowledge and workflow state.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-create-doc",
                companyId = companyId,
                actionCategory = CAT_CREATE_INTERNAL_DOC,
                riskLevel = RiskLevel.LOW.name,
                requiresOwnerApproval = false,
                allowedRolesCsv = "OWNER,C_LEVEL,DIRECTOR,MANAGER,SENIOR,SPECIALIST",
                expirationMinutes = 1440,
                description = "Generating local draft deliverables (MD, TXT, CSV, JSON, PDF, XLSX).",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-modify",
                companyId = companyId,
                actionCategory = CAT_MODIFY_RECORD,
                riskLevel = RiskLevel.MEDIUM.name,
                requiresOwnerApproval = false,
                allowedRolesCsv = "OWNER,C_LEVEL,DIRECTOR,MANAGER,SENIOR",
                expirationMinutes = 1440,
                description = "Creating or updating internal tasks and internal messages.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-external-comm",
                companyId = companyId,
                actionCategory = CAT_EXTERNAL_COMM,
                riskLevel = RiskLevel.HIGH.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 240,
                description = "External emails, publications, or third-party outbound messages.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-financial",
                companyId = companyId,
                actionCategory = CAT_FINANCIAL_TX,
                riskLevel = RiskLevel.CRITICAL.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 120,
                description = "Financial transactions, purchases, or budget commitments.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-delete",
                companyId = companyId,
                actionCategory = CAT_DELETE_RECORD,
                riskLevel = RiskLevel.HIGH.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 120,
                description = "Deleting or purging organizational records or deliverables.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-security",
                companyId = companyId,
                actionCategory = CAT_SECURITY_CHANGE,
                riskLevel = RiskLevel.CRITICAL.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 60,
                description = "Changing credentials, encryption, permissions, or approval rules.",
                updatedAt = now
            ),
            ApprovalPolicyEntity(
                id = "pol-$companyId-admin",
                companyId = companyId,
                actionCategory = CAT_ADMIN_CHANGE,
                riskLevel = RiskLevel.HIGH.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 180,
                description = "Administrative org changes, retirement, or emergency policy edits.",
                updatedAt = now
            )
        )
    }

    suspend fun ensureDefaultPolicies(companyId: String) {
        val existing = db.m10Dao().getApprovalPolicies().filter { it.companyId == companyId }
        val existingCats = existing.map { it.actionCategory.uppercase() }.toSet()
        val missing = defaultPolicies(companyId).filter { it.actionCategory.uppercase() !in existingCats }
        if (missing.isNotEmpty()) {
            db.m10Dao().upsertApprovalPolicies(missing)
        }
    }

    suspend fun evaluateAction(
        companyId: String,
        actor: EmployeeEntity,
        actionCategory: String,
        explicitRequiresApproval: Boolean = false
    ): PolicyEvaluation {
        val activeCompany = db.companyDao().getPrimaryCompany()
        if (activeCompany == null || activeCompany.id != companyId || actor.companyId != companyId) {
            return PolicyEvaluation.Denied("Actor or action is outside the active company scope.")
        }
        if (actor.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return PolicyEvaluation.Denied("${actor.name} is ${actor.status} and cannot execute actions.")
        }
        val normalizedCat = actionCategory.trim().uppercase()
        ensureDefaultPolicies(companyId)
        val policy = db.m10Dao().getPolicyForCategory(companyId, normalizedCat)
            ?: defaultPolicies(companyId).firstOrNull { it.actionCategory == normalizedCat }
            ?: ApprovalPolicyEntity(
                id = "pol-fallback-$normalizedCat",
                companyId = companyId,
                actionCategory = normalizedCat,
                riskLevel = RiskLevel.HIGH.name,
                requiresOwnerApproval = true,
                allowedRolesCsv = "OWNER",
                expirationMinutes = 120,
                description = "Unclassified action defaults to Owner approval."
            )

        if (explicitRequiresApproval || policy.requiresOwnerApproval) {
            return PolicyEvaluation.NeedsApproval(
                policy = policy,
                reason = "Action category $normalizedCat (${policy.riskLevel}) requires explicit human Owner approval."
            )
        }

        val allowedRoles = CapabilityGuard.parseCsvSet(policy.allowedRolesCsv)
        if (actor.seniority.uppercase() !in allowedRoles && actor.id != CompanySeeder.OWNER_ID) {
            return PolicyEvaluation.Denied(
                "${actor.name} (${actor.seniority}) is not permitted for action category $normalizedCat."
            )
        }

        return PolicyEvaluation.Allowed(policy)
    }

    suspend fun createBoundApprovalRequest(
        companyId: String,
        requestedByEmployeeId: String,
        actionType: String,
        actionCategory: String,
        title: String,
        justification: String,
        payloadJson: String,
        relatedTaskId: String? = null,
        requestVersion: Int = 1,
        now: Long = System.currentTimeMillis()
    ): ApprovalEntity = db.withTransaction {
        val activeCompany = db.companyDao().getPrimaryCompany()
            ?: throw SecurityException("Company is not initialized.")
        require(activeCompany.id == companyId) { "Approval request is outside the active company scope." }
        val requester = db.employeeDao().getById(requestedByEmployeeId)
            ?: throw SecurityException("Approval requester does not exist.")
        require(requester.companyId == companyId && requester.status !in setOf("SUSPENDED", "ARCHIVED")) {
            "Approval requester is not an active member of the approval company."
        }
        if (!relatedTaskId.isNullOrBlank()) {
            val task = db.taskDao().getById(relatedTaskId)
                ?: throw SecurityException("Approval task does not exist.")
            require(task.companyId == companyId) { "Approval task is outside the active company scope." }
        }
        ensureDefaultPolicies(companyId)
        val policy = db.m10Dao().getPolicyForCategory(companyId, actionCategory.uppercase())
        val riskLevel = policy?.riskLevel ?: RiskLevel.HIGH.name
        val ttlMinutes = (policy?.expirationMinutes ?: 240).coerceAtLeast(1)
        val canonicalPayload = ApprovalIntegrity.canonicalizeJson(payloadJson)
        val hash = ApprovalIntegrity.computePayloadHash(
            actionType = actionType,
            payloadJson = canonicalPayload,
            requestVersion = requestVersion,
            taskId = relatedTaskId.orEmpty(),
            companyId = companyId
        )
        val approval = ApprovalEntity(
            id = "appr-${UUID.randomUUID().toString().take(12)}",
            companyId = companyId,
            requestedByEmployeeId = requestedByEmployeeId,
            actionType = actionType,
            title = title.take(140),
            justification = justification.take(600),
            riskLevel = riskLevel,
            relatedTaskId = relatedTaskId,
            status = "PENDING",
            requestedAt = now,
            actionPayloadJson = canonicalPayload,
            actionPayloadHash = hash,
            requestVersion = requestVersion,
            expiresAt = now + ttlMinutes * 60_000L,
            executionStatus = "NONE"
        )
        db.governanceDao().upsertApproval(approval)
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = companyId,
                actorId = requestedByEmployeeId,
                actorName = requestedByEmployeeId,
                action = "APPROVAL_REQUESTED",
                targetType = "APPROVAL",
                targetId = approval.id,
                details = "Requested $riskLevel Owner approval for $actionType (hash=${hash.take(12)}).",
                severity = "WARN",
                timestamp = now
            )
        )
        approval
    }

    suspend fun verifyExecutionBinding(
        approvalId: String,
        expectedActionType: String,
        currentPayloadJson: String,
        expectedVersion: Int,
        expectedTaskId: String = "",
        expectedCompanyId: String,
        nowMs: Long = System.currentTimeMillis()
    ): ApprovalVerificationResult {
        val activeCompany = db.companyDao().getPrimaryCompany()
        if (activeCompany == null || activeCompany.id != expectedCompanyId) {
            return ApprovalVerificationResult.Invalid("Approval execution is outside the active company scope.")
        }
        val approval = db.governanceDao().getApprovalById(approvalId)
            ?: return ApprovalVerificationResult.Invalid("Approval record not found: $approvalId")
        return ApprovalIntegrity.verifyApprovalForExecution(
            approval = approval,
            currentActionType = expectedActionType,
            currentPayloadJson = currentPayloadJson,
            currentVersion = expectedVersion,
            currentTaskId = expectedTaskId,
            currentCompanyId = expectedCompanyId,
            nowMs = nowMs
        )
    }

    suspend fun markApprovalExecuted(
        approvalId: String,
        nowMs: Long = System.currentTimeMillis(),
        expectedVersion: Int = 1
    ): Boolean = db.withTransaction {
        val activeCompany = db.companyDao().getPrimaryCompany() ?: return@withTransaction false
        val current = db.governanceDao().getApprovalById(approvalId) ?: return@withTransaction false
        if (current.companyId != activeCompany.id) return@withTransaction false
        if (current.status != "APPROVED" || current.executedAt != null || current.revokedAt != null) {
            return@withTransaction false
        }
        if (current.requestVersion != expectedVersion) {
            return@withTransaction false
        }
        if (current.expiresAt != null && nowMs > current.expiresAt) {
            return@withTransaction false
        }
        db.governanceDao().upsertApproval(
            current.copy(
                executionStatus = "EXECUTED",
                executedAt = nowMs
            )
        )
        true
    }
}
