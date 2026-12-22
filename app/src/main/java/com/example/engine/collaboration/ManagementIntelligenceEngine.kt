package com.example.engine.collaboration

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import com.example.engine.orchestrator.TaskStateMachine
import java.util.UUID

data class DepartmentOperationalReport(
    val departmentId: String,
    val departmentName: String,
    val managerName: String,
    val activeEmployees: Int,
    val paused: Boolean,
    val activeTasks: Int,
    val completedTasks: Int,
    val blockedTasks: Int,
    val failedTasks: Int,
    val reviewTasks: Int,
    val bottlenecks: List<String>,
    val recommendation: String
)

data class AiOriginBreakdown(
    val realLocalLlmCount: Int,
    val remoteLlmCount: Int,
    val deterministicOfflineCount: Int
)

data class CompanyOperationalSummary(
    val activeEmployees: Int,
    val activeDepartments: Int,
    val activeProjects: Int,
    val tasksInProgress: Int,
    val tasksCompleted: Int,
    val tasksBlocked: Int,
    val tasksInReview: Int,
    val pendingApprovals: Int,
    val activeDiscussions: Int,
    val activeTeams: Int,
    val activeMeetings: Int,
    val knowledgeConflicts: Int,
    val aiOrigins: AiOriginBreakdown,
    val departmentReports: List<DepartmentOperationalReport>,
    val resourceConflicts: List<String>,
    val warnings: List<String>,
    val generatedAt: Long
)

/**
 * M9 manager & executive intelligence engine.
 *
 * Strictly grounded in persisted Room records — zero fabricated metrics or fake AI activity.
 * Enforces:
 * - Managers supervise workloads, detect bottlenecks, request independent reviews/revisions,
 *   escalate conflicts, and compile department reports.
 * - Executives/CEO coordinate cross-department resources and produce company-wide briefings
 *   WITHOUT ever bypassing Owner approval requirements.
 */
