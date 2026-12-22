package com.example.engine.operations

import com.example.data.db.WorkflowStatus
import com.example.data.db.WorkflowStepEntity

/**
 * Finite state machine governing M10 workflow and step lifecycle transitions.
 *
 * Guarantees:
 * - COMPLETED and CANCELLED are immutable terminal states.
 * - A workflow cannot enter COMPLETED while any mandatory step is not COMPLETED.
 * - Step dependency graphs are validated against cycles before execution begins.
 */
object WorkflowStateMachine {

    private val allowedTransitions: Map<WorkflowStatus, Set<WorkflowStatus>> = mapOf(
        WorkflowStatus.DRAFT to setOf(
            WorkflowStatus.READY,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.READY to setOf(
            WorkflowStatus.RUNNING,
            WorkflowStatus.WAITING,
            WorkflowStatus.PAUSED,
            WorkflowStatus.BLOCKED,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.RUNNING to setOf(
            WorkflowStatus.WAITING,
            WorkflowStatus.PAUSED,
            WorkflowStatus.BLOCKED,
            WorkflowStatus.REVIEW,
            WorkflowStatus.COMPLETED,
            WorkflowStatus.FAILED,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.WAITING to setOf(
            WorkflowStatus.RUNNING,
            WorkflowStatus.READY,
            WorkflowStatus.BLOCKED,
            WorkflowStatus.PAUSED,
            WorkflowStatus.FAILED,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.PAUSED to setOf(
            WorkflowStatus.READY,
            WorkflowStatus.RUNNING,
            WorkflowStatus.WAITING,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.BLOCKED to setOf(
            WorkflowStatus.READY,
            WorkflowStatus.RUNNING,
            WorkflowStatus.WAITING,
            WorkflowStatus.PAUSED,
            WorkflowStatus.FAILED,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.REVIEW to setOf(
            WorkflowStatus.COMPLETED,
            WorkflowStatus.READY,
            WorkflowStatus.RUNNING,
            WorkflowStatus.BLOCKED,
            WorkflowStatus.FAILED,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.FAILED to setOf(
            WorkflowStatus.READY,
            WorkflowStatus.CANCELLED
        ),
        WorkflowStatus.COMPLETED to emptySet(),
        WorkflowStatus.CANCELLED to emptySet()
    )

    fun canTransition(from: WorkflowStatus, to: WorkflowStatus): Boolean {
        if (from == to) return true
        return allowedTransitions[from]?.contains(to) == true
    }

    fun requireTransition(fromRaw: String, to: WorkflowStatus): WorkflowStatus {
        val from = WorkflowStatus.fromRaw(fromRaw)
        require(canTransition(from, to)) {
            "Illegal workflow state transition: $from -> $to"
        }
        return to
    }

    fun isTerminal(statusRaw: String): Boolean {
        val status = WorkflowStatus.fromRaw(statusRaw)
        return status == WorkflowStatus.COMPLETED || status == WorkflowStatus.CANCELLED
    }

    fun canCompleteWorkflow(steps: List<WorkflowStepEntity>): Boolean {
        if (steps.isEmpty()) return false
        return steps.filter { it.isMandatory }.all {
            WorkflowStatus.fromRaw(it.status) == WorkflowStatus.COMPLETED
        }
    }

    fun parseCsvKeys(raw: String): List<String> = raw
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }

    /**
     * Detects cycles or unknown dependency references in a workflow's step DAG.
     */
    fun validateStepGraph(steps: List<WorkflowStepEntity>): Result<Unit> = runCatching {
        val keys = steps.map { it.stepKey }.toSet()
        require(keys.size == steps.size) { "Duplicate stepKey detected in workflow definition." }
        for (step in steps) {
            for (dep in parseCsvKeys(step.dependsOnStepKeysCsv)) {
                require(dep != step.stepKey) { "Step '${step.stepKey}' cannot depend on itself." }
                require(dep in keys) { "Step '${step.stepKey}' depends on unknown step '$dep'." }
            }
        }
        if (hasCycle(steps)) {
            throw IllegalArgumentException("Workflow step dependency graph contains a cycle.")
        }
    }

    fun hasCycle(steps: List<WorkflowStepEntity>): Boolean {
        val adj = steps.associate { it.stepKey to parseCsvKeys(it.dependsOnStepKeysCsv) }
        val state = mutableMapOf<String, Int>() // 0=unvisited, 1=visiting, 2=done

        fun dfs(node: String): Boolean {
            when (state[node] ?: 0) {
                1 -> return true
                2 -> return false
            }
            state[node] = 1
            for (dep in adj[node].orEmpty()) {
                if (dfs(dep)) return true
            }
            state[node] = 2
            return false
        }

        return steps.any { (state[it.stepKey] ?: 0) == 0 && dfs(it.stepKey) }
    }

    /**
     * Evaluates deterministic step conditions before scheduling.
     * Supported expressions:
     * - "" or "ALWAYS" -> true
     * - "STEP_PASSED:<stepKey>" -> true iff referenced step is COMPLETED
     * - "HAS_DELIVERABLE:<stepKey>" -> true iff referenced step produced a deliverableId
     * - "STEP_FAILED:<stepKey>" -> true iff referenced step FAILED or BLOCKED
     */
    fun evaluateCondition(expression: String, allSteps: List<WorkflowStepEntity>): Boolean {
        val trimmed = expression.trim()
        if (trimmed.isEmpty() || trimmed.equals("ALWAYS", ignoreCase = true)) return true
        val byKey = allSteps.associateBy { it.stepKey }
        return when {
            trimmed.startsWith("STEP_PASSED:", ignoreCase = true) -> {
                val key = trimmed.substringAfter(":").trim()
                byKey[key]?.status == WorkflowStatus.COMPLETED.name
            }
            trimmed.startsWith("HAS_DELIVERABLE:", ignoreCase = true) -> {
                val key = trimmed.substringAfter(":").trim()
                !byKey[key]?.deliverableId.isNullOrBlank()
            }
            trimmed.startsWith("STEP_FAILED:", ignoreCase = true) -> {
                val key = trimmed.substringAfter(":").trim()
                val st = byKey[key]?.status
                st == WorkflowStatus.FAILED.name || st == WorkflowStatus.BLOCKED.name
            }
            else -> false
        }
    }
}
