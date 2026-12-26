package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ModelRouter
import com.example.engine.collaboration.AgentCommunicationEngine
import com.example.engine.collaboration.WorkforceManager
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.operations.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M10WorkflowEngineTest {

    private suspend fun setupEnv(context: Context): Triple<SardenaDatabase, AutonomousWorkflowEngine, ApprovalPolicyEngine> {
        val db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        db.companyDao().upsertCompany(CompanyEntity("comp-1", "Sardena M10", "Ops", "AI", "Remote"))
        db.departmentDao().upsert(DepartmentEntity("dept-ops", "comp-1", "Operations", "OPS", "Ops", "Run"))
        db.departmentDao().upsert(DepartmentEntity("dept-mkt", "comp-1", "Marketing", "MARKETING", "Mkt", "Grow"))
        db.employeeDao().upsert(
            EmployeeEntity("emp-ops", "comp-1", "Elena", "Ops Manager", "dept-ops", "MANAGER", toolsCsv = "READ,WRITE,DOC")
        )
        db.employeeDao().upsert(
            EmployeeEntity("emp-mkt", "comp-1", "Marcus", "Marketing Lead", "dept-mkt", "SENIOR", toolsCsv = "READ,WRITE,DOC,PUBLISH_CONTENT")
        )
        val prefs = SecurityPreferences(context)
        val files = DeliverableFileManager(context, db)
        val modelRouter = ModelRouter(db, prefs)
        val policies = ApprovalPolicyEngine(db)
        val knowledge = OrganizationalKnowledgeService(db)
        val comm = AgentCommunicationEngine(db)
        val tools = ToolRegistryAndExecutor(db, policies, files, knowledge, comm)
        val templates = WorkflowTemplates(db)
        val wfManager = WorkforceManager(db)
        val engine = AutonomousWorkflowEngine(db, modelRouter, tools, policies, wfManager, templates, comm, fileManager = files)
        return Triple(db, engine, policies)
    }

    @Test
    fun stateMachine_rejectsCyclesIllegalTransitionsAndIncompleteMandatorySteps() {
        assertFalse(WorkflowStateMachine.canTransition(WorkflowStatus.COMPLETED, WorkflowStatus.RUNNING))
        assertFalse(WorkflowStateMachine.canTransition(WorkflowStatus.CANCELLED, WorkflowStatus.READY))
        assertTrue(WorkflowStateMachine.canTransition(WorkflowStatus.RUNNING, WorkflowStatus.PAUSED))
        assertTrue(WorkflowStateMachine.canTransition(WorkflowStatus.PAUSED, WorkflowStatus.READY))

        val cycleSteps = listOf(
            WorkflowStepEntity("1", "wf", "a", 1, "A", "obj", "dept-ops", dependsOnStepKeysCsv = "b"),
            WorkflowStepEntity("2", "wf", "b", 2, "B", "obj", "dept-ops", dependsOnStepKeysCsv = "a")
        )
        assertTrue(WorkflowStateMachine.validateStepGraph(cycleSteps).isFailure)

        val incompleteMandatory = listOf(
            WorkflowStepEntity("1", "wf", "a", 1, "A", "obj", "dept-ops", isMandatory = true, status = WorkflowStatus.WAITING.name),
            WorkflowStepEntity("2", "wf", "b", 2, "B", "obj", "dept-ops", isMandatory = false, status = WorkflowStatus.COMPLETED.name)
        )
        assertFalse(WorkflowStateMachine.canCompleteWorkflow(incompleteMandatory))
    }

    @Test
    fun executeWorkflow_runsParallelConditionalAndProducesRealDeliverables() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, engine, _) = setupEnv(context)
        try {
            val wf = engine.createWorkflow(
                companyId = "comp-1",
                title = "Parallel Ops Flow",
                objective = "Verify parallel execution and conditions",
                executionMode = "MIXED",
                idempotencyKey = "idem-wf-1",
                steps = listOf(
                    WorkflowStepEntity("wfs-1", "wf-par", "brief", 1, "Initial Brief", "Draft scope clearly for team.", "dept-ops"),
                    WorkflowStepEntity("wfs-2", "wf-par", "track_a", 2, "Track A Draft", "Research notes for track A.", "dept-ops", dependsOnStepKeysCsv = "brief", parallelGroup = "g1"),
                    WorkflowStepEntity("wfs-3", "wf-par", "track_b", 3, "Track B Draft", "Messaging notes for track B.", "dept-mkt", dependsOnStepKeysCsv = "brief", parallelGroup = "g1"),
                    WorkflowStepEntity("wfs-4", "wf-par", "summary", 4, "Final Summary", "Combine Track A and Track B.", "dept-ops", dependsOnStepKeysCsv = "track_a,track_b", conditionExpression = "HAS_DELIVERABLE:track_a"),
                    WorkflowStepEntity("wfs-5", "wf-par", "fallback", 5, "Failure Branch", "Only if brief failed.", "dept-ops", dependsOnStepKeysCsv = "brief", conditionExpression = "STEP_FAILED:brief", isMandatory = false)
                )
            ).getOrThrow()

            // Idempotency key returns same workflow
            val dup = engine.createWorkflow(
                companyId = "comp-1",
                title = "Duplicate",
                objective = "Should not duplicate",
                idempotencyKey = "idem-wf-1",
                steps = listOf(WorkflowStepEntity("wfs-x", "wf-dup", "s1", 1, "S1", "Obj", "dept-ops"))
            ).getOrThrow()
            assertEquals(wf.id, dup.id)

            val outcome = engine.executeWorkflow(wf.id)
            assertEquals(WorkflowStatus.COMPLETED, outcome.finalStatus)
            assertEquals(4, outcome.stepsCompleted)
            assertEquals(WorkflowStatus.CANCELLED.name, db.m10Dao().getStepById("wfs-5")?.status)
            assertTrue(db.knowledgeDao().getAllDeliverables().size >= 4)
        } finally {
            db.close()
        }
    }

    @Test
    fun executeWorkflow_rejectsWorkflowOutsideActiveCompany() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, engine, _) = setupEnv(context)
        try {
            db.m10Dao().upsertWorkflow(
                WorkflowEntity(
                    id = "wf-foreign",
                    companyId = "company-other",
                    title = "Foreign workflow",
                    objective = "Must not execute",
                    status = WorkflowStatus.READY.name
                )
            )
            val outcome = engine.executeWorkflow("wf-foreign")
            assertEquals(WorkflowStatus.FAILED, outcome.finalStatus)
            assertTrue(outcome.message.contains("active company scope", ignoreCase = true))
            assertEquals(WorkflowStatus.READY.name, db.m10Dao().getWorkflowById("wf-foreign")?.status)
        } finally {
            db.close()
        }
    }

    @Test
    fun executeWorkflow_respectsEmergencyStopPauseResumeAndApprovalGates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, engine, _) = setupEnv(context)
        try {
            val wf = engine.createWorkflow(
                companyId = "comp-1",
                title = "Gated External Flow",
                objective = "Test Owner approval and Emergency Stop",
                steps = listOf(
                    WorkflowStepEntity("wfs-g1", "wf-gate", "draft", 1, "Draft", "Prepare draft", "dept-ops"),
                    WorkflowStepEntity("wfs-g2", "wf-gate", "send", 2, "Publish Gate", "Requires Owner approval", "dept-mkt", dependsOnStepKeysCsv = "draft", toolId = "external.publish", requiresApproval = true, approvalActionType = "EXTERNAL_PUBLISH", riskLevel = RiskLevel.HIGH.name)
                )
            ).getOrThrow()

            // Emergency Stop blocks execution immediately
            db.companyDao().setPaused("comp-1", true)
            val pausedOutcome = engine.executeWorkflow(wf.id)
            assertEquals(WorkflowStatus.PAUSED, pausedOutcome.finalStatus)

            // Resume company & workflow -> runs draft, stops honestly at WAITING for Owner approval
            db.companyDao().setPaused("comp-1", false)
            engine.resumeWorkflow(wf.id)
            val waitingOutcome = engine.executeWorkflow(wf.id)
            assertEquals(WorkflowStatus.WAITING, waitingOutcome.finalStatus)
            assertEquals(WorkflowStatus.COMPLETED.name, db.m10Dao().getStepById("wfs-g1")?.status)
            assertEquals(WorkflowStatus.WAITING.name, db.m10Dao().getStepById("wfs-g2")?.status)
            val gatedStep = db.m10Dao().getStepById("wfs-g2")!!
            assertNotNull(gatedStep.approvalId)
            assertNotNull(gatedStep.taskId)
            val approval = db.governanceDao().getApprovalById(gatedStep.approvalId!!)!!
            val gatedTask = db.taskDao().getById(gatedStep.taskId!!)!!
            assertEquals(gatedTask.id, approval.relatedTaskId)
            assertEquals(TaskStatus.WAITING_FOR_APPROVAL.name, gatedTask.status)
            assertEquals(approval.actionPayloadHash, gatedTask.actionPayloadHash)

            // Owner approval must bind to the persisted task before the workflow can resume.
            db.governanceDao().upsertApproval(approval.copy(
                status = "APPROVED",
                executionStatus = "APPROVED_PENDING_EXECUTION"
            ))
            db.taskDao().upsert(gatedTask.copy(status = TaskStatus.APPROVED_PENDING_EXECUTION.name))
            engine.resumeWorkflow(wf.id)
            assertEquals(WorkflowStatus.READY.name, db.m10Dao().getStepById("wfs-g2")?.status)

            // A corrupted workflow-step task reference must not mutate another company's task.
            db.companyDao().upsertCompany(CompanyEntity("comp-2", "Other Company", "Ops", "AI", "Remote"))
            db.taskDao().upsert(
                TaskEntity(
                    id = "foreign-task", companyId = "comp-2", departmentId = "foreign-dept",
                    title = "Foreign task", description = "Must remain untouched", creatorId = "foreign-owner",
                    assigneeId = "foreign-employee", status = TaskStatus.IN_PROGRESS.name
                )
            )
            // Simulate process death recovery with one valid and one forged task link.
            db.m10Dao().upsertWorkflow(db.m10Dao().getWorkflowById(wf.id)!!.copy(status = WorkflowStatus.RUNNING.name))
            db.m10Dao().upsertStep(db.m10Dao().getStepById("wfs-g2")!!.copy(status = WorkflowStatus.RUNNING.name))
            db.m10Dao().upsertStep(
                db.m10Dao().getStepById("wfs-g2")!!.copy(
                    id = "wfs-foreign-link", stepKey = "foreign-link",
                    taskId = "foreign-task", status = WorkflowStatus.RUNNING.name
                )
            )
            val recovered = engine.recoverInterruptedWorkflows()
            assertEquals(3, recovered)
            assertEquals(WorkflowStatus.READY.name, db.m10Dao().getWorkflowById(wf.id)?.status)
            assertEquals(WorkflowStatus.BLOCKED.name, db.m10Dao().getStepById("wfs-g2")?.status)
            assertEquals("INTERRUPTED_EXECUTION_REQUIRES_RECONCILIATION", db.m10Dao().getStepById("wfs-g2")?.lastError)
            assertEquals(TaskStatus.BLOCKED.name, db.taskDao().getById(gatedTask.id)?.status)
            assertEquals(TaskStatus.IN_PROGRESS.name, db.taskDao().getById("foreign-task")?.status)
        } finally {
            db.close()
        }
    }
    
    @Test
    fun policyGeneratedToolApproval_isBoundToWaitingWorkflowTask() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (db, engine, _) = setupEnv(context)
        try {
            val wf = engine.createWorkflow(
                companyId = "comp-1",
                title = "Policy Approval Flow",
                objective = "Verify policy-generated tool approval linkage",
                steps = listOf(
                    WorkflowStepEntity(
                        "wfs-policy-approval",
                        "wf-policy-approval",
                        "publish",
                        1,
                        "Publish",
                        "Request Owner approval before publishing.",
                        "dept-mkt",
                        toolId = "external.publish"
                    )
                )
            ).getOrThrow()

            val outcome = engine.executeWorkflow(wf.id)
            assertEquals(WorkflowStatus.WAITING, outcome.finalStatus)

            val step = db.m10Dao().getStepById("wfs-policy-approval")!!
            val task = db.taskDao().getById(step.taskId!!)!!
            val approval = db.governanceDao().getApprovalById(step.approvalId!!)!!

            assertEquals(WorkflowStatus.WAITING.name, step.status)
            assertEquals(TaskStatus.WAITING_FOR_APPROVAL.name, task.status)
            assertTrue(task.requiresApproval)
            assertEquals(approval.id, task.approvalId)
            assertEquals(task.id, approval.relatedTaskId)
            assertEquals("EXTERNAL_PUBLISH", approval.actionType)
            assertEquals(approval.actionPayloadJson, task.actionPayloadJson)
            assertEquals(approval.actionPayloadHash, task.actionPayloadHash)
            assertEquals(approval.requestVersion, task.outputVersion)

            db.governanceDao().upsertApproval(approval.copy(
                status = "APPROVED",
                executionStatus = "APPROVED_PENDING_EXECUTION"
            ))
            db.taskDao().upsert(task.copy(status = TaskStatus.APPROVED_PENDING_EXECUTION.name))
            engine.resumeWorkflow(wf.id)
            assertEquals(WorkflowStatus.READY.name, db.m10Dao().getStepById("wfs-policy-approval")?.status)
        } finally {
            db.close()
        }
    }

}
