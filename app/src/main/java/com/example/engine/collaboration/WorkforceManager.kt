package com.example.engine.collaboration

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import java.util.UUID

/**
 * M9 dynamic organizational structure manager.
 *
 * Enforces:
 * - Unlimited departments & multiple executives/managers/employees per department.
 * - Never assumes the first employee in a department is its manager (uses explicit
 *   `DepartmentEntity.directorEmployeeId` and seniority/reporting graph).
 * - Cycle-free reporting hierarchy checks on promotion, reassignment, and manager replacement.
 * - Graceful retirement: archives employee and reassigns active tasks to qualified active peers.
 * - Workload-aware capability-based staffing excluding inactive/paused units.
 */
class WorkforceManager(private val db: SardenaDatabase) {

    data class EmployeeWorkload(
        val employee: EmployeeEntity,
        val activeTaskCount: Int,
        val blockedTaskCount: Int,
        val reviewTaskCount: Int
    )

    suspend fun findDepartmentManager(departmentId: String): EmployeeEntity? {
        val dept = db.departmentDao().getById(departmentId) ?: return null
        val members = db.employeeDao().getByDepartment(departmentId)
            .filter { it.status !in setOf("SUSPENDED", "ARCHIVED") }
        // 1. Explicit directorEmployeeId always wins (never assume first employee!)
        dept.directorEmployeeId?.let { dirId ->
            members.firstOrNull { it.id == dirId }?.let { return it }
            db.employeeDao().getById(dirId)
                ?.takeIf { it.status !in setOf("SUSPENDED", "ARCHIVED") }
                ?.let { return it }
        }
        // 2. Otherwise pick highest-ranking manager/director explicitly holding that role
        return members
            .filter { it.seniority in setOf("DIRECTOR", "MANAGER", "C_LEVEL") }
            .sortedWith(compareBy({ seniorityRank(it.seniority) }, { it.id }))
            .firstOrNull()
    }

    suspend fun getWorkloads(companyId: String): List<EmployeeWorkload> {
        val activeEmployees = db.employeeDao().getAll()
            .filter { it.companyId == companyId && it.status !in setOf("ARCHIVED") }
        val activeTasks = db.taskDao().getAll().filter {
            it.companyId == companyId && it.status !in setOf(
                TaskStatus.COMPLETED.name,
                TaskStatus.CANCELLED.name,
                TaskStatus.REJECTED.name
            )
        }
        return activeEmployees.map { emp ->
            val empTasks = activeTasks.filter { it.assigneeId == emp.id }
            EmployeeWorkload(
                employee = emp,
                activeTaskCount = empTasks.size,
                blockedTaskCount = empTasks.count { it.status == TaskStatus.BLOCKED.name },
                reviewTaskCount = empTasks.count { it.status == TaskStatus.REVIEW.name }
            )
        }
    }

    /**
     * Workload-aware, capability-based assignee selection excluding inactive employees
     * and paused departments.
     */
    suspend fun selectWorkloadBalancedAssignee(
        departmentId: String? = null,
        objectiveTokens: Set<String>,
        requiredToolsCsv: String = "",
        excludeEmployeeIds: Set<String> = emptySet(),
        maxActiveTasks: Int = 8
    ): EmployeeEntity? {
        val deptsById = db.departmentDao().getAll().associateBy { it.id }
        val allTasks = db.taskDao().getAll()
        val activeCountByEmp = allTasks
            .filter { it.status in setOf(TaskStatus.QUEUED.name, TaskStatus.ACCEPTED.name, TaskStatus.IN_PROGRESS.name, TaskStatus.REVISION.name, TaskStatus.BLOCKED.name) }
            .groupingBy { it.assigneeId }
            .eachCount()
        val requiredTools = CapabilityGuard.parseCsvSet(requiredToolsCsv)

        val candidates = db.employeeDao().getAll()
            .filter { it.seniority != "OWNER" && it.status !in setOf("SUSPENDED", "ARCHIVED") }
            .filter { it.id !in excludeEmployeeIds }
            .filter { departmentId == null || it.departmentId == departmentId }
            .filter { deptsById[it.departmentId]?.isPaused != true }
            .filter { emp ->
                if (requiredTools.isEmpty()) true
                else requiredTools.all { it in CapabilityGuard.parseCsvSet(emp.toolsCsv) }
            }
            .filter { (activeCountByEmp[it.id] ?: 0) < maxActiveTasks }

        return candidates.maxByOrNull { emp ->
            val hay = "${emp.skillsCsv} ${emp.jobTitle} ${emp.jobDescription}".lowercase()
            val skillHits = objectiveTokens.count { hay.contains(it) }
            val activeLoad = activeCountByEmp[emp.id] ?: 0
            val reliability = (emp.tasksCompleted - emp.tasksFailed).coerceIn(-3, 6)
            skillHits * 5 + reliability - activeLoad * 3
        }
    }

