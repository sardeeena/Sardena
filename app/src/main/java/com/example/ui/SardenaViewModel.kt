package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SardenaApplication
import com.example.data.backup.BackupPreview
import com.example.data.backup.RestoreResult
import com.example.data.db.*
import com.example.engine.godot.OfficeEvent
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.util.UUID

sealed class AuthGateState {
    data object Loading : AuthGateState()
    data object NeedsOnboarding : AuthGateState()
    data class Locked(val owner: OwnerEntity) : AuthGateState()
    data class Unlocked(val owner: OwnerEntity) : AuthGateState()
}

data class SardenaUiState(
    val authGate: AuthGateState = AuthGateState.Loading,
    val isDarkTheme: Boolean = true,
    val company: CompanyEntity? = null,
    val departments: List<DepartmentEntity> = emptyList(),
    val employees: List<EmployeeEntity> = emptyList(),
    val projects: List<ProjectEntity> = emptyList(),
    val tasks: List<TaskEntity> = emptyList(),
    val conversations: List<ConversationEntity> = emptyList(),
    val recentMessages: List<MessageEntity> = emptyList(),
    val meetings: List<MeetingEntity> = emptyList(),
    val deliverables: List<DeliverableEntity> = emptyList(),
    val companyMemory: List<CompanyMemoryEntity> = emptyList(),
    val departmentMemory: List<DepartmentMemoryEntity> = emptyList(),
    val employeeMemory: List<EmployeeMemoryEntity> = emptyList(),
    val providers: List<AiProviderEntity> = emptyList(),
    val models: List<AiModelEntity> = emptyList(),
    val approvals: List<ApprovalEntity> = emptyList(),
    val auditLogs: List<AuditLogEntity> = emptyList(),
    val notifications: List<AppNotificationEntity> = emptyList(),
    val automations: List<AutomationEntity> = emptyList(),
    val budgets: List<BudgetEntity> = emptyList(),
    val backups: List<BackupMetadataEntity> = emptyList(),
    val officeConfig: OfficeConfigurationEntity? = null,
    val activeJobCount: Int = 0,
    val engineBanner: String = "Ready • Local-first engine active",
    val snackbarMessage: String? = null,
    val pendingRestorePreview: BackupPreview? = null
)

class SardenaViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SardenaApplication
    private val db = app.database
    private val prefs = app.securityPrefs
    val fileManager = app.fileManager
    val orchestrator = app.orchestrator

    private val _authGate = MutableStateFlow<AuthGateState>(AuthGateState.Loading)
    private val _snackbar = MutableStateFlow<String?>(null)
    private val _restorePreview = MutableStateFlow<BackupPreview?>(null)
    private val _officeEvents = MutableStateFlow<List<OfficeEvent>>(emptyList())
    val officeEvents: StateFlow<List<OfficeEvent>> = _officeEvents.asStateFlow()

    private val _uiState = MutableStateFlow(SardenaUiState())
    val uiState: StateFlow<SardenaUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val owner = db.ownerDao().getOwner()
            if (owner == null) {
                _authGate.value = AuthGateState.NeedsOnboarding
            } else {
                val lockEnabled = prefs.isSessionLockEnabled.first()
                _authGate.value = if (lockEnabled) AuthGateState.Locked(owner) else AuthGateState.Unlocked(owner)
            }
        }

        viewModelScope.launch {
            orchestrator.officeEvents.collect { evt ->
                _officeEvents.update { (listOf(evt) + it).take(30) }
            }
        }

        // Reactive collection pipelines kept clean & modular
        collectCoreFlows()
        collectOperationsFlows()
        collectGovernanceFlows()
    }

    private fun collectCoreFlows() {
        viewModelScope.launch { _authGate.collect { v -> _uiState.update { it.copy(authGate = v) } } }
        viewModelScope.launch { prefs.isDarkTheme.collect { v -> _uiState.update { it.copy(isDarkTheme = v) } } }
        viewModelScope.launch { _snackbar.collect { v -> _uiState.update { it.copy(snackbarMessage = v) } } }
        viewModelScope.launch { _restorePreview.collect { v -> _uiState.update { it.copy(pendingRestorePreview = v) } } }
        viewModelScope.launch { db.companyDao().observePrimaryCompany().collect { v -> _uiState.update { it.copy(company = v) } } }
        viewModelScope.launch { db.departmentDao().observeAll().collect { v -> _uiState.update { it.copy(departments = v) } } }
        viewModelScope.launch { db.employeeDao().observeActive().collect { v -> _uiState.update { it.copy(employees = v) } } }
        viewModelScope.launch { db.projectDao().observeAll().collect { v -> _uiState.update { it.copy(projects = v) } } }
        viewModelScope.launch { db.taskDao().observeAll().collect { v -> _uiState.update { it.copy(tasks = v) } } }
    }

    private fun collectOperationsFlows() {
        viewModelScope.launch { db.communicationDao().observeConversations().collect { v -> _uiState.update { it.copy(conversations = v) } } }
        viewModelScope.launch { db.communicationDao().observeRecentMessages().collect { v -> _uiState.update { it.copy(recentMessages = v) } } }
        viewModelScope.launch { db.communicationDao().observeMeetings().collect { v -> _uiState.update { it.copy(meetings = v) } } }
        viewModelScope.launch { db.knowledgeDao().observeDeliverables().collect { v -> _uiState.update { it.copy(deliverables = v) } } }
        viewModelScope.launch { db.knowledgeDao().observeCompanyMemory().collect { v -> _uiState.update { it.copy(companyMemory = v) } } }
        viewModelScope.launch { db.knowledgeDao().observeDepartmentMemory().collect { v -> _uiState.update { it.copy(departmentMemory = v) } } }
        viewModelScope.launch { db.knowledgeDao().observeEmployeeMemory().collect { v -> _uiState.update { it.copy(employeeMemory = v) } } }
        viewModelScope.launch { orchestrator.activeJobCount.collect { v -> _uiState.update { it.copy(activeJobCount = v) } } }
        viewModelScope.launch { orchestrator.lastStatusBanner.collect { v -> _uiState.update { it.copy(engineBanner = v) } } }
    }

    private fun collectGovernanceFlows() {
        viewModelScope.launch { db.aiRegistryDao().observeProviders().collect { v -> _uiState.update { it.copy(providers = v) } } }
        viewModelScope.launch { db.aiRegistryDao().observeModels().collect { v -> _uiState.update { it.copy(models = v) } } }
        viewModelScope.launch { db.governanceDao().observeApprovals().collect { v -> _uiState.update { it.copy(approvals = v) } } }
        viewModelScope.launch { db.governanceDao().observeAuditLogs().collect { v -> _uiState.update { it.copy(auditLogs = v) } } }
        viewModelScope.launch { db.governanceDao().observeNotifications().collect { v -> _uiState.update { it.copy(notifications = v) } } }
        viewModelScope.launch { db.governanceDao().observeAutomations().collect { v -> _uiState.update { it.copy(automations = v) } } }
        viewModelScope.launch { db.governanceDao().observeBudgets().collect { v -> _uiState.update { it.copy(budgets = v) } } }
        viewModelScope.launch { db.governanceDao().observeOfficeConfig().collect { v -> _uiState.update { it.copy(officeConfig = v) } } }
        viewModelScope.launch { db.governanceDao().observeBackups().collect { v -> _uiState.update { it.copy(backups = v) } } }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        db.communicationDao().observeMessages(conversationId)

    fun observeExecutions(taskId: String): Flow<List<TaskExecutionEntity>> =
        db.taskDao().observeExecutionsForTask(taskId)

    fun clearSnackbar() { _snackbar.value = null }

    // --- Auth & Owner ---
    fun completeOnboarding(ownerName: String, companyName: String, industry: String, passcode: String) {
        viewModelScope.launch {
            val salt = prefs.generateSaltBase64()
            val hash = prefs.hashPasscode(passcode, salt)
            val owner = OwnerEntity(
                id = CompanySeeder.OWNER_ID,
                displayName = ownerName.trim().ifBlank { "Owner" },
                passcodeHash = hash,
                passcodeSalt = salt
            )
            db.ownerDao().upsertOwner(owner)
            CompanySeeder.seedIfNeeded(db, companyName.trim(), industry.trim(), owner.displayName)
            _authGate.value = AuthGateState.Unlocked(owner)
            _snackbar.value = "Headquarters initialized locally."
        }
    }

    fun unlockWithPasscode(passcode: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val owner = db.ownerDao().getOwner() ?: return@launch onResult(false)
            val ok = prefs.verifyPasscode(passcode, owner.passcodeHash, owner.passcodeSalt)
            if (ok) {
                db.ownerDao().updateLastUnlocked(owner.id, System.currentTimeMillis())
                _authGate.value = AuthGateState.Unlocked(owner)
            }
            onResult(ok)
        }
    }

    fun lockSession() {
        viewModelScope.launch {
            val owner = db.ownerDao().getOwner() ?: return@launch
            _authGate.value = AuthGateState.Locked(owner)
        }
    }

    fun toggleTheme() {
        viewModelScope.launch { prefs.setDarkTheme(!_uiState.value.isDarkTheme) }
    }

    // --- Emergency Stop & Resume ---
    fun emergencyStop() {
        viewModelScope.launch {
            val ownerName = (authOwnerName())
            orchestrator.emergencyStopAll(ownerName)
            _snackbar.value = "Emergency Stop activated — AI execution halted."
        }
    }

    fun resumeOps() {
        viewModelScope.launch {
            orchestrator.resumeOperations(authOwnerName())
            _snackbar.value = "Company operations resumed."
        }
    }

    private fun authOwnerName(): String =
        (_authGate.value as? AuthGateState.Unlocked)?.owner?.displayName ?: "Owner"

    // --- Directives & Multi-Agent Engine ---
    fun submitDirective(text: String, onDone: (ProjectEntity?) -> Unit = {}) {
        viewModelScope.launch {
            val res = orchestrator.submitOwnerDirective(text)
            res.onSuccess { proj ->
                _snackbar.value = "CEO mobilized team for \"${proj.title.take(28)}\"."
                onDone(proj)
            }.onFailure { err ->
                _snackbar.value = err.message ?: "Could not launch directive."
                onDone(null)
            }
        }
    }

    fun runTaskNow(taskId: String) {
        viewModelScope.launch {
            orchestrator.runTaskNow(taskId)
                .onSuccess { _snackbar.value = "Task executed and deliverable saved." }
                .onFailure { _snackbar.value = it.message ?: "Task execution failed." }
        }
    }

    // --- Departments CRUD ---
    fun createDepartment(name: String, code: String, description: String, objectives: String, budget: Double, accentHex: String) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "dept-${UUID.randomUUID().toString().take(8)}"
            val zone = code.uppercase().replace(Regex("[^A-Z]"), "").take(10).ifBlank { "OPEN_PLAN" }
            db.departmentDao().upsert(
                DepartmentEntity(id, cid, name.trim(), code.uppercase().take(6).ifBlank { "DEPT" }, description.trim(), objectives.trim(), null, budget, 0.0, accentHex, zone)
            )
            audit("DEPARTMENT_CREATED", "DEPARTMENT", id, "Created department $name ($code).")
            _snackbar.value = "Department \"$name\" created."
        }
    }

    fun toggleDepartmentPause(dept: DepartmentEntity) {
        viewModelScope.launch {
            db.departmentDao().setPaused(dept.id, !dept.isPaused)
            audit(if (!dept.isPaused) "DEPARTMENT_PAUSED" else "DEPARTMENT_RESUMED", "DEPARTMENT", dept.id, "Toggled pause for ${dept.name}.")
        }
    }

    fun deleteDepartment(dept: DepartmentEntity) {
        viewModelScope.launch {
            val count = db.employeeDao().countByDepartment(dept.id)
            if (count > 0) {
                _snackbar.value = "Reassign $count employee(s) before deleting ${dept.name}."
                return@launch
            }
            db.departmentDao().deleteById(dept.id)
            audit("DEPARTMENT_DELETED", "DEPARTMENT", dept.id, "Deleted empty department ${dept.name}.", "WARN")
            _snackbar.value = "Department removed."
        }
    }

    // --- Employees CRUD (NO artificial limit!) ---
    fun hireEmployee(
        name: String,
        title: String,
        departmentId: String,
        seniority: String,
        managerId: String?,
        skills: String,
        instructions: String,
        modelId: String,
        avatarHex: String
    ) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val dept = db.departmentDao().getById(departmentId)
            val id = "emp-${UUID.randomUUID().toString().take(8)}"
            val initials = name.trim().split(" ").filter { it.isNotBlank() }.take(2)
                .joinToString("") { it.first().uppercase() }.ifBlank { "AI" }
            val emp = EmployeeEntity(
                id = id,
                companyId = cid,
                name = name.trim(),
                jobTitle = title.trim(),
                departmentId = departmentId,
                seniority = seniority,
                managerId = managerId,
                avatarColorHex = avatarHex,
                avatarInitials = initials,
                jobDescription = title.trim(),
                systemInstructions = instructions.ifBlank { "Act as $title in ${dept?.name ?: "Operations"} and produce structured, verifiable deliverables." },
                skillsCsv = skills,
                modelId = modelId,
                currentZone = dept?.floorZone ?: "OPEN_PLAN",
                currentActivity = "Onboarded — ready for assignment"
            )
            db.employeeDao().upsert(emp)
            if (!managerId.isNullOrBlank()) {
                db.relationshipDao().upsert(ReportingRelationshipEntity("rel-$id", id, managerId, "DIRECT"))
            }
            audit("EMPLOYEE_HIRED", "EMPLOYEE", id, "Hired $name ($title) into ${dept?.name ?: departmentId}.")
            _snackbar.value = "Hired $name ($title)."
        }
    }

    fun cloneEmployee(source: EmployeeEntity) {
        hireEmployee(
            name = "${source.name} II",
            title = source.jobTitle,
            departmentId = source.departmentId,
            seniority = source.seniority,
            managerId = source.managerId,
            skills = source.skillsCsv,
            instructions = source.systemInstructions,
            modelId = source.modelId,
            avatarHex = source.avatarColorHex
        )
    }

    fun updateEmployeeStatus(emp: EmployeeEntity, status: String) {
        viewModelScope.launch {
            val activity = when (status) {
                "SUSPENDED" -> "Suspended by Owner"
                "ARCHIVED" -> "Archived"
                else -> "Available at desk"
            }
            db.employeeDao().updateState(emp.id, status, activity, emp.currentZone)
            audit("EMPLOYEE_STATUS_CHANGED", "EMPLOYEE", emp.id, "Set ${emp.name} status to $status.", if (status == "ARCHIVED") "WARN" else "INFO")
        }
    }

    fun promoteEmployee(emp: EmployeeEntity, newTitle: String, newSeniority: String, newDeptId: String, newManagerId: String?) {
        viewModelScope.launch {
            val dept = db.departmentDao().getById(newDeptId)
            db.employeeDao().update(
                emp.copy(
                    jobTitle = newTitle.ifBlank { emp.jobTitle },
                    seniority = newSeniority,
                    departmentId = newDeptId,
                    managerId = newManagerId,
                    currentZone = dept?.floorZone ?: emp.currentZone
                )
            )
            if (newManagerId != null) {
                db.relationshipDao().deleteForEmployee(emp.id)
                db.relationshipDao().upsert(ReportingRelationshipEntity("rel-${emp.id}", emp.id, newManagerId, "DIRECT"))
            }
            audit("EMPLOYEE_UPDATED", "EMPLOYEE", emp.id, "Updated ${emp.name} → $newTitle ($newSeniority).")
            _snackbar.value = "${emp.name} updated."
        }
    }

    fun deleteEmployeeSafely(emp: EmployeeEntity) {
        viewModelScope.launch {
            if (emp.seniority == "OWNER") {
                _snackbar.value = "The human Owner profile cannot be deleted."
                return@launch
            }
            val openTasks = _uiState.value.tasks.count { it.assigneeId == emp.id && it.status in listOf("TODO", "IN_PROGRESS", "WAITING") }
            if (openTasks > 0) {
                _snackbar.value = "Reassign $openTasks active task(s) before removing ${emp.name}."
                return@launch
            }
            db.employeeDao().deleteById(emp.id)
            audit("EMPLOYEE_DELETED", "EMPLOYEE", emp.id, "Deleted ${emp.name}.", "WARN")
            _snackbar.value = "Removed ${emp.name}."
        }
    }

    // --- Projects & Tasks ---
    fun createProject(title: String, objective: String, leadDeptId: String, priority: String, budget: Double) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "proj-${UUID.randomUUID().toString().take(8)}"
            db.projectDao().upsert(
                ProjectEntity(id, cid, title.trim(), objective.trim(), leadDeptId, CompanySeeder.OWNER_ID, "PLANNING", priority, 0, "Scope,Execution,QA,Sign-off", System.currentTimeMillis() + 14 * 86_400_000L, budget)
            )
            audit("PROJECT_CREATED", "PROJECT", id, "Created project \"$title\".")
            _snackbar.value = "Project \"$title\" created."
        }
    }

    fun createTask(title: String, description: String, projectId: String?, deptId: String, assigneeId: String, priority: String, requiresApproval: Boolean) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "task-${UUID.randomUUID().toString().take(8)}"
            db.taskDao().upsert(
                TaskEntity(
                    id = id, companyId = cid, projectId = projectId, departmentId = deptId,
                    title = title.trim(), description = description.trim(), creatorId = CompanySeeder.OWNER_ID,
                    assigneeId = assigneeId, priority = priority, status = "TODO",
                    requiresApproval = requiresApproval,
                    approvalActionType = if (requiresApproval) "SENSITIVE_ACTION" else null
                )
            )
            audit("TASK_CREATED", "TASK", id, "Created task \"$title\".")
            _snackbar.value = "Task created."
        }
    }

    fun moveTaskStatus(task: TaskEntity, newStatus: String) {
        viewModelScope.launch {
            if (task.requiresApproval && newStatus == "DONE") {
                _snackbar.value = "Approval required before marking \"${task.title}\" DONE."
                return@launch
            }
            db.taskDao().updateResult(
                task.id,
                newStatus,
                task.resultSummary,
                System.currentTimeMillis(),
                if (newStatus == "DONE") System.currentTimeMillis() else null
            )
            audit("TASK_STATUS_CHANGED", "TASK", task.id, "Moved \"${task.title}\" → $newStatus.")
        }
    }

    // --- Approvals ---
    fun decideApproval(approval: ApprovalEntity, approve: Boolean, note: String) {
        viewModelScope.launch {
            val newStatus = if (approve) "APPROVED" else "REJECTED"
            db.governanceDao().upsertApproval(
                approval.copy(status = newStatus, ownerDecisionNote = note, decidedAt = System.currentTimeMillis())
            )
            approval.relatedTaskId?.let { tid ->
                db.taskDao().updateResult(
                    tid,
                    if (approve) "DONE" else "CANCELLED",
                    if (approve) "Owner approved: $note" else "Owner rejected: $note",
                    System.currentTimeMillis(),
                    if (approve) System.currentTimeMillis() else null
                )
            }
            audit("APPROVAL_$newStatus", "APPROVAL", approval.id, "${approval.title} — $note", if (approve) "INFO" else "WARN")
            _snackbar.value = "Decision recorded: $newStatus."
        }
    }

    // --- Messaging & Meetings ---
    fun sendChatMessage(conversation: ConversationEntity, body: String) {
        viewModelScope.launch {
            val owner = (_authGate.value as? AuthGateState.Unlocked)?.owner
            val targetEmpId = conversation.participantIdsCsv.split(",")
                .firstOrNull { it != CompanySeeder.OWNER_ID && it != "ALL" && it.isNotBlank() }
            val replyEmp = targetEmpId?.let { db.employeeDao().getById(it) }
            orchestrator.sendDirectMessage(
                conversationId = conversation.id,
                senderId = owner?.id ?: CompanySeeder.OWNER_ID,
                senderName = owner?.displayName ?: "Owner",
                body = body.trim(),
                replyByEmployee = replyEmp
            )
        }
    }

    fun startOrCreateDirectChat(employee: EmployeeEntity, onOpen: (String) -> Unit) {
        viewModelScope.launch {
            val convId = "conv-dm-${employee.id}"
            val existing = db.communicationDao().getConversation(convId)
            if (existing == null) {
                db.communicationDao().upsertConversation(
                    ConversationEntity(
                        id = convId,
                        companyId = employee.companyId,
                        title = "${employee.name} (${employee.jobTitle})",
                        conversationType = "PRIVATE",
                        departmentId = employee.departmentId,
                        participantIdsCsv = "${CompanySeeder.OWNER_ID},${employee.id}",
                        lastMessagePreview = "Direct line ready."
                    )
                )
            }
            onOpen(convId)
        }
    }

    fun callExecutiveMeeting(title: String, agenda: String, participantIds: List<String>) {
        viewModelScope.launch {
            orchestrator.scheduleMeeting(title, agenda, participantIds, "CONFERENCE")
            _snackbar.value = "Meeting started in Conference Room."
        }
    }

    fun endMeeting(meeting: MeetingEntity) {
        viewModelScope.launch {
            orchestrator.completeMeeting(meeting)
            _snackbar.value = "Meeting concluded; avatars returned to desks."
        }
    }

    // --- Deliverables Generator ---
    fun generateCustomReport(title: String, format: String, content: String) {
        viewModelScope.launch {
            val entity = when (format.uppercase()) {
                "PDF" -> fileManager.writePdfDeliverable(title, content.lines(), CompanySeeder.OWNER_ID, "dept-exec", null, null, content.take(180))
                "XLSX" -> {
                    val rows = _uiState.value.departments.map { d ->
                        listOf(d.name, d.code, d.annualBudget.toInt().toString(), d.spentBudget.toInt().toString(), _uiState.value.employees.count { it.departmentId == d.id }.toString())
                    }
                    fileManager.writeXlsxDeliverable(title, "Departments", listOf("Department", "Code", "Budget_USD", "Spent_USD", "Headcount"), rows, CompanySeeder.OWNER_ID, "dept-fin", null, null, "Department budget and headcount workbook.")
                }
                "CSV" -> {
                    val csv = buildString {
                        appendLine("Department,Code,AnnualBudgetUSD,SpentUSD,Headcount,Paused")
                        _uiState.value.departments.forEach { d ->
                            val count = _uiState.value.employees.count { it.departmentId == d.id }
                            appendLine("\"${d.name}\",${d.code},${d.annualBudget},${d.spentBudget},$count,${d.isPaused}")
                        }
                    }
                    fileManager.writeTextDeliverable(title, "CSV", csv, CompanySeeder.OWNER_ID, "dept-fin", null, null, "Company departments CSV export.")
                }
                "JSON" -> {
                    val body = "{\n  \"company\": \"${_uiState.value.company?.name}\",\n  \"departments\": ${_uiState.value.departments.size},\n  \"employees\": ${_uiState.value.employees.size},\n  \"projects\": ${_uiState.value.projects.size},\n  \"tasks\": ${_uiState.value.tasks.size},\n  \"notes\": \"${content.replace("\"", "\\\"")}\"\n}"
                    fileManager.writeTextDeliverable(title, "JSON", body, CompanySeeder.OWNER_ID, "dept-exec", null, null, "Structured JSON snapshot.")
                }
                "HTML" -> {
                    val safeTitle = title.replace("<", "&lt;").replace(">", "&gt;")
                    val safeBody = content.replace("<", "&lt;").replace(">", "&gt;").replace("\n", "<br/>")
                    val html = "<!doctype html><html><head><meta charset='utf-8'><title>$safeTitle</title><style>body{font-family:sans-serif;background:#0e0d15;color:#f2effa;padding:24px}</style></head><body><h1>$safeTitle</h1><p>$safeBody</p></body></html>"
                    fileManager.writeTextDeliverable(title, "HTML", html, CompanySeeder.OWNER_ID, "dept-mkt", null, null, "Standalone HTML executive brief.")
                }
                else -> fileManager.writeTextDeliverable(title, format.uppercase(), content, CompanySeeder.OWNER_ID, "dept-exec", null, null, content.take(160))
            }
            db.knowledgeDao().upsertDeliverable(entity)
            audit("DELIVERABLE_GENERATED", "DELIVERABLE", entity.id, "Generated ${entity.format} file: ${entity.fileName}.")
            _snackbar.value = "Saved ${entity.fileName}."
        }
    }

    // --- Company Memory ---
    fun addCompanyMemory(title: String, category: String, content: String, accessLevel: String) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "mem-${UUID.randomUUID().toString().take(8)}"
            db.knowledgeDao().upsertCompanyMemory(
                CompanyMemoryEntity(id, cid, title.trim(), category, content.trim(), accessLevel, "OWNER_INPUT")
            )
            audit("MEMORY_ADDED", "MEMORY", id, "Added $category knowledge entry \"$title\".")
            _snackbar.value = "Saved to company memory."
        }
    }

    fun archiveMemory(id: String) {
        viewModelScope.launch {
            db.knowledgeDao().archiveCompanyMemory(id)
            audit("MEMORY_ARCHIVED", "MEMORY", id, "Archived memory entry.")
        }
    }

    // --- AI Providers & Models ---
    fun saveProviderConfig(provider: AiProviderEntity, newBaseUrl: String, newApiKey: String, enabled: Boolean) {
        viewModelScope.launch {
            db.aiRegistryDao().upsertProvider(provider.copy(baseUrl = newBaseUrl.trim(), isEnabled = enabled))
            if (newApiKey.isNotBlank() && provider.secretKeyAlias.isNotBlank()) {
                prefs.storeEncryptedSecret(provider.secretKeyAlias, newApiKey.trim())
            }
            audit("AI_PROVIDER_UPDATED", "PROVIDER", provider.id, "Updated ${provider.name} (enabled=$enabled).", "WARN")
            _snackbar.value = "Saved ${provider.name}."
        }
    }

    fun selectActiveModel(modelId: String) {
        viewModelScope.launch {
            db.aiRegistryDao().setActiveModel(modelId)
            _snackbar.value = "Default model updated."
        }
    }

    fun assignModelToEmployee(employeeId: String, modelId: String) {
        viewModelScope.launch {
            val emp = db.employeeDao().getById(employeeId) ?: return@launch
            db.employeeDao().update(emp.copy(modelId = modelId))
            _snackbar.value = "Assigned model to ${emp.name}."
        }
    }

    // --- Office Config & Automations ---
    fun updateOfficeConfig(renderMode: String, enable3D: Boolean, showLabels: Boolean) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            db.governanceDao().upsertOfficeConfig(
                OfficeConfigurationEntity(cid, renderMode, enable3D, showLabels = showLabels, godotModuleEnabled = false)
            )
        }
    }

    fun toggleAutomation(auto: AutomationEntity) {
        viewModelScope.launch {
            db.governanceDao().setAutomationEnabled(auto.id, !auto.isEnabled)
        }
    }

    fun markNotificationsRead() {
        viewModelScope.launch { db.governanceDao().markAllNotificationsRead() }
    }

    // --- Encrypted Backup & Restore ---
    suspend fun createBackupBytes(password: String): ByteArray {
        val (bytes, meta) = app.backupManager.createEncryptedBackupBytes(password)
        audit("BACKUP_CREATED", "BACKUP", meta.id, "Encrypted backup (${meta.sizeBytes} bytes, ${meta.employeeCount} employees).")
        _snackbar.value = "Encrypted backup created."
        return bytes
    }

    fun inspectBackupArchive(bytes: ByteArray, password: String, onError: (String) -> Unit) {
        viewModelScope.launch {
            when (val res = app.backupManager.inspectAndDecrypt(bytes, password)) {
                is RestoreResult.Success -> _restorePreview.value = res.preview
                is RestoreResult.Error -> onError(res.message)
            }
        }
    }

    fun confirmRestoreBackup() {
        val preview = _restorePreview.value ?: return
        viewModelScope.launch {
            app.backupManager.applyRestore(preview, authOwnerName())
            _restorePreview.value = null
            _snackbar.value = "Backup restored successfully."
        }
    }

    fun dismissRestorePreview() { _restorePreview.value = null }

    private suspend fun audit(action: String, targetType: String, targetId: String, details: String, severity: String = "INFO") {
        val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
        val owner = (_authGate.value as? AuthGateState.Unlocked)?.owner
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = cid,
                actorId = owner?.id ?: CompanySeeder.OWNER_ID,
                actorName = owner?.displayName ?: "Owner",
                action = action,
                targetType = targetType,
                targetId = targetId,
                details = details,
                severity = severity
            )
        )
    }
}
