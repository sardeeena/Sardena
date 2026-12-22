package com.example.engine.operations

import com.example.data.db.*

data class BottleneckRecommendation(
    val category: String,
    val severity: String, // INFO, WARN
    val message: String
)

data class OperationsMetricsSnapshot(
    val totalWorkflows: Int = 0,
    val activeWorkflows: Int = 0,
    val completedWorkflows: Int = 0,
    val failedWorkflows: Int = 0,
    val blockedWorkflows: Int = 0,
    val workflowSuccessRatePct: Float = 0f,
    val avgWorkflowDurationMs: Long = 0L,
    val totalTasks: Int = 0,
    val completedTasks: Int = 0,
    val taskCompletionRatePct: Float = 0f,
    val totalToolExecutions: Int = 0,
    val failedToolExecutions: Int = 0,
    val deniedToolExecutions: Int = 0,
    val totalRetries: Int = 0,
    val pendingApprovals: Int = 0,
    val avgApprovalWaitMs: Long = 0L,
    val totalDeliverableReviews: Int = 0,
    val reviewRejectionRatePct: Float = 0f,
    val pendingLearningRecords: Int = 0,
    val activeProvidersCount: Int = 0,
    val healthyProvidersCount: Int = 0,
    val agentActiveLoad: Map<String, Int> = emptyMap(),
    val departmentWorkload: Map<String, Int> = emptyMap(),
    val recommendations: List<BottleneckRecommendation> = emptyList(),
    val computedAt: Long = System.currentTimeMillis()
)

/**
 * Computes strictly real, persisted M10 operational KPIs from Room.
 * Zero fabricated business numbers, revenue scores, or synthetic efficiency percentages.
 */
class OperationsMetricsService(private val db: SardenaDatabase) {