class ManagementIntelligenceEngine(
    private val db: SardenaDatabase,
    private val workforceManager: WorkforceManager,
    private val knowledgeService: OrganizationalKnowledgeService,
    private val godotSyncManager: GodotBridgeSyncManager? = null
) {
    suspend fun buildDepartmentReport(departmentId: String): DepartmentOperationalReport {
        val dept = db.departmentDao().getById(departmentId)
            ?: throw IllegalArgumentException("Department not found: $departmentId")
        val manager = workforceManager.findDepartmentManager(departmentId)
        val employees = db.employeeDao().getByDepartment(departmentId)
            .filter { it.status !in setOf("SUSPENDED", "ARCHIVED") }
        val tasks = db.taskDao().getAll().filter { it.departmentId == departmentId }

        val activeTasks = tasks.filter {
            it.status in setOf(TaskStatus.QUEUED.name, TaskStatus.ACCEPTED.name, TaskStatus.IN_PROGRESS.name, TaskStatus.REVISION.name, TaskStatus.WAITING_FOR_DEPENDENCY.name)
        }
        val completed = tasks.count { it.status == TaskStatus.COMPLETED.name }
        val blocked = tasks.count { it.status == TaskStatus.BLOCKED.name }
        val failed = tasks.count { it.status == TaskStatus.FAILED.name }
        val inReview = tasks.count { it.status == TaskStatus.REVIEW.name }

        val bottlenecks = mutableListOf<String>()
        if (dept.isPaused) bottlenecks.add("Department is paused.")
        if (employees.isEmpty()) bottlenecks.add("No active employees assigned.")
        if (manager == null) bottlenecks.add("No explicit active manager assigned.")
        if (blocked > 0) bottlenecks.add("$blocked task(s) blocked waiting for assistance or dependency.")
        if (failed > 0) bottlenecks.add("$failed failed task(s) require retry or escalation.")
        if (employees.isNotEmpty()) {
            val loads = activeTasks.groupingBy { it.assigneeId }.eachCount()
            val overloaded = employees.filter { (loads[it.id] ?: 0) >= 4 }
            overloaded.forEach { bottlenecks.add("${it.name} carries ${loads[it.id]} active tasks.") }
        }

        val rec = when {
            dept.isPaused -> "Resume department when Owner approves continuation."
            employees.isEmpty() -> "Staff department before assigning new directives."
            blocked > 0 -> "Prioritize clearing blocked dependencies or escalate to CEO."
            failed > 0 -> "Review failure logs and trigger bounded retry or reassignment."
            inReview > 0 -> "Complete independent peer/manager verification for $inReview task(s)."
            else -> "Department operating within healthy workload bounds."
        }

        return DepartmentOperationalReport(
            departmentId = dept.id,
            departmentName = dept.name,
            managerName = manager?.name ?: "Unassigned",
            activeEmployees = employees.size,
            paused = dept.isPaused,
            activeTasks = activeTasks.size,
            completedTasks = completed,
            blockedTasks = blocked,
            failedTasks = failed,
            reviewTasks = inReview,
            bottlenecks = bottlenecks,
            recommendation = rec
        )
    }

    suspend fun buildCompanyOperationalSummary(
        now: Long = System.currentTimeMillis()
    ): CompanyOperationalSummary {
        val company = db.companyDao().getPrimaryCompany()
            ?: throw IllegalStateException("Company is not initialized.")
        val depts = db.departmentDao().getAll().filter { it.companyId == company.id }
        val emps = db.employeeDao().getAll().filter { it.companyId == company.id && it.status !in setOf("ARCHIVED") }
        val activeEmps = emps.filter { it.status !in setOf("SUSPENDED", "ARCHIVED") }
        val projects = db.projectDao().getAll().filter { it.companyId == company.id }
        val tasks = db.taskDao().getAll().filter { it.companyId == company.id }
        val approvals = db.governanceDao().getAllApprovals().filter { it.companyId == company.id }
        val discussions = db.m9Dao().getAllDiscussions().filter { it.companyId == company.id }
        val teams = db.m9Dao().getAllTeams().filter { it.companyId == company.id && it.status == "ACTIVE" }
        val meetings = db.communicationDao().getMeetings().filter { it.companyId == company.id && it.status == "ACTIVE" }
        val providers = db.aiRegistryDao().getProviders()
        val contributions = db.m9Dao().getAllContributions()
        val executions = db.taskDao().getAllExecutions()
        val conflicts = knowledgeService.detectConflicts(company.id)

        val deptReports = depts.map { buildDepartmentReport(it.id) }

        val resourceConflicts = mutableListOf<String>()
        val openTasksByEmp = tasks.filter {
            it.status in setOf(TaskStatus.IN_PROGRESS.name, TaskStatus.QUEUED.name, TaskStatus.REVISION.name, TaskStatus.BLOCKED.name)
        }.groupBy { it.assigneeId }
        openTasksByEmp.forEach { (empId, empTasks) ->
            val distinctDepts = empTasks.map { it.departmentId }.distinct()
            if (distinctDepts.size >= 2) {
                val empName = emps.firstOrNull { it.id == empId }?.name ?: empId
                resourceConflicts.add("$empName is double-booked across ${distinctDepts.size} departments (${empTasks.size} open tasks).")
            }
        }

        val warnings = mutableListOf<String>()
        if (company.isPaused) warnings.add("Emergency Stop is active — autonomous execution halted.")
        val failingProviders = providers.filter { it.isEnabled && it.healthStatus in setOf("UNREACHABLE", "AUTH_ERROR", "INVALID_URL") }
        failingProviders.forEach { warnings.add("Provider '${it.name}' status: ${it.healthStatus}.") }
        val pendingApprCount = approvals.count { it.status == "PENDING" }
        if (pendingApprCount > 0) warnings.add("$pendingApprCount approval request(s) awaiting human Owner sign-off.")
        val escalatedDisc = discussions.count { it.status == "ESCALATED" }
        if (escalatedDisc > 0) warnings.add("$escalatedDisc discussion(s) escalated without consensus.")
        if (conflicts.isNotEmpty()) warnings.add("${conflicts.size} organizational knowledge conflict(s) detected.")

        val origins = executions.map { it.executionOrigin } + contributions.map { it.executionOrigin }
        val breakdown = AiOriginBreakdown(
            realLocalLlmCount = origins.count { it == "REAL_LOCAL_LLM" },
            remoteLlmCount = origins.count { it == "REMOTE_LLM" || it == "LLM_GENERATED" },
            deterministicOfflineCount = origins.count { it == "DETERMINISTIC_OFFLINE" }
        )

        return CompanyOperationalSummary(
            activeEmployees = activeEmps.size,
            activeDepartments = depts.count { !it.isPaused },
            activeProjects = projects.count { it.status !in setOf("COMPLETED", "CANCELLED") },
            tasksInProgress = tasks.count { it.status == TaskStatus.IN_PROGRESS.name },
            tasksCompleted = tasks.count { it.status == TaskStatus.COMPLETED.name },
            tasksBlocked = tasks.count { it.status == TaskStatus.BLOCKED.name },
            tasksInReview = tasks.count { it.status == TaskStatus.REVIEW.name },
            pendingApprovals = pendingApprCount,
            activeDiscussions = discussions.count { it.status in setOf("OPEN", "IN_PROGRESS") },
            activeTeams = teams.size,
            activeMeetings = meetings.size,
            knowledgeConflicts = conflicts.size,
            aiOrigins = breakdown,
            departmentReports = deptReports,
            resourceConflicts = resourceConflicts,
            warnings = warnings,
            generatedAt = now
        )
    }

    /**
     * Submits a task for independent peer/manager review.
     * Strictly prevents an agent from acting as its own independent reviewer.
     */
    suspend fun submitTaskForIndependentReview(
        taskId: String,
        reviewerEmployeeId: String,
        now: Long = System.currentTimeMillis()
    ): CapabilityCheckResult = db.withTransaction {
        val task = db.taskDao().getById(taskId)
            ?: return@withTransaction CapabilityCheckResult.Denied("Task not found: $taskId")
        val reviewer = db.employeeDao().getById(reviewerEmployeeId)
        val check = CapabilityGuard.checkIndependentReviewer(
            assigneeId = task.assigneeId,
            reviewer = reviewer,
            requiresIndependentReview = true
        )
        if (check is CapabilityCheckResult.Denied) return@withTransaction check
        TaskStateMachine.requireTransition(task.status, TaskStatus.REVIEW)
        db.taskDao().upsert(
            task.copy(
                status = TaskStatus.REVIEW.name,
                reviewerEmployeeId = reviewerEmployeeId,
                requiresIndependentReview = true,
                updatedAt = now
            )
        )
        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-rev-${task.id}-$now",
                type = OfficeEventType.REVIEW_REQUESTED,
                employeeId = reviewerEmployeeId,
                targetEmployeeId = task.assigneeId,
                targetZone = "DEPT_${task.departmentId.uppercase()}",
                label = "Reviewing: ${task.title.take(36)}",
                timestamp = now,
                departmentId = task.departmentId,
                taskId = task.id
            )
        )
        CapabilityCheckResult.Allowed
    }

    /**
     * Records an independent reviewer's decision (`APPROVED` -> COMPLETED, `REVISION` -> REVISION, `REJECTED` -> REJECTED).
     * Never allows self-verification when independent review is required.
     */
    suspend fun recordReviewDecision(
        taskId: String,
        reviewerId: String,
        decision: String, // APPROVED, REVISION, REJECTED
        notes: String,
        now: Long = System.currentTimeMillis()
    ): CapabilityCheckResult = db.withTransaction {
        val task = db.taskDao().getById(taskId)
            ?: return@withTransaction CapabilityCheckResult.Denied("Task not found: $taskId")
        val reviewer = if (reviewerId == CompanySeeder.OWNER_ID) null else db.employeeDao().getById(reviewerId)
        if (reviewerId != CompanySeeder.OWNER_ID) {
            val check = CapabilityGuard.checkIndependentReviewer(
                assigneeId = task.assigneeId,
                reviewer = reviewer,
                requiresIndependentReview = task.requiresIndependentReview
            )
            if (check is CapabilityCheckResult.Denied) return@withTransaction check
        }
        val target = when (decision.uppercase()) {
            "APPROVED" -> TaskStatus.COMPLETED
            "REVISION" -> TaskStatus.REVISION
            "REJECTED" -> TaskStatus.REJECTED
            else -> return@withTransaction CapabilityCheckResult.Denied("Invalid review decision: $decision")
        }
        if (task.requiresApproval && target == TaskStatus.COMPLETED) {
            return@withTransaction CapabilityCheckResult.Denied(
                "Task requires explicit Owner approval before completion; review alone cannot bypass Owner gate."
            )
        }
        TaskStateMachine.requireTransition(task.status, target)
        db.taskDao().upsert(
            task.copy(
                status = target.name,
                reviewerEmployeeId = reviewerId,
                resultSummary = if (notes.isNotBlank()) "${task.resultSummary}\n[Review by $reviewerId: ${decision.uppercase()}] $notes".trim() else task.resultSummary,
                completedAt = if (target == TaskStatus.COMPLETED) now else task.completedAt,
                updatedAt = now
            )
        )
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = task.companyId,
                actorId = reviewerId,
                actorName = reviewer?.name ?: "Owner",
                action = "TASK_REVIEW_${decision.uppercase()}",
                targetType = "TASK",
                targetId = task.id,
                details = notes.ifBlank { "Independent review outcome: ${decision.uppercase()}" },
                timestamp = now
            )
        )
        if (target == TaskStatus.REVISION) {
            godotSyncManager?.stampAndDispatch(
                OfficeEvent(
                    id = "evt-revise-${task.id}-$now",
                    type = OfficeEventType.REVISION_REQUESTED,
                    employeeId = reviewerId,
                    targetEmployeeId = task.assigneeId,
                    targetZone = "DEPT_${task.departmentId.uppercase()}",
                    label = "Revision requested: ${task.title.take(32)}",
                    timestamp = now,
                    departmentId = task.departmentId,
                    taskId = task.id
                )
            )
        }
        CapabilityCheckResult.Allowed
    }
}
