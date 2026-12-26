package com.example.data.backup

import androidx.room.withTransaction
import com.example.data.db.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import android.util.Base64
import com.example.data.files.DeliverableFileManager
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupPreview(
    val schemaVersion: Int,
    val companyName: String,
    val createdAt: Long,
    val departmentCount: Int,
    val employeeCount: Int,
    val projectCount: Int,
    val taskCount: Int,
    val executionCount: Int,
    val approvalCount: Int,
    val messageCount: Int,
    val deliverableCount: Int,
    val memoryCount: Int,
    val auditCount: Int,
    val ceoPlanCount: Int = 0,
    val deliverableVersionCount: Int = 0,
    val performanceRecordCount: Int = 0,
    val checksumSha256: String,
    val rawJson: JSONObject
)

sealed class RestoreResult {
    data class Success(val preview: BackupPreview) : RestoreResult()
    data class Error(val message: String) : RestoreResult()
}

/**
 * Authenticated AES-256-GCM backup archive manager (schema v8).
 * Explicitly NEVER exports API keys, Keystore material, or passcodes.
 * Reads legacy v1–v7 .sardena backups; v8 persists M10 workflows, policies, reviews, and learning records.
 */
class BackupManager(private val db: SardenaDatabase, private val fileManager: DeliverableFileManager? = null) {

    companion object {
        private val MAGIC = "SRDN1".toByteArray(Charsets.US_ASCII)
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val ITERATIONS = 100_000
        private const val MAX_BACKUP_ATTACHMENT_BYTES = 64L * 1024L * 1024L
        private const val MAX_BACKUP_ARCHIVE_BYTES = 128L * 1024L * 1024L
    }

