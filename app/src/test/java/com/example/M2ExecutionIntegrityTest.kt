package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.*
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.ApprovalIntegrity
import com.example.engine.orchestrator.ApprovalVerificationResult
import com.example.engine.orchestrator.OrchestrationEngine
import com.example.engine.orchestrator.TaskStateMachine
import com.example.engine.work.recordTaskExecutionWorkerFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M2ExecutionIntegrityTest {

    private lateinit var context: Context
    private lateinit var db: SardenaDatabase
    private lateinit var prefs: SecurityPreferences
    private lateinit var files: DeliverableFileManager
    private lateinit var engine: OrchestrationEngine

    private var fakeProviderBehavior: (suspend (AiRequest, AiModelEntity) -> AiResponse)? = null
    private var qaProviderBehavior: (suspend (AiRequest, AiModelEntity) -> AiResponse)? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = SecurityPreferences(context)
        files = DeliverableFileManager(context, db)
        fakeProviderBehavior = null
        qaProviderBehavior = null
        engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge(),
            providerFactory = { entity, _ ->
                object : AiProvider {
                    override val providerId: String = entity.id
                    override val providerLabel: String = entity.name
                    override suspend fun generate(request: AiRequest, model: AiModelEntity): AiResponse {
                        if (request.userPrompt.contains("AUTOMATIC INDEPENDENT QA ACCEPTANCE GATE", ignoreCase = true)) {
                            return qaProviderBehavior?.invoke(request, model)
                                ?: AiResponse.Success(
                                    content = "VERDICT: PASS",
                                    modelUsed = model.modelIdentifier,
                                    providerId = entity.id,
                                    providerLabel = entity.name,
                                    executionOrigin = ExecutionOrigin.LLM_GENERATED,
                                    promptTokensEst = 8,
                                    completionTokensEst = 18,
                                    durationMs = 1,
                                    isDeterministicFallback = false
                                )
                        }
                        return fakeProviderBehavior?.invoke(request, model)
                            ?: AiResponse.Failure("No fake provider behavior configured")
                    }
                }
            }
        )
    }

    @After
    fun tearDown() = runBlocking {
        // Project scheduler jobs are owned by the engine and must finish before Room closes.
        engine.shutdown()
        db.close()
    }

    private suspend fun seedCompany() {
        CompanySeeder.seedIfNeeded(db, "Sardena M2 Labs", "Technology", "Owner Test")
        // Successful execution tests must provide two real-LLM-capable peer reviewers;
        // deterministic offline templates are deliberately not accepted as QA verdicts.
        val qaProvider = AiProviderEntity(
            id = "prov-qa-test",
            name = "QA Test LLM",
            providerType = "LOCAL_SERVER",
            baseUrl = "http://127.0.0.1:11434/v1",
            isEnabled = true
        )
        val qaModel = AiModelEntity(
            id = "model-qa-test",
            providerId = qaProvider.id,
            name = "QA Test Model",
            modelIdentifier = "qa-test-1",
            profile = "GENERAL",
            licenseName = "Apache-2.0",
            isActive = true
        )
        db.aiRegistryDao().upsertProvider(qaProvider)
        db.aiRegistryDao().upsertModel(qaModel)
        db.employeeDao().getAll()
            .filter { employee ->
                employee.id != "emp-ceo" &&
                    employee.id != CompanySeeder.OWNER_ID &&
                    employee.status == "ACTIVE" &&
                    employee.toolsCsv.split(",").map { it.trim() }.contains("MSG_SEND")
            }
            .forEach { employee ->
                db.employeeDao().update(employee.copy(modelId = qaModel.id))
            }
    }

    private suspend fun seedTask(
        id: String,
        status: String = TaskStatus.QUEUED.name,
        requiresApproval: Boolean = false,
        actionType: String? = null,
        payloadJson: String = "",
        payloadHash: String = "",
        assigneeId: String = "emp-ceo",
        deptId: String = "dept-exec",
        projectId: String? = null,
        retryCount: Int = 0,
        maxRetries: Int = 2,
        idempotencyKey: String? = "idem-$id"
    ): TaskEntity {
        val task = TaskEntity(
            id = id,
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            projectId = projectId,
            departmentId = deptId,
            title = "Task $id",
            description = "Execute analysis for $id",
            creatorId = CompanySeeder.OWNER_ID,
            assigneeId = assigneeId,
            status = status,
            requiresApproval = requiresApproval,
            approvalActionType = actionType,
            retryCount = retryCount,
            maxRetries = maxRetries,
            idempotencyKey = idempotencyKey,
            actionPayloadJson = payloadJson,
            actionPayloadHash = payloadHash
        )
        db.taskDao().upsert(task)
        return task
    }

    // 1. Task lifecycle transition validation
    @Test
    fun stateMachine_enforcesLegalAndBlocksIllegalTransitions() {
        assertTrue(TaskStateMachine.canTransition(TaskStatus.QUEUED, TaskStatus.IN_PROGRESS))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.IN_PROGRESS, TaskStatus.WAITING_FOR_APPROVAL))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.APPROVED_PENDING_EXECUTION))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.APPROVED_PENDING_EXECUTION, TaskStatus.IN_PROGRESS))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED))

        // Critical forbidden shortcuts
        assertFalse(TaskStateMachine.canTransition(TaskStatus.APPROVED_PENDING_EXECUTION, TaskStatus.COMPLETED))
        assertFalse(TaskStateMachine.canTransition(TaskStatus.WAITING_FOR_APPROVAL, TaskStatus.COMPLETED))
        assertFalse(TaskStateMachine.canTransition(TaskStatus.COMPLETED, TaskStatus.IN_PROGRESS))
        assertFalse(TaskStateMachine.canTransition(TaskStatus.CANCELLED, TaskStatus.COMPLETED))
        assertFalse(TaskStateMachine.canTransition(TaskStatus.CREATED, TaskStatus.COMPLETED))

        assertTrue(TaskStateMachine.isTerminal("COMPLETED"))
        assertTrue(TaskStateMachine.isTerminal("CANCELLED"))
        assertFalse(TaskStateMachine.isTerminal("APPROVED_PENDING_EXECUTION"))
    }

    // 2. Duplicate execution prevention
    @Test
    fun runTaskNow_preventsDuplicateConcurrentExecution() = runTest {
        seedCompany()
        val extProv = AiProviderEntity(
            id = "prov-slow",
            name = "Slow Test LLM",
            providerType = "CUSTOM_OPENAI",
            baseUrl = "https://example.invalid/v1",
            isEnabled = true
        )
        db.aiRegistryDao().upsertProvider(extProv)
        val model = AiModelEntity("model-slow", extProv.id, "Slow Model", "slow-1", "GENERAL", "Apache-2.0", isActive = true)
        db.aiRegistryDao().upsertModel(model)
        val ceo = db.employeeDao().getById("emp-ceo")!!
        db.employeeDao().update(ceo.copy(modelId = model.id))

        fakeProviderBehavior = { _, _ ->
            delay(250)
            AiResponse.Success(
                content = "LLM generated execution result confirming duplicate execution lock enforcement.",
                modelUsed = model.id,
                providerId = extProv.id,
                providerLabel = "Slow Test LLM",
                executionOrigin = ExecutionOrigin.LLM_GENERATED,
                promptTokensEst = 10,
                completionTokensEst = 20,
                durationMs = 250,
                isDeterministicFallback = false
            )
        }

        seedTask("t-dup")
        val first = async { engine.runTaskNow("t-dup") }
        delay(40)
        val second = engine.runTaskNow("t-dup")
        assertTrue("Second concurrent execution must be rejected", second.isFailure)
        assertTrue(second.exceptionOrNull()?.message?.contains("duplicate", ignoreCase = true) == true)
        assertTrue(first.await().isSuccess)
    }

    // 3. Idempotency
    @Test
    fun submitOwnerDirective_withSameIdempotencyKey_doesNotDuplicateProjectOrTasks() = runTest {
        seedCompany()
        val r1 = engine.submitOwnerDirective("Prepare market research report", idempotencyKey = "same-key-123")
        val r2 = engine.submitOwnerDirective("Prepare market research report", idempotencyKey = "same-key-123")
        assertTrue(r1.isSuccess)
        assertTrue(r2.isSuccess)
        assertEquals(r1.getOrThrow().id, r2.getOrThrow().id)
        assertEquals(1, db.projectDao().getAll().size)
    }

    // 4. Task dependency ordering
    @Test
    fun scheduler_respectsTaskDependencyOrdering() = runTest {
        seedCompany()
        val ceo = db.employeeDao().getById("emp-ceo")!!
        val proj = ProjectEntity("p-dep", CompanySeeder.DEFAULT_COMPANY_ID, "Dep Project", "Order test", "dept-exec", ceo.id, "ACTIVE")
        db.projectDao().upsert(proj)

        val t1 = seedTask("t-prereq", status = TaskStatus.QUEUED.name, projectId = proj.id)
        val t2 = seedTask("t-child", status = TaskStatus.WAITING_FOR_DEPENDENCY.name, projectId = proj.id)
        db.taskDao().upsertDependency(TaskDependencyEntity(t2.id, t1.id))

        // Running child before prerequisite finishes must block
        val blocked = engine.runTaskNow(t2.id)
        assertTrue(blocked.isFailure)
        assertEquals(TaskStatus.WAITING_FOR_DEPENDENCY.name, db.taskDao().getById(t2.id)?.status)

        // Running scheduler executes prerequisite first, then unlocks and completes child
        engine.runProjectScheduler(proj, ceo, "conv-p-dep")
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(t1.id)?.status)
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(t2.id)?.status)
        assertTrue((db.taskDao().getById(t1.id)?.completedAt ?: 0L) <= (db.taskDao().getById(t2.id)?.startedAt ?: Long.MAX_VALUE))
    }

    // 5. Failed dependency handling
    @Test
    fun scheduler_propagatesDependencyFailureToDependentTask() = runTest {
        seedCompany()
        val ceo = db.employeeDao().getById("emp-ceo")!!
        val proj = ProjectEntity("p-fail", CompanySeeder.DEFAULT_COMPANY_ID, "Fail Prop", "Propagation", "dept-exec", ceo.id, "ACTIVE")
        db.projectDao().upsert(proj)

        val t1 = seedTask("t-bad", status = TaskStatus.FAILED.name, projectId = proj.id)
        val t2 = seedTask("t-downstream", status = TaskStatus.WAITING_FOR_DEPENDENCY.name, projectId = proj.id)
        db.taskDao().upsertDependency(TaskDependencyEntity(t2.id, t1.id))

        engine.runProjectScheduler(proj, ceo, "conv-p-fail")
        val after = db.taskDao().getById(t2.id)!!
        assertEquals(TaskStatus.FAILED.name, after.status)
        assertTrue(after.lastError.contains("Dependency failure", ignoreCase = true))
    }

    // 6. Retry and cancellation behavior
    @Test
    fun retryAndCancellation_enforceBoundsAndTerminalState() = runTest {
        seedCompany()
        val exhausted = seedTask("t-exhausted", status = TaskStatus.FAILED.name, retryCount = 2, maxRetries = 2)
        val retryRes = engine.retryTask(exhausted.id)
        assertTrue(retryRes.isFailure)
        assertTrue(retryRes.exceptionOrNull()?.message?.contains("Max retries", ignoreCase = true) == true)

        val cancelTarget = seedTask("t-cancel", status = TaskStatus.QUEUED.name)
        assertTrue(engine.cancelTask(cancelTarget.id, "Owner aborted").isSuccess)
        assertEquals(TaskStatus.CANCELLED.name, db.taskDao().getById(cancelTarget.id)?.status)
        assertTrue("Cannot cancel already terminal task", engine.cancelTask(cancelTarget.id).isFailure)
        assertTrue("Cannot run cancelled task", engine.runTaskNow(cancelTarget.id).isFailure)
    }

    // 7. Emergency Stop during execution
    @Test
    fun emergencyStop_pausesActiveTasksAndBlocksNewRuns() = runTest {
        seedCompany()
        val t = seedTask("t-stop", status = TaskStatus.QUEUED.name)
        engine.emergencyStopAll("Owner Test")
        assertTrue(db.companyDao().getPrimaryCompany()?.isPaused == true)
        assertEquals(TaskStatus.PAUSED.name, db.taskDao().getById(t.id)?.status)

        val runAttempt = engine.runTaskNow(t.id)
        assertTrue(runAttempt.isFailure)
        assertNotEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(t.id)?.status)

        val dirAttempt = engine.submitOwnerDirective("New directive during stop")
        assertTrue(dirAttempt.isFailure)
    }

    // 8. Recovery after simulated process interruption
    @Test
    fun recoverInterruptedWork_requeuesInProgressAndMarksRunningExecInterrupted() = runTest {
        seedCompany()
        val tRetry = seedTask("t-interrupted", status = TaskStatus.IN_PROGRESS.name, retryCount = 0, maxRetries = 2)
        val tMaxed = seedTask("t-interrupted-max", status = TaskStatus.IN_PROGRESS.name, retryCount = 2, maxRetries = 2)
        db.taskDao().upsertExecution(
            TaskExecutionEntity(
                id = "exec-stale",
                taskId = tRetry.id,
                employeeId = "emp-ceo",
                modelId = "local-deterministic-v1",
                status = "RUNNING",
                inputPrompt = "Do work",
                outputText = ""
            )
        )

        val count = engine.recoverInterruptedWork()
        assertEquals(2, count)
        assertEquals(TaskStatus.QUEUED.name, db.taskDao().getById(tRetry.id)?.status)
        assertEquals(TaskStatus.FAILED.name, db.taskDao().getById(tMaxed.id)?.status)
        val exec = db.taskDao().getAllExecutions().first { it.id == "exec-stale" }
        assertEquals("INTERRUPTED", exec.status)
        assertNotNull(exec.finishedAt)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.action == "PROCESS_INTERRUPTION_RECOVERY" })
    }

    // 9. Approval does NOT mark task COMPLETED
    @Test
    fun decideApproval_approved_setsPendingExecution_neverCompleted() = runTest {
        seedCompany()
        val payload = """{"amount":500,"target":"VendorA"}"""
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", payload, 1, taskId = "t-appr", companyId = CompanySeeder.DEFAULT_COMPANY_ID)
        val task = seedTask(
            id = "t-appr",
            status = TaskStatus.WAITING_FOR_APPROVAL.name,
            requiresApproval = true,
            actionType = "LOCAL_POLICY_CHANGE",
            payloadJson = payload,
            payloadHash = hash
        )
        val appr = ApprovalEntity(
            id = "appr-1",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Approve local policy",
            justification = "Policy update",
            relatedTaskId = task.id,
            status = "PENDING",
            actionPayloadJson = payload,
            actionPayloadHash = hash,
            requestVersion = 1,
            expiresAt = System.currentTimeMillis() + 60_000L
        )
        db.governanceDao().upsertApproval(appr)

        val res = engine.decideApproval(appr.id, "APPROVED", "Go ahead", "Owner Test")
        assertTrue(res.isSuccess)
        assertEquals(TaskStatus.APPROVED_PENDING_EXECUTION.name, db.taskDao().getById(task.id)?.status)
        assertNotEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(task.id)?.status)
        assertEquals("APPROVED_PENDING_EXECUTION", db.governanceDao().getApprovalById(appr.id)?.executionStatus)

        // Now execute authorized local handler -> transitions to COMPLETED
        val execRes = engine.executeApprovedAction(appr.id, "Owner Test")
        assertTrue(execRes.isSuccess)
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(task.id)?.status)
        assertEquals("EXECUTED", db.governanceDao().getApprovalById(appr.id)?.executionStatus)

        // Replayed execution MUST be rejected
        val replay = engine.executeApprovedAction(appr.id, "Owner Test")
        assertTrue(replay.isFailure)
        assertTrue(replay.exceptionOrNull()?.message?.contains("replay", ignoreCase = true) == true)
    }

    // 10. Modified action parameters invalidate approval
    @Test
    fun modifiedActionParameters_invalidateApprovalAndBlockExecution() = runTest {
        seedCompany()
        val origPayload = """{"recipient":"a@example.com"}"""
        val tamperedPayload = """{"recipient":"attacker@evil.com"}"""
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", origPayload, 1, taskId = "t-tamper", companyId = CompanySeeder.DEFAULT_COMPANY_ID)
        val task = seedTask(
            id = "t-tamper",
            status = TaskStatus.APPROVED_PENDING_EXECUTION.name,
            requiresApproval = true,
            actionType = "LOCAL_POLICY_CHANGE",
            payloadJson = tamperedPayload, // tampered AFTER approval!
            payloadHash = hash
        )
        val appr = ApprovalEntity(
            id = "appr-tamper",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Approve action",
            justification = "Test",
            relatedTaskId = task.id,
            status = "APPROVED",
            actionPayloadJson = origPayload,
            actionPayloadHash = hash,
            requestVersion = 1,
            expiresAt = System.currentTimeMillis() + 60_000L,
            executionStatus = "APPROVED_PENDING_EXECUTION"
        )
        db.governanceDao().upsertApproval(appr)

        val res = engine.executeApprovedAction(appr.id, "Owner Test")
        assertTrue(res.isFailure)
        assertEquals("INVALIDATED", db.governanceDao().getApprovalById(appr.id)?.status)
        assertNotEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(task.id)?.status)
    }

    // 11. Rejected approvals cannot execute
    @Test
    fun rejectedApproval_cancelsTaskAndBlocksExecution() = runTest {
        seedCompany()
        val payload = """{"action":"test"}"""
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", payload, 1, taskId = "t-rej", companyId = CompanySeeder.DEFAULT_COMPANY_ID)
        val task = seedTask("t-rej", TaskStatus.WAITING_FOR_APPROVAL.name, true, "LOCAL_POLICY_CHANGE", payload, hash)
        val appr = ApprovalEntity(
            id = "appr-rej",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Reject test",
            justification = "Test",
            relatedTaskId = task.id,
            status = "PENDING",
            actionPayloadJson = payload,
            actionPayloadHash = hash,
            requestVersion = 1
        )
        db.governanceDao().upsertApproval(appr)

        assertTrue(engine.decideApproval(appr.id, "REJECTED", "Not authorized", "Owner").isSuccess)
        assertEquals(TaskStatus.CANCELLED.name, db.taskDao().getById(task.id)?.status)
        assertTrue(engine.executeApprovedAction(appr.id, "Owner").isFailure)
    }

    // 12. Revoked approvals cannot execute
    @Test
    fun revokedApproval_blocksExecution() = runTest {
        seedCompany()
        val payload = """{"action":"revoke-me"}"""
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", payload, 1, taskId = "t-rev", companyId = CompanySeeder.DEFAULT_COMPANY_ID)
        val task = seedTask("t-rev", TaskStatus.WAITING_FOR_APPROVAL.name, true, "LOCAL_POLICY_CHANGE", payload, hash)
        val appr = ApprovalEntity(
            id = "appr-rev",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Revoke test",
            justification = "Test",
            relatedTaskId = task.id,
            status = "PENDING",
            actionPayloadJson = payload,
            actionPayloadHash = hash,
            requestVersion = 1,
            expiresAt = System.currentTimeMillis() + 60_000L
        )
        db.governanceDao().upsertApproval(appr)
        assertTrue(engine.decideApproval(appr.id, "APPROVED", "Ok", "Owner").isSuccess)
        assertTrue(engine.decideApproval(appr.id, "REVOKED", "Changed mind", "Owner").isSuccess)
        assertTrue(engine.executeApprovedAction(appr.id, "Owner").isFailure)
        assertEquals(TaskStatus.WAITING_FOR_APPROVAL.name, db.taskDao().getById(task.id)?.status)
    }

    // 13. Unimplemented external action stays DRAFT_ONLY
    @Test
    fun externalUnimplementedAction_remainsDraftOnlyAfterApproval() = runTest {
        seedCompany()
        val payload = """{"to":"partner@external.org"}"""
        val hash = ApprovalIntegrity.computePayloadHash("EXTERNAL_EMAIL", payload, 1, taskId = "t-email", companyId = CompanySeeder.DEFAULT_COMPANY_ID)
        val task = seedTask("t-email", TaskStatus.WAITING_FOR_APPROVAL.name, true, "EXTERNAL_EMAIL", payload, hash)
        val appr = ApprovalEntity(
            id = "appr-email",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "EXTERNAL_EMAIL",
            title = "Send partner email",
            justification = "External outreach",
            relatedTaskId = task.id,
            status = "PENDING",
            actionPayloadJson = payload,
            actionPayloadHash = hash,
            requestVersion = 1,
            expiresAt = System.currentTimeMillis() + 60_000L
        )
        db.governanceDao().upsertApproval(appr)
        assertTrue(engine.decideApproval(appr.id, "APPROVED", "Approved draft", "Owner").isSuccess)
        val exec = engine.executeApprovedAction(appr.id, "Owner")
        assertTrue(exec.isSuccess)
        assertTrue(exec.getOrThrow().contains("DRAFT_ONLY"))
        assertEquals("DRAFT_ONLY", db.governanceDao().getApprovalById(appr.id)?.executionStatus)
        assertNotEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(task.id)?.status)

        val check = ApprovalIntegrity.verifyApprovalForExecution(
            approval = db.governanceDao().getApprovalById(appr.id)!!,
            currentActionType = "EXTERNAL_EMAIL",
            currentPayloadJson = payload,
            currentVersion = 1
        )
        assertTrue(check is ApprovalVerificationResult.Valid && check.isDraftOnly)
    }

    // 14. Provider connection security validation
    @Test
    fun providerUrlValidator_blocksInsecureApiKeyAndMetadataHosts() {
        assertTrue(ProviderUrlValidator.validate("http://api.example.com/v1", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("http://127.0.0.1:11434/v1", hasApiKey = true).isFailure)
        assertTrue(ProviderUrlValidator.validate("http://169.254.169.254/latest", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://metadata.google.internal/v1", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("ftp://example.com/v1", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("http://127.0.0.1:11434/v1", hasApiKey = false).isSuccess)
        assertTrue(ProviderUrlValidator.validate("https://api.openai.com/v1", hasApiKey = true).isSuccess)
    }

    // 15. Honest deterministic fallback labeling
    @Test
    fun externalProviderFailure_usesExplicitlyLabeledFallback_neverSilent() = runTest {
        seedCompany()
        val extProv = AiProviderEntity("prov-ext", "External Down LLM", "CUSTOM_OPENAI", "https://down.example/v1", isEnabled = true)
        db.aiRegistryDao().upsertProvider(extProv)
        val model = AiModelEntity("model-ext", extProv.id, "Ext Model", "ext-1", "GENERAL", "MIT", isActive = true)
        db.aiRegistryDao().upsertModel(model)
        val ceo = db.employeeDao().getById("emp-ceo")!!
        db.employeeDao().update(ceo.copy(modelId = model.id))

        fakeProviderBehavior = { _, _ -> AiResponse.Failure("Connection timed out", isAuthError = false) }
        val task = seedTask("t-fb")
        val res = engine.runTaskNow(task.id)
        assertTrue(res.isSuccess)
        assertTrue(res.getOrThrow().contains("FALLBACK USED"))

        val updated = db.taskDao().getById(task.id)!!
        assertTrue(updated.fallbackUsed)
        assertTrue(updated.fallbackReason.contains("External Down LLM"))
        assertEquals(ExecutionOrigin.DETERMINISTIC_OFFLINE.name, updated.executionOrigin)
        assertEquals("UNREACHABLE", db.aiRegistryDao().getProvider(extProv.id)?.healthStatus)
    }

    @Test
    fun automaticPeerQa_rejectsExplicitReviewerFailure() = runTest {
        seedCompany()
        qaProviderBehavior = { _, model ->
            AiResponse.Success(
                content = "VERDICT: FAIL\nThe deliverable does not meet the acceptance criteria.",
                modelUsed = model.modelIdentifier,
                providerId = "prov-qa-test",
                providerLabel = "QA Test LLM",
                executionOrigin = ExecutionOrigin.LLM_GENERATED,
                promptTokensEst = 8,
                completionTokensEst = 18,
                durationMs = 1,
                isDeterministicFallback = false
            )
        }
        val task = seedTask("t-qa-fail")
        val result = engine.runTaskNow(task.id)
        assertTrue(result.isFailure)
        assertEquals(TaskStatus.FAILED.name, db.taskDao().getById(task.id)?.status)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_REJECTED" })
    }

    @Test
    fun automaticPeerQa_rejectsMissingVerdict() = runTest {
        seedCompany()
        qaProviderBehavior = { _, model ->
            AiResponse.Success(
                content = "The document looks reasonable, but no formal verdict was supplied.",
                modelUsed = model.modelIdentifier,
                providerId = "prov-qa-test",
                providerLabel = "QA Test LLM",
                executionOrigin = ExecutionOrigin.LLM_GENERATED,
                promptTokensEst = 8,
                completionTokensEst = 18,
                durationMs = 1,
                isDeterministicFallback = false
            )
        }
        val task = seedTask("t-qa-missing")
        val result = engine.runTaskNow(task.id)
        assertTrue(result.isFailure)
        assertEquals(TaskStatus.FAILED.name, db.taskDao().getById(task.id)?.status)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_REJECTED" })
    }

    @Test
    fun automaticPeerQa_providerFailureCannotCompleteTask() = runTest {
        seedCompany()
        qaProviderBehavior = { _, _ -> AiResponse.Failure("QA provider timed out", isAuthError = false) }
        val task = seedTask("t-qa-timeout")
        val result = engine.runTaskNow(task.id)
        assertTrue(result.isFailure)
        assertNotEquals(TaskStatus.COMPLETED.name, db.taskDao().getById(task.id)?.status)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_REJECTED" })
    }

    @Test
    fun automaticPeerQa_pausesWhenEmergencyStopActivatesDuringReview() = runTest {
        seedCompany()
        qaProviderBehavior = { request, model ->
            engine.emergencyStopAll("QA Emergency Stop Test")
            AiResponse.Success(
                content = "VERDICT: PASS",
                modelUsed = model.modelIdentifier,
                providerId = "prov-qa-test",
                providerLabel = "QA Test LLM",
                executionOrigin = ExecutionOrigin.LLM_GENERATED,
                promptTokensEst = 8,
                completionTokensEst = 18,
                durationMs = 1,
                isDeterministicFallback = false
            )
        }
        val task = seedTask("t-qa-stop")
        val result = engine.runTaskNow(task.id)
        assertTrue(result.isFailure)
        assertEquals(TaskStatus.PAUSED.name, db.taskDao().getById(task.id)?.status)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_PAUSED" })
    }

    @Test
    fun offlineOnlyPeerAgents_cannotFabricateIndependentQaAcceptance() = runTest {
        seedCompany()
        db.employeeDao().getAll()
            .filter { it.id != CompanySeeder.OWNER_ID }
            .forEach { employee ->
                db.employeeDao().update(employee.copy(modelId = "local-deterministic-v1"))
            }

        val task = seedTask("t-offline-qa")
        val result = engine.runTaskNow(task.id)

        assertTrue("Offline templates must not impersonate independent AI reviewers", result.isFailure)
        val paused = db.taskDao().getById(task.id)!!
        assertEquals(TaskStatus.PAUSED.name, paused.status)
        assertTrue(paused.lastError.contains("built-in deterministic offline engine", ignoreCase = true))
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_PAUSED" })
    }

    // 16. Actual LLM response labeling
    @Test
    fun externalProviderSuccess_labelsOutputAsLlmGenerated() = runTest {
        seedCompany()
        val extProv = AiProviderEntity("prov-ok", "Real Test LLM", "CUSTOM_OPENAI", "https://ok.example/v1", isEnabled = true)
        db.aiRegistryDao().upsertProvider(extProv)
        val model = AiModelEntity("model-ok", extProv.id, "OK Model", "ok-1", "GENERAL", "Apache-2.0", isActive = true)
        db.aiRegistryDao().upsertModel(model)
        val ceo = db.employeeDao().getById("emp-ceo")!!
        db.employeeDao().update(ceo.copy(modelId = model.id))

        fakeProviderBehavior = { _, _ ->
            AiResponse.Success(
                content = "Genuine LLM briefing output.",
                modelUsed = model.id,
                providerId = extProv.id,
                providerLabel = "Real Test LLM",
                executionOrigin = ExecutionOrigin.LLM_GENERATED,
                promptTokensEst = 12,
                completionTokensEst = 24,
                durationMs = 90,
                isDeterministicFallback = false
            )
        }
        val task = seedTask("t-llm")
        val res = engine.runTaskNow(task.id)
        assertTrue(res.isSuccess)
        val updated = db.taskDao().getById(task.id)!!
        assertFalse(updated.fallbackUsed)
        assertEquals(ExecutionOrigin.LLM_GENERATED.name, updated.executionOrigin)
        assertEquals("HEALTHY", db.aiRegistryDao().getProvider(extProv.id)?.healthStatus)
        assertEquals(TaskStatus.COMPLETED.name, updated.status)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.targetId == task.id && it.action == "TASK_PEER_QA_PASSED" })
    }

    // 17. Dynamic department & employee delegation
    @Test
    fun submitOwnerDirective_delegatesToCustomCreatedDepartment() = runTest {
        seedCompany()
        val customDept = DepartmentEntity(
            id = "dept-maritime",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            name = "Maritime Logistics",
            code = "MAR",
            description = "Cargo vessels, port clearance, maritime freight scheduling",
            objectives = "Optimize Suez and Red Sea maritime shipping routes"
        )
        db.departmentDao().upsert(customDept)
        db.employeeDao().upsert(
            EmployeeEntity(
                id = "emp-mar-lead",
                companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                name = "Tarek Mansour",
                jobTitle = "Maritime Director",
                departmentId = customDept.id,
                seniority = "DIRECTOR",
                skillsCsv = "maritime,shipping,freight,vessels,ports"
            )
        )

        val proj = engine.submitOwnerDirective("Analyze maritime freight shipping routes for Red Sea vessels", "idem-maritime")
        assertTrue(proj.isSuccess)
        val tasks = db.taskDao().getByProject(proj.getOrThrow().id)
        assertTrue("Expected custom Maritime Logistics department to receive task", tasks.any { it.departmentId == customDept.id && it.assigneeId == "emp-mar-lead" })
    }

    // 18. No hardcoded agent-count ceiling
    @Test
    fun database_supportsLargeDynamicWorkforceWithoutCeiling() = runTest {
        seedCompany()
        val extra = (1..30).map { i ->
            EmployeeEntity("emp-scale-$i", CompanySeeder.DEFAULT_COMPANY_ID, "Agent $i", "Analyst", "dept-ops", "SPECIALIST")
        }
        db.employeeDao().upsertAll(extra)
        assertTrue(db.employeeDao().getAll().size >= 45)
    }
    @Test
    fun recoverInterruptedWork_blocksTaskWithExecutingApprovalInsteadOfRequeueing() = runTest {
        seedCompany()
        val task = seedTask(
            id = "t-approved-interrupted",
            status = TaskStatus.IN_PROGRESS.name,
            retryCount = 0,
            maxRetries = 3
        )
        val approval = ApprovalEntity(
            id = "ap-approved-interrupted",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = CompanySeeder.OWNER_ID,
            actionType = "EXTERNAL_EMAIL",
            title = "Approved email",
            justification = "Simulate process death during send",
            relatedTaskId = task.id,
            status = "APPROVED",
            executionStatus = "EXECUTING"
        )
        db.governanceDao().upsertApproval(approval)
        db.taskDao().upsert(task.copy(
            approvalId = approval.id,
            approvalActionType = approval.actionType,
            requiresApproval = true
        ))

        engine.recoverInterruptedWork()

        val recovered = db.taskDao().getById(task.id)!!
        assertEquals(TaskStatus.BLOCKED.name, recovered.status)
        assertEquals(0, recovered.retryCount)
        assertTrue(recovered.lastError.contains("manual reconciliation", ignoreCase = true))
        assertTrue(db.governanceDao().getAllAuditLogs().any {
            it.action == "APPROVED_ACTION_RECONCILIATION_REQUIRED" && it.targetId == task.id
        })
        assertEquals(
            "EXECUTING",
            db.governanceDao().getApprovalById(approval.id)?.executionStatus
        )
    }


    @Test
    fun workerFailureWithExecutingApproval_blocksTaskAndRequiresReconciliation() = runTest {
        seedCompany()
        val task = seedTask(
            id = "t-worker-ambiguous",
            status = TaskStatus.IN_PROGRESS.name,
            retryCount = 0,
            maxRetries = 3
        )
        val approval = ApprovalEntity(
            id = "ap-worker-ambiguous",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = CompanySeeder.OWNER_ID,
            actionType = "EXTERNAL_EMAIL",
            title = "Approved external send",
            justification = "Simulate a lost connector response",
            relatedTaskId = task.id,
            status = "APPROVED",
            executionStatus = "EXECUTING"
        )
        db.governanceDao().upsertApproval(approval)
        db.taskDao().upsert(task.copy(
            approvalId = approval.id,
            approvalActionType = approval.actionType,
            requiresApproval = true
        ))

        recordTaskExecutionWorkerFailure(
            db = db,
            taskId = task.id,
            error = IllegalStateException("Remote connector response was lost; Authorization: Bearer abcdefghijklmnop"),
            now = 1_800_000_000_000L
        )

        val blocked = db.taskDao().getById(task.id)!!
        assertEquals(TaskStatus.BLOCKED.name, blocked.status)
        assertEquals(0, blocked.retryCount)
        assertTrue(blocked.lastError.contains("Remote connector response was lost", ignoreCase = true))
        val audit = db.governanceDao().getAllAuditLogs().single {
            it.action == "APPROVED_ACTION_RECONCILIATION_REQUIRED" && it.targetId == task.id
        }
        assertEquals("CRITICAL", audit.severity)
        assertTrue(audit.details.contains(approval.id))
        assertFalse(audit.details.contains("abcdefghijklmnop"))
        assertTrue(audit.details.contains("Bearer [REDACTED]"))
        assertEquals("EXECUTING", db.governanceDao().getApprovalById(approval.id)?.executionStatus)
    }


    @Test
    fun workerFailureWithExecutingApproval_blocksAlreadyFailedTaskBeforeRetry() = runTest {
        seedCompany()
        val task = seedTask(
            id = "t-worker-failed-ambiguous",
            status = TaskStatus.FAILED.name,
            retryCount = 0,
            maxRetries = 3
        )
        val approval = ApprovalEntity(
            id = "ap-worker-failed-ambiguous",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = CompanySeeder.OWNER_ID,
            actionType = "EXTERNAL_EMAIL",
            title = "Approved external send",
            justification = "Simulate a returned failure after an ambiguous side effect",
            relatedTaskId = task.id,
            status = "APPROVED",
            executionStatus = "EXECUTING"
        )
        db.governanceDao().upsertApproval(approval)
        db.taskDao().upsert(task.copy(
            approvalId = approval.id,
            approvalActionType = approval.actionType,
            requiresApproval = true
        ))

        recordTaskExecutionWorkerFailure(
            db = db,
            taskId = task.id,
            error = IllegalStateException("Connector returned an ambiguous failure"),
            now = 1_800_000_000_100L
        )

        val blocked = db.taskDao().getById(task.id)!!
        assertEquals(TaskStatus.BLOCKED.name, blocked.status)
        assertEquals(0, blocked.retryCount)
        assertTrue(db.governanceDao().getAllAuditLogs().any {
            it.action == "APPROVED_ACTION_RECONCILIATION_REQUIRED" &&
                it.targetId == task.id && it.severity == "CRITICAL"
        })
    }


    @Test
    fun providerUrlValidator_blocksSpecialUseAndDeprecatedSiteLocalRanges() {
        assertTrue(ProviderUrlValidator.validate("https://198.51.100.8/v1", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://203.0.113.12/v1", hasApiKey = false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://[2001:db8::1]/v1", hasApiKey = false).isFailure)
        assertTrue(
            ProviderUrlValidator.validateResolvedAddress(
                java.net.InetAddress.getByName("fec0::1"),
                allowLoopback = false,
                allowPrivateLan = false
            ).isFailure
        )
        assertTrue(
            ProviderUrlValidator.validate(
                rawUrl = "https://rebind.example/v1",
                hasApiKey = false,
                resolveDns = true,
                dnsResolver = { listOf(java.net.InetAddress.getByName("10.20.30.40")) }
            ).isFailure
        )
    }

}
