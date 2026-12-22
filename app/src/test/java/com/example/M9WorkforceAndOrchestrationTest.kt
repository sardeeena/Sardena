package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.*
import com.example.engine.collaboration.ManagementIntelligenceEngine
import com.example.engine.collaboration.WorkforceManager
import com.example.engine.godot.GodotBridgeAvailability
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.OfficeEvent
import com.example.engine.godot.OfficeEventType
import com.example.engine.memory.OrganizationalKnowledgeService
import com.example.engine.orchestrator.CapabilityCheckResult
import com.example.engine.orchestrator.CapabilityGuard
import com.example.engine.orchestrator.TaskStateMachine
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
class M9WorkforceAndOrchestrationTest {

    private lateinit var db: SardenaDatabase
    private lateinit var workforceManager: WorkforceManager
    private lateinit var knowledgeService: OrganizationalKnowledgeService
    private lateinit var recordedEvents: MutableList<OfficeEvent>
    private lateinit var syncManager: GodotBridgeSyncManager
    private lateinit var mgmtEngine: ManagementIntelligenceEngine

    @Before
    fun setup() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        recordedEvents = mutableListOf()
        val bridge = object : GodotBridgeContract {
            override val availability = GodotBridgeAvailability.ACTIVE
            override fun dispatchEvent(event: OfficeEvent) { recordedEvents.add(event) }
            override fun setRenderMode(mode: String) = Unit
            override fun focusZone(zoneId: String) = Unit
            override fun followEmployee(employeeId: String?) = Unit
        }
        syncManager = GodotBridgeSyncManager(bridge)
        workforceManager = WorkforceManager(db)
        knowledgeService = OrganizationalKnowledgeService(db, syncManager)
        mgmtEngine = ManagementIntelligenceEngine(db, workforceManager, knowledgeService, syncManager)

        db.companyDao().upsertCompany(CompanyEntity(id = "comp-1", name = "Sardena Corp", tagline = "Test", industry = "AI", headquarters = "Remote"))
        db.departmentDao().upsertAll(
            listOf(
                DepartmentEntity("dept-eng", "comp-1", "Engineering", "ENG", "Core tech", "Build core platform", directorEmployeeId = "emp-eng-mgr"),
                DepartmentEntity("dept-paused", "comp-1", "Paused Unit", "PAU", "Inactive", "Paused objective", isPaused = true)
            )
        )
        db.employeeDao().upsertAll(
            listOf(
                EmployeeEntity("emp-owner", "comp-1", "Owner", "Founder", "dept-eng", "OWNER", status = "ACTIVE"),
                EmployeeEntity("emp-ceo", "comp-1", "CEO", "CEO", "dept-eng", "C_LEVEL", status = "ACTIVE"),
                // Deliberately insert junior BEFORE manager to confirm explicit directorEmployeeId wins
                EmployeeEntity("emp-eng-a", "comp-1", "Alice Dev", "Backend Engineer", "dept-eng", "SPECIALIST", managerId = "emp-eng-mgr", skillsCsv = "kotlin,room,api", toolsCsv = "CODE,DOC", status = "ACTIVE"),
                EmployeeEntity("emp-eng-b", "comp-1", "Bob Dev", "Backend Engineer", "dept-eng", "SENIOR", managerId = "emp-eng-mgr", skillsCsv = "kotlin,room,api", toolsCsv = "CODE,DOC", status = "ACTIVE"),
                EmployeeEntity("emp-eng-mgr", "comp-1", "Cara Mgr", "Director of Engineering", "dept-eng", "DIRECTOR", managerId = "emp-ceo", skillsCsv = "architecture,kotlin", toolsCsv = "CODE,DOC", status = "ACTIVE"),
                EmployeeEntity("emp-paused-dev", "comp-1", "Pat Paused", "Paused Engineer", "dept-paused", "SENIOR", skillsCsv = "kotlin,room", toolsCsv = "CODE", status = "ACTIVE"),
                EmployeeEntity("emp-retired", "comp-1", "Rick Leaving", "Engineer", "dept-eng", "SPECIALIST", skillsCsv = "kotlin", toolsCsv = "CODE", status = "ACTIVE")
            )
        )
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun findDepartmentManager_usesExplicitDirectorNotFirstEmployee() = runTest {
        val mgr = workforceManager.findDepartmentManager("dept-eng")
        assertNotNull(mgr)
        assertEquals("emp-eng-mgr", mgr?.id)
    }

    @Test
    fun cyclePrevention_blocksReportingAndTaskDependencyCycles() = runTest {
        // emp-eng-a reports to emp-eng-mgr; making emp-eng-mgr report to emp-eng-a creates a cycle
        val cycleRes = workforceManager.reassignManagerSafe("emp-eng-mgr", "emp-eng-a", CompanySeeder.OWNER_ID)
        assertTrue(cycleRes is CapabilityCheckResult.Denied)

        // Task dependency cycle detection: A -> B -> C, proposing C -> A must fail
        val edges = listOf("task-a" to "task-b", "task-b" to "task-c")
        assertTrue(CapabilityGuard.wouldCreateTaskDependencyCycle("task-c", "task-a", edges))
        assertFalse(CapabilityGuard.wouldCreateTaskDependencyCycle("task-d", "task-a", edges))
    }

    @Test
    fun promoteEmployee_forbidsPromotingAiToOwner() = runTest {
        val err = runCatching {
            workforceManager.promoteEmployee("emp-eng-b", "OWNER", actorId = CompanySeeder.OWNER_ID)
        }
        assertTrue(err.isFailure)
    }

