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
}
