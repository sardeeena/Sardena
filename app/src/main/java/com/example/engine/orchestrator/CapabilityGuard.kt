package com.example.engine.orchestrator

import com.example.data.db.DepartmentEntity
import com.example.data.db.EmployeeEntity

sealed class CapabilityCheckResult {
    data object Allowed : CapabilityCheckResult()
    data class Denied(val reason: String) : CapabilityCheckResult()
}

/**
 * Enforces employee capabilities, tool grants, permissions, status, department pause state,
 * reporting hierarchy rules, and Owner-only approval boundaries before delegation or execution.
 *
 * Critical governance rules:
 * - Neither the CEO nor any AI employee can approve its own restricted actions.
 * - An employee cannot be assigned or execute work requiring tools/permissions it does not hold.
 * - A suspended/archived employee or paused department cannot execute tasks.
 * - Delegation honors reporting lines (except Owner/CEO who can delegate cross-department).
 */
object CapabilityGuard {

    val OWNER_ONLY_ACTIONS = setOf(
        "EXTERNAL_EMAIL",
        "PUBLISH_CONTENT",
        "FINANCIAL_TX",
        "PURCHASE",
        "HIRE_BUDGET",
        "DESTRUCTIVE_COMMAND",
        "CONTRACT_SIGNATURE",
        "DATA_EXPORT"
    )