    suspend fun replaceDepartmentManager(
        departmentId: String,
        newManagerEmployeeId: String,
        actorId: String,
        now: Long = System.currentTimeMillis()
    ): DepartmentEntity = db.withTransaction {
        require(actorId == CompanySeeder.OWNER_ID || isExecutive(actorId)) {
            "Only the Owner or an executive can replace department leadership."
        }
        val dept = db.departmentDao().getById(departmentId)
            ?: throw IllegalArgumentException("Department not found: $departmentId")
        val newMgr = db.employeeDao().getById(newManagerEmployeeId)
            ?: throw IllegalArgumentException("Employee not found: $newManagerEmployeeId")
        require(newMgr.companyId == dept.companyId && newMgr.status !in setOf("SUSPENDED", "ARCHIVED")) {
            "New manager must be an active employee of the same company."
        }
        val allEmps = db.employeeDao().getAll()
        if (newMgr.departmentId != departmentId) {
            db.employeeDao().upsert(newMgr.copy(departmentId = departmentId))
        }
        val promotedMgr = db.employeeDao().getById(newManagerEmployeeId)!!
        val updatedSeniority = if (seniorityRank(promotedMgr.seniority) > seniorityRank("MANAGER")) "MANAGER" else promotedMgr.seniority
        db.employeeDao().upsert(promotedMgr.copy(seniority = updatedSeniority))
        db.departmentDao().setDirector(departmentId, newManagerEmployeeId)

        // Update reporting lines cleanly without introducing cycles
        val deptEmployees = allEmps.filter { it.departmentId == departmentId && it.id != newManagerEmployeeId && it.status != "ARCHIVED" }
        deptEmployees.forEach { member ->
            if (!CapabilityGuard.wouldCreateReportingCycle(member.id, newManagerEmployeeId, db.employeeDao().getAll())) {
                if (member.managerId == dept.directorEmployeeId || member.managerId.isNullOrBlank()) {
                    db.employeeDao().upsert(member.copy(managerId = newManagerEmployeeId))
                    db.relationshipDao().upsert(
                        ReportingRelationshipEntity(
                            id = "rel-${member.id}-$newManagerEmployeeId",
                            employeeId = member.id,
                            managerId = newManagerEmployeeId,
                            relationType = "DIRECT",
                            effectiveFrom = now
                        )
                    )
                }
            }
        }

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = dept.companyId,
                actorId = actorId,
                actorName = actorId,
                action = "MANAGER_REPLACED",
                targetType = "DEPARTMENT",
                targetId = departmentId,
                details = "Assigned ${newMgr.name} as leader of ${dept.name} (previous: ${dept.directorEmployeeId ?: "none"}).",
                timestamp = now
            )
        )
        db.departmentDao().getById(departmentId)!!
    }

    suspend fun promoteEmployee(
        employeeId: String,
        newSeniority: String,
        newJobTitle: String? = null,
        actorId: String,
        now: Long = System.currentTimeMillis()
    ): EmployeeEntity = db.withTransaction {
        require(actorId == CompanySeeder.OWNER_ID || isExecutive(actorId)) {
            "Only the Owner or an executive can promote employees."
        }
        val emp = db.employeeDao().getById(employeeId)
            ?: throw IllegalArgumentException("Employee not found: $employeeId")
        require(newSeniority.uppercase() != "OWNER") { "AI employees cannot be promoted to OWNER." }
        val updated = emp.copy(
            seniority = newSeniority.uppercase(),
            jobTitle = newJobTitle?.takeIf { it.isNotBlank() } ?: emp.jobTitle
        )
        db.employeeDao().upsert(updated)
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = emp.companyId,
                actorId = actorId,
                actorName = actorId,
                action = "EMPLOYEE_PROMOTED",
                targetType = "EMPLOYEE",
                targetId = employeeId,
                details = "Updated ${emp.name} seniority to ${updated.seniority} (${updated.jobTitle}).",
                timestamp = now
            )
        )
        updated
    }

    suspend fun reassignManagerSafe(
        employeeId: String,
        newManagerId: String?,
        actorId: String,
        now: Long = System.currentTimeMillis()
    ): CapabilityCheckResult = db.withTransaction {
        val emp = db.employeeDao().getById(employeeId)
            ?: return@withTransaction CapabilityCheckResult.Denied("Employee not found: $employeeId")
        val all = db.employeeDao().getAll()
        if (CapabilityGuard.wouldCreateReportingCycle(employeeId, newManagerId, all)) {
            return@withTransaction CapabilityCheckResult.Denied(
                "Rejected: assigning $newManagerId as manager of ${emp.name} would create a reporting cycle."
            )
        }
        db.employeeDao().upsert(emp.copy(managerId = newManagerId))
        db.relationshipDao().deleteForEmployee(employeeId)
        if (!newManagerId.isNullOrBlank()) {
            db.relationshipDao().upsert(
                ReportingRelationshipEntity(
                    id = "rel-$employeeId-$newManagerId",
                    employeeId = employeeId,
                    managerId = newManagerId,
                    relationType = "DIRECT",
                    effectiveFrom = now
                )
            )
        }
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = emp.companyId,
                actorId = actorId,
                actorName = actorId,
                action = "MANAGER_REASSIGNED",
                targetType = "EMPLOYEE",
                targetId = employeeId,
                details = "Updated ${emp.name} manager to ${newManagerId ?: "none"}.",
                timestamp = now
            )
        )
        CapabilityCheckResult.Allowed
    }

    /**
     * Gracefully retires an employee: archives them and reassigns their open tasks to the
     * best qualified active replacement in the same department (or flags ESCALATED if none).
     */
    suspend fun retireEmployee(
        employeeId: String,
        actorId: String,
        now: Long = System.currentTimeMillis()
    ): Int = db.withTransaction {
        require(actorId == CompanySeeder.OWNER_ID || isExecutive(actorId)) {
            "Only the Owner or an executive can retire employees."
        }
        val emp = db.employeeDao().getById(employeeId)
            ?: throw IllegalArgumentException("Employee not found: $employeeId")
        require(emp.seniority != "OWNER") { "The Owner cannot be retired." }

        db.employeeDao().upsert(emp.copy(status = "ARCHIVED", currentActivity = "Retired"))

        val openTasks = db.taskDao().getAll().filter {
            it.assigneeId == employeeId && it.status !in setOf(
                TaskStatus.COMPLETED.name,
                TaskStatus.CANCELLED.name,
                TaskStatus.REJECTED.name
            )
        }
        var reassigned = 0
        for (task in openTasks) {
            val tokens = "${task.title} ${task.description}".lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()
            val replacement = selectWorkloadBalancedAssignee(
                departmentId = task.departmentId,
                objectiveTokens = tokens,
                requiredToolsCsv = task.requiredToolsCsv,
                excludeEmployeeIds = setOf(employeeId)
            )
            if (replacement != null) {
                db.taskDao().upsert(task.copy(assigneeId = replacement.id, updatedAt = now))
                db.taskDao().upsertAssignment(
                    TaskAssignmentEntity(
                        id = "asgn-${UUID.randomUUID()}",
                        taskId = task.id,
                        employeeId = replacement.id,
                        assignedBy = actorId,
                        assignedAt = now
                    )
                )
                reassigned++
            } else {
                db.taskDao().upsert(
                    task.copy(
                        status = TaskStatus.ESCALATED.name,
                        blockerReason = "Assignee ${emp.name} retired with no qualified replacement in department.",
                        updatedAt = now
                    )
                )
            }
        }

        // Clear director pointer if this employee led a department
        db.departmentDao().getAll().filter { it.directorEmployeeId == employeeId }.forEach { dept ->
            db.departmentDao().setDirector(dept.id, null)
        }

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = emp.companyId,
                actorId = actorId,
                actorName = actorId,
                action = "EMPLOYEE_RETIRED",
                targetType = "EMPLOYEE",
                targetId = employeeId,
                details = "Retired ${emp.name}; reassigned $reassigned/${openTasks.size} open task(s).",
                severity = "WARN",
                timestamp = now
            )
        )
        reassigned
    }

    private suspend fun isExecutive(actorId: String): Boolean {
        val emp = db.employeeDao().getById(actorId) ?: return false
        return emp.seniority in setOf("C_LEVEL", "OWNER") && emp.status !in setOf("SUSPENDED", "ARCHIVED")
    }

    private fun seniorityRank(seniority: String): Int = when (seniority.uppercase()) {
        "OWNER" -> 0
        "C_LEVEL" -> 1
        "DIRECTOR" -> 2
        "MANAGER" -> 3
        "SENIOR" -> 4
        else -> 5
    }
}