    suspend fun createEncryptedBackupBytes(password: String): Pair<ByteArray, BackupMetadataEntity> = db.withTransaction {
        // Keep every table read and the resulting backup metadata insert in one Room
        // snapshot so a concurrent write cannot produce a cross-version archive.
        require(password.length >= 6) { "Backup password must be at least 6 characters." }
        val company = db.companyDao().getPrimaryCompany() ?: error("No company initialized.")
        val depts = db.departmentDao().getAll()
        val emps = db.employeeDao().getAll()
        val rels = db.relationshipDao().getAll()
        val projects = db.projectDao().getAll()
        val tasks = db.taskDao().getAll()
        val deps = db.taskDao().getAllDependencies()
        val executions = db.taskDao().getAllExecutions()
        val convs = db.communicationDao().getConversations()
        val msgs = db.communicationDao().getAllMessages()
        val conversationMembers = db.communicationDao().getAllConversationMembers()
        val messageReactions = db.communicationDao().getAllReactions()
        val deliverables = db.knowledgeDao().getAllDeliverables()
        val companyMem = db.knowledgeDao().getAllCompanyMemory()
        val deptMem = db.knowledgeDao().getAllDepartmentMemory()
        val empMem = db.knowledgeDao().getAllEmployeeMemory()
        val approvals = db.governanceDao().getAllApprovals()
        val audits = db.governanceDao().getAllAuditLogs()
        val ceoPlans = db.ceoDao().getAllPlans()
        val ceoPlanSteps = db.ceoDao().getAllSteps()
        val deliverableVersions = db.ceoDao().getAllVersions()
        val perfRecords = db.ceoDao().getAllPerformanceRecords()
        val m9Teams = db.m9Dao().getAllTeams()
        val m9TeamMembers = db.m9Dao().getAllTeamMembers()
        val m9Policies = db.m9Dao().getDelegationPolicies()
        val m9Discussions = db.m9Dao().getAllDiscussions()
        val m9DiscParticipants = db.m9Dao().getAllDiscussionParticipants()
        val m9DiscContributions = db.m9Dao().getAllContributions()
        val m9KnowledgeVersions = db.m9Dao().getAllKnowledgeVersions()
        val m9DeptModelPolicies = db.m9Dao().getDepartmentModelPolicies()
        val m9Limits = db.m9Dao().getAllCollaborationLimits()
        val m10Workflows = db.m10Dao().getAllWorkflows()
        val m10Steps = db.m10Dao().getAllSteps()
        val m10ToolExecutions = db.m10Dao().getAllToolExecutions()
        val m10ApprovalPolicies = db.m10Dao().getApprovalPolicies()
        val m10Templates = db.m10Dao().getAllTemplates()
        val m10DeliverableReviews = db.m10Dao().getAllDeliverableReviews()
        val m10LearningRecords = db.m10Dao().getAllLearningRecords()
        var attachmentBytesTotal = 0L

        val root = JSONObject().apply {
            put("schemaVersion", 8)
            put("exportedAt", System.currentTimeMillis())
            put("company", JSONObject().apply {
                put("id", company.id); put("name", company.name); put("tagline", company.tagline)
                put("industry", company.industry); put("headquarters", company.headquarters)
                put("maxConcurrency", company.maxConcurrency); put("dailyExecutionBudget", company.dailyExecutionBudget)
            })
            put("departments", JSONArray().apply {
                depts.forEach { d ->
                    put(JSONObject().apply {
                        put("id", d.id); put("companyId", d.companyId); put("name", d.name)
                        put("code", d.code); put("description", d.description); put("objectives", d.objectives)
                        put("directorEmployeeId", d.directorEmployeeId ?: JSONObject.NULL)
                        put("annualBudget", d.annualBudget); put("spentBudget", d.spentBudget)
                        put("accentHex", d.accentHex); put("floorZone", d.floorZone)
                        put("isPaused", d.isPaused); put("permissionsCsv", d.permissionsCsv)
                    })
                }
            })
            put("employees", JSONArray().apply {
                emps.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id); put("companyId", e.companyId); put("name", e.name)
                        put("jobTitle", e.jobTitle); put("departmentId", e.departmentId)
                        put("seniority", e.seniority); put("managerId", e.managerId ?: JSONObject.NULL)
                        put("avatarColorHex", e.avatarColorHex); put("avatarInitials", e.avatarInitials)
                        put("accessory", e.accessory); put("jobDescription", e.jobDescription)
                        put("personalityProfile", e.personalityProfile); put("systemInstructions", e.systemInstructions)
                        put("skillsCsv", e.skillsCsv); put("knowledgeScope", e.knowledgeScope)
                        put("toolsCsv", e.toolsCsv); put("permissionsCsv", e.permissionsCsv)
                        put("modelId", e.modelId); put("modelProfile", e.modelProfile)
                        put("status", e.status); put("currentZone", e.currentZone)
                        put("currentActivity", e.currentActivity)
                        put("tasksCompleted", e.tasksCompleted); put("tasksFailed", e.tasksFailed)
                    })
                }
            })
            put("relationships", JSONArray().apply {
                rels.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id); put("employeeId", r.employeeId)
                        put("managerId", r.managerId); put("relationType", r.relationType)
                    })
                }
            })
            put("projects", JSONArray().apply {
                projects.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id); put("companyId", p.companyId); put("title", p.title)
                        put("objective", p.objective); put("leadDepartmentId", p.leadDepartmentId ?: JSONObject.NULL)
                        put("ownerEmployeeId", p.ownerEmployeeId ?: JSONObject.NULL)
                        put("status", p.status); put("priority", p.priority)
                        put("progressPercent", p.progressPercent); put("milestonesCsv", p.milestonesCsv)
                        put("budgetAllocated", p.budgetAllocated)
                    })
                }
            })
            put("tasks", JSONArray().apply {
                tasks.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id); put("companyId", t.companyId); put("projectId", t.projectId ?: JSONObject.NULL)
                        put("departmentId", t.departmentId); put("title", t.title); put("description", t.description)
                        put("creatorId", t.creatorId); put("assigneeId", t.assigneeId)
                        put("priority", t.priority); put("status", t.status)
                        put("requiresApproval", t.requiresApproval); put("approvalActionType", t.approvalActionType ?: JSONObject.NULL)
                        put("resultSummary", t.resultSummary); put("retryCount", t.retryCount); put("maxRetries", t.maxRetries)
                        put("createdAt", t.createdAt); put("updatedAt", t.updatedAt); put("completedAt", t.completedAt ?: JSONObject.NULL)
                        put("idempotencyKey", t.idempotencyKey ?: JSONObject.NULL)
                        put("executionOrigin", t.executionOrigin); put("outputVersion", t.outputVersion)
                        put("startedAt", t.startedAt ?: JSONObject.NULL); put("lastError", t.lastError)
                        put("fallbackUsed", t.fallbackUsed); put("fallbackReason", t.fallbackReason)
                        put("approvalId", t.approvalId ?: JSONObject.NULL); put("executionCount", t.executionCount)
                        put("actionPayloadJson", t.actionPayloadJson); put("actionPayloadHash", t.actionPayloadHash); put("requiredToolsCsv", t.requiredToolsCsv)
                        put("reviewerEmployeeId", t.reviewerEmployeeId ?: JSONObject.NULL)
                        put("requiresIndependentReview", t.requiresIndependentReview)
                        put("blockerReason", t.blockerReason)
                        put("escalationTargetId", t.escalationTargetId ?: JSONObject.NULL)
                    })
                }
            })
            put("taskDependencies", JSONArray().apply {
                deps.forEach { d ->
                    put(JSONObject().apply { put("taskId", d.taskId); put("dependsOnTaskId", d.dependsOnTaskId) })
                }
            })
            put("taskExecutions", JSONArray().apply {
                executions.forEach { ex ->
                    put(JSONObject().apply {
                        put("id", ex.id); put("taskId", ex.taskId); put("employeeId", ex.employeeId)
                        put("modelId", ex.modelId); put("status", ex.status)
                        put("inputPrompt", ex.inputPrompt); put("outputText", ex.outputText)
                        put("errorText", ex.errorText); put("durationMs", ex.durationMs)
                        put("tokenEstimate", ex.tokenEstimate); put("startedAt", ex.startedAt)
                        put("finishedAt", ex.finishedAt ?: JSONObject.NULL)
                        put("attemptNumber", ex.attemptNumber); put("executionOrigin", ex.executionOrigin)
                        put("providerId", ex.providerId); put("fallbackUsed", ex.fallbackUsed)
                        put("fallbackReason", ex.fallbackReason); put("idempotencyKey", ex.idempotencyKey)
                        put("validationStatus", ex.validationStatus); put("validationNotes", ex.validationNotes)
                        put("estimatedCostUsd", ex.estimatedCostUsd)
                    })
                }
            })
            put("conversations", JSONArray().apply {
                convs.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id); put("companyId", c.companyId); put("title", c.title)
                        put("conversationType", c.conversationType); put("participantIdsCsv", c.participantIdsCsv)
                        put("lastMessagePreview", c.lastMessagePreview); put("lastMessageAt", c.lastMessageAt)
                        put("isTemporary", c.isTemporary); put("purpose", c.purpose)
                        put("expiresAt", c.expiresAt ?: JSONObject.NULL)
                    })
                }
            })
            put("messages", JSONArray().apply {
                msgs.forEach { m ->
                    put(JSONObject().apply {
                        put("id", m.id); put("conversationId", m.conversationId); put("senderId", m.senderId)
                        put("senderName", m.senderName); put("recipientId", m.recipientId)
                        put("messageType", m.messageType); put("body", m.body); put("timestamp", m.timestamp)
                        put("relatedTaskId", m.relatedTaskId ?: JSONObject.NULL)
                        put("relatedProjectId", m.relatedProjectId ?: JSONObject.NULL)
                        put("attachmentDeliverableId", m.attachmentDeliverableId ?: JSONObject.NULL)
                        put("senderRole", m.senderRole); put("threadType", m.threadType)
                        put("replyToMessageId", m.replyToMessageId ?: JSONObject.NULL)
                        put("editedAt", m.editedAt ?: JSONObject.NULL)
                        put("deletedAt", m.deletedAt ?: JSONObject.NULL)
                        put("isPinned", m.isPinned)
                        put("mentionedParticipantIdsCsv", m.mentionedParticipantIdsCsv)
                        put("priority", m.priority)
                        put("relatedDeliverableId", m.relatedDeliverableId ?: JSONObject.NULL)
                        put("discussionId", m.discussionId ?: JSONObject.NULL)
                    })
                }
            })
            put("conversationMembers", JSONArray().apply {
                conversationMembers.forEach { member ->
                    put(JSONObject().apply {
                        put("conversationId", member.conversationId)
                        put("participantId", member.participantId)
                        put("participantType", member.participantType)
                        put("memberRole", member.memberRole)
                        put("joinedAt", member.joinedAt)
                        put("lastReadAt", member.lastReadAt)
                        put("isMuted", member.isMuted)
                        put("isArchived", member.isArchived)
                        put("membershipStatus", member.membershipStatus)
                    })
                }
            })
            put("messageReactions", JSONArray().apply {
                messageReactions.forEach { reaction ->
                    put(JSONObject().apply {
                        put("messageId", reaction.messageId)
                        put("participantId", reaction.participantId)
                        put("reaction", reaction.reaction)
                        put("createdAt", reaction.createdAt)
                    })
                }
            })
            put("memory", JSONArray().apply {
                companyMem.forEach { mm ->
                    put(JSONObject().apply {
                        put("id", mm.id); put("companyId", mm.companyId); put("title", mm.title)
                        put("category", mm.category); put("content", mm.content)
                        put("accessLevel", mm.accessLevel); put("sourceRef", mm.sourceRef)
                        put("isArchived", mm.isArchived)
                        put("ownerEmployeeId", mm.ownerEmployeeId ?: JSONObject.NULL)
                        put("versionNumber", mm.versionNumber)
                        put("topicKey", mm.topicKey)
                        put("expiresAt", mm.expiresAt ?: JSONObject.NULL)
                        put("reviewDueAt", mm.reviewDueAt ?: JSONObject.NULL)
                    })
                }
            })
            put("departmentMemory", JSONArray().apply {
                deptMem.forEach { dm ->
                    put(JSONObject().apply {
                        put("id", dm.id); put("companyId", dm.companyId); put("departmentId", dm.departmentId)
                        put("title", dm.title); put("content", dm.content); put("sourceRef", dm.sourceRef)
                        put("updatedAt", dm.updatedAt)
                    })
                }
            })
            put("employeeMemory", JSONArray().apply {
                empMem.forEach { em ->
                    put(JSONObject().apply {
                        put("id", em.id); put("companyId", em.companyId); put("employeeId", em.employeeId)
                        put("keyTopic", em.keyTopic); put("content", em.content); put("importance", em.importance)
                        put("updatedAt", em.updatedAt)
                    })
                }
            })
            put("deliverables", JSONArray().apply {
                deliverables.forEach { dl ->
                    put(JSONObject().apply {
                        put("id", dl.id); put("companyId", dl.companyId); put("title", dl.title)
                        put("format", dl.format); put("fileName", dl.fileName); put("filePath", dl.filePath)
                        put("sizeBytes", dl.sizeBytes); put("createdByEmployeeId", dl.createdByEmployeeId)
                        put("departmentId", dl.departmentId ?: JSONObject.NULL)
                        put("projectId", dl.projectId ?: JSONObject.NULL)
                        put("taskId", dl.taskId ?: JSONObject.NULL)
                        put("summary", dl.summary); put("sha256", dl.sha256); put("createdAt", dl.createdAt)
                        put("executionOrigin", dl.executionOrigin); put("validationStatus", dl.validationStatus)
                        put("validationNotes", dl.validationNotes); put("currentVersion", dl.currentVersion)
                        if (dl.format == "ATTACHMENT") {
                            val manager = fileManager ?: error("Attachment-aware backup requires the private file manager.")
                            val mime = dl.validationNotes.substringAfter("MIME:", "application/octet-stream").substringBefore(";")
                            val attachmentBytes = manager.readStoredBytesForBackup(dl.id, company.id)
                            attachmentBytesTotal += attachmentBytes.size
                            require(attachmentBytesTotal <= MAX_BACKUP_ATTACHMENT_BYTES) {
                                "Attachments in one backup are limited to 64 MB total."
                            }
                            put("attachmentMimeType", mime)
                            put("attachmentBytesBase64", Base64.encodeToString(attachmentBytes, Base64.NO_WRAP))
                        }
                    })
                }
            })
            put("deliverableVersions", JSONArray().apply {
                deliverableVersions.forEach { v ->
                    put(JSONObject().apply {
                        put("id", v.id); put("deliverableId", v.deliverableId); put("versionNumber", v.versionNumber)
                        put("format", v.format); put("fileName", v.fileName); put("filePath", v.filePath)
                        put("sizeBytes", v.sizeBytes); put("sha256", v.sha256)
                        put("executionOrigin", v.executionOrigin); put("validationStatus", v.validationStatus)
                        put("validationNotes", v.validationNotes); put("createdByEmployeeId", v.createdByEmployeeId)
                        put("createdAt", v.createdAt)
                    })
                }
            })
            put("ceoPlans", JSONArray().apply {
                ceoPlans.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id); put("companyId", p.companyId); put("conversationId", p.conversationId)
                        put("projectId", p.projectId ?: JSONObject.NULL)
                        put("ownerRequest", p.ownerRequest); put("status", p.status)
                        put("summary", p.summary); put("reasoningSummary", p.reasoningSummary)
                        put("clarificationQuestionsJson", p.clarificationQuestionsJson)
                        put("extractedObjective", p.extractedObjective); put("extractedConstraints", p.extractedConstraints)
                        put("extractedDeadline", p.extractedDeadline); put("executionOrigin", p.executionOrigin)
                        put("providerId", p.providerId); put("modelId", p.modelId)
                        put("fallbackUsed", p.fallbackUsed); put("fallbackReason", p.fallbackReason)
                        put("createdAt", p.createdAt); put("updatedAt", p.updatedAt)
                    })
                }
            })
            put("ceoPlanSteps", JSONArray().apply {
                ceoPlanSteps.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id); put("planId", s.planId); put("stepOrder", s.stepOrder)
                        put("title", s.title); put("objective", s.objective)
                        put("departmentId", s.departmentId); put("assigneeId", s.assigneeId)
                        put("dependsOnStepIdsCsv", s.dependsOnStepIdsCsv); put("expectedFormat", s.expectedFormat)
                        put("requiredToolsCsv", s.requiredToolsCsv); put("requiresApproval", s.requiresApproval)
                        put("approvalActionType", s.approvalActionType ?: JSONObject.NULL)
                        put("taskId", s.taskId ?: JSONObject.NULL); put("status", s.status)
                        put("createdAt", s.createdAt)
                    })
                }
            })
            put("agentPerformanceRecords", JSONArray().apply {
                perfRecords.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id); put("companyId", r.companyId); put("employeeId", r.employeeId)
                        put("taskId", r.taskId); put("executionOrigin", r.executionOrigin)
                        put("outcome", r.outcome); put("qualityScore", r.qualityScore)
                        put("validationPassed", r.validationPassed); put("durationMs", r.durationMs)
                        put("tokenCount", r.tokenCount); put("estimatedCostUsd", r.estimatedCostUsd)
                        put("notes", r.notes); put("recordedAt", r.recordedAt)
                    })
                }
            })
            put("approvals", JSONArray().apply {
                approvals.forEach { a ->
                    put(JSONObject().apply {
                        put("id", a.id); put("companyId", a.companyId)
                        put("requestedByEmployeeId", a.requestedByEmployeeId)
                        put("actionType", a.actionType); put("title", a.title)
                        put("justification", a.justification); put("riskLevel", a.riskLevel)
                        put("relatedTaskId", a.relatedTaskId ?: JSONObject.NULL)
                        put("status", a.status); put("ownerDecisionNote", a.ownerDecisionNote)
                        put("requestedAt", a.requestedAt); put("decidedAt", a.decidedAt ?: JSONObject.NULL)
                        put("actionPayloadJson", a.actionPayloadJson); put("actionPayloadHash", a.actionPayloadHash)
                        put("requestVersion", a.requestVersion); put("expiresAt", a.expiresAt ?: JSONObject.NULL)
                        put("revokedAt", a.revokedAt ?: JSONObject.NULL); put("executedAt", a.executedAt ?: JSONObject.NULL)
                        put("executionStatus", a.executionStatus)
                    })
                }
            })
            put("auditLogs", JSONArray().apply {
                audits.forEach { al ->
                    put(JSONObject().apply {
                        put("id", al.id); put("companyId", al.companyId); put("actorId", al.actorId)
                        put("actorName", al.actorName); put("action", al.action)
                        put("targetType", al.targetType); put("targetId", al.targetId)
                        put("details", al.details); put("severity", al.severity); put("timestamp", al.timestamp)
                    })
                }
            })
            put("collaborationTeams", JSONArray().apply {
                m9Teams.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id); put("companyId", t.companyId); put("name", t.name)
                        put("purpose", t.purpose); put("projectId", t.projectId ?: JSONObject.NULL)
                        put("leadEmployeeId", t.leadEmployeeId ?: JSONObject.NULL)
                        put("status", t.status); put("isTemporary", t.isTemporary)
                        put("createdByEmployeeId", t.createdByEmployeeId)
                        put("createdAt", t.createdAt); put("dissolvedAt", t.dissolvedAt ?: JSONObject.NULL)
                    })
                }
            })
            put("collaborationTeamMembers", JSONArray().apply {
                m9TeamMembers.forEach { m ->
                    put(JSONObject().apply {
                        put("teamId", m.teamId); put("employeeId", m.employeeId)
                        put("teamRole", m.teamRole); put("departmentId", m.departmentId)
                        put("joinedAt", m.joinedAt)
                    })
                }
            })
            put("delegationPolicies", JSONArray().apply {
                m9Policies.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id); put("companyId", p.companyId)
                        put("departmentId", p.departmentId ?: JSONObject.NULL)
                        put("fromSeniority", p.fromSeniority)
                        put("canDelegateCrossDepartment", p.canDelegateCrossDepartment)
                        put("maxActiveTasksPerAssignee", p.maxActiveTasksPerAssignee)
                        put("requireIndependentReview", p.requireIndependentReview)
                        put("allowTemporaryTeams", p.allowTemporaryTeams)
                        put("updatedAt", p.updatedAt)
                    })
                }
            })
            put("discussions", JSONArray().apply {
                m9Discussions.forEach { d ->
                    put(JSONObject().apply {
                        put("id", d.id); put("companyId", d.companyId); put("title", d.title)
                        put("objective", d.objective); put("conversationId", d.conversationId ?: JSONObject.NULL)
                        put("teamId", d.teamId ?: JSONObject.NULL); put("projectId", d.projectId ?: JSONObject.NULL)
                        put("taskId", d.taskId ?: JSONObject.NULL); put("initiatorEmployeeId", d.initiatorEmployeeId)
                        put("escalationTargetId", d.escalationTargetId ?: JSONObject.NULL)
                        put("status", d.status); put("currentRound", d.currentRound); put("maxRounds", d.maxRounds)
                        put("maxTokenBudget", d.maxTokenBudget); put("tokensUsed", d.tokensUsed)
                        put("timeoutMs", d.timeoutMs); put("maxRetries", d.maxRetries)
                        put("consensusThreshold", d.consensusThreshold.toDouble())
                        put("consensusSummary", d.consensusSummary); put("minorityOpinionsJson", d.minorityOpinionsJson)
                        put("finalDecision", d.finalDecision); put("startedAt", d.startedAt)
                        put("updatedAt", d.updatedAt); put("closedAt", d.closedAt ?: JSONObject.NULL)
                    })
                }
            })
            put("discussionParticipants", JSONArray().apply {
                m9DiscParticipants.forEach { p ->
                    put(JSONObject().apply {
                        put("discussionId", p.discussionId); put("employeeId", p.employeeId)
                        put("departmentId", p.departmentId); put("roleInDiscussion", p.roleInDiscussion)
                        put("stance", p.stance); put("joinedAt", p.joinedAt)
                    })
                }
            })
            put("discussionContributions", JSONArray().apply {
                m9DiscContributions.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id); put("discussionId", c.discussionId); put("roundNumber", c.roundNumber)
                        put("employeeId", c.employeeId); put("departmentId", c.departmentId)
                        put("contributionType", c.contributionType); put("stance", c.stance)
                        put("content", c.content); put("evidenceRef", c.evidenceRef)
                        put("tokenEstimate", c.tokenEstimate); put("executionOrigin", c.executionOrigin)
                        put("providerId", c.providerId); put("modelId", c.modelId); put("createdAt", c.createdAt)
                    })
                }
            })
            put("knowledgeVersions", JSONArray().apply {
                m9KnowledgeVersions.forEach { kv ->
                    put(JSONObject().apply {
                        put("id", kv.id); put("memoryId", kv.memoryId); put("versionNumber", kv.versionNumber)
                        put("title", kv.title); put("content", kv.content)
                        put("editedByEmployeeId", kv.editedByEmployeeId); put("changeNote", kv.changeNote)
                        put("createdAt", kv.createdAt)
                    })
                }
            })
            put("departmentModelPolicies", JSONArray().apply {
                m9DeptModelPolicies.forEach { mp ->
                    put(JSONObject().apply {
                        put("departmentId", mp.departmentId); put("companyId", mp.companyId)
                        put("preferredProviderId", mp.preferredProviderId)
                        put("preferredModelId", mp.preferredModelId)
                        put("allowRemoteLlm", mp.allowRemoteLlm)
                        put("allowDeterministicFallback", mp.allowDeterministicFallback)
                        put("monthlyBudgetUsd", mp.monthlyBudgetUsd); put("updatedAt", mp.updatedAt)
                    })
                }
            })
            put("collaborationLimits", JSONArray().apply {
                m9Limits.forEach { lim ->
                    put(JSONObject().apply {
                        put("companyId", lim.companyId); put("maxDiscussionRounds", lim.maxDiscussionRounds)
                        put("maxDiscussionTokens", lim.maxDiscussionTokens)
                        put("discussionTimeoutMs", lim.discussionTimeoutMs)
                        put("maxDiscussionRetries", lim.maxDiscussionRetries)
                        put("maxConcurrentAgents", lim.maxConcurrentAgents)
                        put("consensusThreshold", lim.consensusThreshold.toDouble())
                        put("maxDiscussionQueueSize", lim.maxDiscussionQueueSize)
                        put("updatedAt", lim.updatedAt)
                    })
                }
            })
            put("workflows", JSONArray().apply {
                m10Workflows.forEach { w ->
                    put(JSONObject().apply {
                        put("id", w.id); put("companyId", w.companyId)
                        put("projectId", w.projectId ?: JSONObject.NULL)
                        put("templateId", w.templateId ?: JSONObject.NULL)
                        put("title", w.title); put("objective", w.objective)
                        put("ownerActorId", w.ownerActorId)
                        put("leadEmployeeId", w.leadEmployeeId ?: JSONObject.NULL)
                        put("status", w.status); put("executionMode", w.executionMode)
                        put("priority", w.priority)
                        put("idempotencyKey", w.idempotencyKey ?: JSONObject.NULL)
                        put("maxRetries", w.maxRetries); put("retryCount", w.retryCount)
                        put("timeoutMs", w.timeoutMs); put("executionOrigin", w.executionOrigin)
                        put("failureReason", w.failureReason); put("createdAt", w.createdAt)
                        put("startedAt", w.startedAt ?: JSONObject.NULL)
                        put("updatedAt", w.updatedAt)
                        put("completedAt", w.completedAt ?: JSONObject.NULL)
                    })
                }
            })
            put("workflowSteps", JSONArray().apply {
                m10Steps.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id); put("workflowId", s.workflowId); put("stepKey", s.stepKey)
                        put("stepOrder", s.stepOrder); put("title", s.title); put("objective", s.objective)
                        put("departmentId", s.departmentId)
                        put("assigneeId", s.assigneeId ?: JSONObject.NULL)
                        put("reviewerId", s.reviewerId ?: JSONObject.NULL)
                        put("taskId", s.taskId ?: JSONObject.NULL)
                        put("deliverableId", s.deliverableId ?: JSONObject.NULL)
                        put("toolId", s.toolId); put("toolParamsJson", s.toolParamsJson)
                        put("dependsOnStepKeysCsv", s.dependsOnStepKeysCsv)
                        put("conditionExpression", s.conditionExpression)
                        put("parallelGroup", s.parallelGroup); put("isMandatory", s.isMandatory)
                        put("requiresApproval", s.requiresApproval)
                        put("approvalActionType", s.approvalActionType ?: JSONObject.NULL)
                        put("approvalId", s.approvalId ?: JSONObject.NULL)
                        put("riskLevel", s.riskLevel); put("expectedFormat", s.expectedFormat)
                        put("requiredPermissionsCsv", s.requiredPermissionsCsv)
                        put("status", s.status)
                        put("idempotencyKey", s.idempotencyKey ?: JSONObject.NULL)
                        put("retryCount", s.retryCount); put("maxRetries", s.maxRetries)
                        put("timeoutMs", s.timeoutMs); put("executionOrigin", s.executionOrigin)
                        put("outputSummary", s.outputSummary); put("lastError", s.lastError)
                        put("startedAt", s.startedAt ?: JSONObject.NULL)
                        put("finishedAt", s.finishedAt ?: JSONObject.NULL)
                        put("updatedAt", s.updatedAt)
                    })
                }
            })
            put("toolExecutions", JSONArray().apply {
                m10ToolExecutions.forEach { t ->
                    put(JSONObject().apply {
                        put("id", t.id); put("companyId", t.companyId)
                        put("workflowId", t.workflowId ?: JSONObject.NULL)
                        put("stepId", t.stepId ?: JSONObject.NULL)
                        put("taskId", t.taskId ?: JSONObject.NULL)
                        put("toolId", t.toolId); put("agentId", t.agentId)
                        put("riskLevel", t.riskLevel); put("executionMode", t.executionMode)
                        put("status", t.status); put("inputHash", t.inputHash)
                        put("inputPreview", t.inputPreview); put("outputSummary", t.outputSummary)
                        put("errorMessage", t.errorMessage)
                        put("approvalId", t.approvalId ?: JSONObject.NULL)
                        put("durationMs", t.durationMs); put("retryAttempt", t.retryAttempt)
                        put("executedAt", t.executedAt)
                    })
                }
            })
            put("approvalPolicies", JSONArray().apply {
                m10ApprovalPolicies.forEach { p ->
                    put(JSONObject().apply {
                        put("id", p.id); put("companyId", p.companyId)
                        put("actionCategory", p.actionCategory); put("riskLevel", p.riskLevel)
                        put("requiresOwnerApproval", p.requiresOwnerApproval)
                        put("allowedRolesCsv", p.allowedRolesCsv)
                        put("expirationMinutes", p.expirationMinutes)
                        put("description", p.description); put("updatedAt", p.updatedAt)
                    })
                }
            })
            put("workflowTemplates", JSONArray().apply {
                m10Templates.forEach { tpl ->
                    put(JSONObject().apply {
                        put("id", tpl.id); put("companyId", tpl.companyId)
                        put("name", tpl.name); put("category", tpl.category)
                        put("description", tpl.description); put("stepsSpecJson", tpl.stepsSpecJson)
                        put("isBuiltIn", tpl.isBuiltIn); put("versionNumber", tpl.versionNumber)
                        put("updatedAt", tpl.updatedAt)
                    })
                }
            })
            put("deliverableReviews", JSONArray().apply {
                m10DeliverableReviews.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id); put("companyId", r.companyId)
                        put("deliverableId", r.deliverableId)
                        put("deliverableVersion", r.deliverableVersion)
                        put("workflowId", r.workflowId ?: JSONObject.NULL)
                        put("stepId", r.stepId ?: JSONObject.NULL)
                        put("authorId", r.authorId); put("reviewerId", r.reviewerId)
                        put("verdict", r.verdict); put("checksJson", r.checksJson)
                        put("feedback", r.feedback); put("minorityOpinionsJson", r.minorityOpinionsJson)
                        put("createdAt", r.createdAt)
                    })
                }
            })
            put("learningRecords", JSONArray().apply {
                m10LearningRecords.forEach { lr ->
                    put(JSONObject().apply {
                        put("id", lr.id); put("companyId", lr.companyId)
                        put("workflowId", lr.workflowId ?: JSONObject.NULL)
                        put("departmentId", lr.departmentId ?: JSONObject.NULL)
                        put("title", lr.title); put("category", lr.category)
                        put("content", lr.content); put("ownerEmployeeId", lr.ownerEmployeeId)
                        put("sourceRef", lr.sourceRef); put("accessLevel", lr.accessLevel)
                        put("reviewStatus", lr.reviewStatus)
                        put("approvedById", lr.approvedById ?: JSONObject.NULL)
                        put("promotedMemoryId", lr.promotedMemoryId ?: JSONObject.NULL)
                        put("versionNumber", lr.versionNumber)
                        put("expiresAt", lr.expiresAt ?: JSONObject.NULL)
                        put("createdAt", lr.createdAt); put("updatedAt", lr.updatedAt)
                    })
                }
            })
        }

        val plainBytes = root.toString().toByteArray(Charsets.UTF_8)
        val sha = sha256Hex(plainBytes)

        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val key = deriveKey(password, salt)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(plainBytes)

        val out = ByteArrayOutputStream().apply {
            write(MAGIC); write(salt); write(iv); write(encrypted)
        }.toByteArray()

        val meta = BackupMetadataEntity(
            id = UUID.randomUUID().toString(),
            companyId = company.id,
            fileName = "sardena_backup_${System.currentTimeMillis()}.sardena",
            sizeBytes = out.size.toLong(),
            departmentCount = depts.size,
            employeeCount = emps.size,
            projectCount = projects.size,
            taskCount = tasks.size,
            messageCount = msgs.size,
            deliverableCount = deliverables.size,
            checksumSha256 = sha
        )
        db.governanceDao().insertBackupMeta(meta)
        out to meta
    }

    fun inspectAndDecrypt(archiveBytes: ByteArray, password: String): RestoreResult {
        if (archiveBytes.size.toLong() > MAX_BACKUP_ARCHIVE_BYTES) {
            return RestoreResult.Error("Backup archive exceeds the 128 MB safety limit.")
        }
        if (archiveBytes.size < MAGIC.size + SALT_LEN + IV_LEN + 16) {
            return RestoreResult.Error("Backup archive is corrupted or truncated.")
        }
        if (!archiveBytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            return RestoreResult.Error("Unrecognized archive format. Expected a Sardena OPS .sardena backup.")
        }
        return try {
            val salt = archiveBytes.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
            val iv = archiveBytes.copyOfRange(MAGIC.size + SALT_LEN, MAGIC.size + SALT_LEN + IV_LEN)
            val ct = archiveBytes.copyOfRange(MAGIC.size + SALT_LEN + IV_LEN, archiveBytes.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            val json = JSONObject(String(plain, Charsets.UTF_8))
            var inspectedAttachmentBytes = 0L
            var inspectedAttachmentBase64Chars = 0L
            json.optJSONArray("deliverables")?.let { attachments ->
                for (index in 0 until attachments.length()) {
                    val item = attachments.getJSONObject(index)
                    if (item.optString("format") == "ATTACHMENT") {
                        val manager = fileManager ?: error("Attachment-aware backup inspection requires the private file manager.")
                        val encoded = item.getString("attachmentBytesBase64")
                        val maxEncodedAttachmentChars = ((managerMaxAttachmentBytes() + 2L) / 3L) * 4L
                        require(encoded.length.toLong() <= maxEncodedAttachmentChars) {
                            "An attachment exceeds the 20 MB encoded-size limit."
                        }
                        inspectedAttachmentBase64Chars += encoded.length
                        val maxTotalEncodedChars = ((MAX_BACKUP_ATTACHMENT_BYTES + 2L) / 3L) * 4L
                        require(inspectedAttachmentBase64Chars <= maxTotalEncodedChars) {
                            "Backup attachment data exceeds the encoded-size safety limit."
                        }
                        val bytes = Base64.decode(encoded, Base64.DEFAULT)
                        inspectedAttachmentBytes += bytes.size
                        require(inspectedAttachmentBytes <= MAX_BACKUP_ATTACHMENT_BYTES) {
                            "Backup attachments exceed the 64 MB total limit."
                        }
                        val mime = item.optString("attachmentMimeType", "application/octet-stream")
                        manager.validateConversationAttachmentPayload(mime, bytes)
                        require(sha256Hex(bytes) == item.optString("sha256")) {
                            "Attachment checksum mismatch in backup."
                        }
                    }
                }
            }
            val preview = BackupPreview(
                schemaVersion = json.optInt("schemaVersion", 1),
                companyName = json.getJSONObject("company").optString("name", "Sardena Company"),
                createdAt = json.optLong("exportedAt", 0L),
                departmentCount = json.optJSONArray("departments")?.length() ?: 0,
                employeeCount = json.optJSONArray("employees")?.length() ?: 0,
                projectCount = json.optJSONArray("projects")?.length() ?: 0,
                taskCount = json.optJSONArray("tasks")?.length() ?: 0,
                executionCount = json.optJSONArray("taskExecutions")?.length() ?: 0,
                approvalCount = json.optJSONArray("approvals")?.length() ?: 0,
                messageCount = json.optJSONArray("messages")?.length() ?: 0,
                deliverableCount = json.optJSONArray("deliverables")?.length() ?: 0,
                memoryCount = json.optJSONArray("memory")?.length() ?: 0,
                auditCount = json.optJSONArray("auditLogs")?.length() ?: 0,
                ceoPlanCount = json.optJSONArray("ceoPlans")?.length() ?: 0,
                deliverableVersionCount = json.optJSONArray("deliverableVersions")?.length() ?: 0,
                performanceRecordCount = json.optJSONArray("agentPerformanceRecords")?.length() ?: 0,
                checksumSha256 = sha256Hex(plain),
                rawJson = json
            )
            RestoreResult.Success(preview)
        } catch (_: AEADBadTagException) {
            RestoreResult.Error("Wrong backup password or tampered archive.")
        } catch (e: Exception) {
            RestoreResult.Error("Failed to read backup: ${e.message ?: "unknown error"}")
        }
    }

    suspend fun applyRestore(preview: BackupPreview, actorName: String) {
        val restoredAttachmentPaths = mutableListOf<String>()
        try {
            db.withTransaction {
        val json = preview.rawJson
        val cObj = json.getJSONObject("company")
        val companyId = cObj.getString("id")
        db.companyDao().upsertCompany(
            CompanyEntity(
                id = companyId,
                name = cObj.getString("name"),
                tagline = cObj.optString("tagline"),
                industry = cObj.optString("industry"),
                headquarters = cObj.optString("headquarters"),
                maxConcurrency = cObj.optInt("maxConcurrency", 2),
                dailyExecutionBudget = cObj.optInt("dailyExecutionBudget", 100)
            )
        )

        db.departmentDao().clearAll()
        json.optJSONArray("departments")?.let { arr ->
            db.departmentDao().upsertAll((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DepartmentEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    name = o.getString("name"),
                    code = o.optString("code", "DEPT"),
                    description = o.optString("description"),
                    objectives = o.optString("objectives"),
                    directorEmployeeId = if (o.isNull("directorEmployeeId")) null else o.optString("directorEmployeeId"),
                    annualBudget = o.optDouble("annualBudget", 0.0),
                    spentBudget = o.optDouble("spentBudget", 0.0),
                    accentHex = o.optString("accentHex", "#8B6CFF"),
                    floorZone = o.optString("floorZone", "OPEN_PLAN"),
                    isPaused = o.optBoolean("isPaused", false),
                    permissionsCsv = o.optString("permissionsCsv", "READ_DEPT")
                )
            })
        }

        db.employeeDao().clearAll()
        json.optJSONArray("employees")?.let { arr ->
            db.employeeDao().upsertAll((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                EmployeeEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    name = o.getString("name"),
                    jobTitle = o.optString("jobTitle"),
                    departmentId = o.optString("departmentId"),
                    seniority = o.optString("seniority", "SPECIALIST"),
                    managerId = if (o.isNull("managerId")) null else o.optString("managerId"),
                    avatarColorHex = o.optString("avatarColorHex", "#8B6CFF"),
                    avatarInitials = o.optString("avatarInitials", "AI"),
                    accessory = o.optString("accessory", "NONE"),
                    jobDescription = o.optString("jobDescription"),
                    personalityProfile = o.optString("personalityProfile"),
                    systemInstructions = o.optString("systemInstructions"),
                    skillsCsv = o.optString("skillsCsv"),
                    knowledgeScope = o.optString("knowledgeScope", "DEPARTMENT"),
                    toolsCsv = o.optString("toolsCsv"),
                    permissionsCsv = o.optString("permissionsCsv", "STANDARD"),
                    modelId = o.optString("modelId", "local-deterministic-v1"),
                    modelProfile = o.optString("modelProfile", "GENERAL"),
                    status = o.optString("status", "ACTIVE"),
                    currentZone = o.optString("currentZone", "OPEN_PLAN"),
                    currentActivity = o.optString("currentActivity", "Restored"),
                    tasksCompleted = o.optInt("tasksCompleted", 0),
                    tasksFailed = o.optInt("tasksFailed", 0)
                )
            })
        }

        db.projectDao().clearAll()
        json.optJSONArray("projects")?.let { arr ->
            db.projectDao().upsertAll((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ProjectEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.getString("title"),
                    objective = o.optString("objective"),
                    leadDepartmentId = if (o.isNull("leadDepartmentId")) null else o.optString("leadDepartmentId"),
                    ownerEmployeeId = if (o.isNull("ownerEmployeeId")) null else o.optString("ownerEmployeeId"),
                    status = o.optString("status", "PLANNING"),
                    priority = o.optString("priority", "MEDIUM"),
                    progressPercent = o.optInt("progressPercent", 0),
                    milestonesCsv = o.optString("milestonesCsv"),
                    budgetAllocated = o.optDouble("budgetAllocated", 0.0)
                )
            })
        }

        // Tasks (maps v1 legacy statuses cleanly into M2 TaskStatus!)
        db.taskDao().clearAll()
        json.optJSONArray("tasks")?.let { arr ->
            db.taskDao().upsertAll((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val normalizedStatus = TaskStatus.fromLegacy(o.optString("status", "QUEUED")).name
                TaskEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    projectId = if (o.isNull("projectId")) null else o.optString("projectId"),
                    departmentId = o.optString("departmentId"),
                    title = o.getString("title"),
                    description = o.optString("description"),
                    creatorId = o.optString("creatorId"),
                    assigneeId = o.optString("assigneeId"),
                    priority = o.optString("priority", "MEDIUM"),
                    status = normalizedStatus,
                    requiresApproval = o.optBoolean("requiresApproval", false),
                    approvalActionType = if (o.isNull("approvalActionType")) null else o.optString("approvalActionType"),
                    resultSummary = o.optString("resultSummary"),
                    retryCount = o.optInt("retryCount", 0),
                    maxRetries = o.optInt("maxRetries", 2),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                    completedAt = if (o.isNull("completedAt")) null else o.optLong("completedAt"),
                    idempotencyKey = if (o.isNull("idempotencyKey")) null else o.optString("idempotencyKey").takeIf { it.isNotBlank() },
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    outputVersion = o.optInt("outputVersion", 1),
                    startedAt = if (o.isNull("startedAt")) null else o.optLong("startedAt"),
                    lastError = o.optString("lastError"),
                    fallbackUsed = o.optBoolean("fallbackUsed", false),
                    fallbackReason = o.optString("fallbackReason"),
                    approvalId = if (o.isNull("approvalId")) null else o.optString("approvalId"),
                    executionCount = o.optInt("executionCount", 0),
                    actionPayloadJson = o.optString("actionPayloadJson"),
                    actionPayloadHash = o.optString("actionPayloadHash"),
                    requiredToolsCsv = o.optString("requiredToolsCsv", ""),
                    reviewerEmployeeId = if (o.isNull("reviewerEmployeeId")) null else o.optString("reviewerEmployeeId").takeIf { it.isNotBlank() },
                    requiresIndependentReview = o.optBoolean("requiresIndependentReview", false),
                    blockerReason = o.optString("blockerReason", ""),
                    escalationTargetId = if (o.isNull("escalationTargetId")) null else o.optString("escalationTargetId").takeIf { it.isNotBlank() }
                )
            })
        }

        // Task dependencies (optional in v1)
        json.optJSONArray("taskDependencies")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                db.taskDao().upsertDependency(TaskDependencyEntity(o.getString("taskId"), o.getString("dependsOnTaskId")))
            }
        }

        // Execution history (optional in v1)
        db.taskDao().clearExecutions()
        json.optJSONArray("taskExecutions")?.let { arr ->
            db.taskDao().upsertExecutions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                TaskExecutionEntity(
                    id = o.getString("id"),
                    taskId = o.getString("taskId"),
                    employeeId = o.getString("employeeId"),
                    modelId = o.optString("modelId"),
                    status = o.optString("status", "SUCCEEDED"),
                    inputPrompt = o.optString("inputPrompt"),
                    outputText = o.optString("outputText"),
                    errorText = o.optString("errorText"),
                    durationMs = o.optLong("durationMs", 0L),
                    tokenEstimate = o.optInt("tokenEstimate", 0),
                    startedAt = o.optLong("startedAt", 0L),
                    finishedAt = if (o.isNull("finishedAt")) null else o.optLong("finishedAt"),
                    attemptNumber = o.optInt("attemptNumber", 1),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    providerId = o.optString("providerId"),
                    fallbackUsed = o.optBoolean("fallbackUsed", false),
                    fallbackReason = o.optString("fallbackReason"),
                    idempotencyKey = o.optString("idempotencyKey"),
                    validationStatus = o.optString("validationStatus", "PENDING"),
                    validationNotes = o.optString("validationNotes"),
                    estimatedCostUsd = o.optDouble("estimatedCostUsd", 0.0)
                )
            })
        }

        // Approvals (backward compatible with v1)
        db.governanceDao().clearApprovals()
        json.optJSONArray("approvals")?.let { arr ->
            db.governanceDao().upsertApprovals((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ApprovalEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    requestedByEmployeeId = o.optString("requestedByEmployeeId"),
                    actionType = o.optString("actionType"),
                    title = o.optString("title"),
                    justification = o.optString("justification"),
                    riskLevel = o.optString("riskLevel", "HIGH"),
                    relatedTaskId = if (o.isNull("relatedTaskId")) null else o.optString("relatedTaskId"),
                    status = o.optString("status", "PENDING"),
                    ownerDecisionNote = o.optString("ownerDecisionNote"),
                    requestedAt = o.optLong("requestedAt", System.currentTimeMillis()),
                    decidedAt = if (o.isNull("decidedAt")) null else o.optLong("decidedAt"),
                    actionPayloadJson = o.optString("actionPayloadJson", "{}"),
                    actionPayloadHash = o.optString("actionPayloadHash"),
                    requestVersion = o.optInt("requestVersion", 1),
                    expiresAt = if (o.isNull("expiresAt")) null else o.optLong("expiresAt"),
                    revokedAt = if (o.isNull("revokedAt")) null else o.optLong("revokedAt"),
                    executedAt = if (o.isNull("executedAt")) null else o.optLong("executedAt"),
                    executionStatus = o.optString("executionStatus", "NONE")
                )
            })
        }

        db.communicationDao().clearConversations()
        db.communicationDao().clearMessages()
        json.optJSONArray("conversations")?.let { arr ->
            db.communicationDao().upsertConversations((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ConversationEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.getString("title"),
                    conversationType = o.optString("conversationType", "TEXT"),
                    participantIdsCsv = o.optString("participantIdsCsv"),
                    lastMessagePreview = o.optString("lastMessagePreview"),
                    lastMessageAt = o.optLong("lastMessageAt", System.currentTimeMillis()),
                    isTemporary = o.optBoolean("isTemporary", false),
                    purpose = o.optString("purpose", ""),
                    expiresAt = if (o.isNull("expiresAt")) null else o.optLong("expiresAt")
                )
            })
        }
        json.optJSONArray("messages")?.let { arr ->
            db.communicationDao().insertMessages((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MessageEntity(
                    id = o.getString("id"),
                    conversationId = o.getString("conversationId"),
                    senderId = o.getString("senderId"),
                    senderName = o.getString("senderName"),
                    recipientId = o.getString("recipientId"),
                    messageType = o.optString("messageType", "TEXT"),
                    body = o.optString("body"),
                    relatedTaskId = if (o.isNull("relatedTaskId")) null else o.optString("relatedTaskId"),
                    relatedProjectId = if (o.isNull("relatedProjectId")) null else o.optString("relatedProjectId"),
                    attachmentDeliverableId = if (o.isNull("attachmentDeliverableId")) null else o.optString("attachmentDeliverableId"),
                    timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                    senderRole = o.optString("senderRole"),
                    threadType = o.optString("threadType", "CHAT"),
                    replyToMessageId = if (o.isNull("replyToMessageId")) null else o.optString("replyToMessageId"),
                    editedAt = if (o.isNull("editedAt")) null else o.optLong("editedAt"),
                    deletedAt = if (o.isNull("deletedAt")) null else o.optLong("deletedAt"),
                    isPinned = o.optBoolean("isPinned", false),
                    mentionedParticipantIdsCsv = o.optString("mentionedParticipantIdsCsv"),
                    priority = o.optString("priority", "NORMAL"),
                    relatedDeliverableId = if (o.isNull("relatedDeliverableId")) null else o.optString("relatedDeliverableId").takeIf { it.isNotBlank() },
                    discussionId = if (o.isNull("discussionId")) null else o.optString("discussionId").takeIf { it.isNotBlank() }
                )
            })
        }

        // M5 communication metadata is optional in v1-v4 archives.
        db.communicationDao().clearConversationMembers()
        json.optJSONArray("conversationMembers")?.let { arr ->
            db.communicationDao().upsertAllConversationMembers((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ConversationMemberEntity(
                    conversationId = o.getString("conversationId"),
                    participantId = o.getString("participantId"),
                    participantType = o.optString("participantType", "EMPLOYEE"),
                    memberRole = o.optString("memberRole", "MEMBER"),
                    joinedAt = o.optLong("joinedAt", System.currentTimeMillis()),
                    lastReadAt = o.optLong("lastReadAt", 0L),
                    isMuted = o.optBoolean("isMuted", false),
                    isArchived = o.optBoolean("isArchived", false),
                    membershipStatus = o.optString("membershipStatus", "ACTIVE")
                )
            })
        }
        db.communicationDao().clearReactions()
        json.optJSONArray("messageReactions")?.let { arr ->
            db.communicationDao().upsertReactions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MessageReactionEntity(
                    messageId = o.getString("messageId"),
                    participantId = o.getString("participantId"),
                    reaction = o.getString("reaction"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }

        if (json.optJSONArray("conversationMembers") == null) {
            // Legacy v1-v4 archives only carried participantIdsCsv.
            val allEmployees = db.employeeDao().getAll()
            val legacyMembers = db.communicationDao().getConversations().flatMap { conversation ->
                val tokens = conversation.participantIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                val participantIds = if ("ALL" in tokens) {
                    listOf(CompanySeeder.OWNER_ID) + allEmployees
                        .filter { it.companyId == conversation.companyId && it.status == "ACTIVE" }
                        .map { it.id }
                } else tokens
                participantIds.distinct().map { participantId ->
                    ConversationMemberEntity(
                        conversationId = conversation.id,
                        participantId = participantId,
                        participantType = if (participantId == CompanySeeder.OWNER_ID) "OWNER" else "EMPLOYEE",
                        memberRole = if (participantId == CompanySeeder.OWNER_ID) "OWNER" else "MEMBER",
                        joinedAt = conversation.lastMessageAt,
                        lastReadAt = 0L
                    )
                }
            }
            db.communicationDao().upsertAllConversationMembers(legacyMembers)
        }

        db.knowledgeDao().clearCompanyMemory()
        json.optJSONArray("memory")?.let { arr ->
            db.knowledgeDao().upsertAllCompanyMemory((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CompanyMemoryEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.getString("title"),
                    category = o.optString("category", "NOTE"),
                    content = o.getString("content"),
                    accessLevel = o.optString("accessLevel", "COMPANY"),
                    sourceRef = o.optString("sourceRef"),
                    isArchived = o.optBoolean("isArchived", false),
                    ownerEmployeeId = if (o.isNull("ownerEmployeeId")) null else o.optString("ownerEmployeeId").takeIf { it.isNotBlank() },
                    versionNumber = o.optInt("versionNumber", 1),
                    topicKey = o.optString("topicKey", ""),
                    expiresAt = if (o.isNull("expiresAt")) null else o.optLong("expiresAt"),
                    reviewDueAt = if (o.isNull("reviewDueAt")) null else o.optLong("reviewDueAt")
                )
            })
        }

        db.knowledgeDao().clearDepartmentMemory()
        json.optJSONArray("departmentMemory")?.let { arr ->
            db.knowledgeDao().upsertAllDepartmentMemory((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DepartmentMemoryEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    departmentId = o.getString("departmentId"),
                    title = o.getString("title"),
                    content = o.getString("content"),
                    sourceRef = o.optString("sourceRef"),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }

        db.knowledgeDao().clearEmployeeMemory()
        json.optJSONArray("employeeMemory")?.let { arr ->
            db.knowledgeDao().upsertAllEmployeeMemory((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                EmployeeMemoryEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    employeeId = o.getString("employeeId"),
                    keyTopic = o.getString("keyTopic"),
                    content = o.getString("content"),
                    importance = o.optInt("importance", 3),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }

        // Deliverables & versions (optional in v1/v2)
        var restoredAttachmentBytesTotal = 0L
        db.knowledgeDao().clearDeliverables()
        json.optJSONArray("deliverables")?.let { arr ->
            db.knowledgeDao().upsertDeliverables((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val format = o.optString("format", "MD")
                if (format == "ATTACHMENT") {
                    val manager = fileManager ?: error("Attachment restore requires the private file manager.")
                    val encodedAttachment = o.getString("attachmentBytesBase64")
                    val maxEncodedAttachmentChars = ((managerMaxAttachmentBytes() + 2L) / 3L) * 4L
                    require(encodedAttachment.length.toLong() <= maxEncodedAttachmentChars) {
                        "An attachment exceeds the 20 MB encoded-size limit."
                    }
                    val attachmentBytes = Base64.decode(encodedAttachment, Base64.DEFAULT)
                    require(attachmentBytes.size.toLong() <= managerMaxAttachmentBytes()) {
                        "An attachment exceeds the 20 MB decoded-size limit."
                    }
                    restoredAttachmentBytesTotal += attachmentBytes.size
                    require(restoredAttachmentBytesTotal <= MAX_BACKUP_ATTACHMENT_BYTES) {
                        "Restored attachments exceed the 64 MB backup limit."
                    }
                    manager.restoreConversationAttachment(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        fileName = o.optString("fileName", "attachment"),
                        mimeType = o.optString("attachmentMimeType", "application/octet-stream"),
                        bytes = attachmentBytes,
                        createdByEmployeeId = o.optString("createdByEmployeeId"),
                        companyId = o.optString("companyId", companyId),
                        createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                        expectedSha256 = o.optString("sha256")
                    ).also { restoredAttachmentPaths += it.filePath }
                } else DeliverableEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.getString("title"),
                    format = format,
                    fileName = o.optString("fileName"),
                    filePath = o.optString("filePath"),
                    sizeBytes = o.optLong("sizeBytes", 0L),
                    createdByEmployeeId = o.optString("createdByEmployeeId"),
                    departmentId = if (o.isNull("departmentId")) null else o.optString("departmentId"),
                    projectId = if (o.isNull("projectId")) null else o.optString("projectId"),
                    taskId = if (o.isNull("taskId")) null else o.optString("taskId"),
                    summary = o.optString("summary"),
                    sha256 = o.optString("sha256"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    validationStatus = o.optString("validationStatus", "PENDING"),
                    validationNotes = o.optString("validationNotes"),
                    currentVersion = o.optInt("currentVersion", 1)
                )
            })
        }

        db.ceoDao().clearVersions()
        json.optJSONArray("deliverableVersions")?.let { arr ->
            db.ceoDao().upsertVersions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DeliverableVersionEntity(
                    id = o.getString("id"),
                    deliverableId = o.getString("deliverableId"),
                    versionNumber = o.optInt("versionNumber", 1),
                    format = o.optString("format", "MD"),
                    fileName = o.optString("fileName"),
                    filePath = o.optString("filePath"),
                    sizeBytes = o.optLong("sizeBytes", 0L),
                    sha256 = o.optString("sha256"),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    validationStatus = o.optString("validationStatus", "PENDING"),
                    validationNotes = o.optString("validationNotes"),
                    createdByEmployeeId = o.optString("createdByEmployeeId"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }

        // CEO plans & steps (M3)
        db.ceoDao().clearSteps()
        db.ceoDao().clearPlans()
        json.optJSONArray("ceoPlans")?.let { arr ->
            db.ceoDao().upsertPlans((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CeoPlanEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    conversationId = o.optString("conversationId"),
                    projectId = if (o.isNull("projectId")) null else o.optString("projectId"),
                    ownerRequest = o.optString("ownerRequest"),
                    status = o.optString("status", "PROPOSED"),
                    summary = o.optString("summary"),
                    reasoningSummary = o.optString("reasoningSummary"),
                    clarificationQuestionsJson = o.optString("clarificationQuestionsJson", "[]"),
                    extractedObjective = o.optString("extractedObjective"),
                    extractedConstraints = o.optString("extractedConstraints"),
                    extractedDeadline = o.optString("extractedDeadline"),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    providerId = o.optString("providerId"),
                    modelId = o.optString("modelId"),
                    fallbackUsed = o.optBoolean("fallbackUsed", false),
                    fallbackReason = o.optString("fallbackReason"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        json.optJSONArray("ceoPlanSteps")?.let { arr ->
            db.ceoDao().upsertSteps((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CeoPlanStepEntity(
                    id = o.getString("id"),
                    planId = o.getString("planId"),
                    stepOrder = o.optInt("stepOrder", i),
                    title = o.optString("title"),
                    objective = o.optString("objective"),
                    departmentId = o.optString("departmentId"),
                    assigneeId = o.optString("assigneeId"),
                    dependsOnStepIdsCsv = o.optString("dependsOnStepIdsCsv"),
                    expectedFormat = o.optString("expectedFormat", "MD"),
                    requiredToolsCsv = o.optString("requiredToolsCsv"),
                    requiresApproval = o.optBoolean("requiresApproval", false),
                    approvalActionType = if (o.isNull("approvalActionType")) null else o.optString("approvalActionType"),
                    taskId = if (o.isNull("taskId")) null else o.optString("taskId"),
                    status = o.optString("status", "PENDING"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }

        db.ceoDao().clearPerformanceRecords()
        json.optJSONArray("agentPerformanceRecords")?.let { arr ->
            db.ceoDao().insertPerformanceRecords((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                AgentPerformanceRecordEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    employeeId = o.optString("employeeId"),
                    taskId = o.optString("taskId"),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    outcome = o.optString("outcome", "VERIFIED"),
                    qualityScore = o.optInt("qualityScore", 0),
                    validationPassed = o.optBoolean("validationPassed", false),
                    durationMs = o.optLong("durationMs", 0L),
                    tokenCount = o.optInt("tokenCount", 0),
                    estimatedCostUsd = o.optDouble("estimatedCostUsd", 0.0),
                    notes = o.optString("notes"),
                    recordedAt = o.optLong("recordedAt", System.currentTimeMillis())
                )
            })
        }

        // M9 tables (optional in v1-v6 archives)
        db.m9Dao().clearTeamMembers()
        db.m9Dao().clearTeams()
        json.optJSONArray("collaborationTeams")?.let { arr ->
            db.m9Dao().upsertTeams((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CollaborationTeamEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    name = o.optString("name"),
                    purpose = o.optString("purpose"),
                    projectId = if (o.isNull("projectId")) null else o.optString("projectId").takeIf { it.isNotBlank() },
                    leadEmployeeId = if (o.isNull("leadEmployeeId")) null else o.optString("leadEmployeeId").takeIf { it.isNotBlank() },
                    status = o.optString("status", "ACTIVE"),
                    isTemporary = o.optBoolean("isTemporary", true),
                    createdByEmployeeId = o.optString("createdByEmployeeId"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    dissolvedAt = if (o.isNull("dissolvedAt")) null else o.optLong("dissolvedAt")
                )
            })
        }
        json.optJSONArray("collaborationTeamMembers")?.let { arr ->
            db.m9Dao().upsertTeamMembers((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CollaborationTeamMemberEntity(
                    teamId = o.getString("teamId"),
                    employeeId = o.getString("employeeId"),
                    teamRole = o.optString("teamRole", "CONTRIBUTOR"),
                    departmentId = o.optString("departmentId"),
                    joinedAt = o.optLong("joinedAt", System.currentTimeMillis())
                )
            })
        }
        db.m9Dao().clearDelegationPolicies()
        json.optJSONArray("delegationPolicies")?.let { arr ->
            db.m9Dao().upsertDelegationPolicies((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DelegationPolicyEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    departmentId = if (o.isNull("departmentId")) null else o.optString("departmentId").takeIf { it.isNotBlank() },
                    fromSeniority = o.optString("fromSeniority", "MANAGER"),
                    canDelegateCrossDepartment = o.optBoolean("canDelegateCrossDepartment", false),
                    maxActiveTasksPerAssignee = o.optInt("maxActiveTasksPerAssignee", 5),
                    requireIndependentReview = o.optBoolean("requireIndependentReview", false),
                    allowTemporaryTeams = o.optBoolean("allowTemporaryTeams", true),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        db.m9Dao().clearContributions()
        db.m9Dao().clearDiscussionParticipants()
        db.m9Dao().clearDiscussions()
        json.optJSONArray("discussions")?.let { arr ->
            db.m9Dao().upsertDiscussions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DiscussionEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.optString("title"),
                    objective = o.optString("objective"),
                    conversationId = if (o.isNull("conversationId")) null else o.optString("conversationId").takeIf { it.isNotBlank() },
                    teamId = if (o.isNull("teamId")) null else o.optString("teamId").takeIf { it.isNotBlank() },
                    projectId = if (o.isNull("projectId")) null else o.optString("projectId").takeIf { it.isNotBlank() },
                    taskId = if (o.isNull("taskId")) null else o.optString("taskId").takeIf { it.isNotBlank() },
                    initiatorEmployeeId = o.optString("initiatorEmployeeId"),
                    escalationTargetId = if (o.isNull("escalationTargetId")) null else o.optString("escalationTargetId").takeIf { it.isNotBlank() },
                    status = o.optString("status", "OPEN"),
                    currentRound = o.optInt("currentRound", 0),
                    maxRounds = o.optInt("maxRounds", 3),
                    maxTokenBudget = o.optInt("maxTokenBudget", 4000),
                    tokensUsed = o.optInt("tokensUsed", 0),
                    timeoutMs = o.optLong("timeoutMs", 30_000L),
                    maxRetries = o.optInt("maxRetries", 1),
                    consensusThreshold = o.optDouble("consensusThreshold", 0.67).toFloat(),
                    consensusSummary = o.optString("consensusSummary"),
                    minorityOpinionsJson = o.optString("minorityOpinionsJson", "[]"),
                    finalDecision = o.optString("finalDecision"),
                    startedAt = o.optLong("startedAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                    closedAt = if (o.isNull("closedAt")) null else o.optLong("closedAt")
                )
            })
        }
        json.optJSONArray("discussionParticipants")?.let { arr ->
            db.m9Dao().upsertDiscussionParticipants((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DiscussionParticipantEntity(
                    discussionId = o.getString("discussionId"),
                    employeeId = o.getString("employeeId"),
                    departmentId = o.optString("departmentId"),
                    roleInDiscussion = o.optString("roleInDiscussion", "CONTRIBUTOR"),
                    stance = o.optString("stance", "NEUTRAL"),
                    joinedAt = o.optLong("joinedAt", System.currentTimeMillis())
                )
            })
        }
        json.optJSONArray("discussionContributions")?.let { arr ->
            db.m9Dao().insertContributions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DiscussionContributionEntity(
                    id = o.getString("id"),
                    discussionId = o.getString("discussionId"),
                    roundNumber = o.optInt("roundNumber", 1),
                    employeeId = o.getString("employeeId"),
                    departmentId = o.optString("departmentId"),
                    contributionType = o.optString("contributionType", "EVIDENCE"),
                    stance = o.optString("stance", "NEUTRAL"),
                    content = o.optString("content"),
                    evidenceRef = o.optString("evidenceRef"),
                    tokenEstimate = o.optInt("tokenEstimate", 0),
                    executionOrigin = o.optString("executionOrigin", "DETERMINISTIC_OFFLINE"),
                    providerId = o.optString("providerId"),
                    modelId = o.optString("modelId"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }
        db.m9Dao().clearKnowledgeVersions()
        json.optJSONArray("knowledgeVersions")?.let { arr ->
            db.m9Dao().insertKnowledgeVersions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                KnowledgeVersionEntity(
                    id = o.getString("id"),
                    memoryId = o.getString("memoryId"),
                    versionNumber = o.optInt("versionNumber", 1),
                    title = o.optString("title"),
                    content = o.optString("content"),
                    editedByEmployeeId = o.optString("editedByEmployeeId"),
                    changeNote = o.optString("changeNote"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }
        db.m9Dao().clearDepartmentModelPolicies()
        json.optJSONArray("departmentModelPolicies")?.let { arr ->
            db.m9Dao().upsertDepartmentModelPolicies((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DepartmentModelPolicyEntity(
                    departmentId = o.getString("departmentId"),
                    companyId = o.optString("companyId", companyId),
                    preferredProviderId = o.optString("preferredProviderId"),
                    preferredModelId = o.optString("preferredModelId"),
                    allowRemoteLlm = o.optBoolean("allowRemoteLlm", true),
                    allowDeterministicFallback = o.optBoolean("allowDeterministicFallback", true),
                    monthlyBudgetUsd = o.optDouble("monthlyBudgetUsd", 0.0),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        db.m9Dao().clearCollaborationLimits()
        json.optJSONArray("collaborationLimits")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                db.m9Dao().upsertCollaborationLimits(
                    CollaborationLimitsEntity(
                        companyId = o.optString("companyId", companyId),
                        maxDiscussionRounds = o.optInt("maxDiscussionRounds", 3),
                        maxDiscussionTokens = o.optInt("maxDiscussionTokens", 4000),
                        discussionTimeoutMs = o.optLong("discussionTimeoutMs", 30_000L),
                        maxDiscussionRetries = o.optInt("maxDiscussionRetries", 1),
                        maxConcurrentAgents = o.optInt("maxConcurrentAgents", 2),
                        consensusThreshold = o.optDouble("consensusThreshold", 0.67).toFloat(),
                        maxDiscussionQueueSize = o.optInt("maxDiscussionQueueSize", 20),
                        updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
        }

        db.m10Dao().clearWorkflows()
        json.optJSONArray("workflows")?.let { arr ->
            db.m10Dao().upsertWorkflows((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WorkflowEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    projectId = o.optString("projectId").takeIf { it.isNotBlank() && !o.isNull("projectId") },
                    templateId = o.optString("templateId").takeIf { it.isNotBlank() && !o.isNull("templateId") },
                    title = o.optString("title"),
                    objective = o.optString("objective"),
                    ownerActorId = o.optString("ownerActorId", CompanySeeder.OWNER_ID),
                    leadEmployeeId = o.optString("leadEmployeeId").takeIf { it.isNotBlank() && !o.isNull("leadEmployeeId") },
                    status = o.optString("status", WorkflowStatus.DRAFT.name),
                    executionMode = o.optString("executionMode", "SEQUENTIAL"),
                    priority = o.optString("priority", "MEDIUM"),
                    idempotencyKey = o.optString("idempotencyKey").takeIf { it.isNotBlank() && !o.isNull("idempotencyKey") },
                    maxRetries = o.optInt("maxRetries", 2),
                    retryCount = o.optInt("retryCount", 0),
                    timeoutMs = o.optLong("timeoutMs", 120_000L),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    failureReason = o.optString("failureReason"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    startedAt = if (o.isNull("startedAt")) null else o.optLong("startedAt"),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                    completedAt = if (o.isNull("completedAt")) null else o.optLong("completedAt")
                )
            })
        }
        db.m10Dao().clearSteps()
        json.optJSONArray("workflowSteps")?.let { arr ->
            db.m10Dao().upsertSteps((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WorkflowStepEntity(
                    id = o.getString("id"),
                    workflowId = o.getString("workflowId"),
                    stepKey = o.optString("stepKey"),
                    stepOrder = o.optInt("stepOrder", i + 1),
                    title = o.optString("title"),
                    objective = o.optString("objective"),
                    departmentId = o.optString("departmentId"),
                    assigneeId = o.optString("assigneeId").takeIf { it.isNotBlank() && !o.isNull("assigneeId") },
                    reviewerId = o.optString("reviewerId").takeIf { it.isNotBlank() && !o.isNull("reviewerId") },
                    taskId = o.optString("taskId").takeIf { it.isNotBlank() && !o.isNull("taskId") },
                    deliverableId = o.optString("deliverableId").takeIf { it.isNotBlank() && !o.isNull("deliverableId") },
                    toolId = o.optString("toolId"),
                    toolParamsJson = o.optString("toolParamsJson", "{}"),
                    dependsOnStepKeysCsv = o.optString("dependsOnStepKeysCsv"),
                    conditionExpression = o.optString("conditionExpression"),
                    parallelGroup = o.optString("parallelGroup"),
                    isMandatory = o.optBoolean("isMandatory", true),
                    requiresApproval = o.optBoolean("requiresApproval", false),
                    approvalActionType = o.optString("approvalActionType").takeIf { it.isNotBlank() && !o.isNull("approvalActionType") },
                    approvalId = o.optString("approvalId").takeIf { it.isNotBlank() && !o.isNull("approvalId") },
                    riskLevel = o.optString("riskLevel", RiskLevel.LOW.name),
                    expectedFormat = o.optString("expectedFormat", "MD"),
                    requiredPermissionsCsv = o.optString("requiredPermissionsCsv"),
                    status = o.optString("status", WorkflowStatus.DRAFT.name),
                    idempotencyKey = o.optString("idempotencyKey").takeIf { it.isNotBlank() && !o.isNull("idempotencyKey") },
                    retryCount = o.optInt("retryCount", 0),
                    maxRetries = o.optInt("maxRetries", 2),
                    timeoutMs = o.optLong("timeoutMs", 60_000L),
                    executionOrigin = o.optString("executionOrigin", ExecutionOrigin.NONE.name),
                    outputSummary = o.optString("outputSummary"),
                    lastError = o.optString("lastError"),
                    startedAt = if (o.isNull("startedAt")) null else o.optLong("startedAt"),
                    finishedAt = if (o.isNull("finishedAt")) null else o.optLong("finishedAt"),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        db.m10Dao().clearToolExecutions()
        json.optJSONArray("toolExecutions")?.let { arr ->
            db.m10Dao().insertToolExecutions((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ToolExecutionEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    workflowId = o.optString("workflowId").takeIf { it.isNotBlank() && !o.isNull("workflowId") },
                    stepId = o.optString("stepId").takeIf { it.isNotBlank() && !o.isNull("stepId") },
                    taskId = o.optString("taskId").takeIf { it.isNotBlank() && !o.isNull("taskId") },
                    toolId = o.optString("toolId"),
                    agentId = o.optString("agentId"),
                    riskLevel = o.optString("riskLevel", RiskLevel.LOW.name),
                    executionMode = o.optString("executionMode", "LOCAL_DETERMINISTIC"),
                    status = o.optString("status", ToolExecutionStatus.SUCCESS.name),
                    inputHash = o.optString("inputHash"),
                    inputPreview = o.optString("inputPreview"),
                    outputSummary = o.optString("outputSummary"),
                    errorMessage = o.optString("errorMessage"),
                    approvalId = o.optString("approvalId").takeIf { it.isNotBlank() && !o.isNull("approvalId") },
                    durationMs = o.optLong("durationMs", 0L),
                    retryAttempt = o.optInt("retryAttempt", 0),
                    executedAt = o.optLong("executedAt", System.currentTimeMillis())
                )
            })
        }
        db.m10Dao().clearApprovalPolicies()
        json.optJSONArray("approvalPolicies")?.let { arr ->
            db.m10Dao().upsertApprovalPolicies((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                ApprovalPolicyEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    actionCategory = o.optString("actionCategory"),
                    riskLevel = o.optString("riskLevel", RiskLevel.MEDIUM.name),
                    requiresOwnerApproval = o.optBoolean("requiresOwnerApproval", false),
                    allowedRolesCsv = o.optString("allowedRolesCsv"),
                    expirationMinutes = o.optInt("expirationMinutes", 1440),
                    description = o.optString("description"),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        db.m10Dao().clearTemplates()
        json.optJSONArray("workflowTemplates")?.let { arr ->
            db.m10Dao().upsertTemplates((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WorkflowTemplateEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    name = o.optString("name"),
                    category = o.optString("category", "CUSTOM"),
                    description = o.optString("description"),
                    stepsSpecJson = o.optString("stepsSpecJson", "[]"),
                    isBuiltIn = o.optBoolean("isBuiltIn", false),
                    versionNumber = o.optInt("versionNumber", 1),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }
        db.m10Dao().clearDeliverableReviews()
        json.optJSONArray("deliverableReviews")?.let { arr ->
            db.m10Dao().insertDeliverableReviews((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                DeliverableReviewEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    deliverableId = o.optString("deliverableId"),
                    deliverableVersion = o.optInt("deliverableVersion", 1),
                    workflowId = o.optString("workflowId").takeIf { it.isNotBlank() && !o.isNull("workflowId") },
                    stepId = o.optString("stepId").takeIf { it.isNotBlank() && !o.isNull("stepId") },
                    authorId = o.optString("authorId"),
                    reviewerId = o.optString("reviewerId"),
                    verdict = o.optString("verdict", ReviewVerdict.APPROVED.name),
                    checksJson = o.optString("checksJson", "{}"),
                    feedback = o.optString("feedback"),
                    minorityOpinionsJson = o.optString("minorityOpinionsJson", "[]"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis())
                )
            })
        }
        db.m10Dao().clearLearningRecords()
        json.optJSONArray("learningRecords")?.let { arr ->
            db.m10Dao().upsertLearningRecords((0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LearningRecordEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    workflowId = o.optString("workflowId").takeIf { it.isNotBlank() && !o.isNull("workflowId") },
                    departmentId = o.optString("departmentId").takeIf { it.isNotBlank() && !o.isNull("departmentId") },
                    title = o.optString("title"),
                    category = o.optString("category", "LESSON_LEARNED"),
                    content = o.optString("content"),
                    ownerEmployeeId = o.optString("ownerEmployeeId"),
                    sourceRef = o.optString("sourceRef"),
                    accessLevel = o.optString("accessLevel", "COMPANY"),
                    reviewStatus = o.optString("reviewStatus", "PENDING_REVIEW"),
                    approvedById = o.optString("approvedById").takeIf { it.isNotBlank() && !o.isNull("approvedById") },
                    promotedMemoryId = o.optString("promotedMemoryId").takeIf { it.isNotBlank() && !o.isNull("promotedMemoryId") },
                    versionNumber = o.optInt("versionNumber", 1),
                    expiresAt = if (o.isNull("expiresAt")) null else o.optLong("expiresAt"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            })
        }

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = companyId,
                actorId = CompanySeeder.OWNER_ID,
                actorName = actorName,
                action = "BACKUP_RESTORED",
                targetType = "BACKUP",
                targetId = preview.checksumSha256.take(12),
                details = "Restored v${preview.schemaVersion} backup: ${preview.departmentCount} depts, ${preview.employeeCount} employees, ${preview.taskCount} tasks, ${preview.executionCount} executions, ${preview.approvalCount} approvals, ${preview.ceoPlanCount} CEO plans.",
                severity = "WARN"
            )
        )
            }
        } catch (failure: Throwable) {
            // Room rolls back metadata; remove files written before the transaction failed.
            // Preserve cleanup failures as suppressed exceptions instead of silently hiding
            // an orphaned private file when filesystem deletion itself fails.
            restoredAttachmentPaths.asReversed().forEach { path ->
                try {
                    fileManager?.deleteRestoredFile(path)
                } catch (cleanupFailure: Throwable) {
                    failure.addSuppressed(cleanupFailure)
                }
            }
            throw failure
        }
    }

    private fun managerMaxAttachmentBytes(): Long =
        com.example.data.files.DeliverableFileManager.MAX_ATTACHMENT_BYTES.toLong()

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
