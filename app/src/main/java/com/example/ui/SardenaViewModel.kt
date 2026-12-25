package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.SardenaApplication
import com.example.data.backup.BackupPreview
import com.example.data.backup.RestoreResult
import com.example.data.db.*
import com.example.data.prefs.SecurityPreferences
import com.example.engine.godot.BridgeSyncStats
import com.example.engine.godot.GodotRuntimeDiagnostics
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.godot.OfficeStateMapper
import com.example.engine.communication.ConversationMembershipManager
import com.example.engine.godot.OfficeWorldSnapshot
import com.example.engine.collaboration.CompanyOperationalSummary
import com.example.engine.operations.ConnectorDescriptor
import com.example.engine.operations.OperationsMetricsSnapshot
import com.example.engine.operations.QualityCheckBundle
import com.example.engine.orchestrator.CeoExecutiveAgent
import com.example.engine.orchestrator.TaskStateMachine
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
    val taskDependencies: List<TaskDependencyEntity> = emptyList(),
    val recentExecutions: List<TaskExecutionEntity> = emptyList(),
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
    val effectiveConcurrencyLimit: Int = 2,
    val engineBanner: String = "Ready • Local-first engine active",
    val snackbarMessage: String? = null,
    val pendingRestorePreview: BackupPreview? = null,
    // M3 CEO & Quality State
    val ceoPlans: List<CeoPlanEntity> = emptyList(),
    val ceoPlanSteps: List<CeoPlanStepEntity> = emptyList(),
    val deliverableVersions: List<DeliverableVersionEntity> = emptyList(),
    val performanceRecords: List<AgentPerformanceRecordEntity> = emptyList(),
    // M4 Virtual HQ & Godot Bridge State
    val officeSnapshot: OfficeWorldSnapshot? = null,
    val bridgeStats: BridgeSyncStats = BridgeSyncStats(),
    val bridgeDiagnostics: GodotRuntimeDiagnostics? = null,
    // M9 Autonomous Workforce & Operational Intelligence State
    val teams: List<CollaborationTeamEntity> = emptyList(),
    val discussions: List<DiscussionEntity> = emptyList(),
    val collaborationLimits: CollaborationLimitsEntity? = null,
    val departmentModelPolicies: List<DepartmentModelPolicyEntity> = emptyList(),
    val operationalSummary: CompanyOperationalSummary? = null,
    // M10 Autonomous Operations & Workflow State
    val workflows: List<WorkflowEntity> = emptyList(),
    val workflowSteps: List<WorkflowStepEntity> = emptyList(),
    val toolExecutions: List<ToolExecutionEntity> = emptyList(),
    val approvalPolicies: List<ApprovalPolicyEntity> = emptyList(),
    val workflowTemplates: List<WorkflowTemplateEntity> = emptyList(),
    val deliverableReviews: List<DeliverableReviewEntity> = emptyList(),
    val learningRecords: List<LearningRecordEntity> = emptyList(),
    val operationsMetrics: OperationsMetricsSnapshot? = null,
    // Diagnostics, Credentials & External Connectors UX
    val credentialHealth: List<SecurityPreferences.CredentialHealthEntry> = emptyList(),
    val connectorDescriptors: List<ConnectorDescriptor> = emptyList(),
    val emailConnectorConfig: SecurityPreferences.EmailConnectorConfig = SecurityPreferences.EmailConnectorConfig()
)

class SardenaViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as SardenaApplication
    private val db = app.database
    private val prefs = app.securityPrefs
    val fileManager = app.fileManager
    val orchestrator = app.orchestrator
    private val communicationManager = ConversationMembershipManager(db)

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
            ownerScoped(orchestrator.officeEvents).collect { evt ->
                _officeEvents.update { (listOf(evt) + it).take(40) }
            }
        }
        viewModelScope.launch {
            app.godotSyncManager.stats.collect { st ->
                _uiState.update { it.copy(bridgeStats = st, bridgeDiagnostics = app.godotSyncManager.diagnostics()) }
            }
        }
        collectCoreFlows()
        collectOperationsFlows()
        collectGovernanceFlows()
        observeOfficeSnapshot()
        refreshCredentialHealth()
        refreshConnectors()
    }

    private fun <T> ownerScoped(source: Flow<T>): Flow<T> =
        _authGate.flatMapLatest { gate ->
            if (gate is AuthGateState.Unlocked) source else emptyFlow()
        }

    private fun clearOwnerScopedUiState() {
        _officeEvents.value = emptyList()
        _uiState.update {
            it.copy(
                company = null, departments = emptyList(), employees = emptyList(),
                projects = emptyList(), tasks = emptyList(), taskDependencies = emptyList(),
                recentExecutions = emptyList(), conversations = emptyList(), recentMessages = emptyList(),
                meetings = emptyList(), deliverables = emptyList(), companyMemory = emptyList(),
                departmentMemory = emptyList(), employeeMemory = emptyList(), providers = emptyList(),
                models = emptyList(), approvals = emptyList(), auditLogs = emptyList(),
                notifications = emptyList(), automations = emptyList(), budgets = emptyList(),
                backups = emptyList(), officeConfig = null, activeJobCount = 0,
                ceoPlans = emptyList(), ceoPlanSteps = emptyList(), deliverableVersions = emptyList(),
                performanceRecords = emptyList(), officeSnapshot = null, teams = emptyList(),
                discussions = emptyList(), collaborationLimits = null, departmentModelPolicies = emptyList(),
                workflows = emptyList(), workflowSteps = emptyList(), toolExecutions = emptyList(),
                approvalPolicies = emptyList(), workflowTemplates = emptyList(),
                deliverableReviews = emptyList(), learningRecords = emptyList(),
                operationalSummary = null, operationsMetrics = null, credentialHealth = emptyList(),
                engineBanner = "Ready • Local-first engine active", effectiveConcurrencyLimit = 2,
                connectorDescriptors = emptyList(),
                emailConnectorConfig = SecurityPreferences.EmailConnectorConfig()
            )
        }
    }
    private fun observeOfficeSnapshot() {
        viewModelScope.launch {
            ownerScoped(_uiState
                .map {
                    listOf(it.company, it.departments, it.employees, it.tasks, it.meetings, it.deliverables, it.officeConfig, it.conversations, it.recentMessages)
                }
                .distinctUntilChanged())
                .collect {
                    val s = _uiState.value
                    if (s.company == null && s.employees.isEmpty()) return@collect
                    val snap = OfficeStateMapper.buildSnapshot(
                        company = s.company,
                        departments = s.departments,
                        employees = s.employees,
                        tasks = s.tasks,
                        meetings = s.meetings,
                        deliverables = s.deliverables,
                        officeConfig = s.officeConfig,
                        sequenceNumber = app.godotSyncManager.currentSequence(),
                        conversations = s.conversations,
                        recentMessages = s.recentMessages
                    )
                    _uiState.update {
                        it.copy(
                            officeSnapshot = snap,
                            bridgeDiagnostics = app.godotSyncManager.diagnostics()
                        )
                    }
                    if (s.bridgeStats.isLifecycleActive) {
                        app.godotSyncManager.triggerFullResync(snap, reason = "state_update")
                    }
                }
        }
    }

    private fun collectCoreFlows() {
        viewModelScope.launch {
            _authGate.collect { gate ->
                _uiState.update { it.copy(authGate = gate) }
                if (gate !is AuthGateState.Unlocked) clearOwnerScopedUiState()
            }
        }
        viewModelScope.launch { prefs.isDarkTheme.collect { v -> _uiState.update { it.copy(isDarkTheme = v) } } }
        viewModelScope.launch { _snackbar.collect { v -> _uiState.update { it.copy(snackbarMessage = v) } } }
        viewModelScope.launch { _restorePreview.collect { v -> _uiState.update { it.copy(pendingRestorePreview = v) } } }
        viewModelScope.launch { ownerScoped(db.companyDao().observePrimaryCompany()).collect { v -> _uiState.update { it.copy(company = v) } } }
        viewModelScope.launch { ownerScoped(db.departmentDao().observeAll()).collect { v -> _uiState.update { it.copy(departments = v) } } }
        viewModelScope.launch { ownerScoped(db.employeeDao().observeActive()).collect { v -> _uiState.update { it.copy(employees = v) } } }
        viewModelScope.launch { ownerScoped(db.projectDao().observeAll()).collect { v -> _uiState.update { it.copy(projects = v) } } }
        viewModelScope.launch { ownerScoped(db.taskDao().observeAll()).collect { v -> _uiState.update { it.copy(tasks = v) } } }
        viewModelScope.launch { ownerScoped(db.taskDao().observeAllDependencies()).collect { v -> _uiState.update { it.copy(taskDependencies = v) } } }
        viewModelScope.launch { ownerScoped(db.taskDao().observeRecentExecutions()).collect { v -> _uiState.update { it.copy(recentExecutions = v) } } }
    }

    private fun collectOperationsFlows() {
        viewModelScope.launch { ownerScoped(db.communicationDao().observeConversations()).collect { v -> _uiState.update { it.copy(conversations = v) } } }
        viewModelScope.launch { ownerScoped(db.communicationDao().observeRecentMessages()).collect { v -> _uiState.update { it.copy(recentMessages = v) } } }
        viewModelScope.launch { ownerScoped(db.communicationDao().observeMeetings()).collect { v -> _uiState.update { it.copy(meetings = v) } } }
        viewModelScope.launch { ownerScoped(db.knowledgeDao().observeDeliverables()).collect { v -> _uiState.update { it.copy(deliverables = v) } } }
        viewModelScope.launch { ownerScoped(db.knowledgeDao().observeCompanyMemory()).collect { v -> _uiState.update { it.copy(companyMemory = v) } } }
        viewModelScope.launch { ownerScoped(db.knowledgeDao().observeDepartmentMemory()).collect { v -> _uiState.update { it.copy(departmentMemory = v) } } }
        viewModelScope.launch { ownerScoped(db.knowledgeDao().observeEmployeeMemory()).collect { v -> _uiState.update { it.copy(employeeMemory = v) } } }
        viewModelScope.launch { ownerScoped(orchestrator.activeJobCount).collect { v -> _uiState.update { it.copy(activeJobCount = v) } } }
        viewModelScope.launch { ownerScoped(orchestrator.lastStatusBanner).collect { v -> _uiState.update { it.copy(engineBanner = v) } } }
    }

    private fun collectGovernanceFlows() {
        viewModelScope.launch { ownerScoped(db.aiRegistryDao().observeProviders()).collect { v -> _uiState.update { it.copy(providers = v) } } }
        viewModelScope.launch { ownerScoped(db.aiRegistryDao().observeModels()).collect { v -> _uiState.update { it.copy(models = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeApprovals()).collect { v -> _uiState.update { it.copy(approvals = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeAuditLogs()).collect { v -> _uiState.update { it.copy(auditLogs = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeNotifications()).collect { v -> _uiState.update { it.copy(notifications = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeAutomations()).collect { v -> _uiState.update { it.copy(automations = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeBudgets()).collect { v -> _uiState.update { it.copy(budgets = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeOfficeConfig()).collect { v -> _uiState.update { it.copy(officeConfig = v) } } }
        viewModelScope.launch { ownerScoped(db.governanceDao().observeBackups()).collect { v -> _uiState.update { it.copy(backups = v) } } }
        viewModelScope.launch { ownerScoped(db.ceoDao().observePlans()).collect { v -> _uiState.update { it.copy(ceoPlans = v) } } }
        viewModelScope.launch { ownerScoped(db.ceoDao().observeAllSteps()).collect { v -> _uiState.update { it.copy(ceoPlanSteps = v) } } }
        viewModelScope.launch { ownerScoped(db.ceoDao().observeAllVersions()).collect { v -> _uiState.update { it.copy(deliverableVersions = v) } } }
        viewModelScope.launch { ownerScoped(db.ceoDao().observePerformanceRecords()).collect { v -> _uiState.update { it.copy(performanceRecords = v) } } }
        viewModelScope.launch { ownerScoped(db.m9Dao().observeTeams()).collect { v -> _uiState.update { it.copy(teams = v) } } }
        viewModelScope.launch { ownerScoped(db.m9Dao().observeDiscussions()).collect { v -> _uiState.update { it.copy(discussions = v) } } }
        viewModelScope.launch { ownerScoped(db.m9Dao().observeDepartmentModelPolicies()).collect { v -> _uiState.update { it.copy(departmentModelPolicies = v) } } }
        viewModelScope.launch {
            ownerScoped(flow {
                val cid = db.companyDao().getPrimaryCompany()?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
                emitAll(db.m9Dao().observeCollaborationLimits(cid))
            }).collect { v -> _uiState.update { it.copy(collaborationLimits = v) } }
        }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeWorkflows()).collect { v -> _uiState.update { it.copy(workflows = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeAllSteps()).collect { v -> _uiState.update { it.copy(workflowSteps = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeToolExecutions()).collect { v -> _uiState.update { it.copy(toolExecutions = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeApprovalPolicies()).collect { v -> _uiState.update { it.copy(approvalPolicies = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeTemplates()).collect { v -> _uiState.update { it.copy(workflowTemplates = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeDeliverableReviews()).collect { v -> _uiState.update { it.copy(deliverableReviews = v) } } }
        viewModelScope.launch { ownerScoped(db.m10Dao().observeLearningRecords()).collect { v -> _uiState.update { it.copy(learningRecords = v) } } }
        viewModelScope.launch {
            ownerScoped(flow { emit(orchestrator.effectiveConcurrencyLimit()) }).collect { limit ->
                _uiState.update { it.copy(effectiveConcurrencyLimit = limit) }
            }
        }
    }

    fun observeMessages(conversationId: String): Flow<List<MessageEntity>> =
        ownerScoped(db.communicationDao().observeMessages(conversationId))

    fun searchMessages(query: String): Flow<List<MessageEntity>> = ownerScoped(flow {
        emit(if (query.isBlank()) emptyList() else db.communicationDao().searchMessages(query.trim()))
    })

    fun observeConversationUnreadCount(conversationId: String): Flow<Int> =
        ownerScoped(db.communicationDao().observeConversationUnreadCount(conversationId, CompanySeeder.OWNER_ID))

    fun observeExecutions(taskId: String): Flow<List<TaskExecutionEntity>> =
        ownerScoped(db.taskDao().observeExecutionsForTask(taskId))

    fun clearSnackbar() { _snackbar.value = null }

    // --- Auth & Owner ---
    fun completeOnboarding(ownerName: String, companyName: String, industry: String, passcode: String) {
        viewModelScope.launch {
            val salt = prefs.generateSaltBase64()
            val hash = prefs.hashPasscode(passcode, salt)
            val owner = OwnerEntity(CompanySeeder.OWNER_ID, ownerName.trim().ifBlank { "Owner" }, passcodeHash = hash, passcodeSalt = salt)
            db.ownerDao().upsertOwner(owner)
            CompanySeeder.seedIfNeeded(db, companyName.trim(), industry.trim(), owner.displayName)
            _authGate.value = AuthGateState.Unlocked(owner)
            _snackbar.value = "Headquarters initialized locally."
        }
    }

    fun unlockWithPasscode(passcode: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val lockout = prefs.getLockoutSnapshot()
            if (lockout.isLockedOut(now)) {
                val secs = ((lockout.remainingLockoutMs(now) + 999L) / 1000L).coerceAtLeast(1L)
                _snackbar.value = "Too many failed attempts. Wait ${secs}s before trying again."
                onResult(false)
                return@launch
            }
            val owner = db.ownerDao().getOwner() ?: return@launch onResult(false)
            val ok = prefs.verifyPasscode(passcode, owner.passcodeHash, owner.passcodeSalt)
            if (ok) {
                prefs.resetUnlockAttempts()
                db.ownerDao().updateLastUnlocked(owner.id, now)
                _authGate.value = AuthGateState.Unlocked(owner)
                onResult(true)
            } else {
                val updated = prefs.recordFailedUnlockAttempt(now)
                val remainingMs = updated.remainingLockoutMs(now)
                if (remainingMs > 0L) {
                    val secs = ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
                    _snackbar.value = "Incorrect passcode (${updated.failedAttempts} attempts). Locked for ${secs}s."
                }
                onResult(false)
            }
        }
    }

    fun onAppBackgrounded() {
        viewModelScope.launch {
            if (_authGate.value is AuthGateState.Unlocked) {
                prefs.recordBackgroundedAt(System.currentTimeMillis())
            }
        }
    }

    fun onAppResumed() {
        viewModelScope.launch {
            if (_authGate.value is AuthGateState.Unlocked && prefs.shouldLockOnResume()) {
                db.ownerDao().getOwner()?.let { _authGate.value = AuthGateState.Locked(it) }
            }
        }
    }

    fun lockSession() {
        viewModelScope.launch {
            db.ownerDao().getOwner()?.let { _authGate.value = AuthGateState.Locked(it) }
        }
    }

    fun toggleTheme() { viewModelScope.launch { prefs.setDarkTheme(!_uiState.value.isDarkTheme) } }

    fun emergencyStop() {
        viewModelScope.launch {
            orchestrator.emergencyStopAll(authOwnerName())
            _snackbar.value = "Emergency Stop active — AI tasks safely paused."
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

    // --- Directives & Tasks ---
    fun submitDirective(text: String, onDone: (ProjectEntity?) -> Unit = {}) {
        viewModelScope.launch {
            orchestrator.submitOwnerDirective(text)
                .onSuccess { proj ->
                    _snackbar.value = "CEO mobilized team for \"${proj.title.take(28)}\"."
                    onDone(proj)
                }
                .onFailure { err ->
                    _snackbar.value = err.message ?: "Could not launch directive."
                    onDone(null)
                }
        }
    }

    // --- M3 CEO Command Center ---
    fun sendCeoMessage(
        text: String,
        conversationId: String = CeoExecutiveAgent.DEFAULT_CEO_CONVERSATION_ID,
        onDone: () -> Unit = {}
    ) {
        viewModelScope.launch {
            orchestrator.sendCeoMessage(text, conversationId, authOwnerName())
                .onSuccess { res ->
                    _snackbar.value = when {
                        res.providerError != null -> "CEO provider error: ${res.providerError}"
                        res.plan.status == "NEEDS_CLARIFICATION" -> "CEO requested clarification."
                        res.plan.status == "COMPLETED" -> "CEO briefing ready."
                        else -> "CEO prepared plan (${res.steps.size} step(s))."
                    }
                    onDone()
                }
                .onFailure { err ->
                    _snackbar.value = err.message ?: "Could not reach CEO."
                    onDone()
                }
        }
    }

    fun startNewCeoConversation(title: String = "", onCreated: (String) -> Unit) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val convId = "conv-ceo-${UUID.randomUUID().toString().take(8)}"
            val label = title.trim().ifBlank { "CEO Session #${_uiState.value.conversations.count { it.conversationType == "OWNER_CEO" } + 1}" }
            db.communicationDao().upsertConversation(
                ConversationEntity(
                    id = convId,
                    companyId = cid,
                    title = label,
                    conversationType = "OWNER_CEO",
                    departmentId = "dept-exec",
                    participantIdsCsv = "${CompanySeeder.OWNER_ID},emp-ceo",
                    lastMessagePreview = "New executive session ready.",
                    lastMessageAt = System.currentTimeMillis()
                )
            )
            onCreated(convId)
        }
    }

    fun executeCeoPlan(planId: String) {
        viewModelScope.launch {
            orchestrator.executeCeoPlan(planId, authOwnerName())
                .onSuccess { proj -> _snackbar.value = "Executing plan: \"${proj.title.take(28)}\"." }
                .onFailure { err -> _snackbar.value = err.message ?: "Could not execute plan." }
        }
    }

    fun cancelCeoPlan(planId: String) {
        viewModelScope.launch {
            orchestrator.cancelCeoPlan(planId, authOwnerName())
                .onSuccess { _snackbar.value = "CEO plan cancelled." }
                .onFailure { err -> _snackbar.value = err.message ?: "Could not cancel plan." }
        }
    }

    fun requestConsolidatedBriefing(conversationId: String = CeoExecutiveAgent.DEFAULT_CEO_CONVERSATION_ID) {
        viewModelScope.launch {
            orchestrator.requestConsolidatedBriefing(conversationId)
                .onSuccess { _snackbar.value = "Consolidated CEO briefing generated." }
                .onFailure { err -> _snackbar.value = err.message ?: "Briefing failed." }
        }
    }

    fun reassignTask(taskId: String, newAssigneeId: String, reason: String) {
        viewModelScope.launch {
            orchestrator.reassignTask(taskId, newAssigneeId, reason, CompanySeeder.OWNER_ID, authOwnerName())
                .onSuccess { _snackbar.value = "Task reassigned and audited." }
                .onFailure { err -> _snackbar.value = err.message ?: "Reassignment blocked." }
        }
    }

    fun requestTaskRevision(taskId: String, note: String) {
        viewModelScope.launch {
            val task = db.taskDao().getById(taskId) ?: return@launch
            if (task.status == TaskStatus.COMPLETED.name || task.status == TaskStatus.CANCELLED.name) {
                _snackbar.value = "Cannot revise a terminal task (${task.status})."
                return@launch
            }
            val now = System.currentTimeMillis()
            db.taskDao().upsert(
                task.copy(
                    status = TaskStatus.QUEUED.name,
                    outputVersion = task.outputVersion + 1,
                    resultSummary = "Revision requested: ${note.ifBlank { "Improve completeness & validation" }}",
                    updatedAt = now
                )
            )
            audit("TASK_REVISION_REQUESTED", "TASK", task.id, "v${task.outputVersion + 1}: $note", "INFO")
            _snackbar.value = "Revision requested (v${task.outputVersion + 1})."
        }
    }

    fun runTaskNow(taskId: String) {
        viewModelScope.launch {
            orchestrator.runTaskNow(taskId)
                .onSuccess { _snackbar.value = "Task executed and verified." }
                .onFailure { _snackbar.value = it.message ?: "Task execution blocked or failed." }
        }
    }

    fun retryTask(taskId: String) {
        viewModelScope.launch {
            orchestrator.retryTask(taskId)
                .onSuccess { _snackbar.value = "Task retry succeeded." }
                .onFailure { _snackbar.value = it.message ?: "Retry failed." }
        }
    }

    fun cancelTask(taskId: String) {
        viewModelScope.launch {
            val task = db.taskDao().getById(taskId)
            orchestrator.cancelTask(taskId)
                .onSuccess {
                    if (task != null) {
                        orchestrator.emitOfficeEvent(
                            OfficeEventType.TASK_CANCELLED,
                            task.assigneeId,
                            "DEPT_${task.departmentId.uppercase()}",
                            "Cancelled: ${task.title.take(18)}",
                            departmentId = task.departmentId,
                            taskId = task.id
                        )
                    }
                    _snackbar.value = "Task cancelled."
                }
                .onFailure { _snackbar.value = it.message ?: "Cannot cancel task." }
        }
    }

    // --- Strict M2 Approval Lifecycle ---
    fun decideApproval(approval: ApprovalEntity, decision: String, note: String) {
        if (_authGate.value !is AuthGateState.Unlocked) {
            _snackbar.value = "Session locked. Unlock as Owner before deciding approvals."
            return
        }
        viewModelScope.launch {
            orchestrator.decideApproval(approval.id, decision, note, authOwnerName())
                .onSuccess { updated ->
                    _snackbar.value = when (updated.status) {
                        "APPROVED" -> "Permission granted — pending execution handler (NOT completed yet)."
                        "CHANGES_REQUESTED" -> "Changes requested; task re-queued (v+1)."
                        "REVOKED" -> "Approval revoked."
                        else -> "Decision recorded: ${updated.status}."
                    }
                }
                .onFailure { _snackbar.value = it.message ?: "Approval decision blocked." }
        }
    }

    fun executeApprovedAction(approval: ApprovalEntity) {
        if (_authGate.value !is AuthGateState.Unlocked) {
            _snackbar.value = "Session locked. Unlock as Owner before executing approved actions."
            return
        }
        viewModelScope.launch {
            orchestrator.executeApprovedAction(approval.id, authOwnerName())
                .onSuccess { msg -> _snackbar.value = msg }
                .onFailure { err -> _snackbar.value = err.message ?: "Execution blocked." }
        }
    }

    // --- Departments CRUD ---
    fun createDepartment(name: String, code: String, description: String, objectives: String, budget: Double, accentHex: String) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "dept-${UUID.randomUUID().toString().take(8)}"
            val zone = code.uppercase().replace(Regex("[^A-Z]"), "").take(10).ifBlank { "OPEN_PLAN" }
            db.departmentDao().upsert(DepartmentEntity(id, cid, name.trim(), code.uppercase().take(6).ifBlank { "DEPT" }, description.trim(), objectives.trim(), null, budget, 0.0, accentHex, zone))
            audit("DEPARTMENT_CREATED", "DEPARTMENT", id, "Created department $name ($code).")
            orchestrator.emitOfficeEvent(OfficeEventType.DEPARTMENT_CREATED, "emp-ceo", "DEPT_${id.uppercase()}", "New dept: ${name.take(20)}", departmentId = id)
            _snackbar.value = "Department \"$name\" created."
        }
    }

    fun toggleDepartmentPause(dept: DepartmentEntity) {
        viewModelScope.launch {
            val nextPaused = !dept.isPaused
            db.departmentDao().setPaused(dept.id, nextPaused)
            audit(if (nextPaused) "DEPARTMENT_PAUSED" else "DEPARTMENT_RESUMED", "DEPARTMENT", dept.id, "Toggled pause for ${dept.name}.")
            orchestrator.emitOfficeEvent(
                if (nextPaused) OfficeEventType.DEPARTMENT_PAUSED else OfficeEventType.DEPARTMENT_RESUMED,
                dept.directorEmployeeId ?: "emp-ceo",
                "DEPT_${dept.id.uppercase()}",
                "${dept.code} ${if (nextPaused) "paused" else "resumed"}",
                departmentId = dept.id
            )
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
            orchestrator.emitOfficeEvent(OfficeEventType.DEPARTMENT_DELETED, "emp-ceo", "DEPT_${dept.id.uppercase()}", "Removed ${dept.code}", departmentId = dept.id)
            _snackbar.value = "Department removed."
        }
    }

    // --- Employees CRUD ---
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
            val initials = name.trim().split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }.ifBlank { "AI" }
            db.employeeDao().upsert(
                EmployeeEntity(id, cid, name.trim(), title.trim(), departmentId, seniority, managerId, avatarHex, initials, "NONE", title.trim(), "Analytical, structured.", instructions.ifBlank { "Act as $title in ${dept?.name ?: "Operations"}." }, skills, "DEPARTMENT", "MEMORY_READ,TASK_CREATE,MSG_SEND,DELIVERABLE_WRITE", "STANDARD", modelId, "GENERAL", 0.3f, 5, "ACTIVE", dept?.floorZone ?: "OPEN_PLAN", "Ready")
            )
            if (!managerId.isNullOrBlank()) {
                db.relationshipDao().upsert(ReportingRelationshipEntity("rel-$id", id, managerId, "DIRECT"))
            }
            audit("EMPLOYEE_HIRED", "EMPLOYEE", id, "Hired $name ($title) into ${dept?.name ?: departmentId}.")
            orchestrator.emitOfficeEvent(OfficeEventType.EMPLOYEE_CREATED, id, "DEPT_${departmentId.uppercase()}", "Joined: ${name.take(20)}", departmentId = departmentId)
            _snackbar.value = "Hired $name ($title)."
        }
    }

    fun cloneEmployee(source: EmployeeEntity) =
        hireEmployee("${source.name} II", source.jobTitle, source.departmentId, source.seniority, source.managerId, source.skillsCsv, source.systemInstructions, source.modelId, source.avatarColorHex)

    fun updateEmployeeStatus(emp: EmployeeEntity, status: String) {
        viewModelScope.launch {
            db.employeeDao().updateState(emp.id, status, if (status == "SUSPENDED") "Suspended" else "Active", emp.currentZone)
            audit("EMPLOYEE_STATUS_CHANGED", "EMPLOYEE", emp.id, "Set ${emp.name} status to $status.")
            orchestrator.emitOfficeEvent(
                if (status == "SUSPENDED") OfficeEventType.EMPLOYEE_SUSPENDED else OfficeEventType.EMPLOYEE_REACTIVATED,
                emp.id,
                "DEPT_${emp.departmentId.uppercase()}",
                "${emp.name.take(16)}: $status",
                departmentId = emp.departmentId
            )
        }
    }

    fun transferEmployee(emp: EmployeeEntity, newDepartmentId: String) {
        viewModelScope.launch {
            if (emp.departmentId == newDepartmentId) return@launch
            val newDept = db.departmentDao().getById(newDepartmentId) ?: return@launch
            val updated = emp.copy(departmentId = newDept.id, currentZone = newDept.floorZone)
            db.employeeDao().update(updated)
            audit("EMPLOYEE_TRANSFERRED", "EMPLOYEE", emp.id, "Transferred ${emp.name} to ${newDept.name}.")
            orchestrator.emitOfficeEvent(
                OfficeEventType.EMPLOYEE_TRANSFERRED,
                emp.id,
                "DEPT_${newDept.id.uppercase()}",
                "Moved to ${newDept.code}",
                departmentId = newDept.id,
                metadata = mapOf("fromDepartmentId" to emp.departmentId, "toDepartmentId" to newDept.id)
            )
            _snackbar.value = "Transferred ${emp.name} to ${newDept.name}."
        }
    }

    fun changeEmployeeManager(emp: EmployeeEntity, newManagerId: String?) {
        viewModelScope.launch {
            if (emp.seniority == "OWNER" || emp.id == newManagerId) return@launch
            val updated = emp.copy(managerId = newManagerId)
            db.employeeDao().update(updated)
            db.relationshipDao().deleteForEmployee(emp.id)
            if (!newManagerId.isNullOrBlank()) {
                db.relationshipDao().upsert(ReportingRelationshipEntity("rel-${emp.id}", emp.id, newManagerId, "DIRECT"))
            }
            val mgrName = newManagerId?.let { db.employeeDao().getById(it)?.name } ?: "None"
            audit("EMPLOYEE_MANAGER_CHANGED", "EMPLOYEE", emp.id, "Updated manager of ${emp.name} to $mgrName.")
            orchestrator.emitOfficeEvent(
                OfficeEventType.EMPLOYEE_MANAGER_CHANGED,
                emp.id,
                "DEPT_${emp.departmentId.uppercase()}",
                "Reports to ${mgrName.take(16)}",
                targetEmployeeId = newManagerId,
                departmentId = emp.departmentId
            )
            _snackbar.value = "Updated reporting line for ${emp.name}."
        }
    }

    fun deleteEmployeeSafely(emp: EmployeeEntity) {
        viewModelScope.launch {
            if (emp.seniority == "OWNER") {
                _snackbar.value = "The human Owner profile cannot be deleted."
                return@launch
            }
            val openTasks = _uiState.value.tasks.count { it.assigneeId == emp.id && !TaskStateMachine.isTerminal(it.status) }
            if (openTasks > 0) {
                _snackbar.value = "Reassign $openTasks active task(s) before removing ${emp.name}."
                return@launch
            }
            db.employeeDao().deleteById(emp.id)
            db.relationshipDao().deleteForEmployee(emp.id)
            audit("EMPLOYEE_DELETED", "EMPLOYEE", emp.id, "Deleted ${emp.name}.", "WARN")
            orchestrator.emitOfficeEvent(OfficeEventType.EMPLOYEE_REMOVED, emp.id, "DEPT_${emp.departmentId.uppercase()}", "Removed ${emp.name.take(18)}", departmentId = emp.departmentId)
            _snackbar.value = "Removed ${emp.name}."
        }
    }

    // --- Projects & Tasks ---
    fun createProject(title: String, objective: String, leadDeptId: String, priority: String, budget: Double) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val id = "proj-${UUID.randomUUID().toString().take(8)}"
            db.projectDao().upsert(ProjectEntity(id, cid, title.trim(), objective.trim(), leadDeptId, CompanySeeder.OWNER_ID, "PLANNING", priority, 0, "Scope,Execution,QA,Sign-off", System.currentTimeMillis() + 14 * 86_400_000L, budget))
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
                    assigneeId = assigneeId, priority = priority, status = TaskStatus.QUEUED.name,
                    requiresApproval = requiresApproval,
                    approvalActionType = if (requiresApproval) "EXTERNAL_EMAIL" else null,
                    idempotencyKey = "manual-${UUID.randomUUID()}"
                )
            )
            audit("TASK_CREATED", "TASK", id, "Created task \"$title\".")
            orchestrator.emitOfficeEvent(
                OfficeEventType.TASK_QUEUED,
                assigneeId,
                "DEPT_${deptId.uppercase()}",
                "Queued: ${title.take(18)}",
                departmentId = deptId,
                taskId = id
            )
            if (app.database.companyDao().getPrimaryCompany()?.isPaused != true) {
                app.workScheduler.enqueueTask(id)
            }
            _snackbar.value = "Task queued (WorkManager scheduled)."
        }
    }

    fun moveTaskStatus(task: TaskEntity, newStatusRaw: String) {
        viewModelScope.launch {
            val target = TaskStatus.fromLegacy(newStatusRaw)
            if (target == TaskStatus.COMPLETED) {
                _snackbar.value = "Tasks can only reach COMPLETED through verified execution."
                return@launch
            }
            if (!TaskStateMachine.canTransition(TaskStatus.fromLegacy(task.status), target)) {
                _snackbar.value = "Illegal transition: ${task.status} → $target"
                return@launch
            }
            db.taskDao().updateResult(task.id, target.name, task.resultSummary, System.currentTimeMillis(), null)
            val evtType = when (target) {
                TaskStatus.PAUSED -> OfficeEventType.TASK_PAUSED
                TaskStatus.CANCELLED -> OfficeEventType.TASK_CANCELLED
                TaskStatus.QUEUED -> OfficeEventType.TASK_QUEUED
                else -> OfficeEventType.EMPLOYEE_WAITING
            }
            orchestrator.emitOfficeEvent(evtType, task.assigneeId, "DEPT_${task.departmentId.uppercase()}", "${target.name}: ${task.title.take(16)}", departmentId = task.departmentId, taskId = task.id)
        }
    }

    // --- Messaging & Meetings ---
    private suspend fun notifyOwnerOfEmployeeReply(conversationId: String, employee: EmployeeEntity) {
        val ownerMembership = db.communicationDao().getMember(conversationId, CompanySeeder.OWNER_ID)
        if (ownerMembership?.isMuted == true || ownerMembership?.isArchived == true || ownerMembership?.membershipStatus != "ACTIVE") return
        val reply = db.communicationDao().getRecentMessagesInConversation(conversationId, 1).firstOrNull()
            ?.takeIf { it.senderId == employee.id } ?: return
        app.showConversationNotification("${employee.name} replied", reply.body, conversationId)
    }

    fun sendChatMessage(conversation: ConversationEntity, body: String, replyToMessageId: String? = null) {
        viewModelScope.launch {
            if (conversation.conversationType == "GROUP" || conversation.conversationType == "DEPARTMENT" ||
                conversation.conversationType == "PROJECT" || conversation.conversationType == "TASK" || conversation.conversationType == "MEETING") {
                // Group delivery is opt-in per recipient: only active members explicitly @mentioned
                // are routed into the existing single-agent response pipeline.
                val activeMembers = db.communicationDao().getActiveMembers(conversation.id)
                val mentionedAgents = activeMembers
                    .filter { it.participantType == "EMPLOYEE" }
                    .mapNotNull { member -> db.employeeDao().getById(member.participantId) }
                    .filter { employee ->
                        val capabilities = employee.toolsCsv.split(",").map { it.trim() }.toSet()
                        employee.status == "ACTIVE" && "MSG_SEND" in capabilities &&
                            (body.contains("@${employee.name}", ignoreCase = true) ||
                             body.contains("@${employee.id}", ignoreCase = true))
                    }
                runCatching {
                    communicationManager.sendOwnerMessage(
                        conversation.id,
                        body,
                        replyToMessageId = replyToMessageId,
                        mentionedParticipantIds = mentionedAgents.map { it.id }
                    )
                }.onFailure {
                    _snackbar.value = it.message ?: "Could not send group message."
                    return@launch
                }
                if (db.companyDao().getPrimaryCompany()?.isPaused == true) {
                    _snackbar.value = "Message saved. AI responses are paused while Emergency Stop is active."
                    return@launch
                }
                val owner = (_authGate.value as? AuthGateState.Unlocked)?.owner
                mentionedAgents.forEach { employee ->
                    orchestrator.sendDirectMessage(
                        conversation.id,
                        owner?.id ?: CompanySeeder.OWNER_ID,
                        owner?.displayName ?: "Owner",
                        body.trim(),
                        employee,
                        persistOwnerMessage = false,
                        replyToMessageId = replyToMessageId
                    )
                    notifyOwnerOfEmployeeReply(conversation.id, employee)
                }
                if (mentionedAgents.isEmpty()) {
                    _snackbar.value = "Message saved. Mention an active member with @name to request an AI response."
                } else {
                    _snackbar.value = "Message delivered to ${mentionedAgents.size} explicitly mentioned employee(s)."
                }
                return@launch
            }
            val owner = (_authGate.value as? AuthGateState.Unlocked)?.owner
            val targetEmpId = conversation.participantIdsCsv.split(",").firstOrNull { it != CompanySeeder.OWNER_ID && it != "ALL" && it.isNotBlank() }
            val replyEmp = targetEmpId?.let { db.employeeDao().getById(it) }
            orchestrator.sendDirectMessage(conversation.id, owner?.id ?: CompanySeeder.OWNER_ID, owner?.displayName ?: "Owner", body.trim(), replyEmp)
            if (replyEmp != null) notifyOwnerOfEmployeeReply(conversation.id, replyEmp)
        }
    }

    fun requestAgentCollaboration(
        conversationId: String,
        initiatingEmployeeId: String,
        recipientEmployeeId: String,
        objective: String
    ) {
        viewModelScope.launch {
            runCatching {
                orchestrator.requestAgentCollaboration(
                    conversationId, initiatingEmployeeId, recipientEmployeeId, objective
                )
            }.onSuccess {
                val latest = db.communicationDao().getRecentMessagesInConversation(conversationId, 1).firstOrNull()
                if (latest != null && latest.senderId != CompanySeeder.OWNER_ID) {
                    val replyingEmployee = _uiState.value.employees.firstOrNull { it.id == latest.senderId }
                    if (replyingEmployee != null) notifyOwnerOfEmployeeReply(conversationId, replyingEmployee)
                }
                audit("AGENT_COLLABORATION_COMPLETED", "CONVERSATION", conversationId, "Ran an internal handoff between $initiatingEmployeeId and $recipientEmployeeId.")
                _snackbar.value = if (latest?.body?.startsWith("[FAILED]") == true) {
                    "Handoff was sent, but the receiving employee's AI provider failed. Check the conversation."
                } else {
                    "Employee handoff completed. Both agent responses are in the conversation."
                }
            }.onFailure { _snackbar.value = it.message ?: "Agent collaboration failed." }
        }
    }

    fun requestTeamCollaboration(
        conversationId: String,
        participantEmployeeIds: List<String>,
        objective: String
    ) {
        viewModelScope.launch {
            runCatching {
                orchestrator.requestTeamCollaboration(conversationId, participantEmployeeIds, objective)
            }.onSuccess { responses ->
                responses.map { it.senderId }.distinct().forEach { employeeId ->
                    val employee = _uiState.value.employees.firstOrNull { it.id == employeeId }
                    if (employee != null) notifyOwnerOfEmployeeReply(conversationId, employee)
                }
                audit(
                    "TEAM_COLLABORATION_COMPLETED",
                    "CONVERSATION",
                    conversationId,
                    "Completed a two-round quality review with ${participantEmployeeIds.size} agents and ${responses.size} responses."
                )
                _snackbar.value = "Team review completed: ${participantEmployeeIds.size} agents, ${responses.size} responses. Check the discussion for findings and disagreements."
            }.onFailure { error ->
                audit("TEAM_COLLABORATION_FAILED", "CONVERSATION", conversationId, "Team review failed after any persisted partial responses: ${error.message.orEmpty().take(300)}")
                _snackbar.value = error.message ?: "Team collaboration failed; review the conversation for completed responses."
            }
        }
    }

    fun openDepartmentChannel(departmentId: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { communicationManager.createDepartmentChannel(departmentId, CompanySeeder.OWNER_ID) }
                .onSuccess { onCreated(it.id) }
                .onFailure { _snackbar.value = it.message ?: "Could not open department channel." }
        }
    }

    fun openProjectChannel(projectId: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { communicationManager.createProjectChannel(projectId, CompanySeeder.OWNER_ID) }
                .onSuccess { onCreated(it.id) }
                .onFailure { _snackbar.value = it.message ?: "Could not open project channel." }
        }
    }

    fun openTaskDiscussion(taskId: String, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { communicationManager.createTaskDiscussion(taskId, CompanySeeder.OWNER_ID) }
                .onSuccess { onCreated(it.id) }
                .onFailure { _snackbar.value = it.message ?: "Could not open task discussion." }
        }
    }

    fun createGroupConversation(title: String, participantIds: List<String>, onCreated: (String) -> Unit) {
        viewModelScope.launch {
            runCatching {
                val companyId = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
                communicationManager.createGroup(companyId, title, CompanySeeder.OWNER_ID, participantIds)
            }.onSuccess { conversation ->
                audit("CONVERSATION_CREATED", "CONVERSATION", conversation.id, "Created group conversation ${conversation.title}.")
                _snackbar.value = "Group conversation created."
                onCreated(conversation.id)
            }.onFailure { _snackbar.value = it.message ?: "Could not create group conversation." }
        }
    }

    fun attachFileToConversation(conversation: ConversationEntity, uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val companyId = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
                val attachment = fileManager.importConversationAttachment(
                    uri = uri,
                    conversationId = conversation.id,
                    actorId = CompanySeeder.OWNER_ID,
                    companyId = companyId
                )
                db.knowledgeDao().upsertDeliverable(attachment)
                communicationManager.sendOwnerMessage(
                    conversation.id,
                    "Attachment: ${attachment.title}",
                    attachmentDeliverableId = attachment.id
                )
                audit("MESSAGE_ATTACHMENT_ADDED", "CONVERSATION", conversation.id, "Attached ${attachment.fileName} (${attachment.sizeBytes} bytes).")
            }.onSuccess { _snackbar.value = "Attachment sent." }
                .onFailure { _snackbar.value = it.message ?: "Could not attach file." }
        }
    }

    fun openConversationAttachment(deliverableId: String) {
        viewModelScope.launch {
            runCatching {
                val attachment = db.knowledgeDao().getDeliverable(deliverableId)
                    ?: throw IllegalArgumentException("Attachment not found.")
                require(attachment.format == "ATTACHMENT") { "This message does not contain an attachment." }
                val companyId = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
                val uri = fileManager.getShareUri(deliverableId, CompanySeeder.OWNER_ID, companyId)
                val mime = attachment.validationNotes.substringAfter("MIME:", "application/octet-stream").substringBefore(";")
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                app.startActivity(intent)
            }.onFailure { _snackbar.value = it.message ?: "Could not open attachment." }
        }
    }

    fun markConversationRead(conversationId: String) {
        viewModelScope.launch {
            runCatching { communicationManager.markRead(conversationId, CompanySeeder.OWNER_ID) }
        }
    }

    fun observeConversationMembers(conversationId: String): Flow<List<ConversationMemberEntity>> =
        db.communicationDao().observeMembers(conversationId)

    fun addConversationMember(conversationId: String, employeeId: String) {
        viewModelScope.launch {
            runCatching { communicationManager.addEmployee(conversationId, CompanySeeder.OWNER_ID, employeeId) }
                .onSuccess { audit("CONVERSATION_MEMBER_ADDED", "CONVERSATION", conversationId, "Added employee $employeeId.") }
                .onFailure { _snackbar.value = it.message ?: "Could not add member." }
        }
    }

    fun removeConversationMember(conversationId: String, employeeId: String) {
        viewModelScope.launch {
            runCatching { communicationManager.removeParticipant(conversationId, CompanySeeder.OWNER_ID, employeeId) }
                .onSuccess { audit("CONVERSATION_MEMBER_REMOVED", "CONVERSATION", conversationId, "Removed employee $employeeId.") }
                .onFailure { _snackbar.value = it.message ?: "Could not remove member." }
        }
    }

    fun toggleConversationArchive(conversationId: String, archived: Boolean) {
        viewModelScope.launch {
            runCatching { communicationManager.setArchived(conversationId, CompanySeeder.OWNER_ID, archived) }
                .onSuccess { audit("CONVERSATION_ARCHIVE_CHANGED", "CONVERSATION", conversationId, "Archived=$archived.") }
                .onFailure { _snackbar.value = it.message ?: "Could not update archive state." }
        }
    }

    fun toggleConversationMute(conversationId: String, muted: Boolean) {
        viewModelScope.launch {
            runCatching { communicationManager.setMuted(conversationId, CompanySeeder.OWNER_ID, muted) }
                .onSuccess { audit("CONVERSATION_MUTE_CHANGED", "CONVERSATION", conversationId, "Notifications muted=$muted.") }
                .onFailure { _snackbar.value = it.message ?: "Could not update notification preference." }
        }
    }

    fun renameConversation(conversationId: String, title: String) {
        viewModelScope.launch {
            runCatching { communicationManager.renameConversation(conversationId, CompanySeeder.OWNER_ID, title) }
                .onSuccess { audit("CONVERSATION_RENAMED", "CONVERSATION", conversationId, "Renamed conversation to $title.") }
                .onFailure { _snackbar.value = it.message ?: "Could not rename conversation." }
        }
    }

    fun observeMessageReactions(messageId: String): Flow<List<MessageReactionEntity>> =
        db.communicationDao().observeReactions(messageId)

    fun reactToMessage(messageId: String, reaction: String) {
        viewModelScope.launch {
            runCatching { communicationManager.toggleReaction(messageId, CompanySeeder.OWNER_ID, reaction) }
                .onFailure { _snackbar.value = it.message ?: "Could not update reaction." }
        }
    }

    fun editChatMessage(messageId: String, body: String) {
        viewModelScope.launch {
            runCatching { communicationManager.editOwnMessage(messageId, CompanySeeder.OWNER_ID, body) }
                .onFailure { _snackbar.value = it.message ?: "Could not edit message." }
        }
    }

    fun deleteChatMessage(messageId: String) {
        viewModelScope.launch {
            runCatching { communicationManager.deleteOwnMessage(messageId, CompanySeeder.OWNER_ID) }
                .onFailure { _snackbar.value = it.message ?: "Could not delete message." }
        }
    }

    fun pinChatMessage(messageId: String, pinned: Boolean) {
        viewModelScope.launch {
            runCatching { communicationManager.setPinned(messageId, CompanySeeder.OWNER_ID, pinned) }
                .onFailure { _snackbar.value = it.message ?: "Could not update pin." }
        }
    }

    fun startOrCreateDirectChat(employee: EmployeeEntity, onOpen: (String) -> Unit) {
        viewModelScope.launch {
            runCatching { communicationManager.ensureDirectConversation(employee) }
                .onSuccess(onOpen)
                .onFailure { _snackbar.value = it.message ?: "Could not open employee conversation." }
        }
    }

    fun callExecutiveMeeting(title: String, agenda: String, participantIds: List<String>) {
        viewModelScope.launch {
            orchestrator.scheduleMeeting(title, agenda, participantIds, "CONFERENCE")
            _snackbar.value = "Meeting started in Conference Room."
        }
    }

    fun endMeeting(meeting: MeetingEntity, ownerSummary: String = meeting.summary) {
        viewModelScope.launch {
            runCatching { orchestrator.completeMeeting(meeting, ownerSummary) }
                .onSuccess { _snackbar.value = "Meeting concluded. Invitation channel updated with the summary." }
                .onFailure { _snackbar.value = it.message ?: "Could not conclude meeting." }
        }
    }

    // --- Deliverables ---
    fun generateCustomReport(title: String, format: String, content: String) {
        viewModelScope.launch {
            val entity = when (format.uppercase()) {
                "PDF" -> fileManager.writePdfDeliverable(title, content.lines(), CompanySeeder.OWNER_ID, "dept-exec", null, null, content.take(180))
                "XLSX" -> {
                    val rows = _uiState.value.departments.map { d ->
                        listOf(d.name, d.code, d.annualBudget.toInt().toString(), d.spentBudget.toInt().toString(), _uiState.value.employees.count { it.departmentId == d.id }.toString())
                    }
                    fileManager.writeXlsxDeliverable(title, "Departments", listOf("Department", "Code", "Budget_USD", "Spent_USD", "Headcount"), rows, CompanySeeder.OWNER_ID, "dept-fin", null, null, "Department budget & headcount workbook.")
                }
                "CSV" -> {
                    val csv = buildString {
                        appendLine("Department,Code,AnnualBudgetUSD,SpentUSD,Headcount,Paused")
                        _uiState.value.departments.forEach { d ->
                            appendLine("\"${d.name}\",${d.code},${d.annualBudget},${d.spentBudget},${_uiState.value.employees.count { it.departmentId == d.id }},${d.isPaused}")
                        }
                    }
                    fileManager.writeTextDeliverable(title, "CSV", csv, CompanySeeder.OWNER_ID, "dept-fin", null, null, "Departments CSV export.")
                }
                else -> fileManager.writeTextDeliverable(title, format.uppercase(), content, CompanySeeder.OWNER_ID, "dept-exec", null, null, content.take(160))
            }.copy(companyId = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID)
            db.knowledgeDao().upsertDeliverable(entity)
            audit("DELIVERABLE_GENERATED", "DELIVERABLE", entity.id, "Generated ${entity.format}: ${entity.fileName}.")
            _snackbar.value = "Saved ${entity.fileName}."
        }
    }

    // --- Memory & AI Providers ---
    fun addCompanyMemory(title: String, category: String, content: String, accessLevel: String) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            db.knowledgeDao().upsertCompanyMemory(CompanyMemoryEntity("mem-${UUID.randomUUID().toString().take(8)}", cid, title.trim(), category, content.trim(), accessLevel, "OWNER_INPUT"))
            _snackbar.value = "Saved to company memory."
        }
    }

    fun archiveMemory(id: String) { viewModelScope.launch { db.knowledgeDao().archiveCompanyMemory(id) } }

    fun saveProviderConfig(provider: AiProviderEntity, newBaseUrl: String, newApiKey: String, enabled: Boolean) {
        viewModelScope.launch {
            val effectiveKey = if (newApiKey.isNotBlank()) {
                newApiKey.trim()
            } else {
                when (val secret = prefs.readEncryptedSecretResult(provider.secretKeyAlias)) {
                    is SecurityPreferences.SecretReadResult.Found -> secret.value
                    is SecurityPreferences.SecretReadResult.Missing -> ""
                    is SecurityPreferences.SecretReadResult.Corrupted -> {
                        if (enabled && provider.requiresApiKey) {
                            _snackbar.value = "Stored API key is corrupted (${secret.reason}). Enter a new key to replace it."
                            return@launch
                        }
                        ""
                    }
                    is SecurityPreferences.SecretReadResult.KeystoreUnavailable -> {
                        if (enabled && provider.requiresApiKey) {
                            _snackbar.value = "Keystore unavailable (${secret.reason}). Reset credentials before enabling."
                            return@launch
                        }
                        ""
                    }
                }
            }
            val valid = com.example.engine.ai.ProviderUrlValidator.validate(newBaseUrl.ifBlank { provider.baseUrl }, effectiveKey.isNotBlank())
            if (enabled && provider.providerType != "LOCAL_ENGINE" && valid.isFailure) {
                _snackbar.value = "Blocked: ${valid.exceptionOrNull()?.message}"
                return@launch
            }
            if (newApiKey.isNotBlank() && provider.secretKeyAlias.isNotBlank()) {
                try {
                    prefs.storeEncryptedSecret(provider.secretKeyAlias, newApiKey.trim())
                } catch (e: Exception) {
                    _snackbar.value = "Unable to store key securely: ${e.message ?: "Keystore error"}"
                    return@launch
                }
            }
            db.aiRegistryDao().upsertProvider(provider.copy(baseUrl = newBaseUrl.trim(), isEnabled = enabled))
            audit("AI_PROVIDER_UPDATED", "PROVIDER", provider.id, "Updated ${provider.name} (enabled=$enabled).", "WARN")
            refreshCredentialHealth()
            _snackbar.value = "Saved ${provider.name}."
        }
    }

    fun testProviderHealth(provider: AiProviderEntity) {
        viewModelScope.launch {
            val res = orchestrator.testProviderConnection(provider)
            _snackbar.value = "${provider.name}: ${res.status} — ${res.message}"
        }
    }

    fun selectActiveModel(modelId: String) {
        viewModelScope.launch { db.aiRegistryDao().setActiveModel(modelId); _snackbar.value = "Default model updated." }
    }

    fun assignModelToEmployee(employeeId: String, modelId: String) {
        viewModelScope.launch {
            db.employeeDao().getById(employeeId)?.let {
                db.employeeDao().update(it.copy(modelId = modelId))
                _snackbar.value = "Assigned model to ${it.name}."
            }
        }
    }

    fun updateOfficeConfig(renderMode: String, enable3D: Boolean, showLabels: Boolean) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val diag = app.godotSyncManager.diagnostics()
            val godotActive = diag.godotClassFound && diag.pckAssetFound
            db.governanceDao().upsertOfficeConfig(
                OfficeConfigurationEntity(
                    cid,
                    renderMode,
                    enable3D,
                    showLabels = showLabels,
                    godotModuleEnabled = godotActive
                )
            )
            app.godotSyncManager.setRenderMode(renderMode)
            orchestrator.emitOfficeEvent(
                OfficeEventType.OFFICE_CONFIG_UPDATED,
                "emp-ceo",
                "EXEC_SUITE",
                "Render: $renderMode",
                metadata = mapOf("renderMode" to renderMode, "enable3D" to enable3D.toString(), "showLabels" to showLabels.toString())
            )
        }
    }

    fun onOfficeScreenVisible() {
        viewModelScope.launch {
            val snap = orchestrator.buildOfficeSnapshot()
            _uiState.update { it.copy(officeSnapshot = snap, bridgeDiagnostics = app.godotSyncManager.diagnostics()) }
            app.godotSyncManager.onOfficeVisible(snap)
        }
    }

    fun onOfficeScreenHidden() {
        app.godotSyncManager.onOfficeHidden()
    }

    fun resyncOffice() {
        viewModelScope.launch {
            val snap = orchestrator.buildOfficeSnapshot()
            val ok = app.godotSyncManager.triggerFullResync(snap, reason = "owner_manual_resync")
            _uiState.update { it.copy(officeSnapshot = snap, bridgeDiagnostics = app.godotSyncManager.diagnostics()) }
            _snackbar.value = if (ok) "Virtual HQ synchronized (${snap.zones.size} zones, ${snap.avatars.size} staff)." else "Office resync failed — see diagnostics."
        }
    }

    fun focusOfficeZone(zoneId: String) = app.godotSyncManager.focusZone(zoneId)
    fun followOfficeEmployee(employeeId: String?) = app.godotSyncManager.followEmployee(employeeId)
    fun resetOfficeCamera() = app.godotSyncManager.resetCamera()

    fun toggleAutomation(auto: AutomationEntity) {
        viewModelScope.launch {
            val next = !auto.isEnabled
            db.governanceDao().setAutomationEnabled(auto.id, next)
            if (next) {
                app.workScheduler.scheduleAutomation(auto.copy(isEnabled = true))
            } else {
                app.workScheduler.cancelAutomation(auto.id)
            }
        }
    }

    fun updateMaxConcurrency(newMax: Int) {
        viewModelScope.launch {
            val effective = orchestrator.setMaxConcurrency(newMax)
            _uiState.update { it.copy(effectiveConcurrencyLimit = effective) }
            audit("CONCURRENCY_UPDATED", "COMPANY", _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID, "Set maxConcurrency=$newMax (effective device limit=$effective).")
            _snackbar.value = "Max concurrency set to $newMax (effective: $effective on this device)."
        }
    }

    fun markNotificationsRead() { viewModelScope.launch { db.governanceDao().markAllNotificationsRead() } }

    suspend fun createBackupBytes(password: String): ByteArray {
        val (bytes, meta) = app.backupManager.createEncryptedBackupBytes(password)
        audit("BACKUP_CREATED", "BACKUP", meta.id, "Encrypted v8 backup (${meta.sizeBytes} bytes).")
        _snackbar.value = "Encrypted v8 backup created."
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
            _snackbar.value = "Backup v${preview.schemaVersion} restored."
        }
    }

    fun dismissRestorePreview() { _restorePreview.value = null }

    // ==================== M9 Autonomous Workforce & Intelligence Actions ====================

    fun refreshOperationalSummary() {
        viewModelScope.launch {
            runCatching {
                orchestrator.managementIntelligence.buildCompanyOperationalSummary()
            }.onSuccess { summary ->
                _uiState.update { it.copy(operationalSummary = summary) }
                _snackbar.value = "Operational intelligence updated (${summary.warnings.size} warning(s))."
            }.onFailure { err ->
                _snackbar.value = "Summary error: ${err.message}"
            }
        }
    }

    fun updateCollaborationLimits(maxRounds: Int, maxTokens: Int, consensusThreshold: Float) {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            val current = orchestrator.discussionEngine.getOrCreateLimits(cid)
            val updated = current.copy(
                maxDiscussionRounds = maxRounds.coerceIn(1, 8),
                maxDiscussionTokens = maxTokens.coerceIn(300, 32_000),
                consensusThreshold = consensusThreshold.coerceIn(0.5f, 1.0f),
                updatedAt = System.currentTimeMillis()
            )
            db.m9Dao().upsertCollaborationLimits(updated)
            _uiState.update { it.copy(collaborationLimits = updated) }
            audit("COLLAB_LIMITS_UPDATED", "COMPANY", cid, "Rounds=${updated.maxDiscussionRounds}, tokens=${updated.maxDiscussionTokens}, threshold=${updated.consensusThreshold}.")
            _snackbar.value = "Collaboration limits saved."
        }
    }

    fun startCrossDepartmentDiscussion(title: String, objective: String, participantIds: List<String>) {
        viewModelScope.launch {
            val initiator = participantIds.firstOrNull() ?: return@launch
            runCatching {
                val disc = orchestrator.discussionEngine.startDiscussion(
                    title = title,
                    objective = objective,
                    initiatorEmployeeId = initiator,
                    participantIds = participantIds
                )
                orchestrator.discussionEngine.runDiscussionRound(disc.id)
            }.onSuccess { result ->
                refreshOperationalSummary()
                _snackbar.value = result.reason
            }.onFailure { err ->
                _snackbar.value = "Discussion failed: ${err.message}"
            }
        }
    }

    fun advanceDiscussionRound(discussionId: String) {
        viewModelScope.launch {
            runCatching {
                orchestrator.discussionEngine.runDiscussionRound(discussionId)
            }.onSuccess { result ->
                refreshOperationalSummary()
                _snackbar.value = result.reason
            }.onFailure { err ->
                _snackbar.value = "Round failed: ${err.message}"
            }
        }
    }

    fun dissolveTeam(teamId: String) {
        viewModelScope.launch {
            runCatching {
                orchestrator.agentCommEngine.dissolveTeam(teamId, CompanySeeder.OWNER_ID)
            }.onSuccess {
                _snackbar.value = "Team dissolved."
            }.onFailure { err ->
                _snackbar.value = "Could not dissolve team: ${err.message}"
            }
        }
    }

    fun replaceDepartmentManager(departmentId: String, newManagerEmployeeId: String) {
        viewModelScope.launch {
            runCatching {
                orchestrator.workforceManager.replaceDepartmentManager(departmentId, newManagerEmployeeId, CompanySeeder.OWNER_ID)
            }.onSuccess { dept ->
                refreshOperationalSummary()
                _snackbar.value = "Updated leadership for ${dept.name}."
            }.onFailure { err ->
                _snackbar.value = "Leadership update failed: ${err.message}"
            }
        }
    }

    // ==================== M10 Autonomous Operations & Workflow Actions ====================

    fun createWorkflowFromTemplate(templateId: String, title: String, objective: String = "") {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            orchestrator.workflowEngine.createFromTemplate(
                companyId = cid,
                templateId = templateId,
                title = title,
                objective = objective.ifBlank { "Created by Owner from Operations Center template." }
            ).onSuccess { wf ->
                refreshOperationsMetrics()
                _snackbar.value = "Workflow '${wf.title}' ready."
            }.onFailure { err ->
                _snackbar.value = "Template error: ${err.message}"
            }
        }
    }

    fun runWorkflow(workflowId: String) {
        viewModelScope.launch {
            val outcome = orchestrator.workflowEngine.executeWorkflow(workflowId)
            refreshOperationsMetrics()
            _snackbar.value = "Workflow ${outcome.finalStatus}: ${outcome.stepsCompleted}/${outcome.stepsTotal} steps."
        }
    }

    fun pauseWorkflow(workflowId: String) {
        viewModelScope.launch {
            orchestrator.workflowEngine.pauseWorkflow(workflowId)
            refreshOperationsMetrics()
            _snackbar.value = "Workflow paused."
        }
    }

    fun resumeWorkflow(workflowId: String) {
        viewModelScope.launch {
            orchestrator.workflowEngine.resumeWorkflow(workflowId)
            val outcome = orchestrator.workflowEngine.executeWorkflow(workflowId)
            refreshOperationsMetrics()
            _snackbar.value = "Workflow resumed -> ${outcome.finalStatus}."
        }
    }

    fun cancelWorkflow(workflowId: String) {
        viewModelScope.launch {
            orchestrator.workflowEngine.cancelWorkflow(workflowId)
            app.workScheduler.cancelWorkflow(workflowId)
            refreshOperationsMetrics()
            _snackbar.value = "Workflow cancelled."
        }
    }

    fun retryWorkflow(workflowId: String) {
        viewModelScope.launch {
            orchestrator.workflowEngine.retryWorkflow(workflowId)
            val outcome = orchestrator.workflowEngine.executeWorkflow(workflowId)
            refreshOperationsMetrics()
            _snackbar.value = "Workflow retried -> ${outcome.finalStatus}."
        }
    }

    fun submitDeliverableReview(
        deliverableId: String,
        verdict: ReviewVerdict,
        feedback: String,
        workflowId: String? = null,
        stepId: String? = null,
        checks: QualityCheckBundle = QualityCheckBundle()
    ) {
        viewModelScope.launch {
            orchestrator.qualityAndLearning.submitDeliverableReview(
                deliverableId = deliverableId,
                reviewerId = CompanySeeder.OWNER_ID,
                verdict = verdict,
                checks = checks,
                feedback = feedback,
                workflowId = workflowId,
                stepId = stepId
            ).onSuccess {
                refreshOperationsMetrics()
                _snackbar.value = "Review recorded: ${it.verdict}."
            }.onFailure { err ->
                _snackbar.value = "Review failed: ${err.message}"
            }
        }
    }

    fun approveLearningRecord(recordId: String, approve: Boolean) {
        viewModelScope.launch {
            orchestrator.qualityAndLearning.approveAndPromoteLearning(
                recordId = recordId,
                approverId = CompanySeeder.OWNER_ID,
                approve = approve
            ).onSuccess {
                refreshOperationsMetrics()
                _snackbar.value = if (approve) "Learning promoted to company memory." else "Learning candidate rejected."
            }.onFailure { err ->
                _snackbar.value = "Learning action failed: ${err.message}"
            }
        }
    }

    fun refreshOperationsMetrics() {
        viewModelScope.launch {
            val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
            runCatching { orchestrator.operationsMetrics.computeSnapshot(cid) }
                .onSuccess { snap -> _uiState.update { it.copy(operationsMetrics = snap) } }
        }
    }

    fun refreshCredentialHealth() {
        viewModelScope.launch {
            ownerScoped(flow {
                val providers = runCatching { db.aiRegistryDao().getProviders() }.getOrDefault(emptyList())
                val aliases = providers
                    .filter { it.requiresApiKey && it.secretKeyAlias.isNotBlank() }
                    .map { it.secretKeyAlias to "${it.name} API Key" } +
                    listOf(SecurityPreferences.EMAIL_API_KEY_ALIAS to "Outbound Email API Key")
                emit(runCatching { prefs.diagnoseCredentialHealth(aliases) }.getOrDefault(emptyList()))
            }).collect { entries -> _uiState.update { it.copy(credentialHealth = entries) } }
        }
    }

    fun refreshConnectors() {
        viewModelScope.launch {
            ownerScoped(flow {
                val descriptors = runCatching { orchestrator.externalConnectorRegistry.healthCheckAll() }
                    .getOrDefault(orchestrator.externalConnectorRegistry.listDescriptors())
                val emailCfg = runCatching { prefs.readEmailConnectorConfig() }
                    .getOrDefault(SecurityPreferences.EmailConnectorConfig())
                emit(descriptors to emailCfg)
            }).collect { (descriptors, emailCfg) ->
                _uiState.update { it.copy(connectorDescriptors = descriptors, emailConnectorConfig = emailCfg) }
            }
        }
    }
    fun saveEmailConnectorConfig(endpointUrl: String, fromAddress: String, apiKey: String, enabled: Boolean) {
        viewModelScope.launch {
            val cleanUrl = endpointUrl.trim()
            val cleanFrom = fromAddress.trim()
            if (enabled) {
                val urlCheck = com.example.engine.ai.ProviderUrlValidator.validate(cleanUrl, hasApiKey = true, resolveDns = false)
                if (urlCheck.isFailure) {
                    _snackbar.value = "Blocked: ${urlCheck.exceptionOrNull()?.message}"
                    return@launch
                }
                if (urlCheck.getOrThrow().scheme.lowercase() != "https") {
                    _snackbar.value = "Blocked: Email API endpoint must use HTTPS."
                    return@launch
                }
                if (!cleanFrom.contains("@") || !cleanFrom.substringAfter("@").contains(".")) {
                    _snackbar.value = "Enter a valid sender email address before enabling."
                    return@launch
                }
            }
            if (apiKey.isNotBlank()) {
                try {
                    prefs.storeEncryptedSecret(SecurityPreferences.EMAIL_API_KEY_ALIAS, apiKey.trim())
                } catch (e: Exception) {
                    _snackbar.value = "Unable to store Email API key: ${e.message ?: "Keystore error"}"
                    return@launch
                }
            }
            prefs.saveEmailConnectorConfig(cleanUrl, cleanFrom, enabled)
            audit("EMAIL_CONNECTOR_UPDATED", "CONNECTOR", "connector.email", "Updated Email API connector (enabled=$enabled).", "WARN")
            refreshCredentialHealth()
            refreshConnectors()
            _snackbar.value = if (enabled) "Outbound Email connector saved (Owner approval still required)." else "Outbound Email connector disabled."
        }
    }

    fun resetEncryptedCredentialsAndRotateKey() {
        viewModelScope.launch {
            runCatching { prefs.resetEncryptedSecretsAndRotateKey() }
                .onSuccess { cleared ->
                    audit("KEYSTORE_CREDENTIALS_RESET", "SECURITY", "keystore", "Cleared $cleared encrypted secret(s) and rotated master key.", "WARN")
                    refreshCredentialHealth()
                    refreshConnectors()
                    _snackbar.value = "Cleared $cleared encrypted secret(s) and rotated Keystore key."
                }
                .onFailure { err ->
                    _snackbar.value = "Credential reset failed: ${err.message ?: "Keystore error"}"
                }
        }
    }

    private suspend fun audit(action: String, targetType: String, targetId: String, details: String, severity: String = "INFO") {
        val cid = _uiState.value.company?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
        val owner = (_authGate.value as? AuthGateState.Unlocked)?.owner
        db.governanceDao().insertAuditLog(AuditLogEntity(UUID.randomUUID().toString(), cid, owner?.id ?: CompanySeeder.OWNER_ID, owner?.displayName ?: "Owner", action, targetType, targetId, details, severity))
    }
}
