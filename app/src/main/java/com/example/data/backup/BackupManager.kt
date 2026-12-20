package com.example.data.backup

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
 * Authenticated AES-256-GCM backup archive manager (schema v6).
 * Explicitly NEVER exports API keys, Keystore material, or passcodes.
 * Reads legacy v1–v5 .sardena backups; v6 adds validated conversation attachment bytes.
 */
class BackupManager(private val db: SardenaDatabase, private val fileManager: DeliverableFileManager? = null) {

    companion object {
        private val MAGIC = "SRDN1".toByteArray(Charsets.US_ASCII)
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val ITERATIONS = 100_000
        private const val MAX_BACKUP_ATTACHMENT_BYTES = 64L * 1024L * 1024L
    }

    suspend fun createEncryptedBackupBytes(password: String): Pair<ByteArray, BackupMetadataEntity> {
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
        var attachmentBytesTotal = 0L

        val root = JSONObject().apply {
            put("schemaVersion", 6)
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
                            val attachmentBytes = manager.readStoredBytes(dl)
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
        return out to meta
    }

    fun inspectAndDecrypt(archiveBytes: ByteArray, password: String): RestoreResult {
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
            json.optJSONArray("deliverables")?.let { attachments ->
                for (index in 0 until attachments.length()) {
                    val item = attachments.getJSONObject(index)
                    if (item.optString("format") == "ATTACHMENT") {
                        val manager = fileManager ?: error("Attachment-aware backup inspection requires the private file manager.")
                        val bytes = Base64.decode(item.getString("attachmentBytesBase64"), Base64.DEFAULT)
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
                    requiredToolsCsv = o.optString("requiredToolsCsv", "")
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
                    lastMessageAt = o.optLong("lastMessageAt", System.currentTimeMillis())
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
                    mentionedParticipantIdsCsv = o.optString("mentionedParticipantIdsCsv")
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
                    isArchived = o.optBoolean("isArchived", false)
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
                    val attachmentBytes = Base64.decode(o.getString("attachmentBytesBase64"), Base64.DEFAULT)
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
                    )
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

    private fun deriveKey(password: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
