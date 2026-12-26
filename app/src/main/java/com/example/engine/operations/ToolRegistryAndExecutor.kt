package com.example.engine.operations

import androidx.room.withTransaction
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.engine.ai.ModelRouter
import com.example.engine.collaboration.AgentCommunicationEngine
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.orchestrator.ApprovalVerificationResult
import com.example.engine.orchestrator.CapabilityGuard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

data class ToolDefinition(
    val id: String,
    val description: String,
    val inputSchema: String,
    val outputSchema: String,
    val actionCategory: String,
    val requiredPermissions: Set<String> = emptySet(),
    val riskLevel: RiskLevel = RiskLevel.LOW,
    val timeoutMs: Long = 15_000L,
    val maxRetries: Int = 1,
    val executionMode: String = "LOCAL_DETERMINISTIC", // LOCAL_DETERMINISTIC, LOCAL_FILE, EXTERNAL_UNAVAILABLE
    val auditRequired: Boolean = true,
    val maxPayloadBytes: Int = 64 * 1024
)

data class ToolExecutionContext(
    val companyId: String,
    val agent: EmployeeEntity,
    val workflowId: String? = null,
    val stepId: String? = null,
    val taskId: String? = null,
    val departmentId: String? = null,
    val projectId: String? = null,
    val approvalId: String? = null,
    val approvalVersion: Int = 1,
    val retryAttempt: Int = 0
)

data class ToolExecutionResult(
    val status: ToolExecutionStatus,
    val summary: String,
    val outputJson: String = "{}",
    val deliverable: DeliverableEntity? = null,
    val approvalRequestId: String? = null,
    val errorMessage: String = "",
    val executionRecordId: String = ""
)

fun interface ToolHandler {
    suspend fun invoke(params: JSONObject, ctx: ToolExecutionContext): ToolExecutionResult
}

/**
 * M10 extensible, permission-gated tool registry and executor.
 *
 * Security & honesty guarantees:
 * - Enforces Emergency Stop, agent status, required permissions, and ApprovalPolicyEngine.
 * - Rejects oversized or malformed JSON payloads.
 * - Runs handlers with bounded timeouts (`withTimeoutOrNull`).
 * - Redacts secrets before persisting input previews or error messages.
 * - Records every invocation (including denials/failures/timeouts) in `tool_executions`.
 * - External connectors (`external.email`, `external.publish`) honestly report unavailable
 *   after Owner approval rather than faking delivery.
 */
