package com.example.data.backup

import com.example.data.db.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupPreview(
    val companyName: String,
    val createdAt: Long,
    val departmentCount: Int,
    val employeeCount: Int,
    val projectCount: Int,
    val taskCount: Int,
    val messageCount: Int,
    val deliverableCount: Int,
    val memoryCount: Int,
    val auditCount: Int,
    val checksumSha256: String,
    val rawJson: JSONObject
)

sealed class RestoreResult {
    data class Success(val preview: BackupPreview) : RestoreResult()
    data class Error(val message: String) : RestoreResult()
}

class BackupManager(private val db: SardenaDatabase) {

    companion object {
        private val MAGIC = "SRDN1".toByteArray(Charsets.US_ASCII)
        private const val SALT_LEN = 16
        private const val IV_LEN = 12
        private const val ITERATIONS = 100_000
    }

    suspend fun createEncryptedBackupBytes(password: String): Pair<ByteArray, BackupMetadataEntity> {
        require(password.length >= 6) { "Backup password must be at least 6 characters." }
        val company = db.companyDao().getPrimaryCompany() ?: error("No company initialized.")
        val depts = db.departmentDao().getAll()
        val emps = db.employeeDao().getAll()
        val rels = db.relationshipDao().getAll()
        val projects = db.projectDao().getAll()
        val tasks = db.taskDao().getAll()
        val convs = db.communicationDao().getConversations()
        val msgs = db.communicationDao().getAllMessages()
        val meetings = db.communicationDao().getMeetings()
        val deliverables = db.knowledgeDao().getAllDeliverables()
        val companyMem = db.knowledgeDao().getAllCompanyMemory()
        val approvals = db.governanceDao().getAllApprovals()
        val audits = db.governanceDao().getAllAuditLogs()
        val automations = db.governanceDao().getAutomations()

        val root = JSONObject().apply {
            put("schemaVersion", 1)
            put("exportedAt", System.currentTimeMillis())
            put("company", JSONObject().apply {
                put("id", company.id)
                put("name", company.name)
                put("tagline", company.tagline)
                put("industry", company.industry)
                put("headquarters", company.headquarters)
                put("maxConcurrency", company.maxConcurrency)
                put("dailyExecutionBudget", company.dailyExecutionBudget)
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
                        put("requiresApproval", t.requiresApproval); put("resultSummary", t.resultSummary)
                        put("createdAt", t.createdAt); put("updatedAt", t.updatedAt)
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
                    })
                }
            })
            put("memory", JSONArray().apply {
                companyMem.forEach { mm ->
                    put(JSONObject().apply {
                        put("id", mm.id); put("companyId", mm.companyId); put("title", mm.title)
                        put("category", mm.category); put("content", mm.content)
                        put("accessLevel", mm.accessLevel); put("isArchived", mm.isArchived)
                    })
                }
            })
            put("deliverables", JSONArray().apply {
                deliverables.forEach { dl ->
                    put(JSONObject().apply {
                        put("id", dl.id); put("companyId", dl.companyId); put("title", dl.title)
                        put("format", dl.format); put("fileName", dl.fileName); put("filePath", dl.filePath)
                        put("sizeBytes", dl.sizeBytes); put("createdByEmployeeId", dl.createdByEmployeeId)
                        put("summary", dl.summary); put("sha256", dl.sha256)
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
                        put("status", a.status); put("ownerDecisionNote", a.ownerDecisionNote)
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
            write(MAGIC)
            write(salt)
            write(iv)
            write(encrypted)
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
        val header = archiveBytes.copyOfRange(0, MAGIC.size)
        if (!header.contentEquals(MAGIC)) {
            return RestoreResult.Error("Unrecognized archive format. Expected a Sardena OPS .sardena backup.")
        }
        return try {
            val salt = archiveBytes.copyOfRange(MAGIC.size, MAGIC.size + SALT_LEN)
            val iv = archiveBytes.copyOfRange(MAGIC.size + SALT_LEN, MAGIC.size + SALT_LEN + IV_LEN)
            val ct = archiveBytes.copyOfRange(MAGIC.size + SALT_LEN + IV_LEN, archiveBytes.size)
            val key = deriveKey(password, salt)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(ct)
            val json = JSONObject(String(plain, Charsets.UTF_8))
            val preview = BackupPreview(
                companyName = json.getJSONObject("company").optString("name", "Sardena Company"),
                createdAt = json.optLong("exportedAt", 0L),
                departmentCount = json.optJSONArray("departments")?.length() ?: 0,
                employeeCount = json.optJSONArray("employees")?.length() ?: 0,
                projectCount = json.optJSONArray("projects")?.length() ?: 0,
                taskCount = json.optJSONArray("tasks")?.length() ?: 0,
                messageCount = json.optJSONArray("messages")?.length() ?: 0,
                deliverableCount = json.optJSONArray("deliverables")?.length() ?: 0,
                memoryCount = json.optJSONArray("memory")?.length() ?: 0,
                auditCount = json.optJSONArray("auditLogs")?.length() ?: 0,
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
            val list = (0 until arr.length()).map { i ->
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
            }
            db.departmentDao().upsertAll(list)
        }

        db.employeeDao().clearAll()
        json.optJSONArray("employees")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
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
            }
            db.employeeDao().upsertAll(list)
        }

        db.projectDao().clearAll()
        json.optJSONArray("projects")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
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
            }
            db.projectDao().upsertAll(list)
        }

        db.taskDao().clearAll()
        json.optJSONArray("tasks")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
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
                    status = o.optString("status", "TODO"),
                    requiresApproval = o.optBoolean("requiresApproval", false),
                    resultSummary = o.optString("resultSummary"),
                    createdAt = o.optLong("createdAt", System.currentTimeMillis()),
                    updatedAt = o.optLong("updatedAt", System.currentTimeMillis())
                )
            }
            db.taskDao().upsertAll(list)
        }

        db.communicationDao().clearConversations()
        db.communicationDao().clearMessages()
        json.optJSONArray("conversations")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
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
            }
            db.communicationDao().upsertConversations(list)
        }
        json.optJSONArray("messages")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                MessageEntity(
                    id = o.getString("id"),
                    conversationId = o.getString("conversationId"),
                    senderId = o.getString("senderId"),
                    senderName = o.getString("senderName"),
                    recipientId = o.getString("recipientId"),
                    messageType = o.optString("messageType", "TEXT"),
                    body = o.getString("body"),
                    timestamp = o.optLong("timestamp", System.currentTimeMillis())
                )
            }
            db.communicationDao().insertMessages(list)
        }

        db.knowledgeDao().clearCompanyMemory()
        json.optJSONArray("memory")?.let { arr ->
            val list = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                CompanyMemoryEntity(
                    id = o.getString("id"),
                    companyId = o.optString("companyId", companyId),
                    title = o.getString("title"),
                    category = o.optString("category", "NOTE"),
                    content = o.getString("content"),
                    accessLevel = o.optString("accessLevel", "COMPANY"),
                    isArchived = o.optBoolean("isArchived", false)
                )
            }
            db.knowledgeDao().upsertAllCompanyMemory(list)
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
                details = "Restored ${preview.departmentCount} departments, ${preview.employeeCount} employees, ${preview.projectCount} projects, ${preview.taskCount} tasks.",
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
