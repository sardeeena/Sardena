package com.example.engine.orchestrator

import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.*
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class OrchestrationEngine(
    private val db: SardenaDatabase,
    private val prefs: SecurityPreferences,
    private val files: DeliverableFileManager,
    private val godotBridge: GodotBridgeContract
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _officeEvents = MutableSharedFlow<OfficeEvent>(replay = 24, extraBufferCapacity = 64)
    val officeEvents: SharedFlow<OfficeEvent> = _officeEvents.asSharedFlow()

    private val _activeJobCount = MutableStateFlow(0)
    val activeJobCount: StateFlow<Int> = _activeJobCount.asStateFlow()

    private val _lastStatusBanner = MutableStateFlow("Ready • Local-first engine active")
    val lastStatusBanner: StateFlow<String> = _lastStatusBanner.asStateFlow()

    private val executionSemaphore = Semaphore(2)
    private val runningJobs = mutableMapOf<String, Job>()
    private val localFallback = StructuredLocalEngine()

    private fun emitOfficeEvent(
        type: OfficeEventType,
        employeeId: String,
        targetZone: String,
        label: String,
        targetEmployeeId: String? = null
    ) {
        val event = OfficeEvent(
            id = UUID.randomUUID().toString(),
            type = type,
            employeeId = employeeId,
            targetEmployeeId = targetEmployeeId,
            targetZone = targetZone,
            label = label
        )
        _officeEvents.tryEmit(event)
        godotBridge.dispatchEvent(event)
    }

    /**
     * Real multi-agent CEO workflow triggered by Owner instruction.
     * Creates a project, decomposes tasks across active departments, runs them
     * via the resource-aware scheduler, produces real deliverables, logs messages,
     * raises human approval gates when sensitive, and indexes results into memory.
     */
    suspend fun submitOwnerDirective(directive: String): Result<ProjectEntity> {
        val clean = directive.trim()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("Directive cannot be empty."))

        val company = db.companyDao().getPrimaryCompany()
            ?: return Result.failure(IllegalStateException("Company not initialized."))
        if (company.isPaused) {
            return Result.failure(IllegalStateException("Company operations are paused (Emergency Stop active). Resume operations first."))
        }

        val now = System.currentTimeMillis()
        val ceo = db.employeeDao().getById("emp-ceo")
            ?: db.employeeDao().getAll().firstOrNull { it.seniority == "C_LEVEL" }
            ?: return Result.failure(IllegalStateException("No CEO or executive employee available."))
        val owner = db.employeeDao().getAll().firstOrNull { it.seniority == "OWNER" }

        // Persist Owner message in Owner <> CEO channel
        db.communicationDao().insertMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = "conv-owner-ceo",
                senderId = owner?.id ?: CompanySeeder.OWNER_ID,
                senderName = owner?.name ?: "Owner",
                recipientId = ceo.id,
                messageType = "TEXT",
                body = clean,
                timestamp = now
            )
        )
        db.communicationDao().upsertConversation(
            (db.communicationDao().getConversation("conv-owner-ceo") ?: ConversationEntity(
                id = "conv-owner-ceo",
                companyId = company.id,
                title = "Owner <> CEO Direct Line",
                conversationType = "OWNER_CEO",
                departmentId = ceo.departmentId,
                participantIdsCsv = "${CompanySeeder.OWNER_ID},${ceo.id}"
            )).copy(lastMessagePreview = clean.take(90), lastMessageAt = now)
        )

        // Create Project
        val projectTitle = deriveProjectTitle(clean)
        val projectId = "proj-${UUID.randomUUID().toString().take(8)}"
        val lower = clean.lowercase()
        val priority = if (lower.contains("urgent") || lower.contains("critical") || lower.contains("immediate")) "HIGH" else "MEDIUM"
        val project = ProjectEntity(
            id = projectId,
            companyId = company.id,
            title = projectTitle,
            objective = clean,
            leadDepartmentId = "dept-ops",
            ownerEmployeeId = ceo.id,
            status = "ACTIVE",
            priority = priority,
            progressPercent = 5,
            milestonesCsv = "Discovery & Scope,Departmental Analysis,QA Verification,Owner Review",
            deadlineAt = now + 7 * 86_400_000L,
            budgetAllocated = if (lower.contains("investment") || lower.contains("budget")) 50000.0 else 15000.0,
            createdAt = now,
            updatedAt = now
        )
        db.projectDao().upsert(project)

        // Create Project conversation
        val allDepts = db.departmentDao().getAll().filter { !it.isPaused }
        val activeEmps = db.employeeDao().getAll().filter { it.status != "ARCHIVED" && it.status != "SUSPENDED" }
        val targetDeptIds = selectRelevantDepartments(lower, allDepts.map { it.id }.toSet())
        val delegates = targetDeptIds.mapNotNull { deptId ->
            activeEmps.firstOrNull { it.departmentId == deptId && it.seniority in listOf("C_LEVEL", "DIRECTOR", "MANAGER") }
                ?: activeEmps.firstOrNull { it.departmentId == deptId }
        }.distinctBy { it.id }

        val projectConvId = "conv-$projectId"
        db.communicationDao().upsertConversation(
            ConversationEntity(
                id = projectConvId,
                companyId = company.id,
                title = "Project: ${projectTitle.take(36)}",
                conversationType = "CROSS_DEPT",
                projectId = projectId,
                participantIdsCsv = (listOf(ceo.id) + delegates.map { it.id }).joinToString(","),
                lastMessagePreview = "CEO kicked off cross-departmental execution.",
                lastMessageAt = now
            )
        )

        // Log CEO acknowledgement
        db.communicationDao().insertMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = "conv-owner-ceo",
                senderId = ceo.id,
                senderName = "${ceo.name} (CEO)",
                recipientId = owner?.id ?: CompanySeeder.OWNER_ID,
                messageType = "DELEGATION",
                body = "Directive received. Created project \"$projectTitle\" and mobilized ${delegates.size} department lead(s): ${delegates.joinToString { it.jobTitle }}. Deliverables and any sensitive approvals will appear here as each workstream completes.",
                relatedProjectId = projectId,
                timestamp = now + 10
            )
        )

        emitOfficeEvent(
            type = OfficeEventType.EMPLOYEE_MEETING_STARTED,
            employeeId = ceo.id,
            targetZone = "CONFERENCE",
            label = "Kickoff: ${projectTitle.take(28)}"
        )

        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = company.id,
                actorId = ceo.id,
                actorName = ceo.name,
                action = "PROJECT_CREATED_BY_DIRECTIVE",
                targetType = "PROJECT",
                targetId = projectId,
                details = "Decomposed directive into ${delegates.size} departmental tasks.",
                severity = "INFO"
            )
        )

        // Create real tasks per department
        val requiresSensitiveApproval = lower.contains("email") ||
            lower.contains("publish") ||
            lower.contains("invest") ||
            lower.contains("payment") ||
            lower.contains("purchase") ||
            lower.contains("transaction") ||
            lower.contains("hire")

        val tasks = delegates.mapIndexed { idx, emp ->
            val dept = allDepts.firstOrNull { it.id == emp.departmentId }
            val taskId = "task-${UUID.randomUUID().toString().take(8)}"
            TaskEntity(
                id = taskId,
                companyId = company.id,
                projectId = projectId,
                departmentId = emp.departmentId,
                title = "${dept?.code ?: "DEPT"}: ${taskTitleForDepartment(dept?.name ?: "Operations", projectTitle)}",
                description = "Owner Directive: $clean\n\nDeliver your ${dept?.name ?: "departmental"} analysis, highlight verified facts vs assumptions, and list concrete risks/next steps.",
                creatorId = ceo.id,
                assigneeId = emp.id,
                priority = if (idx == 0) "HIGH" else priority,
                status = "TODO",
                requiresApproval = requiresSensitiveApproval && (dept?.code in listOf("FIN", "LEG", "MKT", "SLS")),
                approvalActionType = when (dept?.code) {
                    "FIN" -> "FINANCIAL_TX"
                    "MKT" -> "PUBLISH_CONTENT"
                    "SLS" -> "EXTERNAL_EMAIL"
                    else -> null
                },
                createdAt = now + idx,
                updatedAt = now + idx
            )
        }
        db.taskDao().upsertAll(tasks)

        // Emit kickoff messages
        tasks.forEachIndexed { idx, task ->
            val emp = delegates[idx]
            db.communicationDao().insertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = projectConvId,
                    senderId = ceo.id,
                    senderName = ceo.name,
                    recipientId = emp.id,
                    messageType = "DELEGATION",
                    body = "Assigned task \"${task.title}\" (${task.priority}). Please produce a structured deliverable and flag blockers or approval gates.",
                    relatedProjectId = projectId,
                    relatedTaskId = task.id,
                    timestamp = now + 20 + idx
                )
            )
        }

        // Launch asynchronous multi-agent orchestration job
        val job = scope.launch {
            runProjectWorkflow(project, ceo, delegates, tasks, projectConvId)
        }
        runningJobs[projectId] = job
        job.invokeOnCompletion { runningJobs.remove(projectId) }

        return Result.success(project)
    }

    private suspend fun runProjectWorkflow(
        project: ProjectEntity,
        ceo: EmployeeEntity,
        delegates: List<EmployeeEntity>,
        tasks: List<TaskEntity>,
        projectConvId: String
    ) {
        val companyId = project.companyId
        val completedSections = mutableListOf<String>()
        var approvalCount = 0

        _lastStatusBanner.value = "Executing project: ${project.title.take(30)}"

        coroutineScope {
            val deferreds = tasks.map { task ->
                async {
                    executionSemaphore.withPermit {
                        val latestCompany = db.companyDao().getPrimaryCompany()
                        if (latestCompany?.isPaused == true) {
                            db.taskDao().updateResult(task.id, "WAITING", "Paused by Emergency Stop.", System.currentTimeMillis(), null)
                            return@withPermit null
                        }
                        _activeJobCount.value += 1
                        try {
                            executeSingleTaskInternal(task, projectConvId)
                        } finally {
                            _activeJobCount.value = (_activeJobCount.value - 1).coerceAtLeast(0)
                        }
                    }
                }
            }

            deferreds.forEach { d ->
                val result = d.await()
                if (result != null) {
                    completedSections.add(result.first)
                    if (result.second) approvalCount++
                    val donePct = ((completedSections.size.toFloat() / tasks.size.coerceAtLeast(1)) * 85f).toInt()
                    db.projectDao().updateProgress(project.id, donePct.coerceIn(10, 90), "ACTIVE", System.currentTimeMillis())
                }
            }
        }

        val pausedNow = db.companyDao().getPrimaryCompany()?.isPaused == true
        if (pausedNow) {
            _lastStatusBanner.value = "Emergency Stop active — execution halted safely"
            return
        }

        // Consolidated Executive Proposal by CEO (real file persisted: MD + PDF + XLSX summary)
        val dateLabel = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val consolidatedMd = buildString {
            appendLine("# Executive Consolidated Report: ${project.title}")
            appendLine("Generated: $dateLabel | Lead: ${ceo.name} (CEO)")
            appendLine("Objective: ${project.objective}")
            appendLine("Departmental Contributions: ${completedSections.size} / ${tasks.size}")
            appendLine("Pending Approval Gates: $approvalCount")
            appendLine()
            completedSections.forEach { section ->
                appendLine("---")
                appendLine(section)
                appendLine()
            }
            appendLine("---")
            appendLine("## Verification Note")
            appendLine("Every departmental output listed above was executed and persisted locally before this report was compiled. Unverified market figures or external actions remain flagged for Owner review.")
        }

        val mdDeliv = files.writeTextDeliverable(
            title = "${project.title} — Executive Report",
            format = "MD",
            content = consolidatedMd,
            createdByEmployeeId = ceo.id,
            departmentId = ceo.departmentId,
            projectId = project.id,
            taskId = null,
            summary = "Consolidated multi-department brief (${completedSections.size} inputs, $approvalCount approvals flagged)."
        )
        db.knowledgeDao().upsertDeliverable(mdDeliv)

        val pdfDeliv = files.writePdfDeliverable(
            title = project.title,
            bodyLines = consolidatedMd.lines().map { it.replace("#", "").trimStart() },
            createdByEmployeeId = ceo.id,
            departmentId = ceo.departmentId,
            projectId = project.id,
            taskId = null,
            summary = "PDF export of consolidated multi-department report."
        )
        db.knowledgeDao().upsertDeliverable(pdfDeliv)

        // Generate real OpenXML XLSX budget & milestone workbook
        val xlsxDeliv = files.writeXlsxDeliverable(
            title = "${project.title} — Budget Sheet",
            sheetName = "Executive Plan",
            headers = listOf("Workstream", "Allocation_Pct", "Estimated_USD", "Status"),
            rows = listOf(
                listOf("Discovery & Validation", "15", (project.budgetAllocated * 0.15).toInt().toString(), "COMPLETED"),
                listOf("Core Implementation", "50", (project.budgetAllocated * 0.50).toInt().toString(), "PENDING_APPROVAL"),
                listOf("Launch & Operations", "25", (project.budgetAllocated * 0.25).toInt().toString(), "PLANNED"),
                listOf("Contingency Reserve", "10", (project.budgetAllocated * 0.10).toInt().toString(), "HELD"),
                listOf("Total Budget", "100", "=SUM(C2:C5)", "SUMMARY")
            ),
            createdByEmployeeId = "emp-cfo",
            departmentId = "dept-fin",
            projectId = project.id,
            taskId = null,
            summary = "Excel workbook with formula total (=SUM(C2:C5)) and milestone budget allocation."
        )
        db.knowledgeDao().upsertDeliverable(xlsxDeliv)

        // Persist consolidated report in Company Memory
        db.knowledgeDao().upsertCompanyMemory(
            CompanyMemoryEntity(
                id = "mem-${project.id}",
                companyId = companyId,
                title = "Report: ${project.title}",
                category = "DELIVERABLE",
                content = consolidatedMd.take(3000),
                accessLevel = "COMPANY",
                sourceRef = mdDeliv.fileName
            )
        )

        val finalStatus = if (approvalCount > 0) "REVIEW" else "COMPLETED"
        db.projectDao().updateProgress(project.id, 100, finalStatus, System.currentTimeMillis())

        db.communicationDao().insertMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = "conv-owner-ceo",
                senderId = ceo.id,
                senderName = "${ceo.name} (CEO)",
                recipientId = CompanySeeder.OWNER_ID,
                messageType = "RESULT",
                body = "Project \"${project.title}\" consolidated (${completedSections.size}/${tasks.size} workstreams). Produced 3 deliverables: Markdown report, PDF brief, and XLSX budget workbook. ${if (approvalCount > 0) "$approvalCount sensitive item(s) await your approval in Approvals." else "Ready for inspection in Reports."}",
                relatedProjectId = project.id,
                attachmentDeliverableId = mdDeliv.id,
                timestamp = System.currentTimeMillis()
            )
        )

        db.governanceDao().insertNotification(
            AppNotificationEntity(
                id = UUID.randomUUID().toString(),
                companyId = companyId,
                category = if (approvalCount > 0) "APPROVAL_PENDING" else "PROJECT_DONE",
                title = "Project ready: ${project.title.take(32)}",
                body = "${completedSections.size} departmental deliverables compiled. Open Reports to preview or export.",
                relatedId = project.id
            )
        )

        emitOfficeEvent(
            type = OfficeEventType.EMPLOYEE_TASK_COMPLETED,
            employeeId = ceo.id,
            targetZone = "EXEC_SUITE",
            label = "Report ready: ${project.title.take(22)}"
        )
        _lastStatusBanner.value = "Completed: ${project.title.take(28)} • 3 deliverables saved"
    }

    /**
     * Runs a single task immediately through the assigned employee's configured AI provider
     * (falling back cleanly to the honest offline deterministic engine when unreachable).
     */
    suspend fun runTaskNow(taskId: String): Result<String> {
        val task = db.taskDao().getById(taskId) ?: return Result.failure(IllegalArgumentException("Task not found."))
        val company = db.companyDao().getPrimaryCompany()
        if (company?.isPaused == true) {
            return Result.failure(IllegalStateException("Operations paused by Emergency Stop."))
        }
        val result = executeSingleTaskInternal(task, task.projectId?.let { "conv-$it" } ?: "conv-exec-room")
            ?: return Result.failure(IllegalStateException("Task could not complete."))
        return Result.success(result.first)
    }

    private suspend fun executeSingleTaskInternal(
        task: TaskEntity,
        conversationId: String
    ): Pair<String, Boolean>? {
        val emp = db.employeeDao().getById(task.assigneeId) ?: return null
        val dept = db.departmentDao().getById(emp.departmentId)
        val zone = dept?.floorZone ?: "OPEN_PLAN"

        if (emp.status == "SUSPENDED" || dept?.isPaused == true) {
            db.taskDao().updateResult(task.id, "WAITING", "Assignee or department is paused.", System.currentTimeMillis(), null)
            emitOfficeEvent(OfficeEventType.EMPLOYEE_WAITING, emp.id, zone, "Paused: ${task.title.take(20)}")
            return null
        }

        val now = System.currentTimeMillis()
        db.taskDao().updateResult(task.id, "IN_PROGRESS", "Working...", now, null)
        db.employeeDao().updateState(emp.id, "WORKING", "Working on: ${task.title.take(36)}", zone)
        emitOfficeEvent(OfficeEventType.EMPLOYEE_TASK_STARTED, emp.id, zone, task.title.take(24))

        // Fetch relevant permitted memory snippets
        val memSnippets = db.knowledgeDao().searchCompanyMemory(task.title.split(" ").firstOrNull().orEmpty())
            .take(3)
            .map { "${it.title}: ${it.content}" }

        // Resolve provider & model
        val model = db.aiRegistryDao().getModel(emp.modelId)
            ?: db.aiRegistryDao().getModels().firstOrNull { it.isActive }
            ?: AiModelEntity("local-deterministic-v1", "prov-local-engine", "Sardena Structured Workflow v1", "sardena-workflow-v1", "GENERAL", "Built-in", true)
        val providerEntity = db.aiRegistryDao().getProvider(model.providerId)
        val provider: AiProvider = if (providerEntity != null && providerEntity.isEnabled && providerEntity.providerType != "LOCAL_ENGINE") {
            val apiKey = prefs.readEncryptedSecret(providerEntity.secretKeyAlias)
            OpenAiCompatibleProvider(providerEntity, apiKey)
        } else {
            localFallback
        }

        val aiReq = AiRequest(
            systemPrompt = emp.systemInstructions,
            userPrompt = task.description,
            roleTitle = emp.jobTitle,
            departmentName = dept?.name ?: "Operations",
            employeeName = emp.name,
            contextSnippets = memSnippets,
            temperature = emp.temperature
        )

        var response = provider.generate(aiReq, model)
        if (response is AiResponse.Failure && provider !is StructuredLocalEngine) {
            // Honest graceful fallback to deterministic local engine
            response = localFallback.generate(aiReq, model)
        }

        return when (response) {
            is AiResponse.Failure -> {
                db.taskDao().updateResult(task.id, "FAILED", response.message, System.currentTimeMillis(), null)
                db.employeeDao().incrementFailed(emp.id, "Task failed — review logs")
                db.taskDao().upsertExecution(
                    TaskExecutionEntity(UUID.randomUUID().toString(), task.id, emp.id, model.id, "FAILED", task.description, "", response.message, 0L, 0, now, System.currentTimeMillis())
                )
                emitOfficeEvent(OfficeEventType.EMPLOYEE_TASK_FAILED, emp.id, zone, "Failed: ${task.title.take(18)}")
                null
            }
            is AiResponse.Success -> {
                val execId = UUID.randomUUID().toString()
                db.taskDao().upsertExecution(
                    TaskExecutionEntity(
                        id = execId,
                        taskId = task.id,
                        employeeId = emp.id,
                        modelId = response.modelUsed,
                        status = "SUCCEEDED",
                        inputPrompt = task.description,
                        outputText = response.content,
                        durationMs = response.durationMs,
                        tokenEstimate = response.promptTokensEst + response.completionTokensEst,
                        startedAt = now,
                        finishedAt = System.currentTimeMillis()
                    )
                )
                db.aiRegistryDao().logUsage(
                    ModelUsageEntity(
                        id = UUID.randomUUID().toString(),
                        companyId = task.companyId,
                        modelId = model.id,
                        employeeId = emp.id,
                        promptTokensEst = response.promptTokensEst,
                        completionTokensEst = response.completionTokensEst,
                        durationMs = response.durationMs,
                        succeeded = true
                    )
                )

                // Save deliverable artifact per task
                val deliv = files.writeTextDeliverable(
                    title = task.title,
                    format = "MD",
                    content = response.content,
                    createdByEmployeeId = emp.id,
                    departmentId = emp.departmentId,
                    projectId = task.projectId,
                    taskId = task.id,
                    summary = "${emp.jobTitle} output via ${response.providerLabel}."
                )
                db.knowledgeDao().upsertDeliverable(deliv)

                // Save short employee memory
                db.knowledgeDao().upsertEmployeeMemory(
                    EmployeeMemoryEntity(
                        id = "emem-${task.id}",
                        companyId = task.companyId,
                        employeeId = emp.id,
                        keyTopic = task.title.take(40),
                        content = response.content.take(400),
                        importance = 4
                    )
                )

                var raisedApproval = false
                if (task.requiresApproval && !task.approvalActionType.isNullOrBlank()) {
                    raisedApproval = true
                    db.approvalCheck(task, emp)
                    db.taskDao().updateResult(task.id, "NEEDS_APPROVAL", "Deliverable generated; awaiting Owner approval for ${task.approvalActionType}.", System.currentTimeMillis(), null)
                    db.employeeDao().updateState(emp.id, "NEEDS_APPROVAL", "Awaiting Owner approval", zone)
                    emitOfficeEvent(OfficeEventType.EMPLOYEE_NEEDS_APPROVAL, emp.id, zone, "Approval: ${task.title.take(18)}")
                } else {
                    db.taskDao().updateResult(task.id, "DONE", "Completed & verified deliverable saved (${deliv.fileName}).", System.currentTimeMillis(), System.currentTimeMillis())
                    db.employeeDao().incrementCompleted(emp.id, "Completed: ${task.title.take(28)}")
                    emitOfficeEvent(OfficeEventType.EMPLOYEE_TASK_COMPLETED, emp.id, zone, "Done: ${task.title.take(18)}")
                }

                // Post real message to project channel
                db.communicationDao().insertMessage(
                    MessageEntity(
                        id = UUID.randomUUID().toString(),
                        conversationId = conversationId,
                        senderId = emp.id,
                        senderName = "${emp.name} (${dept?.code ?: "TEAM"})",
                        recipientId = task.creatorId,
                        messageType = if (raisedApproval) "ESCALATION" else "RESULT",
                        body = if (raisedApproval) {
                            "Completed draft for \"${task.title}\" (${deliv.fileName}). Escalated sensitive action (${task.approvalActionType}) for Owner approval."
                        } else {
                            "Submitted deliverable for \"${task.title}\" (${deliv.fileName}, ${deliv.sizeBytes} bytes)."
                        },
                        relatedProjectId = task.projectId,
                        relatedTaskId = task.id,
                        attachmentDeliverableId = deliv.id,
                        timestamp = System.currentTimeMillis()
                    )
                )
                emitOfficeEvent(OfficeEventType.EMPLOYEE_MESSAGE_SENT, emp.id, zone, "Delivered ${dept?.code ?: "brief"}", task.creatorId)

                response.content to raisedApproval
            }
        }
    }

    private suspend fun SardenaDatabase.approvalCheck(task: TaskEntity, emp: EmployeeEntity) {
        governanceDao().upsertApproval(
            ApprovalEntity(
                id = "appr-${UUID.randomUUID().toString().take(8)}",
                companyId = task.companyId,
                requestedByEmployeeId = emp.id,
                actionType = task.approvalActionType ?: "EXTERNAL_ACTION",
                title = "Approve: ${task.title.take(44)}",
                justification = "Task involves sensitive action (${task.approvalActionType}). Per company policy, agents cannot execute or bypass this gate without explicit Owner sign-off.",
                riskLevel = if (task.approvalActionType == "FINANCIAL_TX") "CRITICAL" else "HIGH",
                relatedTaskId = task.id,
                status = "PENDING"
            )
        )
    }

    suspend fun emergencyStopAll(ownerName: String) {
        val company = db.companyDao().getPrimaryCompany() ?: return
        db.companyDao().setPaused(company.id, true)
        runningJobs.values.forEach { it.cancel() }
        runningJobs.clear()
        _activeJobCount.value = 0
        db.employeeDao().suspendActiveExecutionStates()
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = company.id,
                actorId = CompanySeeder.OWNER_ID,
                actorName = ownerName,
                action = "GLOBAL_EMERGENCY_STOP",
                targetType = "COMPANY",
                targetId = company.id,
                details = "Owner activated global Emergency Stop; all AI executions suspended immediately.",
                severity = "CRITICAL"
            )
        )
        emitOfficeEvent(OfficeEventType.OFFICE_EMERGENCY_STOP, "emp-ceo", "EXEC_SUITE", "Emergency Stop Active")
        _lastStatusBanner.value = "EMERGENCY STOP ACTIVE — All AI work suspended"
    }

    suspend fun resumeOperations(ownerName: String) {
        val company = db.companyDao().getPrimaryCompany() ?: return
        db.companyDao().setPaused(company.id, false)
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = company.id,
                actorId = CompanySeeder.OWNER_ID,
                actorName = ownerName,
                action = "OPERATIONS_RESUMED",
                targetType = "COMPANY",
                targetId = company.id,
                details = "Owner resumed company operations.",
                severity = "INFO"
            )
        )
        emitOfficeEvent(OfficeEventType.OFFICE_RESUMED, "emp-ceo", "EXEC_SUITE", "Operations Resumed")
        _lastStatusBanner.value = "Ready • Operations active"
    }

    suspend fun sendDirectMessage(conversationId: String, senderId: String, senderName: String, body: String, replyByEmployee: EmployeeEntity?) {
        val now = System.currentTimeMillis()
        db.communicationDao().insertMessage(
            MessageEntity(
                id = UUID.randomUUID().toString(),
                conversationId = conversationId,
                senderId = senderId,
                senderName = senderName,
                recipientId = replyByEmployee?.id ?: "ALL",
                messageType = "TEXT",
                body = body,
                timestamp = now
            )
        )
        val conv = db.communicationDao().getConversation(conversationId)
        if (conv != null) {
            db.communicationDao().upsertConversation(conv.copy(lastMessagePreview = body.take(90), lastMessageAt = now))
        }
        if (replyByEmployee != null && db.companyDao().getPrimaryCompany()?.isPaused != true) {
            val dept = db.departmentDao().getById(replyByEmployee.departmentId)
            val model = db.aiRegistryDao().getModel(replyByEmployee.modelId)
                ?: AiModelEntity("local-deterministic-v1", "prov-local-engine", "Sardena Structured Workflow v1", "sardena-workflow-v1", "GENERAL", "Built-in", true)
            val prov = db.aiRegistryDao().getProvider(model.providerId)
            val aiProv: AiProvider = if (prov != null && prov.isEnabled && prov.providerType != "LOCAL_ENGINE") {
                OpenAiCompatibleProvider(prov, prefs.readEncryptedSecret(prov.secretKeyAlias))
            } else localFallback

            val resp = aiProv.generate(
                AiRequest(replyByEmployee.systemInstructions, body, replyByEmployee.jobTitle, dept?.name ?: "Operations", replyByEmployee.name),
                model
            )
            val replyText = when (resp) {
                is AiResponse.Success -> resp.content
                is AiResponse.Failure -> "Unable to reach configured provider (${resp.message}). Switched to local workflow queue — you can also dispatch this as a full project from Owner Office."
            }
            db.communicationDao().insertMessage(
                MessageEntity(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    senderId = replyByEmployee.id,
                    senderName = replyByEmployee.name,
                    recipientId = senderId,
                    messageType = "TEXT",
                    body = replyText,
                    timestamp = System.currentTimeMillis()
                )
            )
            emitOfficeEvent(OfficeEventType.EMPLOYEE_MESSAGE_SENT, replyByEmployee.id, dept?.floorZone ?: "OPEN_PLAN", "Replied to Owner", senderId)
        }
    }

    suspend fun scheduleMeeting(title: String, agenda: String, participantIds: List<String>, zone: String = "CONFERENCE") {
        val company = db.companyDao().getPrimaryCompany() ?: return
        val meeting = MeetingEntity(
            id = "mtg-${UUID.randomUUID().toString().take(8)}",
            companyId = company.id,
            title = title,
            agenda = agenda,
            roomZone = zone,
            organizerId = CompanySeeder.OWNER_ID,
            participantIdsCsv = participantIds.joinToString(","),
            status = "ACTIVE"
        )
        db.communicationDao().upsertMeeting(meeting)
        participantIds.forEach { empId ->
            db.employeeDao().updateState(empId, "MEETING", "In meeting: ${title.take(28)}", zone)
            emitOfficeEvent(OfficeEventType.EMPLOYEE_MEETING_STARTED, empId, zone, title.take(20))
        }
        db.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = company.id,
                actorId = CompanySeeder.OWNER_ID,
                actorName = "Owner",
                action = "MEETING_STARTED",
                targetType = "MEETING",
                targetId = meeting.id,
                details = "Called ${participantIds.size} participant(s) into $zone for \"$title\".",
                severity = "INFO"
            )
        )
    }

    suspend fun completeMeeting(meeting: MeetingEntity) {
        db.communicationDao().upsertMeeting(meeting.copy(status = "COMPLETED", endedAt = System.currentTimeMillis()))
        val ids = meeting.participantIdsCsv.split(",").filter { it.isNotBlank() }
        ids.forEach { id ->
            val emp = db.employeeDao().getById(id)
            val dept = emp?.let { db.departmentDao().getById(it.departmentId) }
            val homeZone = dept?.floorZone ?: "OPEN_PLAN"
            db.employeeDao().updateState(id, "ACTIVE", "Returned to desk", homeZone)
            emitOfficeEvent(OfficeEventType.EMPLOYEE_RETURNED_TO_WORK, id, homeZone, "Returned to desk")
        }
    }

    private fun deriveProjectTitle(directive: String): String {
        val cleaned = directive.replace(Regex("[\\n\\r]+"), " ").trim()
        return if (cleaned.length <= 46) cleaned else cleaned.take(43).trimEnd() + "..."
    }

    private fun selectRelevantDepartments(lowerDirective: String, availableIds: Set<String>): List<String> {
        val chosen = mutableListOf<String>()
        if ("dept-ops" in availableIds) chosen.add("dept-ops")
        if ("dept-res" in availableIds && (lowerDirective.contains("research") || lowerDirective.contains("market") || lowerDirective.contains("opportunity") || lowerDirective.contains("analy"))) chosen.add("dept-res")
        if ("dept-fin" in availableIds && (lowerDirective.contains("invest") || lowerDirective.contains("budget") || lowerDirective.contains("financial") || lowerDirective.contains("cost") || lowerDirective.contains("proposal") || lowerDirective.contains("revenue"))) chosen.add("dept-fin")
        if ("dept-mkt" in availableIds && (lowerDirective.contains("market") || lowerDirective.contains("brand") || lowerDirective.contains("launch") || lowerDirective.contains("proposal") || lowerDirective.contains("campaign"))) chosen.add("dept-mkt")
        if ("dept-tech" in availableIds && (lowerDirective.contains("app") || lowerDirective.contains("tech") || lowerDirective.contains("software") || lowerDirective.contains("build") || lowerDirective.contains("system") || lowerDirective.contains("proposal"))) chosen.add("dept-tech")
        if ("dept-leg" in availableIds && (lowerDirective.contains("legal") || lowerDirective.contains("contract") || lowerDirective.contains("compliance") || lowerDirective.contains("invest") || lowerDirective.contains("hurghada"))) chosen.add("dept-leg")
        if (chosen.size < 3) {
            listOf("dept-res", "dept-fin", "dept-mkt").filter { it in availableIds && it !in chosen }.forEach { chosen.add(it) }
        }
        return chosen.distinct()
    }

    private fun taskTitleForDepartment(deptName: String, projectTitle: String): String = when {
        deptName.contains("Operations", true) -> "Coordinate workflow & milestones"
        deptName.contains("Finance", true) -> "Financial assessment & budget table"
        deptName.contains("Research", true) -> "Market & opportunity intelligence brief"
        deptName.contains("Marketing", true) -> "Go-to-market & positioning plan"
        deptName.contains("Tech", true) -> "Technical feasibility & architecture"
        deptName.contains("Legal", true) -> "Compliance & risk review"
        else -> "Department brief for ${projectTitle.take(22)}"
    }
}