    @Test
    fun workloadBalancedStaffing_prefersLessLoadedAndExcludesPausedDepartment() = runTest {
        // Give Alice 3 active tasks, Bob 0 active tasks
        db.taskDao().upsertAll(
            (1..3).map { i ->
                TaskEntity(
                    id = "t-alice-$i", companyId = "comp-1", title = "Load $i", description = "Busy",
                    departmentId = "dept-eng", assigneeId = "emp-eng-a", creatorId = "emp-ceo", status = TaskStatus.IN_PROGRESS.name
                )
            }
        )
        val picked = workforceManager.selectWorkloadBalancedAssignee(
            departmentId = "dept-eng",
            objectiveTokens = setOf("kotlin", "room"),
            requiredToolsCsv = "CODE"
        )
        assertNotNull(picked)
        assertEquals("emp-eng-b", picked?.id)

        // Paused department should return null
        val pausedPick = workforceManager.selectWorkloadBalancedAssignee(
            departmentId = "dept-paused",
            objectiveTokens = setOf("kotlin"),
            requiredToolsCsv = "CODE"
        )
        assertNull(pausedPick)
    }

    @Test
    fun retireEmployee_reassignsOpenTasksToActiveReplacement() = runTest {
        db.taskDao().upsert(
            TaskEntity(
                id = "t-handoff", companyId = "comp-1", title = "Kotlin refactor", description = "Room query",
                departmentId = "dept-eng", assigneeId = "emp-retired", creatorId = "emp-ceo", status = TaskStatus.QUEUED.name, requiredToolsCsv = "CODE"
            )
        )
        val reassigned = workforceManager.retireEmployee("emp-retired", CompanySeeder.OWNER_ID)
        assertEquals(1, reassigned)
        assertEquals("ARCHIVED", db.employeeDao().getById("emp-retired")?.status)
        val updatedTask = db.taskDao().getById("t-handoff")!!
        assertNotEquals("emp-retired", updatedTask.assigneeId)
    }

    @Test
    fun taskStateMachine_preservesM2_1ApprovalRuleAndSupportsM9ReviewLoop() {
        // M2.1 critical rule MUST remain forbidden
        assertFalse(TaskStateMachine.canTransition(TaskStatus.APPROVED_PENDING_EXECUTION, TaskStatus.COMPLETED))
        // M9 review / revision lifecycle allowed
        assertTrue(TaskStateMachine.canTransition(TaskStatus.IN_PROGRESS, TaskStatus.REVIEW))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.REVIEW, TaskStatus.REVISION))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.REVISION, TaskStatus.IN_PROGRESS))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.REVIEW, TaskStatus.COMPLETED))
        // Terminal states remain immutable
        assertFalse(TaskStateMachine.canTransition(TaskStatus.COMPLETED, TaskStatus.REVISION))
        assertFalse(TaskStateMachine.canTransition(TaskStatus.CANCELLED, TaskStatus.QUEUED))
    }

    @Test
    fun independentReview_blocksSelfVerificationAndOwnerApprovalBypass() = runTest {
        db.taskDao().upsert(
            TaskEntity(
                id = "t-rev", companyId = "comp-1", title = "API Security Audit", description = "Audit",
                departmentId = "dept-eng", assigneeId = "emp-eng-a", creatorId = "emp-ceo", status = TaskStatus.IN_PROGRESS.name,
                requiresApproval = false
            )
        )
        // Self-review must be denied
        val selfSubmit = mgmtEngine.submitTaskForIndependentReview("t-rev", "emp-eng-a")
        assertTrue(selfSubmit is CapabilityCheckResult.Denied)

        // Independent reviewer allowed
        val validSubmit = mgmtEngine.submitTaskForIndependentReview("t-rev", "emp-eng-b")
        assertTrue(validSubmit is CapabilityCheckResult.Allowed)
        assertEquals(TaskStatus.REVIEW.name, db.taskDao().getById("t-rev")?.status)
        assertTrue(recordedEvents.any { it.type == OfficeEventType.REVIEW_REQUESTED })

        // Request revision
        val revRes = mgmtEngine.recordReviewDecision("t-rev", "emp-eng-b", "REVISION", "Add rate-limit test")
        assertTrue(revRes is CapabilityCheckResult.Allowed)
        assertEquals(TaskStatus.REVISION.name, db.taskDao().getById("t-rev")?.status)
        assertTrue(recordedEvents.any { it.type == OfficeEventType.REVISION_REQUESTED })

        // Task requiring Owner approval CANNOT be completed by peer review alone
        db.taskDao().upsert(
            TaskEntity(
                id = "t-gated", companyId = "comp-1", title = "External Launch", description = "Publish",
                departmentId = "dept-eng", assigneeId = "emp-eng-a", creatorId = "emp-ceo", status = TaskStatus.REVIEW.name,
                requiresApproval = true, requiresIndependentReview = true
            )
        )
        val bypass = mgmtEngine.recordReviewDecision("t-gated", "emp-eng-mgr", "APPROVED", "LGTM")
        assertTrue(bypass is CapabilityCheckResult.Denied)
        assertEquals(TaskStatus.REVIEW.name, db.taskDao().getById("t-gated")?.status)
    }

    @Test
    fun replaceDepartmentManager_updatesDirectorAndAuditsChange() = runTest {
        val updated = workforceManager.replaceDepartmentManager("dept-eng", "emp-eng-b", CompanySeeder.OWNER_ID)
        assertEquals("emp-eng-b", updated.directorEmployeeId)
        assertEquals("emp-eng-b", workforceManager.findDepartmentManager("dept-eng")?.id)
        assertTrue(db.governanceDao().getAllAuditLogs().any { it.action == "MANAGER_REPLACED" })
    }
}
