package com.example.engine.operations

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class QualityCheckBundle(
    val completeness: Boolean = true,
    val accuracy: Boolean = true,
    val consistency: Boolean = true,
    val formatting: Boolean = true,
    val sources: Boolean = true,
    val requirements: Boolean = true,
    val security: Boolean = true
) {
    fun allPassed(): Boolean =
        completeness && accuracy && consistency && formatting && sources && requirements && security

    fun toJson(): String = JSONObject()
        .put("completeness", completeness)
        .put("accuracy", accuracy)
        .put("consistency", consistency)
        .put("formatting", formatting)
        .put("sources", sources)
        .put("requirements", requirements)
        .put("security", security)
        .toString()
}

/**
 * M10 Deliverable QA Review & Gated Organizational Learning Service.
 *
 * Guarantees:
 * - Self-approval is strictly forbidden when independent review is required.
 * - Minority opinions are preserved in review history.
 * - REVISION_REQUIRED / REJECTED returns the associated workflow step to READY / BLOCKED
 *   so work cannot masquerade as completed.
 * - Learning candidates start PENDING_REVIEW and are NEVER auto-promoted to authoritative
 *   organizational memory without explicit Owner/executive approval.
 */
class QualityAndLearningService(
    private val db: SardenaDatabase,
    private val knowledgeService: OrganizationalKnowledgeService,
    private val godotSyncManager: GodotBridgeSyncManager? = null
) {

    suspend fun submitDeliverableReview(
        deliverableId: String,
        reviewerId: String,
        verdict: ReviewVerdict,
        checks: QualityCheckBundle,
        feedback: String,
        workflowId: String? = null,
        stepId: String? = null,
        minorityOpinions: List<String> = emptyList(),
        requireIndependentReview: Boolean = true,
        now: Long = System.currentTimeMillis()
    ): Result<DeliverableReviewEntity> = runCatching {
        val deliverable = db.knowledgeDao().getDeliverableById(deliverableId)
            ?: throw IllegalArgumentException("Deliverable not found: $deliverableId")
        val reviewer = if (reviewerId == CompanySeeder.OWNER_ID) null else db.employeeDao().getById(reviewerId)
        if (reviewerId != CompanySeeder.OWNER_ID) {
            val check = CapabilityGuard.checkIndependentReviewer(
                assigneeId = deliverable.createdByEmployeeId,
                reviewer = reviewer,
                requiresIndependentReview = requireIndependentReview
            )
            if (check is CapabilityCheckResult.Denied) {
                throw SecurityException(check.reason)
            }
        }

        val effectiveVerdict = if (verdict == ReviewVerdict.APPROVED && !checks.allPassed()) {
            ReviewVerdict.REVISION_REQUIRED
        } else {
            verdict
        }

        val review = DeliverableReviewEntity(
            id = "rev-${UUID.randomUUID().toString().take(12)}",
            companyId = deliverable.companyId,
            deliverableId = deliverable.id,
            deliverableVersion = deliverable.currentVersion,
            workflowId = workflowId,
            stepId = stepId,
            authorId = deliverable.createdByEmployeeId,
            reviewerId = reviewerId,
            verdict = effectiveVerdict.name,
            checksJson = checks.toJson(),
            feedback = feedback.trim().take(800),
            minorityOpinionsJson = JSONArray(minorityOpinions).toString(),
            createdAt = now
        )

        db.withTransaction {
            db.m10Dao().insertDeliverableReview(review)
            val newValidationStatus = when (effectiveVerdict) {
                ReviewVerdict.APPROVED -> "VALID"
                ReviewVerdict.REVISION_REQUIRED, ReviewVerdict.REJECTED -> "INVALID"
                ReviewVerdict.ESCALATED -> "PENDING"
            }
            db.knowledgeDao().upsertDeliverable(
                deliverable.copy(
                    validationStatus = newValidationStatus,
                    validationNotes = "${effectiveVerdict.name} by $reviewerId: ${feedback.take(200)}"
                )
            )

            // Route rejected/revision steps back to actionable state
            stepId?.let { sId ->
                db.m10Dao().getStepById(sId)?.let { step ->
                    val nextStatus = when (effectiveVerdict) {
                        ReviewVerdict.APPROVED -> WorkflowStatus.COMPLETED
                        ReviewVerdict.REVISION_REQUIRED -> WorkflowStatus.READY
                        ReviewVerdict.REJECTED -> WorkflowStatus.BLOCKED
                        ReviewVerdict.ESCALATED -> WorkflowStatus.REVIEW
                    }
                    db.m10Dao().upsertStep(
                        step.copy(
                            status = nextStatus.name,
                            outputSummary = "Review ${effectiveVerdict.name}: ${feedback.take(220)}",
                            lastError = if (effectiveVerdict == ReviewVerdict.REJECTED) feedback.take(220) else step.lastError,
                            updatedAt = now
                        )
                    )
                }
            }

            db.governanceDao().insertAuditLog(
                AuditLogEntity(
                    id = "aud-${UUID.randomUUID()}",
                    companyId = deliverable.companyId,
                    actorId = reviewerId,
                    actorName = reviewer?.name ?: "Owner",
                    action = "DELIVERABLE_REVIEWED",
                    targetType = "DELIVERABLE",
                    targetId = deliverable.id,
                    details = "Verdict ${effectiveVerdict.name} on '${deliverable.title}' v${deliverable.currentVersion}.",
                    timestamp = now
                )
            )
        }

        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-rev-${review.id}",
                type = OfficeEventType.DELIVERABLE_REVIEWED,
                employeeId = reviewerId,
                targetEmployeeId = deliverable.createdByEmployeeId,
                targetZone = "CONFERENCE",
                label = "QA ${effectiveVerdict.name}: ${deliverable.title.take(36)}",
                timestamp = now,
                metadata = mapOf(
                    "deliverableId" to deliverable.id,
                    "verdict" to effectiveVerdict.name,
                    "workflowId" to workflowId.orEmpty()
                )
            )
        )
        review
    }

    /**
     * Stores an unverified learning candidate in PENDING_REVIEW.
     * It is NOT treated as authoritative company knowledge until explicitly approved.
     */
    suspend fun recordLearningCandidate(
        companyId: String,
        title: String,
        category: String,
        content: String,
        ownerEmployeeId: String,
        workflowId: String? = null,
        departmentId: String? = null,
        sourceRef: String = "",
        accessLevel: String = "COMPANY",
        expiresAt: Long? = null,
        now: Long = System.currentTimeMillis()
    ): LearningRecordEntity {
        require(title.isNotBlank() && content.isNotBlank()) { "Learning record title and content are required." }
        val record = LearningRecordEntity(
            id = "lrn-${UUID.randomUUID().toString().take(12)}",
            companyId = companyId,
            workflowId = workflowId,
            departmentId = departmentId,
            title = title.trim().take(140),
            category = category.trim().uppercase().ifBlank { "LESSON_LEARNED" },
            content = content.trim().take(4_000),
            ownerEmployeeId = ownerEmployeeId,
            sourceRef = sourceRef.take(200),
            accessLevel = accessLevel.uppercase(),
            reviewStatus = "PENDING_REVIEW",
            versionNumber = 1,
            expiresAt = expiresAt,
            createdAt = now,
            updatedAt = now
        )
        db.m10Dao().upsertLearningRecord(record)
        return record
    }

    /**
     * Only the human Owner or an active C-level executive may promote a verified learning
     * candidate into authoritative OrganizationalKnowledgeService memory.
     */
    suspend fun approveAndPromoteLearning(
        recordId: String,
        approverId: String,
        approve: Boolean,
        now: Long = System.currentTimeMillis()
    ): Result<LearningRecordEntity> = runCatching {
        val record = db.m10Dao().getLearningRecordById(recordId)
            ?: throw IllegalArgumentException("Learning record not found: $recordId")

        val isOwner = approverId == CompanySeeder.OWNER_ID
        val isExec = if (isOwner) false else {
            val emp = db.employeeDao().getById(approverId)
            emp != null && emp.seniority == "C_LEVEL" && emp.status !in setOf("SUSPENDED", "ARCHIVED")
        }
        if (!isOwner && !isExec) {
            throw SecurityException("Only the human Owner or an active executive can approve learning records.")
        }

        if (!approve) {
            val rejected = record.copy(
                reviewStatus = "REJECTED",
                approvedById = approverId,
                updatedAt = now
            )
            db.m10Dao().upsertLearningRecord(rejected)
            return@runCatching rejected
        }

        val promoted = knowledgeService.recordKnowledge(
            companyId = record.companyId,
            title = record.title,
            category = record.category,
            content = record.content,
            accessLevel = record.accessLevel,
            sourceRef = record.sourceRef.ifBlank { "learning:${record.id}" },
            ownerEmployeeId = record.ownerEmployeeId,
            expiresAt = record.expiresAt,
            changeNote = "Promoted from verified learning record ${record.id} by $approverId",
            existingId = record.promotedMemoryId,
            now = now
        )
        val approved = record.copy(
            reviewStatus = "APPROVED",
            approvedById = approverId,
            promotedMemoryId = promoted.id,
            versionNumber = promoted.versionNumber,
            updatedAt = now
        )
        db.m10Dao().upsertLearningRecord(approved)
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = record.companyId,
                actorId = approverId,
                actorName = approverId,
                action = "LEARNING_PROMOTED",
                targetType = "LEARNING_RECORD",
                targetId = record.id,
                details = "Approved and promoted '${record.title}' to memory ${promoted.id} (v${promoted.versionNumber}).",
                timestamp = now
            )
        )
        approved
    }
}