    fun parseCsvSet(raw: String): Set<String> = raw
        .split(",")
        .map { it.trim().uppercase() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun checkEmployeeForTask(
        employee: EmployeeEntity,
        department: DepartmentEntity?,
        requiredToolsCsv: String = "",
        requiresApproval: Boolean = false,
        approvalActionType: String? = null
    ): CapabilityCheckResult {
        if (employee.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return CapabilityCheckResult.Denied("${employee.name} is ${employee.status} and cannot execute tasks.")
        }
        if (department?.isPaused == true) {
            return CapabilityCheckResult.Denied("Department ${department.name} is paused.")
        }
        val grantedTools = parseCsvSet(employee.toolsCsv)
        val requiredTools = parseCsvSet(requiredToolsCsv)
        val missingTools = requiredTools.filter { it !in grantedTools }
        if (missingTools.isNotEmpty()) {
            return CapabilityCheckResult.Denied(
                "${employee.name} lacks required tool permission(s): ${missingTools.joinToString()}."
            )
        }
        // Check restricted action permissions: AI employees may draft, never self-approve or bypass Owner gate
        if (approvalActionType != null && approvalActionType.uppercase() in OWNER_ONLY_ACTIONS && !requiresApproval) {
            return CapabilityCheckResult.Denied(
                "Action $approvalActionType requires explicit Owner approval and cannot run ungated."
            )
        }
        return CapabilityCheckResult.Allowed
    }

    /**
     * Checks whether [delegator] is authorized to delegate work to [assignee].
     * Owner and C_LEVEL can delegate across the company; Directors/Managers may delegate
     * within their department or to direct/indirect reports.
     */
    fun checkDelegationAuthority(
        delegator: EmployeeEntity?,
        assignee: EmployeeEntity,
        allEmployees: List<EmployeeEntity>
    ): CapabilityCheckResult {
        if (delegator == null) return CapabilityCheckResult.Allowed
        if (assignee.seniority == "OWNER") {
            return CapabilityCheckResult.Denied("AI employees cannot delegate tasks to the human Owner.")
        }
        if (delegator.seniority in setOf("OWNER", "C_LEVEL")) {
            return CapabilityCheckResult.Allowed
        }
        if (delegator.id == assignee.id) return CapabilityCheckResult.Allowed
        if (isDescendantReport(delegator.id, assignee.id, allEmployees)) {
            return CapabilityCheckResult.Allowed
        }
        if (delegator.seniority in setOf("DIRECTOR", "MANAGER") && delegator.departmentId == assignee.departmentId) {
            return CapabilityCheckResult.Allowed
        }
        return CapabilityCheckResult.Denied(
            "${delegator.name} (${delegator.seniority}) does not have reporting authority over ${assignee.name}."
        )
    }

    /**
     * Verifies an approval decision actor. Strictly forbids the CEO or any AI employee
     * from approving restricted actions — only the human Owner may approve.
     */
    fun checkCanApproveAction(actorId: String, actorSeniority: String?): CapabilityCheckResult {
        return if (actorSeniority.equals("OWNER", ignoreCase = true) || actorId.equals("owner-primary", ignoreCase = true)) {
            CapabilityCheckResult.Allowed
        } else {
            CapabilityCheckResult.Denied("Only the human Owner may approve restricted actions. CEO/AI self-approval is prohibited.")
        }
    }

    private fun isDescendantReport(
        managerId: String,
        targetEmployeeId: String,
        allEmployees: List<EmployeeEntity>
    ): Boolean {
        val byId = allEmployees.associateBy { it.id }
        var current = byId[targetEmployeeId]
        val visited = mutableSetOf<String>()
        while (current?.managerId != null && current.id !in visited) {
            visited.add(current.id)
            if (current.managerId == managerId) return true
            current = byId[current.managerId]
        }
        return false
    }

    /**
     * Ranks candidate employees for a department/task based on skill match, tool availability,
     * active status, and historical completion reliability (never capping department size).
     */
    fun selectBestAssignee(
        candidates: List<EmployeeEntity>,
        objectiveTokens: Set<String>,
        requiredToolsCsv: String = ""
    ): EmployeeEntity? {
        val requiredTools = parseCsvSet(requiredToolsCsv)
        return candidates
            .filter { it.seniority != "OWNER" && it.status !in setOf("ARCHIVED", "SUSPENDED") }
            .filter { emp ->
                if (requiredTools.isEmpty()) true
                else requiredTools.all { it in parseCsvSet(emp.toolsCsv) }
            }
            .maxByOrNull { emp ->
                val haystack = "${emp.skillsCsv} ${emp.jobTitle} ${emp.jobDescription}".lowercase()
                val skillHits = objectiveTokens.count { haystack.contains(it) }
                val seniorityBonus = when (emp.seniority) {
                    "DIRECTOR" -> 3
                    "MANAGER" -> 2
                    "SENIOR" -> 2
                    "C_LEVEL" -> 1
                    else -> 0
                }
                val reliabilityBonus = (emp.tasksCompleted - emp.tasksFailed).coerceIn(-3, 5)
                skillHits * 4 + seniorityBonus + reliabilityBonus
            }
    }

    /**
     * M9: Enforces that an independent reviewer is active and strictly distinct from the assignee.
     */
    fun checkIndependentReviewer(
        assigneeId: String,
        reviewer: EmployeeEntity?,
        requiresIndependentReview: Boolean
    ): CapabilityCheckResult {
        if (!requiresIndependentReview) return CapabilityCheckResult.Allowed
        if (reviewer == null) {
            return CapabilityCheckResult.Denied("Independent review requires an assigned active reviewer.")
        }
        if (reviewer.id == assigneeId) {
            return CapabilityCheckResult.Denied("Self-verification is forbidden when independent review is required.")
        }
        if (reviewer.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return CapabilityCheckResult.Denied("Reviewer ${reviewer.name} is ${reviewer.status} and cannot verify work.")
        }
        return CapabilityCheckResult.Allowed
    }

    /**
     * M9: Detects circular reporting/delegation relationships before assigning managerId or delegating.
     */
    fun wouldCreateReportingCycle(
        employeeId: String,
        proposedManagerId: String?,
        allEmployees: List<EmployeeEntity>
    ): Boolean {
        if (proposedManagerId.isNullOrBlank()) return false
        if (employeeId == proposedManagerId) return true
        val managerById = allEmployees.associateBy({ it.id }, { it.managerId })
        var cursor: String? = proposedManagerId
        val visited = mutableSetOf<String>()
        while (!cursor.isNullOrBlank()) {
            if (cursor == employeeId) return true
            if (!visited.add(cursor)) return true
            cursor = managerById[cursor]
        }
        return false
    }

    /**
     * M9: Detects circular task dependency graphs before inserting a new dependency edge.
     */
    fun wouldCreateTaskDependencyCycle(
        taskId: String,
        dependsOnTaskId: String,
        existingEdges: List<Pair<String, String>>
    ): Boolean {
        if (taskId == dependsOnTaskId) return true
        val adj = mutableMapOf<String, MutableList<String>>()
        existingEdges.forEach { (from, to) -> adj.getOrPut(from) { mutableListOf() }.add(to) }
        val stack = ArrayDeque<String>()
        val visited = mutableSetOf<String>()
        stack.addLast(dependsOnTaskId)
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            if (current == taskId) return true
            if (!visited.add(current)) continue
            adj[current]?.forEach { next -> stack.addLast(next) }
        }
        return false
    }

