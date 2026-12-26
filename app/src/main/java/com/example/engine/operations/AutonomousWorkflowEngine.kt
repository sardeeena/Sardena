package com.example.engine.operations

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.engine.ai.AiRequest
import com.example.engine.ai.ModelRouter
import com.example.engine.ai.RoutedGenerationResult
import com.example.engine.collaboration.AgentCommunicationEngine
import com.example.engine.collaboration.WorkforceManager
import com.example.data.files.DeliverableFileManager
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class WorkflowExecutionOutcome(
    val workflowId: String,
    val finalStatus: WorkflowStatus,
    val stepsCompleted: Int,
    val stepsTotal: Int,
    val message: String,
    val executionOrigin: String
)

/**
 * M10 persistent autonomous workflow execution engine.
 *
 * Connects Room persistence, WorkflowStateMachine, ToolRegistryAndExecutor,
 * ApprovalPolicyEngine, WorkforceManager, ModelRouter, DeliverableValidator,
 * AgentCommunicationEngine, Emergency Stop, and Godot sync.
 */
class AutonomousWorkflowEngine(
    private val db: SardenaDatabase,
    private val modelRouter: ModelRouter,
    private val toolExecutor: ToolRegistryAndExecutor,
    private val approvalPolicyEngine: ApprovalPolicyEngine,
    private val workforceManager: WorkforceManager,
    private val workflowTemplates: WorkflowTemplates,
    private val communicationEngine: AgentCommunicationEngine? = null,
    private val godotSyncManager: GodotBridgeSyncManager? = null,
    private val fileManager: DeliverableFileManager? = null
) {

    suspend fun createWorkflow(
        companyId: String,
        title: String,
        objective: String,
        steps: List<WorkflowStepEntity>,
        ownerActorId: String = CompanySeeder.OWNER_ID,
        projectId: String? = null,
        executionMode: String = "SEQUENTIAL",
        idempotencyKey: String? = null,
        now: Long = System.currentTimeMillis()
    ): Result<WorkflowEntity> = runCatching {
        require(title.isNotBlank()) { "Workflow title is required." }
        require(steps.isNotEmpty()) { "Workflow must include at least one step." }
        if (!idempotencyKey.isNullOrBlank()) {
            db.m10Dao().getWorkflowByIdempotencyKey(idempotencyKey)?.let { return@runCatching it }
        }
        val wfId = steps.first().workflowId.ifBlank { "wf-${UUID.randomUUID().toString().take(10)}" }
        val normalizedSteps = steps.mapIndexed { idx, s ->
            s.copy(
                id = s.id.ifBlank { "wfs-$wfId-${s.stepKey}" },
                workflowId = wfId,
                stepOrder = if (s.stepOrder > 0) s.stepOrder else idx + 1,
                status = WorkflowStatus.READY.name,
                updatedAt = now
            )
        }
        WorkflowStateMachine.validateStepGraph(normalizedSteps).getOrThrow()

        val workflow = WorkflowEntity(
            id = wfId,
            companyId = companyId,
            projectId = projectId,
            title = title.trim().take(140),
            objective = objective.trim().take(1200),
            ownerActorId = ownerActorId,
            status = WorkflowStatus.READY.name,
            executionMode = executionMode.uppercase(),
            idempotencyKey = idempotencyKey?.takeIf { it.isNotBlank() },
            createdAt = now,
            updatedAt = now
        )
        db.withTransaction {
            db.m10Dao().upsertWorkflow(workflow)
            db.m10Dao().upsertSteps(normalizedSteps)
            logAudit(companyId, ownerActorId, "WORKFLOW_CREATED", workflow.id, "Created workflow '${workflow.title}' (${normalizedSteps.size} steps).", now)
        }
        emitWorkflowEvent(OfficeEventType.WORKFLOW_CREATED, workflow, "Workflow created: ${workflow.title}", now)
        workflow
    }

    suspend fun createFromTemplate(
        companyId: String,
        templateId: String,
        title: String,
        objective: String,
        ownerActorId: String = CompanySeeder.OWNER_ID,
        projectId: String? = null,
        idempotencyKey: String? = null,
        now: Long = System.currentTimeMillis()
    ): Result<WorkflowEntity> = runCatching {
        val (workflow, steps) = workflowTemplates.instantiateWorkflow(
            companyId = companyId,
            templateId = templateId,
            title = title,
            objective = objective,
            ownerActorId = ownerActorId,
            projectId = projectId,
            idempotencyKey = idempotencyKey,
            now = now
        )
        logAudit(companyId, ownerActorId, "WORKFLOW_CREATED_FROM_TEMPLATE", workflow.id, "Instantiated '${workflow.title}' from $templateId (${steps.size} steps).", now)
        emitWorkflowEvent(OfficeEventType.WORKFLOW_CREATED, workflow, "Template workflow ready: ${workflow.title}", now)
        workflow
    }

    suspend fun executeWorkflow(workflowId: String, now: Long = System.currentTimeMillis()): WorkflowExecutionOutcome {
        val initial = db.m10Dao().getWorkflowById(workflowId)
            ?: return WorkflowExecutionOutcome(workflowId, WorkflowStatus.FAILED, 0, 0, "Workflow not found.", ExecutionOrigin.NONE.name)

        if (WorkflowStateMachine.isTerminal(initial.status)) {
            val steps = db.m10Dao().getStepsForWorkflow(workflowId)
            return WorkflowExecutionOutcome(
                workflowId,
                WorkflowStatus.fromRaw(initial.status),
                steps.count { it.status == WorkflowStatus.COMPLETED.name },
                steps.size,
                "Workflow is already in terminal state ${initial.status}.",
                initial.executionOrigin
            )
        }

        val company = db.companyDao().getPrimaryCompany()
        if (company == null || initial.companyId != company.id) {
            return WorkflowExecutionOutcome(
                workflowId, WorkflowStatus.FAILED, 0, 0,
                "Workflow is outside the active company scope.", initial.executionOrigin
            )
        }
        if (company.isPaused) {
            return pauseWorkflowInternal(initial, "Paused by Emergency Stop before execution.", now)
        }

        val allStepsInitial = db.m10Dao().getStepsForWorkflow(workflowId)
        if (allStepsInitial.any { it.workflowId != initial.id }) {
            return WorkflowExecutionOutcome(
                workflowId, WorkflowStatus.FAILED, 0, allStepsInitial.size,
                "Workflow contains a step linked to another workflow.", initial.executionOrigin
            )
        }
        val graphValid = WorkflowStateMachine.validateStepGraph(allStepsInitial)
        if (graphValid.isFailure) {
            val reason = graphValid.exceptionOrNull()?.message ?: "Invalid workflow step graph."
            updateWorkflowStatus(initial, WorkflowStatus.FAILED, failureReason = reason, now = now)
            return WorkflowExecutionOutcome(workflowId, WorkflowStatus.FAILED, 0, allStepsInitial.size, reason, initial.executionOrigin)
        }

        if (initial.status == WorkflowStatus.PAUSED.name) {
            val steps = allStepsInitial
            return WorkflowExecutionOutcome(
                workflowId,
                WorkflowStatus.PAUSED,
                steps.count { it.status == WorkflowStatus.COMPLETED.name },
                steps.size,
                "Workflow is paused; resume explicitly to continue.",
                initial.executionOrigin
            )
        }

        val running = updateWorkflowStatus(initial, WorkflowStatus.RUNNING, startedAt = initial.startedAt ?: now, now = now)
        emitWorkflowEvent(OfficeEventType.WORKFLOW_STARTED, running, "Started workflow: ${running.title}", now)

        val originsSeen = mutableSetOf<String>()
        var iterations = 0
        val maxIterations = (allStepsInitial.size * 4).coerceAtLeast(12)

        try {
            while (iterations < maxIterations) {
                iterations++
                // Re-check Emergency Stop and live pause/cancel before every batch
                val liveCompany = db.companyDao().getPrimaryCompany()
                val liveWf = db.m10Dao().getWorkflowById(workflowId) ?: break
                if (liveCompany == null || liveWf.companyId != liveCompany.id || liveWf.companyId != initial.companyId) {
                    return WorkflowExecutionOutcome(
                        workflowId, WorkflowStatus.FAILED, 0, db.m10Dao().getStepsForWorkflow(workflowId).size,
                        "Workflow company scope changed during execution.", liveWf.executionOrigin
                    )
                }
                if (liveCompany.isPaused) {
                    return pauseWorkflowInternal(liveWf, "Paused mid-run by Emergency Stop.", System.currentTimeMillis())
                }
                if (liveWf.status == WorkflowStatus.PAUSED.name || liveWf.status == WorkflowStatus.CANCELLED.name) {
                    val steps = db.m10Dao().getStepsForWorkflow(workflowId)
                    return WorkflowExecutionOutcome(
                        workflowId,
                        WorkflowStatus.fromRaw(liveWf.status),
                        steps.count { it.status == WorkflowStatus.COMPLETED.name },
                        steps.size,
                        "Workflow stopped in state ${liveWf.status}.",
                        mergeOrigin(originsSeen, liveWf.executionOrigin)
                    )
                }

                val steps = db.m10Dao().getStepsForWorkflow(workflowId)
                val byKey = steps.associateBy { it.stepKey }

                // Find runnable steps whose dependencies are satisfied
                val runnable = steps.filter { step ->
                    if (step.status !in setOf(WorkflowStatus.READY.name, WorkflowStatus.DRAFT.name)) {
                        return@filter false
                    }
                    val deps = WorkflowStateMachine.parseCsvKeys(step.dependsOnStepKeysCsv)
                    val depsDone = deps.all { depKey ->
                        val depStatus = byKey[depKey]?.status
                        depStatus == WorkflowStatus.COMPLETED.name || depStatus == WorkflowStatus.CANCELLED.name
                    }
                    if (!depsDone) return@filter false

                    if (!WorkflowStateMachine.evaluateCondition(step.conditionExpression, steps)) {
                        if (!step.isMandatory) {
                            db.m10Dao().upsertStep(
                                step.copy(
                                    status = WorkflowStatus.CANCELLED.name,
                                    outputSummary = "Skipped (condition '${step.conditionExpression}' not met).",
                                    finishedAt = System.currentTimeMillis(),
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                        }
                        return@filter false
                    }
                    true
                }

                if (runnable.isEmpty()) {
                    val refreshed = db.m10Dao().getStepsForWorkflow(workflowId)
                    val failedMandatory = refreshed.any { it.isMandatory && it.status == WorkflowStatus.FAILED.name }
                    val blockedMandatory = refreshed.any { it.isMandatory && (it.status == WorkflowStatus.BLOCKED.name || it.status == WorkflowStatus.WAITING.name) }
                    val allMandatoryDone = WorkflowStateMachine.canCompleteWorkflow(refreshed)

                    val finalOrigin = mergeOrigin(originsSeen, liveWf.executionOrigin)
                    return when {
                        allMandatoryDone -> {
                            val completed = updateWorkflowStatus(
                                liveWf, WorkflowStatus.COMPLETED,
                                executionOrigin = finalOrigin,
                                completedAt = System.currentTimeMillis(),
                                failureReason = "",
                                now = System.currentTimeMillis()
                            )
                            logAudit(completed.companyId, completed.ownerActorId, "WORKFLOW_COMPLETED", completed.id, "Completed '${completed.title}' (${refreshed.count { it.status == WorkflowStatus.COMPLETED.name }}/${refreshed.size} steps).", System.currentTimeMillis())
                            emitWorkflowEvent(OfficeEventType.WORKFLOW_COMPLETED, completed, "Completed: ${completed.title}", System.currentTimeMillis())
                            WorkflowExecutionOutcome(
                                workflowId, WorkflowStatus.COMPLETED,
                                refreshed.count { it.status == WorkflowStatus.COMPLETED.name },
                                refreshed.size,
                                "All mandatory workflow steps verified and completed.",
                                finalOrigin
                            )
                        }
                        failedMandatory -> {
                            val reason = refreshed.firstOrNull { it.isMandatory && it.status == WorkflowStatus.FAILED.name }?.lastError
                                ?: "Mandatory step failed."
                            val failed = updateWorkflowStatus(liveWf, WorkflowStatus.FAILED, executionOrigin = finalOrigin, failureReason = reason, now = System.currentTimeMillis())
                            emitWorkflowEvent(OfficeEventType.WORKFLOW_FAILED, failed, "Failed: ${failed.title}", System.currentTimeMillis())
                            WorkflowExecutionOutcome(
                                workflowId, WorkflowStatus.FAILED,
                                refreshed.count { it.status == WorkflowStatus.COMPLETED.name },
                                refreshed.size,
                                reason,
                                finalOrigin
                            )
                        }
                        blockedMandatory -> {
                            val reason = refreshed.firstOrNull { it.isMandatory && it.status in setOf(WorkflowStatus.BLOCKED.name, WorkflowStatus.WAITING.name) }?.outputSummary
                                ?: "Workflow awaiting Owner approval or unblocking."
                            val blocked = updateWorkflowStatus(liveWf, WorkflowStatus.WAITING, executionOrigin = finalOrigin, failureReason = reason, now = System.currentTimeMillis())
                            emitWorkflowEvent(OfficeEventType.WORKFLOW_BLOCKED, blocked, "Waiting: ${blocked.title}", System.currentTimeMillis())
                            WorkflowExecutionOutcome(
                                workflowId, WorkflowStatus.WAITING,
                                refreshed.count { it.status == WorkflowStatus.COMPLETED.name },
                                refreshed.size,
                                reason,
                                finalOrigin
                            )
                        }
                        else -> {
                            val reason = "No runnable steps remain and mandatory steps are incomplete."
                            val blocked = updateWorkflowStatus(liveWf, WorkflowStatus.BLOCKED, executionOrigin = finalOrigin, failureReason = reason, now = System.currentTimeMillis())
                            emitWorkflowEvent(OfficeEventType.WORKFLOW_BLOCKED, blocked, "Blocked: ${blocked.title}", System.currentTimeMillis())
                            WorkflowExecutionOutcome(
                                workflowId, WorkflowStatus.BLOCKED,
                                refreshed.count { it.status == WorkflowStatus.COMPLETED.name },
                                refreshed.size,
                                reason,
                                finalOrigin
                            )
                        }
                    }
                }

                // Group parallel batch if steps share a non-blank parallelGroup, else run one step sequentially
                val firstGroup = runnable.first().parallelGroup
                val batch = if (firstGroup.isNotBlank()) {
                    runnable.filter { it.parallelGroup == firstGroup }
                } else {
                    listOf(runnable.first())
                }

                val stepOrigins = coroutineScope {
                    batch.map { step ->
                        async { executeStep(liveWf, step) }
                    }.awaitAll()
                }
                originsSeen.addAll(stepOrigins.filter { it.isNotBlank() })
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val liveWf = db.m10Dao().getWorkflowById(workflowId) ?: running
            val errMsg = ModelRouter.redactSecrets(t.message)
            updateWorkflowStatus(liveWf, WorkflowStatus.FAILED, failureReason = errMsg, now = System.currentTimeMillis())
            emitWorkflowEvent(OfficeEventType.WORKFLOW_FAILED, liveWf, "Failed: ${errMsg.take(60)}", System.currentTimeMillis())
            val steps = db.m10Dao().getStepsForWorkflow(workflowId)
            return WorkflowExecutionOutcome(
                workflowId, WorkflowStatus.FAILED,
                steps.count { it.status == WorkflowStatus.COMPLETED.name },
                steps.size,
                errMsg,
                mergeOrigin(originsSeen, liveWf.executionOrigin)
            )
        }

        val finalSteps = db.m10Dao().getStepsForWorkflow(workflowId)
        val liveWf = db.m10Dao().getWorkflowById(workflowId) ?: running
        updateWorkflowStatus(liveWf, WorkflowStatus.BLOCKED, failureReason = "Exceeded max scheduler iterations.", now = System.currentTimeMillis())
        return WorkflowExecutionOutcome(
            workflowId, WorkflowStatus.BLOCKED,
            finalSteps.count { it.status == WorkflowStatus.COMPLETED.name },
            finalSteps.size,
            "Exceeded max scheduler iterations.",
            mergeOrigin(originsSeen, liveWf.executionOrigin)
        )
    }

    private suspend fun executeStep(workflow: WorkflowEntity, stepRecord: WorkflowStepEntity): String {
        val now = System.currentTimeMillis()
        // Atomic claim prevents duplicate execution across concurrent triggers/workers.
        val claimed = db.m10Dao().claimStepForExecution(stepRecord.id, now)
        if (claimed == 0) return ""

        var step = stepRecord
        // Double-check Emergency Stop right after claiming.
        if (db.companyDao().getPrimaryCompany()?.isPaused == true) {
            db.m10Dao().upsertStep(step.copy(status = WorkflowStatus.READY.name, updatedAt = now))
            return ""
        }

        // Resolve assignee with workload balancing & fallback reassignment if unavailable.
        val activeCompany = db.companyDao().getPrimaryCompany()
        if (activeCompany == null || workflow.companyId != activeCompany.id || step.workflowId != workflow.id) {
            db.m10Dao().upsertStep(step.copy(
                status = WorkflowStatus.BLOCKED.name,
                outputSummary = "Workflow step is outside the active company/workflow scope.",
                lastError = "WORKFLOW_SCOPE_MISMATCH",
                updatedAt = now
            ))
            return ""
        }
        val department = db.departmentDao().getById(step.departmentId)
        if (department == null || department.companyId != workflow.companyId) {
            db.m10Dao().upsertStep(step.copy(
                status = WorkflowStatus.BLOCKED.name,
                outputSummary = "Workflow department is outside the workflow company.",
                lastError = "DEPARTMENT_SCOPE_MISMATCH",
                updatedAt = now
            ))
            return ""
        }
        val assignee = resolveActiveAssignee(step)
        if (assignee == null || assignee.companyId != workflow.companyId || assignee.departmentId != step.departmentId) {
            db.m10Dao().upsertStep(step.copy(
                status = WorkflowStatus.BLOCKED.name,
                outputSummary = "No active qualified employee available in department ${step.departmentId}.",
                lastError = "NO_ACTIVE_ASSIGNEE",
                updatedAt = now
            ))
            return ""
        }

        // Create and persist the task BEFORE requesting approval so the approval is bound
        // to a real task, and the task cannot appear IN_PROGRESS before Owner approval.
        val taskId = step.taskId ?: "task-wf-${step.id.takeLast(12)}"
        val effectiveToolId = step.toolId.trim()
        val effectiveToolParamsJson = step.toolParamsJson.ifBlank {
            if (effectiveToolId.isNotEmpty() && effectiveToolId != "document.create") {
                buildDefaultToolParams(effectiveToolId, workflow, step)
            } else {
                """{"stepKey":"${step.stepKey}","workflowId":"${workflow.id}"}"""
            }
        }
        val approvalActionType = if (step.requiresApproval) {
            step.approvalActionType?.ifBlank { null } ?: effectiveToolId.uppercase().replace('.', '_')
        } else null
        val approvalPayloadJson = if (step.requiresApproval) effectiveToolParamsJson else ""
        val canonicalApprovalPayload = if (step.requiresApproval) {
            com.example.engine.orchestrator.ApprovalIntegrity.canonicalizeJson(approvalPayloadJson)
        } else ""
        val taskLinked = db.withTransaction {
            val existing = db.taskDao().getById(taskId)
            if (existing != null && (existing.companyId != workflow.companyId || existing.departmentId != step.departmentId)) {
                false
            } else {
                val initialStatus = if (step.requiresApproval) TaskStatus.WAITING_FOR_APPROVAL.name else TaskStatus.IN_PROGRESS.name
                val task = (existing ?: TaskEntity(
                    id = taskId,
                    companyId = workflow.companyId,
                    projectId = workflow.projectId,
                    title = "[WF] ${step.title}".take(140),
                    description = step.objective.take(1200),
                    departmentId = step.departmentId,
                    creatorId = workflow.ownerActorId,
                    assigneeId = assignee.id,
                    status = initialStatus,
                    requiresApproval = step.requiresApproval,
                    approvalActionType = approvalActionType,
                    actionPayloadJson = canonicalApprovalPayload
                )).copy(
                    assigneeId = assignee.id,
                    requiresApproval = step.requiresApproval,
                    approvalActionType = approvalActionType ?: existing?.approvalActionType,
                    status = if (step.requiresApproval && (existing == null || existing.status !in setOf(
                        TaskStatus.APPROVED_PENDING_EXECUTION.name,
                        TaskStatus.COMPLETED.name,
                        TaskStatus.CANCELLED.name
                    ))) TaskStatus.WAITING_FOR_APPROVAL.name else existing?.status ?: initialStatus,
                    actionPayloadJson = if (step.requiresApproval && existing?.approvalId.isNullOrBlank()) canonicalApprovalPayload else existing?.actionPayloadJson.orEmpty()
                )
                db.taskDao().upsert(task)
                step = step.copy(taskId = taskId, assigneeId = assignee.id, status = WorkflowStatus.RUNNING.name)
                db.m10Dao().upsertStep(step)
                true
            }
        }
        if (!taskLinked) {
            db.m10Dao().upsertStep(step.copy(
                status = WorkflowStatus.BLOCKED.name,
                outputSummary = "Linked task is outside the workflow company or department.",
                lastError = "WORKFLOW_TASK_SCOPE_MISMATCH",
                updatedAt = now
            ))
            return ""
        }

        // Check explicit approval gate on the step BEFORE executing any tool or marking done.
        if (step.requiresApproval) {
            val actionType = approvalActionType!!
            val payloadJson = canonicalApprovalPayload
            if (step.approvalId.isNullOrBlank()) {
                db.withTransaction {
                    val created = approvalPolicyEngine.createBoundApprovalRequest(
                        companyId = workflow.companyId,
                        requestedByEmployeeId = assignee.id,
                        actionType = actionType,
                        actionCategory = if (step.riskLevel == RiskLevel.CRITICAL.name) ApprovalPolicyEngine.CAT_FINANCIAL_TX else ApprovalPolicyEngine.CAT_EXTERNAL_COMM,
                        title = "Workflow step approval: ${step.title}",
                        justification = step.objective.take(400),
                        payloadJson = payloadJson,
                        relatedTaskId = taskId,
                        now = now
                    )
                    val linkedTask = db.taskDao().getById(taskId)
                        ?: throw IllegalStateException("Workflow approval task disappeared.")
                    db.taskDao().upsert(linkedTask.copy(
                        approvalId = created.id,
                        approvalActionType = actionType,
                        actionPayloadJson = created.actionPayloadJson,
                        actionPayloadHash = created.actionPayloadHash,
                        outputVersion = created.requestVersion,
                        status = TaskStatus.WAITING_FOR_APPROVAL.name
                    ))
                    db.m10Dao().upsertStep(step.copy(
                        approvalId = created.id,
                        status = WorkflowStatus.WAITING.name,
                        outputSummary = "Awaiting Owner approval (${created.id}).",
                        updatedAt = now
                    ))
                    created
                }
                return ""
            }
            // The creation branch above returns immediately, so reaching this point
            // requires a persisted, non-blank approval ID. Keep that invariant local
            // rather than passing the nullable entity property into authorization APIs.
            val boundApprovalId = step.approvalId?.takeIf { it.isNotBlank() } ?: return ""
            val check = approvalPolicyEngine.verifyExecutionBinding(
                approvalId = boundApprovalId,
                expectedActionType = actionType,
                currentPayloadJson = payloadJson,
                expectedVersion = 1,
                expectedTaskId = taskId,
                expectedCompanyId = workflow.companyId,
                nowMs = now
            )
            if (check is com.example.engine.orchestrator.ApprovalVerificationResult.Invalid) {
                val apprStatus = db.governanceDao().getApprovalById(boundApprovalId)?.status
                val targetStatus = if (apprStatus == "PENDING") WorkflowStatus.WAITING else WorkflowStatus.BLOCKED
                db.m10Dao().upsertStep(step.copy(
                    status = targetStatus.name,
                    outputSummary = check.reason,
                    lastError = if (targetStatus == WorkflowStatus.BLOCKED) check.reason else "",
                    updatedAt = now
                ))
                return ""
            }
        }

        // Execute step via ToolRegistry or AI ModelRouter with timeout protection
        var stepOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name
        var deliverableId = step.deliverableId

        if (effectiveToolId.isNotEmpty() && effectiveToolId != "document.create") {
            val toolResult = toolExecutor.execute(
                toolId = effectiveToolId,
                rawParamsJson = effectiveToolParamsJson,
                ctx = ToolExecutionContext(
                    companyId = workflow.companyId,
                    agent = assignee,
                    workflowId = workflow.id,
                    stepId = step.id,
                    taskId = taskId,
                    departmentId = step.departmentId,
                    projectId = workflow.projectId,
                    approvalId = step.approvalId,
                    retryAttempt = step.retryCount
                ),
                now = now
            )
            emitWorkflowEvent(
                OfficeEventType.TOOL_EXECUTED,
                workflow,
                "Tool $effectiveToolId -> ${toolResult.status.name}",
                now,
                employeeId = assignee.id,
                taskId = taskId
            )
            return applyToolOutcome(workflow, step, assignee, taskId, toolResult, now)
        }

        // Generate real content via ModelRouter (honestly falls back to deterministic offline only if allowed)
        val deptName = db.departmentDao().getById(step.departmentId)?.name ?: step.departmentId
        val routed = withTimeoutOrNull(step.timeoutMs.coerceAtLeast(5_000L)) {
            modelRouter.generate(
                request = AiRequest(
                    systemPrompt = "You are ${assignee.name}, ${assignee.jobTitle} in $deptName at Sardena OPS. Produce clear, honest, actionable work without fabricating external data or metrics.",
                    userPrompt = "Workflow: ${workflow.title}\nOverall Objective: ${workflow.objective}\nStep ${step.stepOrder}: ${step.title}\nStep Objective: ${step.objective}\nExpected Format: ${step.expectedFormat}",
                    roleTitle = assignee.jobTitle,
                    departmentName = deptName,
                    employeeName = assignee.name
                ),
                employee = assignee,
                allowDeterministicFallbackOnExternalFailure = true
            )
        }

        val generatedText = when (routed) {
            is RoutedGenerationResult.Succeeded -> {
                stepOrigin = routed.response.executionOrigin.name
                routed.response.content
            }
            is RoutedGenerationResult.Failed -> {
                stepOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name
                "# ${step.title}\n\n_Note: Configured model unavailable (${ModelRouter.redactSecrets(routed.message)}). Structured offline draft generated._\n\n## Objective\n${step.objective}\n"
            }
            null -> {
                return failOrRetryStep(step, assignee.id, taskId, "Step timed out after ${step.timeoutMs} ms.", now)
            }
        }

        // Persist deliverable via real local ToolRegistry
        val docParams = JSONObject().apply {
            put("title", "${workflow.title} - ${step.title}".take(100))
            put("format", step.expectedFormat.ifBlank { "MD" })
            put("content", generatedText)
            put("summary", "Output for workflow step '${step.title}' (${stepOrigin}).")
        }.toString()

        val docResult = toolExecutor.execute(
            toolId = "document.create",
            rawParamsJson = docParams,
            ctx = ToolExecutionContext(
                companyId = workflow.companyId,
                agent = assignee,
                workflowId = workflow.id,
                stepId = step.id,
                taskId = taskId,
                departmentId = step.departmentId,
                projectId = workflow.projectId,
                retryAttempt = step.retryCount
            ),
            now = now
        )
        deliverableId = docResult.deliverable?.id ?: deliverableId

        if (docResult.status != ToolExecutionStatus.SUCCESS) {
            return failOrRetryStep(step, assignee.id, taskId, docResult.errorMessage.ifBlank { docResult.summary }, now)
        }

        // Validate deliverable artifact before marking step COMPLETED
        docResult.deliverable?.let { deliv ->
            val validation = requireNotNull(fileManager) {
                "Secure deliverable validation requires the private file manager."
            }.validateStoredDeliverable(deliv.id, workflow.companyId)
            db.knowledgeDao().upsertDeliverable(
                deliv.copy(
                    executionOrigin = stepOrigin,
                    validationStatus = validation.status,
                    validationNotes = validation.notes
                )
            )
            if (!validation.passed) {
                return failOrRetryStep(step, assignee.id, taskId, "Deliverable validation failed: ${validation.notes}", now)
            }
        }

        val doneAt = System.currentTimeMillis()
        db.m10Dao().upsertStep(
            step.copy(
                assigneeId = assignee.id,
                taskId = taskId,
                deliverableId = deliverableId,
                status = WorkflowStatus.COMPLETED.name,
                executionOrigin = stepOrigin,
                outputSummary = docResult.summary,
                lastError = "",
                finishedAt = doneAt,
                updatedAt = doneAt
            )
        )
        db.taskDao().getById(taskId)?.let { task ->
            db.taskDao().upsert(task.copy(status = TaskStatus.COMPLETED.name, resultSummary = docResult.summary, executionOrigin = stepOrigin, updatedAt = doneAt))
        }
        emitWorkflowEvent(
            OfficeEventType.WORKFLOW_STEP_COMPLETED,
            workflow,
            "Step done: ${step.title}",
            doneAt,
            employeeId = assignee.id,
            taskId = taskId
        )
        return stepOrigin
    }

    private suspend fun applyToolOutcome(
        workflow: WorkflowEntity,
        step: WorkflowStepEntity,
        assignee: EmployeeEntity,
        taskId: String,
        toolResult: ToolExecutionResult,
        now: Long
    ): String {
        val origin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name
        return when (toolResult.status) {
            ToolExecutionStatus.SUCCESS -> {
                db.m10Dao().upsertStep(
                    step.copy(
                        assigneeId = assignee.id,
                        taskId = taskId,
                        deliverableId = toolResult.deliverable?.id ?: step.deliverableId,
                        status = WorkflowStatus.COMPLETED.name,
                        executionOrigin = origin,
                        outputSummary = toolResult.summary,
                        lastError = "",
                        finishedAt = now,
                        updatedAt = now
                    )
                )
                db.taskDao().getById(taskId)?.let { task ->
                    db.taskDao().upsert(task.copy(status = TaskStatus.COMPLETED.name, resultSummary = toolResult.summary, executionOrigin = origin, updatedAt = now))
                }
                emitWorkflowEvent(OfficeEventType.WORKFLOW_STEP_COMPLETED, workflow, "Step done: ${step.title}", now, assignee.id, taskId)
                origin
            }
            ToolExecutionStatus.NEEDS_APPROVAL -> {
                val approvalId = toolResult.approvalRequestId?.takeIf { it.isNotBlank() }
                val approval = approvalId?.let { db.governanceDao().getApprovalById(it) }
                val expectedActionType = step.toolId.trim().uppercase().replace('.', '_')
                if (
                    approval == null ||
                    approval.companyId != workflow.companyId ||
                    approval.relatedTaskId != taskId ||
                    approval.actionType != expectedActionType ||
                    approval.status != "PENDING"
                ) {
                    db.m10Dao().upsertStep(
                        step.copy(
                            assigneeId = assignee.id,
                            taskId = taskId,
                            status = WorkflowStatus.BLOCKED.name,
                            outputSummary = "Tool requested approval without a valid same-company task-bound approval.",
                            lastError = "WORKFLOW_TOOL_APPROVAL_BINDING_MISMATCH",
                            updatedAt = now
                        )
                    )
                    db.taskDao().getById(taskId)?.let { task ->
                        db.taskDao().upsert(task.copy(
                            status = TaskStatus.BLOCKED.name,
                            lastError = "Tool approval binding could not be verified.",
                            updatedAt = now
                        ))
                    }
                    return ""
                }
                val task = db.taskDao().getById(taskId)
                    ?: throw IllegalStateException("Approval-bound workflow task disappeared.")
                db.withTransaction {
                    db.taskDao().upsert(task.copy(
                        requiresApproval = true,
                        approvalId = approval.id,
                        approvalActionType = approval.actionType,
                        actionPayloadJson = approval.actionPayloadJson,
                        actionPayloadHash = approval.actionPayloadHash,
                        outputVersion = approval.requestVersion,
                        status = TaskStatus.WAITING_FOR_APPROVAL.name,
                        lastError = "",
                        updatedAt = now
                    ))
                    db.m10Dao().upsertStep(
                        step.copy(
                            assigneeId = assignee.id,
                            taskId = taskId,
                            approvalId = approval.id,
                            status = WorkflowStatus.WAITING.name,
                            outputSummary = toolResult.summary,
                            lastError = "",
                            updatedAt = now
                        )
                    )
                }
                ""
            }
            ToolExecutionStatus.DENIED -> {
                db.m10Dao().upsertStep(
                    step.copy(
                        assigneeId = assignee.id,
                        taskId = taskId,
                        status = WorkflowStatus.BLOCKED.name,
                        outputSummary = toolResult.summary,
                        lastError = toolResult.errorMessage,
                        updatedAt = now
                    )
                )
                ""
            }
            ToolExecutionStatus.CANCELLED -> {
                db.m10Dao().upsertStep(
                    step.copy(
                        assigneeId = assignee.id,
                        taskId = taskId,
                        status = WorkflowStatus.PAUSED.name,
                        outputSummary = toolResult.summary,
                        updatedAt = now
                    )
                )
                ""
            }
            ToolExecutionStatus.TIMEOUT, ToolExecutionStatus.FAILED -> {
                if (toolResult.errorMessage == "EXTERNAL_CONNECTOR_UNAVAILABLE") {
                    db.m10Dao().upsertStep(
                        step.copy(
                            assigneeId = assignee.id,
                            taskId = taskId,
                            status = WorkflowStatus.BLOCKED.name,
                            outputSummary = toolResult.summary,
                            lastError = toolResult.errorMessage,
                            updatedAt = now
                        )
                    )
                    ""
                } else {
                    failOrRetryStep(step, assignee.id, taskId, toolResult.errorMessage.ifBlank { toolResult.summary }, now)
                }
            }
        }
    }

    private suspend fun failOrRetryStep(
        step: WorkflowStepEntity,
        assigneeId: String,
        taskId: String,
        errorMessage: String,
        now: Long
    ): String {
        val nextRetry = step.retryCount + 1
        val canRetry = nextRetry <= step.maxRetries
        val targetStatus = if (canRetry) WorkflowStatus.READY else WorkflowStatus.FAILED
        db.m10Dao().upsertStep(
            step.copy(
                assigneeId = assigneeId,
                taskId = taskId,
                retryCount = nextRetry,
                status = targetStatus.name,
                outputSummary = if (canRetry) "Retrying step ($nextRetry/${step.maxRetries}): $errorMessage" else errorMessage,
                lastError = ModelRouter.redactSecrets(errorMessage),
                finishedAt = if (!canRetry) now else null,
                updatedAt = now
            )
        )
        if (!canRetry) {
            db.taskDao().getById(taskId)?.let { task ->
                db.taskDao().upsert(task.copy(status = TaskStatus.FAILED.name, lastError = errorMessage, updatedAt = now))
            }
        }
        return ""
    }

    private suspend fun resolveActiveAssignee(step: WorkflowStepEntity): EmployeeEntity? {
        step.assigneeId?.takeIf { it.isNotBlank() }?.let { id ->
            db.employeeDao().getById(id)?.takeIf {
                it.companyId == db.companyDao().getPrimaryCompany()?.id &&
                    it.departmentId == step.departmentId &&
                    it.status !in setOf("SUSPENDED", "ARCHIVED")
            }?.let { return it }
        }
        val tokens = "${step.title} ${step.objective}".lowercase().split(Regex("[^a-z0-9]+")).filter { it.length >= 4 }.toSet()
        return workforceManager.selectWorkloadBalancedAssignee(
            departmentId = step.departmentId,
            objectiveTokens = tokens,
            requiredToolsCsv = step.requiredPermissionsCsv
        ) ?: workforceManager.selectWorkloadBalancedAssignee(
            departmentId = null,
            objectiveTokens = tokens,
            requiredToolsCsv = step.requiredPermissionsCsv
        )
    }

    private fun buildDefaultToolParams(toolId: String, workflow: WorkflowEntity, step: WorkflowStepEntity): String = when (toolId) {
        "knowledge.search" -> JSONObject().put("query", "${workflow.title} ${step.title}".take(100)).put("limit", 6).toString()
        "spreadsheet.create" -> JSONObject()
            .put("title", "${workflow.title} - ${step.title}".take(90))
            .put("sheetName", step.stepKey.take(20))
            .put("headers", JSONArray().put("Item").put("Owner").put("Status").put("Notes"))
            .put("rows", JSONArray().put(JSONArray().put(step.title).put(step.departmentId).put("PENDING_DATA").put("Replace with verified input")))
            .toString()
        "pdf.create" -> JSONObject()
            .put("title", "${workflow.title} - ${step.title}".take(90))
            .put("lines", JSONArray().put("Objective: ${step.objective}").put("Department: ${step.departmentId}").put("Note: No external data fabricated."))
            .toString()
        "workflow.status" -> JSONObject().put("workflowId", workflow.id).toString()
        else -> "{}"
    }

    suspend fun pauseWorkflow(workflowId: String, reason: String = "Paused by Owner", now: Long = System.currentTimeMillis()): WorkflowEntity? {
        val wf = db.m10Dao().getWorkflowById(workflowId) ?: return null
        if (db.companyDao().getPrimaryCompany()?.id != wf.companyId) return null
        if (WorkflowStateMachine.isTerminal(wf.status)) return wf
        val updated = updateWorkflowStatus(wf, WorkflowStatus.PAUSED, failureReason = reason, now = now)
        emitWorkflowEvent(OfficeEventType.WORKFLOW_PAUSED, updated, "Paused: ${updated.title}", now)
        logAudit(updated.companyId, CompanySeeder.OWNER_ID, "WORKFLOW_PAUSED", updated.id, reason, now)
        return updated
    }

    suspend fun resumeWorkflow(workflowId: String, now: Long = System.currentTimeMillis()): WorkflowEntity? {
        val wf = db.m10Dao().getWorkflowById(workflowId) ?: return null
        if (db.companyDao().getPrimaryCompany()?.id != wf.companyId) return null
        if (WorkflowStateMachine.isTerminal(wf.status)) return wf
        val updated = db.withTransaction {
            // A workflow approval is resumable only after the matching Owner approval
            // and its task transition have both committed.
            db.m10Dao().getStepsForWorkflow(workflowId)
                .filter { it.status == WorkflowStatus.WAITING.name && !it.approvalId.isNullOrBlank() }
                .forEach { step ->
                    val approval = db.governanceDao().getApprovalById(step.approvalId!!) ?: return@forEach
                    when (approval.status) {
                        "APPROVED" -> {
                            val task = step.taskId?.let { db.taskDao().getById(it) }
                            val bound = task != null &&
                                approval.relatedTaskId == task.id &&
                                approval.companyId == wf.companyId &&
                                task.companyId == wf.companyId &&
                                task.approvalId == approval.id &&
                                task.status == TaskStatus.APPROVED_PENDING_EXECUTION.name
                            if (bound) {
                                db.m10Dao().upsertStep(step.copy(
                                    status = WorkflowStatus.READY.name,
                                    outputSummary = "Owner approved; ready for authorized execution.",
                                    lastError = "",
                                    updatedAt = now
                                ))
                            } else {
                                db.m10Dao().upsertStep(step.copy(
                                    status = WorkflowStatus.BLOCKED.name,
                                    outputSummary = "Approved workflow step is missing its matching approved task binding.",
                                    lastError = "APPROVED_TASK_BINDING_MISMATCH",
                                    updatedAt = now
                                ))
                            }
                        }
                        "REJECTED", "REVOKED", "INVALIDATED" -> db.m10Dao().upsertStep(step.copy(
                            status = WorkflowStatus.BLOCKED.name,
                            outputSummary = "Owner approval is ${approval.status.lowercase()}; execution remains blocked.",
                            lastError = "APPROVAL_${approval.status}",
                            updatedAt = now
                        ))
                        // PENDING and unknown states stay WAITING (fail closed).
                        else -> Unit
                    }
                }
            updateWorkflowStatus(wf, WorkflowStatus.READY, failureReason = "", now = now)
        }
        logAudit(updated.companyId, CompanySeeder.OWNER_ID, "WORKFLOW_RESUMED", updated.id, "Resumed workflow '${updated.title}'.", now)
        return updated
    }

    suspend fun cancelWorkflow(workflowId: String, reason: String = "Cancelled by Owner", now: Long = System.currentTimeMillis()): WorkflowEntity? {
        val wf = db.m10Dao().getWorkflowById(workflowId) ?: return null
        if (db.companyDao().getPrimaryCompany()?.id != wf.companyId) return null
        if (WorkflowStateMachine.isTerminal(wf.status)) return wf
        val updated = db.withTransaction {
            db.m10Dao().getStepsForWorkflow(workflowId)
                .filter { !WorkflowStateMachine.isTerminal(it.status) }
                .forEach { step ->
                    db.m10Dao().upsertStep(step.copy(status = WorkflowStatus.CANCELLED.name, finishedAt = now, updatedAt = now))
                }
            updateWorkflowStatus(wf, WorkflowStatus.CANCELLED, failureReason = reason, completedAt = now, now = now)
        }
        logAudit(updated.companyId, CompanySeeder.OWNER_ID, "WORKFLOW_CANCELLED", updated.id, reason, now)
        return updated
    }

    suspend fun retryWorkflow(workflowId: String, now: Long = System.currentTimeMillis()): WorkflowEntity? {
        val wf = db.m10Dao().getWorkflowById(workflowId) ?: return null
        if (db.companyDao().getPrimaryCompany()?.id != wf.companyId) return null
        if (wf.status == WorkflowStatus.COMPLETED.name || wf.status == WorkflowStatus.CANCELLED.name) return wf
        return db.withTransaction {
            db.m10Dao().getStepsForWorkflow(workflowId)
                .filter { it.status in setOf(WorkflowStatus.FAILED.name, WorkflowStatus.BLOCKED.name) }
                .forEach { step ->
                    db.m10Dao().upsertStep(step.copy(status = WorkflowStatus.READY.name, lastError = "", updatedAt = now))
                }
            updateWorkflowStatus(wf, WorkflowStatus.READY, failureReason = "", now = now)
        }
    }

    /**
     * Safely recovers workflows/steps interrupted by app kill or process death.
     */
    suspend fun recoverInterruptedWorkflows(now: Long = System.currentTimeMillis()): Int {
        val activeCompany = db.companyDao().getPrimaryCompany() ?: return 0
        val runningWfs = db.m10Dao().getRunningWorkflows().filter { it.companyId == activeCompany.id }
        val activeWorkflowIds = runningWfs.map { it.id }.toSet()
        val runningSteps = db.m10Dao().getRunningSteps().filter { it.workflowId in activeWorkflowIds }
        db.withTransaction {
            runningSteps.forEach { step ->
                // A RUNNING step may already have performed an external side effect.
                // Never replay it automatically after process death; require reconciliation.
                db.m10Dao().upsertStep(
                    step.copy(
                        status = WorkflowStatus.BLOCKED.name,
                        outputSummary = "Execution was interrupted after it started. Verify provider state before retrying.",
                        lastError = "INTERRUPTED_EXECUTION_REQUIRES_RECONCILIATION",
                        updatedAt = now
                    )
                )
                step.taskId?.let { taskId ->
                    db.taskDao().getById(taskId)?.let { task ->
                        // A corrupted or forged workflow-step link must never mutate a task
                        // outside the active company, even during process-death recovery.
                        if (task.companyId == activeCompany.id && task.status in setOf(
                            TaskStatus.IN_PROGRESS.name,
                            TaskStatus.APPROVED_PENDING_EXECUTION.name
                        )) {
                            db.taskDao().upsert(task.copy(
                                status = TaskStatus.BLOCKED.name,
                                lastError = "Interrupted execution may have produced a side effect; reconcile before retry.",
                                updatedAt = now
                            ))
                        }
                    }
                }
            }
            runningWfs.forEach { wf ->
                db.m10Dao().upsertWorkflow(
                    wf.copy(
                        status = WorkflowStatus.READY.name,
                        failureReason = "Recovered after interruption; interrupted steps are blocked pending reconciliation.",
                        updatedAt = now
                    )
                )
            }
        }
        return runningWfs.size + runningSteps.size
    }

    private suspend fun pauseWorkflowInternal(wf: WorkflowEntity, reason: String, now: Long): WorkflowExecutionOutcome {
        val paused = updateWorkflowStatus(wf, WorkflowStatus.PAUSED, failureReason = reason, now = now)
        emitWorkflowEvent(OfficeEventType.WORKFLOW_PAUSED, paused, reason, now)
        val steps = db.m10Dao().getStepsForWorkflow(wf.id)
        return WorkflowExecutionOutcome(
            wf.id, WorkflowStatus.PAUSED,
            steps.count { it.status == WorkflowStatus.COMPLETED.name },
            steps.size,
            reason,
            wf.executionOrigin
        )
    }

    private suspend fun updateWorkflowStatus(
        wf: WorkflowEntity,
        target: WorkflowStatus,
        executionOrigin: String = wf.executionOrigin,
        failureReason: String = wf.failureReason,
        startedAt: Long? = wf.startedAt,
        completedAt: Long? = wf.completedAt,
        now: Long
    ): WorkflowEntity {
        val safeTarget = if (WorkflowStateMachine.canTransition(WorkflowStatus.fromRaw(wf.status), target)) {
            target
        } else {
            WorkflowStatus.fromRaw(wf.status)
        }
        val updated = wf.copy(
            status = safeTarget.name,
            executionOrigin = executionOrigin,
            failureReason = failureReason,
            startedAt = startedAt,
            completedAt = completedAt,
            updatedAt = now
        )
        db.m10Dao().upsertWorkflow(updated)
        return updated
    }

    private fun mergeOrigin(origins: Set<String>, fallback: String): String = when {
        origins.contains(ExecutionOrigin.LLM_GENERATED.name) -> ExecutionOrigin.LLM_GENERATED.name
        origins.contains(ExecutionOrigin.DETERMINISTIC_OFFLINE.name) -> ExecutionOrigin.DETERMINISTIC_OFFLINE.name
        else -> fallback
    }

    private suspend fun logAudit(companyId: String, actorId: String, action: String, targetId: String, details: String, now: Long) {
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = "aud-${UUID.randomUUID()}",
                companyId = companyId,
                actorId = actorId,
                actorName = actorId,
                action = action,
                targetType = "WORKFLOW",
                targetId = targetId,
                details = details.take(500),
                timestamp = now
            )
        )
    }

    private fun emitWorkflowEvent(
        type: OfficeEventType,
        wf: WorkflowEntity,
        label: String,
        now: Long,
        employeeId: String = wf.leadEmployeeId ?: "emp-ceo",
        taskId: String? = null
    ) {
        godotSyncManager?.stampAndDispatch(
            OfficeEvent(
                id = "evt-wf-${wf.id}-${type.name}-$now-${UUID.randomUUID().toString().take(4)}",
                type = type,
                employeeId = employeeId,
                targetZone = "OPERATIONS",
                label = label.take(80),
                timestamp = now,
                taskId = taskId,
                metadata = mapOf("workflowId" to wf.id, "status" to wf.status)
            )
        )
    }
}