    suspend fun computeSnapshot(companyId: String, now: Long = System.currentTimeMillis()): OperationsMetricsSnapshot {
        val workflows = db.m10Dao().getAllWorkflows().filter { it.companyId == companyId }
        val steps = db.m10Dao().getAllSteps().filter { s -> workflows.any { it.id == s.workflowId } }
        val tasks = db.taskDao().getAll().filter { it.companyId == companyId }
        val toolExecs = db.m10Dao().getAllToolExecutions().filter { it.companyId == companyId }
        val approvals = db.governanceDao().getAllApprovals().filter { it.companyId == companyId }
        val reviews = db.m10Dao().getAllDeliverableReviews().filter { it.companyId == companyId }
        val learning = db.m10Dao().getAllLearningRecords().filter { it.companyId == companyId }
        val providers = db.aiRegistryDao().getProviders()

        val completedWfs = workflows.filter { it.status == WorkflowStatus.COMPLETED.name }
        val failedWfs = workflows.filter { it.status == WorkflowStatus.FAILED.name }
        val blockedWfs = workflows.filter { it.status in setOf(WorkflowStatus.BLOCKED.name, WorkflowStatus.WAITING.name) }
        val activeWfs = workflows.filter { it.status in setOf(WorkflowStatus.RUNNING.name, WorkflowStatus.READY.name) }
        val finishedWfCount = completedWfs.size + failedWfs.size
        val wfSuccessRate = if (finishedWfCount > 0) (completedWfs.size * 100f / finishedWfCount) else 0f

        val durations = completedWfs.mapNotNull { wf ->
            val s = wf.startedAt
            val e = wf.completedAt
            if (s != null && e != null && e >= s) e - s else null
        }
        val avgWfDuration = if (durations.isNotEmpty()) durations.average().toLong() else 0L

        val completedTasks = tasks.count { it.status == TaskStatus.COMPLETED.name }
        val taskRate = if (tasks.isNotEmpty()) (completedTasks * 100f / tasks.size) else 0f

        val openTasks = tasks.filter {
            it.status !in setOf(TaskStatus.COMPLETED.name, TaskStatus.CANCELLED.name, TaskStatus.REJECTED.name)
        }
        val agentLoad = openTasks.groupingBy { it.assigneeId }.eachCount()
        val deptLoad = openTasks.groupingBy { it.departmentId }.eachCount()

        val decidedWaits = approvals.mapNotNull { appr ->
            val d = appr.decidedAt
            if (d != null && d >= appr.requestedAt) d - appr.requestedAt else null
        }
        val avgApprovalWait = if (decidedWaits.isNotEmpty()) decidedWaits.average().toLong() else 0L
        val pendingApprovals = approvals.count { it.status == "PENDING" }

        val rejectedReviews = reviews.count { it.verdict in setOf(ReviewVerdict.REJECTED.name, ReviewVerdict.REVISION_REQUIRED.name) }
        val rejectionRate = if (reviews.isNotEmpty()) (rejectedReviews * 100f / reviews.size) else 0f

        val failedTools = toolExecs.count { it.status in setOf(ToolExecutionStatus.FAILED.name, ToolExecutionStatus.TIMEOUT.name) }
        val deniedTools = toolExecs.count { it.status == ToolExecutionStatus.DENIED.name }
        val totalRetries = steps.sumOf { it.retryCount } + tasks.sumOf { it.retryCount }

        val enabledProviders = providers.filter { it.isEnabled }
        val healthyProviders = enabledProviders.count { it.healthStatus.equals("HEALTHY", ignoreCase = true) || it.providerType == "LOCAL_ENGINE" }

        val recs = mutableListOf<BottleneckRecommendation>()
        if (pendingApprovals > 0) {
            recs.add(BottleneckRecommendation("APPROVALS", "WARN", "$pendingApprovals approval request(s) awaiting Owner sign-off."))
        }
        if (blockedWfs.isNotEmpty()) {
            recs.add(BottleneckRecommendation("WORKFLOWS", "WARN", "${blockedWfs.size} workflow(s) are currently blocked or waiting."))
        }
        if (failedTools > 0) {
            recs.add(BottleneckRecommendation("TOOLS", "WARN", "$failedTools tool execution(s) failed or timed out; inspect audit log."))
        }
        if (rejectionRate >= 30f && reviews.size >= 2) {
            recs.add(BottleneckRecommendation("QUALITY", "WARN", "Deliverable revision/rejection rate is ${"%.0f".format(rejectionRate)}%; clarify step objectives."))
        }
        val overloaded = agentLoad.entries.firstOrNull { it.value >= 5 }
        if (overloaded != null) {
            recs.add(BottleneckRecommendation("WORKLOAD", "INFO", "Agent ${overloaded.key} has ${overloaded.value} open tasks; consider rebalancing."))
        }
        val pendingLearning = learning.count { it.reviewStatus == "PENDING_REVIEW" }
        if (pendingLearning > 0) {
            recs.add(BottleneckRecommendation("LEARNING", "INFO", "$pendingLearning learning candidate(s) await Owner/executive review."))
        }

        return OperationsMetricsSnapshot(
            totalWorkflows = workflows.size,
            activeWorkflows = activeWfs.size,
            completedWorkflows = completedWfs.size,
            failedWorkflows = failedWfs.size,
            blockedWorkflows = blockedWfs.size,
            workflowSuccessRatePct = wfSuccessRate,
            avgWorkflowDurationMs = avgWfDuration,
            totalTasks = tasks.size,
            completedTasks = completedTasks,
            taskCompletionRatePct = taskRate,
            totalToolExecutions = toolExecs.size,
            failedToolExecutions = failedTools,
            deniedToolExecutions = deniedTools,
            totalRetries = totalRetries,
            pendingApprovals = pendingApprovals,
            avgApprovalWaitMs = avgApprovalWait,
            totalDeliverableReviews = reviews.size,
            reviewRejectionRatePct = rejectionRate,
            pendingLearningRecords = pendingLearning,
            activeProvidersCount = enabledProviders.size,
            healthyProvidersCount = healthyProviders,
            agentActiveLoad = agentLoad,
            departmentWorkload = deptLoad,
            recommendations = recs,
            computedAt = now
        )
    }
}