    /**
     * M9: Enforces delegation policies (cross-department rules and active workload caps).
     */
    fun checkDelegationPolicy(
        delegator: EmployeeEntity,
        assignee: EmployeeEntity,
        activeTasksForAssignee: Int,
        policies: List<com.example.data.db.DelegationPolicyEntity>,
        allEmployees: List<EmployeeEntity>
    ): CapabilityCheckResult {
        val base = checkDelegationAuthority(delegator, assignee, allEmployees)
        val policy = policies.firstOrNull {
            it.fromSeniority.equals(delegator.seniority, ignoreCase = true) &&
                (it.departmentId == null || it.departmentId == delegator.departmentId)
        }
        if (base is CapabilityCheckResult.Denied) {
            // Allow cross-department only if explicit policy enables it
            if (delegator.departmentId != assignee.departmentId && policy?.canDelegateCrossDepartment == true) {
                // Allowed by explicit cross-department delegation policy
            } else {
                return base
            }
        }
        if (assignee.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return CapabilityCheckResult.Denied("Cannot delegate to inactive employee ${assignee.name}.")
        }
        val cap = policy?.maxActiveTasksPerAssignee ?: 8
        if (activeTasksForAssignee >= cap) {
            return CapabilityCheckResult.Denied(
                "${assignee.name} is at max active workload ($activeTasksForAssignee/$cap)."
            )
        }
        return CapabilityCheckResult.Allowed
    }

    /**
     * M9: Verifies whether an agent may access a department's confidential knowledge or private channel.
     */
    fun checkDepartmentAccess(
        actor: EmployeeEntity,
        targetDepartmentId: String?,
        accessLevel: String = "DEPARTMENT"
    ): CapabilityCheckResult {
        val level = accessLevel.trim().uppercase()
        if (actor.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return CapabilityCheckResult.Denied("${actor.name} is inactive and cannot access company resources.")
        }
        val permissions = parseCsvSet(actor.permissionsCsv)
        return when (level) {
            "OWNER_ONLY" -> if (actor.seniority.equals("OWNER", ignoreCase = true)) {
                CapabilityCheckResult.Allowed
            } else {
                CapabilityCheckResult.Denied("OWNER_ONLY resource is restricted to the human Owner.")
            }
            "EXECUTIVE" -> if (actor.seniority.equals("OWNER", true) || actor.seniority.equals("C_LEVEL", true)) {
                CapabilityCheckResult.Allowed
            } else {
                CapabilityCheckResult.Denied("EXECUTIVE resource is restricted to executives and the Owner.")
            }
            "COMPANY", "PUBLIC" -> CapabilityCheckResult.Allowed
            "RESTRICTED" -> if (
                actor.seniority.equals("OWNER", true) ||
                actor.seniority.equals("C_LEVEL", true) ||
                "READ_RESTRICTED" in permissions
            ) {
                CapabilityCheckResult.Allowed
            } else {
                CapabilityCheckResult.Denied("RESTRICTED resource requires executive access or an explicit READ_RESTRICTED grant.")
            }
            "DEPARTMENT" -> {
                if (targetDepartmentId.isNullOrBlank()) {
                    CapabilityCheckResult.Denied("DEPARTMENT resource has no department scope; access is denied.")
                } else if (
                    actor.seniority.equals("OWNER", true) ||
                    actor.seniority.equals("C_LEVEL", true) ||
                    actor.departmentId == targetDepartmentId ||
                    "CROSS_DEPT_READ" in permissions
                ) {
                    CapabilityCheckResult.Allowed
                } else {
                    CapabilityCheckResult.Denied(
                        "${actor.name} (${actor.departmentId}) cannot access department $targetDepartmentId."
                    )
                }
            }
            else -> CapabilityCheckResult.Denied("Unknown access level '$level'; access is denied.")
        }
    }

    /**
     * M9: Verifies whether an agent can post into a conversation with another participant set.
     */
    fun checkMessageSendPermission(
        sender: EmployeeEntity,
        activeMemberIds: Set<String>
    ): CapabilityCheckResult {
        if (sender.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return CapabilityCheckResult.Denied("${sender.name} is inactive and cannot send messages.")
        }
        if (sender.id !in activeMemberIds) {
            return CapabilityCheckResult.Denied("${sender.name} is not an active member of this conversation.")
        }
        return CapabilityCheckResult.Allowed
    }
}