class ToolRegistryAndExecutor(
    private val db: SardenaDatabase,
    private val approvalPolicyEngine: ApprovalPolicyEngine,
    private val deliverableFileManager: DeliverableFileManager,
    private val knowledgeService: OrganizationalKnowledgeService,
    private val communicationEngine: AgentCommunicationEngine,
    val connectorRegistry: ExternalConnectorRegistry = ExternalConnectorRegistry()
) {
    private val definitions = linkedMapOf<String, ToolDefinition>()
    private val handlers = mutableMapOf<String, ToolHandler>()

    init {
        registerBuiltInTools()
    }

    fun registerTool(definition: ToolDefinition, handler: ToolHandler) {
        definitions[definition.id] = definition
        handlers[definition.id] = handler
    }

    fun listDefinitions(): List<ToolDefinition> = definitions.values.toList()

    fun getDefinition(toolId: String): ToolDefinition? = definitions[toolId]

    suspend fun execute(
        toolId: String,
        rawParamsJson: String,
        ctx: ToolExecutionContext,
        now: Long = System.currentTimeMillis()
    ): ToolExecutionResult {
        val startMs = System.currentTimeMillis()
        val def = definitions[toolId]
            ?: return recordAndReturn(
                ctx = ctx,
                toolId = toolId,
                riskLevel = RiskLevel.HIGH.name,
                executionMode = "UNKNOWN",
                inputHash = sha256(rawParamsJson),
                inputPreview = redactAndBound(rawParamsJson),
                durationMs = 0L,
                result = ToolExecutionResult(
                    status = ToolExecutionStatus.FAILED,
                    summary = "Tool '$toolId' is not registered.",
                    errorMessage = "Unknown tool id: $toolId"
                ),
                now = now
            )

        // 1. Emergency Stop check
        val company = db.companyDao().getPrimaryCompany()
        if (company?.isPaused == true) {
            return recordAndReturn(
                ctx, toolId, def.riskLevel.name, def.executionMode,
                sha256(rawParamsJson), redactAndBound(rawParamsJson),
                System.currentTimeMillis() - startMs,
                ToolExecutionResult(
                    status = ToolExecutionStatus.CANCELLED,
                    summary = "Blocked by Emergency Stop.",
                    errorMessage = "Emergency Stop is active."
                ),
                now
            )
        }

        // 2. Payload size & JSON integrity check
        val payloadBytes = rawParamsJson.toByteArray(Charsets.UTF_8).size
        if (payloadBytes > def.maxPayloadBytes) {
            return recordAndReturn(
                ctx, toolId, def.riskLevel.name, def.executionMode,
                sha256(rawParamsJson.take(4096)), redactAndBound(rawParamsJson),
                System.currentTimeMillis() - startMs,
                ToolExecutionResult(
                    status = ToolExecutionStatus.DENIED,
                    summary = "Tool payload exceeded maximum allowed size ($payloadBytes > ${def.maxPayloadBytes} bytes).",
                    errorMessage = "Payload too large."
                ),
                now
            )
        }

        val parsedParams = try {
            if (rawParamsJson.isBlank()) JSONObject() else JSONObject(rawParamsJson)
        } catch (e: Exception) {
            return recordAndReturn(
                ctx, toolId, def.riskLevel.name, def.executionMode,
                sha256(rawParamsJson), redactAndBound(rawParamsJson),
                System.currentTimeMillis() - startMs,
                ToolExecutionResult(
                    status = ToolExecutionStatus.FAILED,
                    summary = "Malformed JSON parameters for tool '$toolId'.",
                    errorMessage = redactAndBound(e.message ?: "Invalid JSON")
                ),
                now
            )
        }

        // 3. Employee active & explicit tool/permission grant check
        val agentTools = CapabilityGuard.parseCsvSet(ctx.agent.toolsCsv)
        val agentPerms = CapabilityGuard.parseCsvSet(ctx.agent.permissionsCsv)
        val missingPerms = def.requiredPermissions.filter { perm ->
            perm.uppercase() !in agentTools && perm.uppercase() !in agentPerms
        }
        if (ctx.agent.status.uppercase() in setOf("SUSPENDED", "ARCHIVED")) {
            return recordAndReturn(
                ctx, toolId, def.riskLevel.name, def.executionMode,
                sha256(rawParamsJson), redactAndBound(rawParamsJson),
                System.currentTimeMillis() - startMs,
                ToolExecutionResult(
                    status = ToolExecutionStatus.DENIED,
                    summary = "${ctx.agent.name} is ${ctx.agent.status} and cannot invoke tools.",
                    errorMessage = "Inactive agent."
                ),
                now
            )
        }
        if (missingPerms.isNotEmpty() && ctx.agent.id != CompanySeeder.OWNER_ID) {
            return recordAndReturn(
                ctx, toolId, def.riskLevel.name, def.executionMode,
                sha256(rawParamsJson), redactAndBound(rawParamsJson),
                System.currentTimeMillis() - startMs,
                ToolExecutionResult(
                    status = ToolExecutionStatus.DENIED,
                    summary = "${ctx.agent.name} lacks permission(s) ${missingPerms.joinToString()} for $toolId.",
                    errorMessage = "Missing permissions: ${missingPerms.joinToString()}"
                ),
                now
            )
        }

        // 4. ApprovalPolicyEngine check (with cryptographic binding check if approvalId provided)
        var claimedApprovalVersion: Int? = null
        val eval = approvalPolicyEngine.evaluateAction(
            companyId = ctx.companyId,
            actor = ctx.agent,
            actionCategory = def.actionCategory
        )
        when (eval) {
            is PolicyEvaluation.Denied -> {
                return recordAndReturn(
                    ctx, toolId, def.riskLevel.name, def.executionMode,
                    sha256(rawParamsJson), redactAndBound(rawParamsJson),
                    System.currentTimeMillis() - startMs,
                    ToolExecutionResult(
                        status = ToolExecutionStatus.DENIED,
                        summary = eval.reason,
                        errorMessage = eval.reason
                    ),
                    now
                )
            }
            is PolicyEvaluation.NeedsApproval -> {
                if (ctx.approvalId.isNullOrBlank()) {
                    val req = approvalPolicyEngine.createBoundApprovalRequest(
                        companyId = ctx.companyId,
                        requestedByEmployeeId = ctx.agent.id,
                        actionType = toolId.uppercase().replace('.', '_'),
                        actionCategory = def.actionCategory,
                        title = "Tool approval: $toolId",
                        justification = "${ctx.agent.name} requested to run $toolId (${def.riskLevel}).",
                        payloadJson = if (rawParamsJson.isBlank()) "{}" else rawParamsJson,
                        relatedTaskId = ctx.taskId,
                        requestVersion = ctx.approvalVersion,
                        now = now
                    )
                    return recordAndReturn(
                        ctx, toolId, def.riskLevel.name, def.executionMode,
                        sha256(rawParamsJson), redactAndBound(rawParamsJson),
                        System.currentTimeMillis() - startMs,
                        ToolExecutionResult(
                            status = ToolExecutionStatus.NEEDS_APPROVAL,
                            summary = "Awaiting Owner approval (${req.id}) for $toolId.",
                            approvalRequestId = req.id
                        ),
                        now
                    )
                }
                val verification = db.withTransaction {
                    val checked = approvalPolicyEngine.verifyExecutionBinding(
                        approvalId = ctx.approvalId,
                        expectedActionType = toolId.uppercase().replace('.', '_'),
                        currentPayloadJson = if (rawParamsJson.isBlank()) "{}" else rawParamsJson,
                        expectedVersion = ctx.approvalVersion,
                        expectedTaskId = ctx.taskId.orEmpty(),
                        expectedCompanyId = ctx.companyId,
                        nowMs = now
                    )
                    val configuredEmailCanExecute = checked is ApprovalVerificationResult.Valid &&
                        checked.isDraftOnly &&
                        toolId == "external.email" &&
                        runCatching {
                            connectorRegistry.get(ExternalConnectorRegistry.ID_EMAIL)
                                ?.healthCheck()
                                ?.authState == ConnectorAuthState.UNVERIFIED
                        }.getOrDefault(false)
                    if (
                        checked is ApprovalVerificationResult.Valid &&
                        (!checked.isDraftOnly || configuredEmailCanExecute)
                    ) {
                        val claimed = db.governanceDao().claimApprovalForExecution(
                            id = ctx.approvalId,
                            expectedVersion = ctx.approvalVersion,
                            now = now
                        )
                        if (claimed != 1) {
                            ApprovalVerificationResult.Invalid(
                                "Approval could not be claimed atomically; it may already be executing, executed, revoked, or expired."
                            )
                        } else {
                            claimedApprovalVersion = ctx.approvalVersion
                            db.governanceDao().insertAuditLog(
                                AuditLogEntity(
                                    id = UUID.randomUUID().toString(),
                                    companyId = ctx.companyId,
                                    actorId = ctx.agent.id,
                                    actorName = ctx.agent.name,
                                    action = "APPROVAL_EXECUTION_CLAIMED",
                                    targetType = "APPROVAL",
                                    targetId = ctx.approvalId,
                                    details = "Approval atomically claimed for tool '$toolId' (version ${ctx.approvalVersion}); a crash or ambiguous result requires reconciliation before retry.",
                                    severity = "WARN",
                                    timestamp = now
                                )
                            )
                            checked
                        }
                    } else {
                        checked
                    }
                }
                if (verification is ApprovalVerificationResult.Invalid) {
                    return recordAndReturn(
                        ctx, toolId, def.riskLevel.name, def.executionMode,
                        sha256(rawParamsJson), redactAndBound(rawParamsJson),
                        System.currentTimeMillis() - startMs,
                        ToolExecutionResult(
                            status = ToolExecutionStatus.DENIED,
                            summary = "Approval verification failed: ${verification.reason}",
                            errorMessage = verification.reason
                        ),
                        now
                    )
                }
            }
            is PolicyEvaluation.Allowed -> Unit
        }

        // 5. Execute bounded with timeout
        val handler = handlers[toolId]!!
        val result = try {
            withTimeoutOrNull(def.timeoutMs) {
                handler.invoke(parsedParams, ctx)
            } ?: ToolExecutionResult(
                status = ToolExecutionStatus.TIMEOUT,
                summary = "Tool '$toolId' timed out after ${def.timeoutMs} ms.",
                errorMessage = "Execution timeout."
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            ToolExecutionResult(
                status = ToolExecutionStatus.FAILED,
                summary = "Tool '$toolId' failed: ${ModelRouter.redactSecrets(t.message)}",
                errorMessage = ModelRouter.redactSecrets(t.message)
            )
        }

        if (claimedApprovalVersion != null && result.status != ToolExecutionStatus.SUCCESS) {
            db.governanceDao().insertAuditLog(
                AuditLogEntity(
                    id = UUID.randomUUID().toString(),
                    companyId = ctx.companyId,
                    actorId = ctx.agent.id,
                    actorName = ctx.agent.name,
                    action = "APPROVAL_EXECUTION_REQUIRES_RECONCILIATION",
                    targetType = "APPROVAL",
                    targetId = ctx.approvalId.orEmpty(),
                    details = "Tool '$toolId' returned ${result.status}; approval remains EXECUTING because provider-side effects may be ambiguous. ${result.errorMessage.take(240)}",
                    severity = "CRITICAL",
                    timestamp = System.currentTimeMillis()
                )
            )
        }

        if (result.status == ToolExecutionStatus.SUCCESS &&
            !ctx.approvalId.isNullOrBlank() &&
            claimedApprovalVersion != null
        ) {
            val finalized = approvalPolicyEngine.markApprovalExecuted(
                approvalId = ctx.approvalId,
                nowMs = System.currentTimeMillis(),
                expectedVersion = claimedApprovalVersion!!
            )
            if (!finalized) {
                return recordAndReturn(
                    ctx, toolId, def.riskLevel.name, def.executionMode,
                    sha256(rawParamsJson), redactAndBound(rawParamsJson),
                    System.currentTimeMillis() - startMs,
                    ToolExecutionResult(
                        status = ToolExecutionStatus.FAILED,
                        summary = "The handler reported success, but approval finalization failed. The approval remains claimed for manual reconciliation; do not retry automatically.",
                        errorMessage = "APPROVAL_FINALIZATION_REQUIRES_RECONCILIATION"
                    ),
                    now
                )
            }
        }

        return recordAndReturn(
            ctx = ctx,
            toolId = toolId,
            riskLevel = def.riskLevel.name,
            executionMode = def.executionMode,
            inputHash = sha256(rawParamsJson),
            inputPreview = redactAndBound(rawParamsJson),
            durationMs = (System.currentTimeMillis() - startMs).coerceAtLeast(0L),
            result = result,
            now = now
        )
    }

    private suspend fun recordAndReturn(
        ctx: ToolExecutionContext,
        toolId: String,
        riskLevel: String,
        executionMode: String,
        inputHash: String,
        inputPreview: String,
        durationMs: Long,
        result: ToolExecutionResult,
        now: Long
    ): ToolExecutionResult {
        val execId = "texec-${UUID.randomUUID().toString().take(12)}"
        db.m10Dao().insertToolExecution(
            ToolExecutionEntity(
                id = execId,
                companyId = ctx.companyId,
                workflowId = ctx.workflowId,
                stepId = ctx.stepId,
                taskId = ctx.taskId,
                toolId = toolId,
                agentId = ctx.agent.id,
                riskLevel = riskLevel,
                executionMode = executionMode,
                status = result.status.name,
                inputHash = inputHash,
                inputPreview = inputPreview,
                outputSummary = ModelRouter.redactSecrets(result.summary).take(400),
                errorMessage = ModelRouter.redactSecrets(result.errorMessage).take(400),
                approvalId = ctx.approvalId ?: result.approvalRequestId,
                durationMs = durationMs,
                retryAttempt = ctx.retryAttempt,
                executedAt = now
            )
        )
        return result.copy(executionRecordId = execId)
    }

    private fun registerBuiltInTools() {
        registerTool(
            ToolDefinition(
                id = "knowledge.search",
                description = "Searches organizational memory using deterministic lexical ranking with access control.",
                inputSchema = """{"query":"string","limit":"int?"}""",
                outputSchema = """{"count":"int","hits":[{"id":"string","title":"string","score":"int"}]}""",
                actionCategory = ApprovalPolicyEngine.CAT_READ_INTERNAL,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_DETERMINISTIC"
            )
        ) { params, ctx ->
            val query = params.optString("query", "")
            val limit = params.optInt("limit", 8).coerceIn(1, 25)
            val hits = knowledgeService.searchForEmployee(ctx.agent, query, limit = limit)
            val arr = JSONArray()
            hits.forEach { hit ->
                arr.put(JSONObject().apply {
                    put("id", hit.memory.id)
                    put("title", hit.memory.title)
                    put("category", hit.memory.category)
                    put("score", hit.score)
                })
            }
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Found ${hits.size} authorized knowledge record(s) for '$query'.",
                outputJson = JSONObject().put("count", hits.size).put("hits", arr).toString()
            )
        }

        registerTool(
            ToolDefinition(
                id = "document.create",
                description = "Creates a real local deliverable document (MD, TXT, CSV, JSON, HTML) with SHA-256 checksum.",
                inputSchema = """{"title":"string","format":"MD|TXT|CSV|JSON|HTML","content":"string","summary":"string?"}""",
                outputSchema = """{"deliverableId":"string","fileName":"string","sha256":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_CREATE_INTERNAL_DOC,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_FILE"
            )
        ) { params, ctx ->
            val title = params.optString("title").ifBlank { "Workflow Document" }
            val format = params.optString("format", "MD").uppercase().takeIf {
                it in setOf("MD", "TXT", "CSV", "JSON", "HTML")
            } ?: "MD"
            val rawContent = params.optString("content").ifBlank { "# $title\n\nGenerated locally by ${ctx.agent.name}." }
            val safeContent = if (format == "CSV") {
                rawContent.lines().joinToString("\n") { line ->
                    line.split(",").joinToString(",") { cell ->
                        DeliverableFileManager.neutralizeSpreadsheetText(cell)
                    }
                }
            } else rawContent
            val summary = params.optString("summary", "Generated by tool document.create")
            val deliverable = deliverableFileManager.writeTextDeliverable(
                title = title,
                format = format,
                content = safeContent,
                createdByEmployeeId = ctx.agent.id,
                departmentId = ctx.departmentId ?: ctx.agent.departmentId,
                projectId = ctx.projectId,
                taskId = ctx.taskId,
                summary = summary,
                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
                validationStatus = "PENDING"
            ).copy(companyId = ctx.companyId)
            db.knowledgeDao().upsertDeliverable(deliverable)
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Created $format deliverable '${deliverable.fileName}' (${deliverable.sizeBytes} bytes).",
                outputJson = JSONObject()
                    .put("deliverableId", deliverable.id)
                    .put("fileName", deliverable.fileName)
                    .put("sha256", deliverable.sha256)
                    .toString(),
                deliverable = deliverable
            )
        }

        registerTool(
            ToolDefinition(
                id = "spreadsheet.create",
                description = "Creates a real OpenXML .xlsx spreadsheet with formula-injection neutralization.",
                inputSchema = """{"title":"string","sheetName":"string?","headers":["string"],"rows":[["string"]]}""",
                outputSchema = """{"deliverableId":"string","fileName":"string","rows":"int"}""",
                actionCategory = ApprovalPolicyEngine.CAT_CREATE_INTERNAL_DOC,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_FILE"
            )
        ) { params, ctx ->
            val title = params.optString("title").ifBlank { "Operations Workbook" }
            val sheetName = params.optString("sheetName", "Data")
            val headersArr = params.optJSONArray("headers") ?: JSONArray().put("Item").put("Status")
            val headers = (0 until headersArr.length()).map { headersArr.optString(it) }
            val rowsArr = params.optJSONArray("rows") ?: JSONArray()
            val rows = (0 until rowsArr.length()).map { r ->
                val rowArr = rowsArr.optJSONArray(r) ?: JSONArray()
                (0 until rowArr.length()).map { c -> rowArr.optString(c) }
            }
            val deliverable = deliverableFileManager.writeXlsxDeliverable(
                title = title,
                sheetName = sheetName,
                headers = headers,
                rows = rows,
                createdByEmployeeId = ctx.agent.id,
                departmentId = ctx.departmentId ?: ctx.agent.departmentId,
                projectId = ctx.projectId,
                taskId = ctx.taskId,
                summary = params.optString("summary", "Workbook with ${rows.size} row(s)."),
                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
                validationStatus = "PENDING"
            ).copy(companyId = ctx.companyId)
            db.knowledgeDao().upsertDeliverable(deliverable)
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Created XLSX '${deliverable.fileName}' (${rows.size} data row(s)).",
                outputJson = JSONObject()
                    .put("deliverableId", deliverable.id)
                    .put("fileName", deliverable.fileName)
                    .put("rows", rows.size)
                    .toString(),
                deliverable = deliverable
            )
        }

        registerTool(
            ToolDefinition(
                id = "pdf.create",
                description = "Creates a real local PDF deliverable document with SHA-256 checksum.",
                inputSchema = """{"title":"string","lines":["string"],"summary":"string?"}""",
                outputSchema = """{"deliverableId":"string","fileName":"string","sha256":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_CREATE_INTERNAL_DOC,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_FILE"
            )
        ) { params, ctx ->
            val title = params.optString("title").ifBlank { "Executive Report" }
            val linesArr = params.optJSONArray("lines") ?: JSONArray().put("Generated locally by ${ctx.agent.name}.")
            val lines = (0 until linesArr.length()).map { linesArr.optString(it) }
            val deliverable = deliverableFileManager.writePdfDeliverable(
                title = title,
                bodyLines = lines,
                createdByEmployeeId = ctx.agent.id,
                departmentId = ctx.departmentId ?: ctx.agent.departmentId,
                projectId = ctx.projectId,
                taskId = ctx.taskId,
                summary = params.optString("summary", "PDF report generated locally."),
                executionOrigin = ExecutionOrigin.DETERMINISTIC_OFFLINE.name,
                validationStatus = "PENDING"
            ).copy(companyId = ctx.companyId)
            db.knowledgeDao().upsertDeliverable(deliverable)
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Created PDF '${deliverable.fileName}' (${deliverable.sizeBytes} bytes).",
                outputJson = JSONObject()
                    .put("deliverableId", deliverable.id)
                    .put("fileName", deliverable.fileName)
                    .put("sha256", deliverable.sha256)
                    .toString(),
                deliverable = deliverable
            )
        }

        registerTool(
            ToolDefinition(
                id = "task.create",
                description = "Creates a persistent internal task assigned to an active employee.",
                inputSchema = """{"title":"string","description":"string","departmentId":"string","assigneeId":"string"}""",
                outputSchema = """{"taskId":"string","status":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_MODIFY_RECORD,
                riskLevel = RiskLevel.MEDIUM,
                executionMode = "LOCAL_DETERMINISTIC"
            )
        ) { params, ctx ->
            val title = params.optString("title").trim()
            require(title.isNotEmpty()) { "task.create requires a non-empty title." }
            val deptId = params.optString("departmentId").ifBlank { ctx.departmentId ?: ctx.agent.departmentId }
            val assigneeId = params.optString("assigneeId").ifBlank { ctx.agent.id }
            val task = TaskEntity(
                id = "task-${UUID.randomUUID().toString().take(10)}",
                companyId = ctx.companyId,
                projectId = ctx.projectId,
                title = title.take(140),
                description = params.optString("description", title).take(1200),
                departmentId = deptId,
                creatorId = ctx.agent.id,
                assigneeId = assigneeId,
                status = TaskStatus.QUEUED.name
            )
            db.taskDao().upsert(task)
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Created task '${task.title}' (${task.id}).",
                outputJson = JSONObject().put("taskId", task.id).put("status", task.status).toString()
            )
        }

        registerTool(
            ToolDefinition(
                id = "message.send",
                description = "Sends an audited internal message via AgentCommunicationEngine.",
                inputSchema = """{"conversationId":"string","body":"string","threadType":"string?"}""",
                outputSchema = """{"messageId":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_MODIFY_RECORD,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_DETERMINISTIC"
            )
        ) { params, ctx ->
            val convId = params.optString("conversationId")
            val body = params.optString("body")
            require(convId.isNotBlank() && body.isNotBlank()) { "message.send requires conversationId and body." }
            val msg = communicationEngine.sendAgentMessage(
                conversationId = convId,
                senderEmployeeId = ctx.agent.id,
                body = body,
                threadType = params.optString("threadType", "CHAT"),
                relatedTaskId = ctx.taskId,
                relatedProjectId = ctx.projectId
            )
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Sent internal message (${msg.id}).",
                outputJson = JSONObject().put("messageId", msg.id).toString()
            )
        }

        registerTool(
            ToolDefinition(
                id = "workflow.status",
                description = "Reads the real persisted status and step summary of a workflow.",
                inputSchema = """{"workflowId":"string"}""",
                outputSchema = """{"workflowId":"string","status":"string","completedSteps":"int","totalSteps":"int"}""",
                actionCategory = ApprovalPolicyEngine.CAT_READ_INTERNAL,
                riskLevel = RiskLevel.LOW,
                executionMode = "LOCAL_DETERMINISTIC"
            )
        ) { params, ctx ->
            val wfId = params.optString("workflowId").ifBlank { ctx.workflowId.orEmpty() }
            val wf = db.m10Dao().getWorkflowById(wfId)
                ?: return@registerTool ToolExecutionResult(
                    status = ToolExecutionStatus.FAILED,
                    summary = "Workflow '$wfId' not found.",
                    errorMessage = "Not found"
                )
            val steps = db.m10Dao().getStepsForWorkflow(wf.id)
            val done = steps.count { it.status == WorkflowStatus.COMPLETED.name }
            ToolExecutionResult(
                status = ToolExecutionStatus.SUCCESS,
                summary = "Workflow '${wf.title}' is ${wf.status} ($done/${steps.size} steps completed).",
                outputJson = JSONObject()
                    .put("workflowId", wf.id)
                    .put("status", wf.status)
                    .put("completedSteps", done)
                    .put("totalSteps", steps.size)
                    .toString()
            )
        }

        // Honest external connectors: routed through ExternalConnectorRegistry,
        // gated by Owner approval and Emergency Stop, and NEVER fabricating delivery.
        registerTool(
            ToolDefinition(
                id = "external.email",
                description = "Outbound email connector (Owner-approval gated; external SMTP/API connector unavailable in offline build).",
                inputSchema = """{"to":"string","subject":"string","body":"string"}""",
                outputSchema = """{"acceptedByRelay":"boolean","deliveryConfirmed":"boolean","reason":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_EXTERNAL_COMM,
                requiredPermissions = setOf("EXTERNAL_EMAIL"),
                riskLevel = RiskLevel.HIGH,
                executionMode = "EXTERNAL_UNAVAILABLE"
            )
        ) { params, ctx ->
            val paused = db.companyDao().getPrimaryCompany()?.isPaused == true
            val result = connectorRegistry.invoke(
                connectorId = ExternalConnectorRegistry.ID_EMAIL,
                payload = params,
                context = ConnectorInvocationContext(
                    companyId = ctx.companyId,
                    actorEmployeeId = ctx.agent.id,
                    actionName = "external.email",
                    approvalId = ctx.approvalId,
                    isEmergencyStopped = paused,
                    idempotencyKey = ctx.approvalId
                )
            )
            mapConnectorResult(result)
        }

        registerTool(
            ToolDefinition(
                id = "external.publish",
                description = "External content publication connector (Owner-approval gated; external publishing API unavailable).",
                inputSchema = """{"channel":"string","title":"string","body":"string"}""",
                outputSchema = """{"published":"boolean","reason":"string"}""",
                actionCategory = ApprovalPolicyEngine.CAT_EXTERNAL_COMM,
                requiredPermissions = setOf("PUBLISH_CONTENT"),
                riskLevel = RiskLevel.HIGH,
                executionMode = "EXTERNAL_UNAVAILABLE"
            )
        ) { params, ctx ->
            val paused = db.companyDao().getPrimaryCompany()?.isPaused == true
            val result = connectorRegistry.invoke(
                connectorId = ExternalConnectorRegistry.ID_SOCIAL_MEDIA,
                payload = params,
                context = ConnectorInvocationContext(
                    companyId = ctx.companyId,
                    actorEmployeeId = ctx.agent.id,
                    actionName = "external.publish",
                    approvalId = ctx.approvalId,
                    isEmergencyStopped = paused
                )
            )
            mapConnectorResult(result)
        }
    }

    private fun mapConnectorResult(result: ConnectorResult): ToolExecutionResult = when (result) {
        is ConnectorResult.Executed -> ToolExecutionResult(
            status = ToolExecutionStatus.SUCCESS,
            summary = ModelRouter.redactSecrets(result.summary),
            outputJson = result.metadataJson
        )
        is ConnectorResult.Unavailable -> ToolExecutionResult(
            status = ToolExecutionStatus.FAILED,
            summary = ModelRouter.redactSecrets(result.message),
            errorMessage = result.code
        )
        is ConnectorResult.AuthRequired -> ToolExecutionResult(
            status = ToolExecutionStatus.DENIED,
            summary = ModelRouter.redactSecrets(result.message),
            errorMessage = "CONNECTOR_AUTH_REQUIRED"
        )
        is ConnectorResult.Blocked -> ToolExecutionResult(
            status = ToolExecutionStatus.DENIED,
            summary = ModelRouter.redactSecrets(result.reason),
            errorMessage = "CONNECTOR_BLOCKED"
        )
        is ConnectorResult.Failed -> ToolExecutionResult(
            status = ToolExecutionStatus.FAILED,
            summary = ModelRouter.redactSecrets(result.message),
            errorMessage = result.code
        )
    }

    private fun redactAndBound(raw: String): String =
        ModelRouter.redactSecrets(raw).take(320)

    private fun sha256(raw: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
