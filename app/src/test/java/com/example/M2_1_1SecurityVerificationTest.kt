package com.example

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.AiProvider
import com.example.engine.ai.AiRequest
import com.example.engine.ai.AiResponse
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.ApprovalIntegrity
import com.example.engine.orchestrator.ApprovalVerificationResult
import com.example.engine.orchestrator.DynamicConcurrencyController
import com.example.engine.orchestrator.OrchestrationEngine
import com.example.engine.orchestrator.TaskStateMachine
import com.example.engine.work.NoOpWorkScheduler
import com.example.engine.work.TaskExecutionWorker
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M2_1_1SecurityVerificationTest {

    private lateinit var context: Context
    private lateinit var db: SardenaDatabase
    private lateinit var prefs: SecurityPreferences
    private lateinit var files: DeliverableFileManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SardenaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = SecurityPreferences(context)
        files = DeliverableFileManager(context)
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.ERROR)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private suspend fun seedCompany() {
        CompanySeeder.seedIfNeeded(db, "Sardena OPS", "Technology", "Owner")
        db.companyDao().setConcurrency(CompanySeeder.DEFAULT_COMPANY_ID, 4)
    }

    private fun assertRejectsCanonical(raw: String, reason: String) {
        try {
            val out = ApprovalIntegrity.canonicalizeJson(raw)
            fail("Expected rejection for $reason ($raw), but got: $out")
        } catch (_: IllegalArgumentException) {
            // expected strict rejection
        }
    }

    // ---------------------------------------------------------
    // 1. Strict RFC 8259 JSON canonicalization & hashing
    // ---------------------------------------------------------

    @Test
    fun strictCanonicalJson_acceptsEquivalentValidForms_andBindsIdentity() {
        val a = """{ "b": 10.0, "a": { "z": true, "y": [1e0, -0.0, null, "a\/b\n\u0041"] } }"""
        val b = """{"a":{"y":[1,0,null,"a/b\nA"],"z":true},"b":1E1}"""
        assertEquals(
            """{"a":{"y":[1,0,null,"a/b\nA"],"z":true},"b":10}""",
            ApprovalIntegrity.canonicalizeJson(a)
        )
        assertEquals(ApprovalIntegrity.canonicalizeJson(a), ApprovalIntegrity.canonicalizeJson(b))
        assertEquals("{}", ApprovalIntegrity.canonicalizeJson("   "))

        val h1 = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", a, 1, "t1", "c1")
        val h2 = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "t1", "c1")
        assertEquals(h1, h2)
        assertNotEquals(h1, ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "t2", "c1"))
        assertNotEquals(h1, ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "t1", "c2"))
        assertNotEquals(h1, ApprovalIntegrity.computePayloadHash("OTHER_ACTION", b, 1, "t1", "c1"))
        assertNotEquals(h1, ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 2, "t1", "c1"))
    }

    @Test
    fun strictCanonicalJson_rejectsTrailingGarbageDuplicateKeysMalformedAndInvalidNumbers() {
        // Trailing garbage
        assertRejectsCanonical("""{"a":1} garbage""", "trailing text")
        assertRejectsCanonical("""{"a":1}{}""", "trailing object")
        assertRejectsCanonical("""[1,2] 3""", "trailing number")
        assertRejectsCanonical("""true false""", "trailing boolean")

        // Duplicate keys (root, nested, and unicode-escaped collisions)
        assertRejectsCanonical("""{"amount":10,"amount":9999}""", "duplicate root key")
        assertRejectsCanonical("""{"outer":{"k":1,"k":2}}""", "duplicate nested key")
        assertRejectsCanonical("""{"a":1,"\u0061":2}""", "unicode-escaped duplicate key")

        // Malformed syntax
        assertRejectsCanonical("""{"a":1,}""", "trailing comma in object")
        assertRejectsCanonical("""[1,]""", "trailing comma in array")
        assertRejectsCanonical("""{a:1}""", "unquoted key")
        assertRejectsCanonical("""{'a':1}""", "single-quoted string")
        assertRejectsCanonical("""{"a":1} // comment""", "trailing comment")
        assertRejectsCanonical("""{"a":""", "truncated object")
        assertRejectsCanonical("{\"a\":\"line\nbreak\"}", "unescaped control character")
        assertRejectsCanonical("""{"a":"\x41"}""", "invalid escape")
        assertRejectsCanonical("""{"a":"\u123"}""", "short unicode escape")
        assertRejectsCanonical("""{"a":"\uD800"}""", "unpaired high surrogate")
        assertRejectsCanonical("""{"a":"\uDC00"}""", "unpaired low surrogate")

        // Invalid numeric representations
        assertRejectsCanonical("""{"n":01}""", "leading zero")
        assertRejectsCanonical("""{"n":-01}""", "negative leading zero")
        assertRejectsCanonical("""{"n":+1}""", "leading plus")
        assertRejectsCanonical("""{"n":.5}""", "missing integer digits")
        assertRejectsCanonical("""{"n":5.}""", "missing fractional digits")
        assertRejectsCanonical("""{"n":1e}""", "missing exponent digits")
        assertRejectsCanonical("""{"n":1e+}""", "incomplete exponent")
        assertRejectsCanonical("""{"n":NaN}""", "NaN literal")
        assertRejectsCanonical("""{"n":Infinity}""", "Infinity literal")
        assertRejectsCanonical("""{"n":-Infinity}""", "-Infinity literal")
        assertRejectsCanonical("""{"n":1e100000}""", "huge exponent DoS guard")

        // Excessive nesting depth
        val tooDeep = "[".repeat(70) + "1" + "]".repeat(70)
        assertRejectsCanonical(tooDeep, "excessive nesting depth")
    }

    @Test
    fun verifyApprovalForExecution_failsClosedOnMalformedJson() {
        val appr = ApprovalEntity(
            id = "a-bad",
            companyId = "c1",
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Bad JSON",
            justification = "J",
            relatedTaskId = "t1",
            status = "APPROVED",
            actionPayloadJson = """{"a":1,"a":2}""",
            actionPayloadHash = "deadbeef",
            requestVersion = 1,
            expiresAt = Long.MAX_VALUE,
            executionStatus = "APPROVED_PENDING_EXECUTION"
        )
        val res = ApprovalIntegrity.verifyApprovalForExecution(
            approval = appr,
            currentActionType = "LOCAL_POLICY_CHANGE",
            currentPayloadJson = """{"a":1,"a":2}""",
            currentVersion = 1,
            currentTaskId = "t1",
            currentCompanyId = "c1"
        )
        assertTrue(res is ApprovalVerificationResult.Invalid)
        assertTrue((res as ApprovalVerificationResult.Invalid).reason.contains("Invalid action payload JSON"))
    }

    // ---------------------------------------------------------
    // 2. Database & Engine Approval Execution Integrity
    // ---------------------------------------------------------

    @Test
    fun taskDao_updateResult_blocksDirectCompletedFromEveryNonInProgressState() = runTest {
        seedCompany()
        val forbidden = listOf(
            TaskStatus.CREATED,
            TaskStatus.QUEUED,
            TaskStatus.WAITING_FOR_DEPENDENCY,
            TaskStatus.WAITING_FOR_APPROVAL,
            TaskStatus.APPROVED_PENDING_EXECUTION,
            TaskStatus.PAUSED,
            TaskStatus.FAILED
        )
        forbidden.forEachIndexed { idx, st ->
            val id = "t-guard-$idx"
            db.taskDao().upsert(
                TaskEntity(id, CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "T", "D", "o", "emp-ceo", status = st.name)
            )
            val rows = db.taskDao().updateResult(id, TaskStatus.COMPLETED.name, "Bypass attempt", System.currentTimeMillis(), System.currentTimeMillis())
            assertEquals("updateResult must reject $st -> COMPLETED", 0, rows)
            assertEquals(st.name, db.taskDao().getById(id)?.status)
        }
        // Only IN_PROGRESS may complete via updateResult
        db.taskDao().upsert(
            TaskEntity("t-guard-ok", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "T", "D", "o", "emp-ceo", status = TaskStatus.IN_PROGRESS.name)
        )
        assertEquals(1, db.taskDao().updateResult("t-guard-ok", TaskStatus.COMPLETED.name, "Verified", System.currentTimeMillis(), System.currentTimeMillis()))
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById("t-guard-ok")?.status)
    }

    @Test
    fun governanceDao_claimApprovalForExecution_rejectsInvalidStatesAndReplays() = runTest {
        seedCompany()
        val now = 10_000L
        val base = ApprovalEntity(
            id = "ap-valid",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Policy",
            justification = "J",
            relatedTaskId = "t1",
            status = "APPROVED",
            actionPayloadJson = "{}",
            actionPayloadHash = "h",
            requestVersion = 2,
            expiresAt = now + 5_000L,
            executionStatus = "APPROVED_PENDING_EXECUTION"
        )
        val cases = listOf(
            base.copy(id = "ap-pending", status = "PENDING"),
            base.copy(id = "ap-rejected", status = "REJECTED"),
            base.copy(id = "ap-revoked", status = "REVOKED", revokedAt = now - 10),
            base.copy(id = "ap-expired", expiresAt = now - 1),
            base.copy(id = "ap-executed", executionStatus = "EXECUTED", executedAt = now - 1),
            base.copy(id = "ap-executing", executionStatus = "EXECUTING"),
            base
        )
        db.governanceDao().upsertApprovals(cases)

        for (c in cases.dropLast(1)) {
            assertEquals("Should reject ${c.id}", 0, db.governanceDao().claimApprovalForExecution(c.id, 2, now))
        }
        // Wrong version rejected
        assertEquals(0, db.governanceDao().claimApprovalForExecution("ap-valid", 3, now))
        // Exact valid claim succeeds once, replay fails
        assertEquals(1, db.governanceDao().claimApprovalForExecution("ap-valid", 2, now))
        assertEquals(0, db.governanceDao().claimApprovalForExecution("ap-valid", 2, now))
    }

    @Test
    fun decideApproval_rejectsExpiredAndMalformedPayloads() = runTest {
        seedCompany()
        val engine = OrchestrationEngine(db, prefs, files, UnavailableGodotBridge(), workScheduler = NoOpWorkScheduler())
        val now = System.currentTimeMillis()

        // Expired approval cannot be approved
        db.taskDao().upsert(
            TaskEntity("t-exp", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Exp", "D", "o", "emp-ceo", status = TaskStatus.WAITING_FOR_APPROVAL.name, requiresApproval = true, approvalActionType = "LOCAL_POLICY_CHANGE", actionPayloadJson = """{"a":1}""")
        )
        val expHash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", """{"a":1}""", 1, "t-exp", CompanySeeder.DEFAULT_COMPANY_ID)
        db.governanceDao().upsertApproval(
            ApprovalEntity("ap-exp", CompanySeeder.DEFAULT_COMPANY_ID, "emp-ceo", "LOCAL_POLICY_CHANGE", "Exp", "J", relatedTaskId = "t-exp", status = "PENDING", actionPayloadJson = """{"a":1}""", actionPayloadHash = expHash, requestVersion = 1, expiresAt = now - 5_000L)
        )
        assertTrue(engine.decideApproval("ap-exp", "APPROVED", "Late", "Owner").isFailure)
        assertEquals("INVALIDATED", db.governanceDao().getApprovalById("ap-exp")?.status)
        assertEquals(TaskStatus.WAITING_FOR_APPROVAL.name, db.taskDao().getById("t-exp")?.status)

        // Malformed payload JSON invalidates approval cleanly
        db.taskDao().upsert(
            TaskEntity("t-mal", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Mal", "D", "o", "emp-ceo", status = TaskStatus.WAITING_FOR_APPROVAL.name, requiresApproval = true, approvalActionType = "LOCAL_POLICY_CHANGE", actionPayloadJson = """{"a":1,"a":2}""")
        )
        db.governanceDao().upsertApproval(
            ApprovalEntity("ap-mal", CompanySeeder.DEFAULT_COMPANY_ID, "emp-ceo", "LOCAL_POLICY_CHANGE", "Mal", "J", relatedTaskId = "t-mal", status = "PENDING", actionPayloadJson = """{"a":1,"a":2}""", actionPayloadHash = "bad", requestVersion = 1, expiresAt = now + 50_000L)
        )
        assertTrue(engine.decideApproval("ap-mal", "APPROVED", "Try", "Owner").isFailure)
        assertEquals("INVALIDATED", db.governanceDao().getApprovalById("ap-mal")?.status)
    }

    @Test
    fun executeApprovedAction_concurrentReplayExecutesHandlerExactlyOnce() = runTest {
        seedCompany()
        val handlerRuns = AtomicInteger(0)
        val engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge(),
            workScheduler = NoOpWorkScheduler(),
            approvedActionHandler = { _, _ ->
                handlerRuns.incrementAndGet()
                delay(20)
                Result.success("Done once")
            }
        )
        val payload = """{"policy":"strict","level":2}"""
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", payload, 1, "t-once", CompanySeeder.DEFAULT_COMPANY_ID)
        db.taskDao().upsert(
            TaskEntity("t-once", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Once", "D", "o", "emp-ceo", status = TaskStatus.APPROVED_PENDING_EXECUTION.name, requiresApproval = true, approvalActionType = "LOCAL_POLICY_CHANGE", approvalId = "ap-once", actionPayloadJson = payload, actionPayloadHash = hash)
        )
        db.governanceDao().upsertApproval(
            ApprovalEntity("ap-once", CompanySeeder.DEFAULT_COMPANY_ID, "emp-ceo", "LOCAL_POLICY_CHANGE", "Once", "J", relatedTaskId = "t-once", status = "APPROVED", executionStatus = "APPROVED_PENDING_EXECUTION", actionPayloadJson = payload, actionPayloadHash = hash, requestVersion = 1, expiresAt = System.currentTimeMillis() + 60_000L)
        )

        val results = (1..5).map {
            async { engine.executeApprovedAction("ap-once", "Scheduler") }
        }.awaitAll()

        assertEquals("Authorized handler must execute strictly once", 1, handlerRuns.get())
        assertEquals(1, results.count { it.isSuccess })
        assertEquals(4, results.count { it.isFailure })
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById("t-once")?.status)
        assertEquals("EXECUTED", db.governanceDao().getApprovalById("ap-once")?.executionStatus)
    }

    @Test
    fun runTaskNow_failurePreservesExecutionCountAndStartedAt() = runTest {
        seedCompany()
        db.aiRegistryDao().upsertProvider(
            AiProviderEntity("prov-fail", "FailProv", "OPENAI_COMPAT", "https://api.example.com/v1", true, "k", true)
        )
        db.aiRegistryDao().upsertModel(
            AiModelEntity("mod-fail", "prov-fail", "M", "m", "GENERAL", "MIT", true, isActive = true)
        )
        db.employeeDao().upsert(
            EmployeeEntity("emp-f", CompanySeeder.DEFAULT_COMPANY_ID, "Dev", "Eng", "SENIOR", "dept-exec", null, "Code", "Sys", "mod-fail")
        )
        // Use recordFailureFromInProgress directly to verify atomic guard preserves counters
        db.taskDao().upsert(
            TaskEntity("t-cnt", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Fail", "D", "o", "emp-f", status = TaskStatus.QUEUED.name)
        )
        val startedAt = 123_456L
        assertEquals(1, db.taskDao().claimQueuedTaskForExecution("t-cnt", startedAt))
        assertEquals(1, db.taskDao().recordFailureFromInProgress("t-cnt", "Boom", "Err", startedAt + 5_000L, startedAt + 100L))
        val after = db.taskDao().getById("t-cnt")!!
        assertEquals(TaskStatus.FAILED.name, after.status)
        assertEquals(1, after.executionCount)
        assertEquals(startedAt, after.startedAt)
        assertEquals(1, after.retryCount)
    }

    // ---------------------------------------------------------
    // 3. Dynamic concurrency audit (leaks, downscale, fairness)
    // ---------------------------------------------------------

    @Test
    fun concurrencyController_cancelledWaitersDoNotLeakPermits_andExtraReleaseNeverUnderflows() = runTest {
        val ctrl = DynamicConcurrencyController(initialConfiguredMax = 1, deviceSafeCapProvider = { 4 })
        val gate = CompletableDeferred<Unit>()
        val holder = launch {
            ctrl.withPermit("MEDIUM", "dept-a") { gate.await() }
        }
        delay(10)
        assertEquals(1, ctrl.activeCount.value)

        // Queue several waiters and cancel them before release
        val cancelled = (1..5).map { idx ->
            launch { ctrl.withPermit("MEDIUM", "dept-$idx") { fail("Cancelled waiter must not run") } }
        }
        delay(10)
        assertEquals(5, ctrl.queuedCount())
        cancelled.forEach { it.cancel() }
        cancelled.forEach { it.join() }
        assertEquals(0, ctrl.queuedCount())

        // Release holder and verify clean zero state + extra release cannot go negative
        gate.complete(Unit)
        holder.join()
        assertEquals(0, ctrl.activeCount.value)
        ctrl.release()
        ctrl.release()
        assertEquals(0, ctrl.activeCount.value)

        // Controller remains usable after cancellations
        val result = ctrl.withPermit("HIGH", "dept-ok") { "healthy" }
        assertEquals("healthy", result)
        assertEquals(0, ctrl.activeCount.value)
    }

    @Test
    fun concurrencyController_singleSlotRoundRobinFairnessAndPriority_andSafeDownscale() = runTest {
        val ctrl = DynamicConcurrencyController(initialConfiguredMax = 1, deviceSafeCapProvider = { 6 })
        val gate = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()

        val holder = launch { ctrl.withPermit("MEDIUM", "dept-a") { gate.await() } }
        delay(10)

        val waiters = listOf(
            launch { ctrl.withPermit("MEDIUM", "dept-a") { synchronized(order) { order.add("a1") } } },
            launch { ctrl.withPermit("MEDIUM", "dept-a") { synchronized(order) { order.add("a2") } } },
            launch { ctrl.withPermit("MEDIUM", "dept-b") { synchronized(order) { order.add("b1") } } },
            launch { ctrl.withPermit("CRITICAL", "dept-c") { synchronized(order) { order.add("c-crit") } } }
        )
        delay(15)
        gate.complete(Unit)
        holder.join()
        waiters.forEach { it.join() }

        // CRITICAL runs first, then dept-a and dept-b alternate (never a1, a2 back-to-back ahead of b1)
        assertEquals("c-crit", order[0])
        assertEquals(listOf("a1", "b1", "a2"), order.drop(1))
        assertEquals(0, ctrl.activeCount.value)

        // Downscaling while 3 active tasks run must NOT kill them and must block 4th admission
        assertEquals(3, ctrl.updateConfiguredMax(3))
        val activeGate = CompletableDeferred<Unit>()
        val activeStarted = AtomicInteger(0)
        val activeJobs = (1..3).map {
            launch {
                ctrl.withPermit("MEDIUM", "dept-$it") {
                    activeStarted.incrementAndGet()
                    activeGate.await()
                }
            }
        }
        delay(15)
        assertEquals(3, ctrl.activeCount.value)

        // Lower limit to 1 while 3 are running
        assertEquals(1, ctrl.updateConfiguredMax(1))
        val fourthRan = AtomicInteger(0)
        val fourth = launch {
            ctrl.withPermit("HIGH", "dept-new") { fourthRan.incrementAndGet() }
        }
        delay(15)
        assertEquals("4th task must wait while activeCount (3) >= new limit (1)", 0, fourthRan.get())
        assertEquals(3, activeStarted.get())
        assertEquals(3, ctrl.activeCount.value)

        activeGate.complete(Unit)
        activeJobs.forEach { it.join() }
        fourth.join()
        assertEquals(1, fourthRan.get())
        assertEquals(0, ctrl.activeCount.value)
    }

    // ---------------------------------------------------------
    // 4. WorkManager worker state alignment
    // ---------------------------------------------------------

    @Test
    fun taskExecutionWorker_handlesMissingPausedCompletedAndIdempotentStates() = runTest {
        val app = context as SardenaApplication
        // Wait/seed minimal state cleanly on app.database
        val origCompany = app.database.companyDao().getPrimaryCompany()
        val companyId = origCompany?.id ?: CompanySeeder.DEFAULT_COMPANY_ID
        if (origCompany == null) {
            CompanySeeder.seedIfNeeded(app.database, "Sardena OPS", "Technology", "Owner")
        }

        // 1. Missing task_id -> Result.failure()
        val missingWorker = TestListenableWorkerBuilder<TaskExecutionWorker>(context).build()
        assertEquals(ListenableWorker.Result.failure(), missingWorker.doWork())

        // 2. Non-QUEUED (COMPLETED) task -> idempotent Result.success()
        val completedId = "t-wm-done"
        app.database.taskDao().upsert(
            TaskEntity(completedId, companyId, null, "dept-exec", "Done", "D", "o", "emp-ceo", status = TaskStatus.COMPLETED.name)
        )
        val doneWorker = TestListenableWorkerBuilder<TaskExecutionWorker>(context)
            .setInputData(workDataOf(TaskExecutionWorker.KEY_TASK_ID to completedId))
            .build()
        assertEquals(ListenableWorker.Result.success(), doneWorker.doWork())

        // 3. Emergency Stop -> returns success without running queued task
        val pausedId = "t-wm-paused"
        app.database.taskDao().upsert(
            TaskEntity(pausedId, companyId, null, "dept-exec", "Paused", "D", "o", "emp-ceo", status = TaskStatus.QUEUED.name)
        )
        app.database.companyDao().setPaused(companyId, true)
        val stoppedWorker = TestListenableWorkerBuilder<TaskExecutionWorker>(context)
            .setInputData(workDataOf(TaskExecutionWorker.KEY_TASK_ID to pausedId))
            .build()
        assertEquals(ListenableWorker.Result.success(), stoppedWorker.doWork())
        assertEquals(TaskStatus.QUEUED.name, app.database.taskDao().getById(pausedId)?.status)

        // Restore original company pause state and clean up test rows
        app.database.companyDao().setPaused(companyId, origCompany?.isPaused ?: false)
        app.database.taskDao().deleteById(completedId)
        app.database.taskDao().deleteById(pausedId)
    }
}
