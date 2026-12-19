package com.example

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.data.db.*
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.ai.ProviderUrlValidator
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.ApprovalIntegrity
import com.example.engine.orchestrator.ApprovalVerificationResult
import com.example.engine.orchestrator.DynamicConcurrencyController
import com.example.engine.orchestrator.OrchestrationEngine
import com.example.engine.orchestrator.TaskStateMachine
import com.example.engine.work.NoOpWorkScheduler
import com.example.engine.work.SardenaWorkScheduler
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class M2_1RegressionTest {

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

    private suspend fun seedCompany(maxConcurrency: Int = 2) {
        CompanySeeder.seedIfNeeded(db, "Sardena M2.1 Corp", "Technology", "Owner")
        db.companyDao().setConcurrency(CompanySeeder.DEFAULT_COMPANY_ID, maxConcurrency)
    }

    // 1. Approval cannot directly complete a task (state machine + DB guard)
    @Test
    fun approvalStateMachine_forbidsDirectCompletionFromApprovedPendingExecution() = runTest {
        assertFalse(
            "APPROVED_PENDING_EXECUTION -> COMPLETED must be forbidden",
            TaskStateMachine.canTransition(TaskStatus.APPROVED_PENDING_EXECUTION, TaskStatus.COMPLETED)
        )
        assertTrue(TaskStateMachine.canTransition(TaskStatus.APPROVED_PENDING_EXECUTION, TaskStatus.IN_PROGRESS))
        assertTrue(TaskStateMachine.canTransition(TaskStatus.IN_PROGRESS, TaskStatus.COMPLETED))

        seedCompany()
        val task = TaskEntity(
            id = "t-direct-guard",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            departmentId = "dept-exec",
            title = "Guarded Task",
            description = "Must not skip IN_PROGRESS",
            creatorId = CompanySeeder.OWNER_ID,
            assigneeId = "emp-ceo",
            status = TaskStatus.APPROVED_PENDING_EXECUTION.name,
            requiresApproval = true,
            approvalActionType = "LOCAL_POLICY_CHANGE"
        )
        db.taskDao().upsert(task)

        // Direct DB jump from APPROVED_PENDING_EXECUTION to COMPLETED must affect 0 rows
        val rows = db.taskDao().transitionFromAllowed(
            id = task.id,
            allowedFrom = listOf(TaskStatus.APPROVED_PENDING_EXECUTION.name),
            toStatus = TaskStatus.COMPLETED.name,
            summary = "Shortcut attempt",
            lastError = "",
            now = System.currentTimeMillis()
        )
        assertEquals(0, rows)
        assertEquals(TaskStatus.APPROVED_PENDING_EXECUTION.name, db.taskDao().getById(task.id)?.status)
    }

    // 2. Approved execution requires authorized handler; failed execution cannot complete
    @Test
    fun approvedExecution_runsThroughInProgress_andFailedHandlerNeverCompletes() = runTest {
        seedCompany()
        val payload = """{"policy":"rotate-logs"}"""
        val taskId = "t-fail-handler"
        val hash = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", payload, 1, taskId, CompanySeeder.DEFAULT_COMPANY_ID)
        db.taskDao().upsert(
            TaskEntity(
                id = taskId,
                companyId = CompanySeeder.DEFAULT_COMPANY_ID,
                departmentId = "dept-exec",
                title = "Policy Rotation",
                description = "Test failed handler",
                creatorId = CompanySeeder.OWNER_ID,
                assigneeId = "emp-ceo",
                status = TaskStatus.WAITING_FOR_APPROVAL.name,
                requiresApproval = true,
                approvalActionType = "LOCAL_POLICY_CHANGE",
                actionPayloadJson = payload,
                actionPayloadHash = hash
            )
        )
        val appr = ApprovalEntity(
            id = "appr-fail-handler",
            companyId = CompanySeeder.DEFAULT_COMPANY_ID,
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Rotate logs",
            justification = "Maintenance",
            relatedTaskId = taskId,
            status = "PENDING",
            actionPayloadJson = payload,
            actionPayloadHash = hash,
            requestVersion = 1,
            expiresAt = System.currentTimeMillis() + 60_000L
        )
        db.governanceDao().upsertApproval(appr)

        val sawInProgress = AtomicInteger(0)
        val engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge(),
            approvedActionHandler = { _, t ->
                if (t.status == TaskStatus.IN_PROGRESS.name) sawInProgress.incrementAndGet()
                Result.failure(RuntimeException("Simulated handler crash"))
            }
        )

        // Approving must NOT execute handler or complete task
        assertTrue(engine.decideApproval(appr.id, "APPROVED", "Ok", "Owner").isSuccess)
        assertEquals(0, sawInProgress.get())
        assertEquals(TaskStatus.APPROVED_PENDING_EXECUTION.name, db.taskDao().getById(taskId)?.status)

        // Executing through authorized handler transitions via IN_PROGRESS and fails cleanly
        val execRes = engine.executeApprovedAction(appr.id, "Owner")
        assertTrue(execRes.isFailure)
        assertEquals(1, sawInProgress.get())
        assertEquals(TaskStatus.FAILED.name, db.taskDao().getById(taskId)?.status)
        assertEquals("INVALIDATED", db.governanceDao().getApprovalById(appr.id)?.executionStatus)
        assertTrue(db.taskDao().getAllExecutions().any { it.taskId == taskId && it.status == "FAILED" })
    }

    // 3 & 4. Concurrency setting honored + dynamic adjustment + department-fair ordering
    @Test
    fun dynamicConcurrencyController_honorsConfiguredLimit_adjustsLive_andSchedulesFairly() = runTest {
        val controller = DynamicConcurrencyController(
            context = null,
            initialConfiguredMax = 2,
            deviceSafeCapProvider = { 6 }
        )
        val current = AtomicInteger(0)
        val peak = AtomicInteger(0)

        val jobs = (1..6).map {
            async {
                controller.withPermit(priority = "MEDIUM", departmentId = "d$it") {
                    val now = current.incrementAndGet()
                    peak.updateAndGet { prev -> maxOf(prev, now) }
                    delay(80)
                    current.decrementAndGet()
                }
            }
        }
        // Dynamically raise limit while work is queued
        delay(25)
        assertTrue(peak.get() <= 2)
        val newEff = controller.updateConfiguredMax(4)
        assertEquals(4, newEff)
        jobs.awaitAll()
        assertTrue("Expected dynamic scale-up to allow >2 concurrent tasks (peak=${peak.get()})", peak.get() >= 3)
        assertEquals(0, controller.activeCount.value)

        // Department-fair ordering prevents monopolization
        val spammy = (1..4).map { i ->
            TaskEntity("fin-$i", "c", null, "dept-fin", "Fin $i", "D", "o", "e", priority = "MEDIUM", createdAt = i.toLong())
        }
        val single = TaskEntity("tech-1", "c", null, "dept-tech", "Tech 1", "D", "o", "e", priority = "MEDIUM", createdAt = 10L)
        val ordered = DynamicConcurrencyController.orderFairlyByDepartment(spammy + single)
        assertEquals("dept-tech", ordered[1].departmentId)
    }

    // 5. Duplicate WorkManager execution prevention (ExistingWorkPolicy.KEEP)
    @Test
    fun workScheduler_enqueuesUniqueTaskWorkWithoutDuplicates() {
        val scheduler = SardenaWorkScheduler(context)
        val wm = WorkManager.getInstance(context)

        scheduler.enqueueTask("task-unique-1", delaySeconds = 60L)
        val firstInfos = wm.getWorkInfosForUniqueWork(SardenaWorkScheduler.uniqueTaskName("task-unique-1")).get()
        assertEquals(1, firstInfos.size)
        assertEquals(WorkInfo.State.ENQUEUED, firstInfos.first().state)
        val originalId = firstInfos.first().id

        scheduler.enqueueTask("task-unique-1", delaySeconds = 60L)
        scheduler.enqueueTask("task-unique-1", delaySeconds = 60L)

        val infos = wm.getWorkInfosForUniqueWork(SardenaWorkScheduler.uniqueTaskName("task-unique-1")).get()
        assertEquals("Unique work must not create duplicates", 1, infos.size)
        assertEquals("ExistingWorkPolicy.KEEP must preserve original work ID", originalId, infos.first().id)
        assertEquals(WorkInfo.State.ENQUEUED, infos.first().state)

        scheduler.cancelAllTaskWork()
        val cancelledInfos = wm.getWorkInfosForUniqueWork(SardenaWorkScheduler.uniqueTaskName("task-unique-1")).get()
        assertEquals(WorkInfo.State.CANCELLED, cancelledInfos.first().state)
    }

    // 6. Emergency Stop cancels scheduled workers and blocks execution
    @Test
    fun emergencyStop_cancelsWorkSchedulerAndBlocksQueuedTaskExecution() = runTest {
        seedCompany()
        val fakeScheduler = NoOpWorkScheduler()
        val engine = OrchestrationEngine(
            db = db,
            prefs = prefs,
            files = files,
            godotBridge = UnavailableGodotBridge(),
            workScheduler = fakeScheduler
        )
        fakeScheduler.enqueueTask("t-es-1")
        assertEquals(1, fakeScheduler.enqueuedTasks.size)

        db.taskDao().upsert(
            TaskEntity("t-es-1", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Queued", "D", "o", "emp-ceo", status = TaskStatus.QUEUED.name)
        )
        engine.emergencyStopAll("Owner")
        assertEquals(1, fakeScheduler.cancelledAllCount)
        assertTrue(fakeScheduler.enqueuedTasks.isEmpty())
        assertEquals(TaskStatus.PAUSED.name, db.taskDao().getById("t-es-1")?.status)
        assertTrue(engine.runTaskNow("t-es-1").isFailure)
    }

    // 7 & 8. Recovery preserves INTERRUPTED records, ignores COMPLETED/CANCELLED, and is idempotent
    @Test
    fun recoverInterruptedWork_isIdempotent_andNeverTouchesTerminalTasks() = runTest {
        seedCompany()
        db.taskDao().upsertAll(
            listOf(
                TaskEntity("t-done", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Done", "D", "o", "emp-ceo", status = TaskStatus.COMPLETED.name),
                TaskEntity("t-cancelled", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Cancel", "D", "o", "emp-ceo", status = TaskStatus.CANCELLED.name),
                TaskEntity("t-mid", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Mid", "D", "o", "emp-ceo", status = TaskStatus.IN_PROGRESS.name, retryCount = 0, maxRetries = 3)
            )
        )
        db.taskDao().upsertExecution(
            TaskExecutionEntity("ex-mid", "t-mid", "emp-ceo", "m1", "RUNNING", "in", "")
        )

        val engine = OrchestrationEngine(db, prefs, files, UnavailableGodotBridge())
        val firstRun = engine.recoverInterruptedWork()
        val secondRun = engine.recoverInterruptedWork()

        assertEquals(1, firstRun)
        assertEquals("Second recovery pass must be a no-op", 0, secondRun)
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById("t-done")?.status)
        assertEquals(TaskStatus.CANCELLED.name, db.taskDao().getById("t-cancelled")?.status)
        assertEquals(TaskStatus.QUEUED.name, db.taskDao().getById("t-mid")?.status)
        assertEquals(1, db.taskDao().getById("t-mid")?.retryCount)
        assertEquals("INTERRUPTED", db.taskDao().getAllExecutions().first { it.id == "ex-mid" }.status)
    }

    // 9. Canonical JSON hashing
    @Test
    fun canonicalJsonHashing_normalizesKeyOrderNestedStructuresAndNumbers_andBindsIdentity() {
        val a = """{ "b": 10.0, "a": { "z": true, "y": [1, 2.0, null, "hi\nthere"] } }"""
        val b = """{"a":{"y":[1,2,null,"hi\nthere"],"z":true},"b":10}"""
        assertEquals(ApprovalIntegrity.canonicalizeJson(a), ApprovalIntegrity.canonicalizeJson(b))

        val h1 = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", a, 1, "task-1", "comp-1")
        val h2 = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "task-1", "comp-1")
        val hDiffTask = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "task-2", "comp-1")
        val hDiffCompany = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 1, "task-1", "comp-2")
        val hDiffVersion = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", b, 2, "task-1", "comp-1")
        val hDiffValue = ApprovalIntegrity.computePayloadHash("LOCAL_POLICY_CHANGE", """{"a":{"y":[1,3,null,"hi\nthere"],"z":true},"b":10}""", 1, "task-1", "comp-1")

        assertEquals(h1, h2)
        assertNotEquals(h1, hDiffTask)
        assertNotEquals(h1, hDiffCompany)
        assertNotEquals(h1, hDiffVersion)
        assertNotEquals(h1, hDiffValue)

        // Verify constant-time verification rejects company/task/expiry mismatch
        val appr = ApprovalEntity(
            id = "ap-canon",
            companyId = "comp-1",
            requestedByEmployeeId = "emp-ceo",
            actionType = "LOCAL_POLICY_CHANGE",
            title = "Canon test",
            justification = "Test",
            relatedTaskId = "task-1",
            status = "APPROVED",
            actionPayloadJson = a,
            actionPayloadHash = h1,
            requestVersion = 1,
            expiresAt = 10_000L
        )
        assertTrue(ApprovalIntegrity.verifyApprovalForExecution(appr, "LOCAL_POLICY_CHANGE", b, 1, "task-1", "comp-1", nowMs = 5_000L) is ApprovalVerificationResult.Valid)
        assertTrue(ApprovalIntegrity.verifyApprovalForExecution(appr, "LOCAL_POLICY_CHANGE", b, 1, "task-1", "comp-1", nowMs = 20_000L) is ApprovalVerificationResult.Invalid)
        assertTrue(ApprovalIntegrity.verifyApprovalForExecution(appr, "LOCAL_POLICY_CHANGE", b, 1, "task-other", "comp-1", nowMs = 5_000L) is ApprovalVerificationResult.Invalid)
        assertTrue(ApprovalIntegrity.verifyApprovalForExecution(appr, "LOCAL_POLICY_CHANGE", b, 1, "task-1", "comp-other", nowMs = 5_000L) is ApprovalVerificationResult.Invalid)
    }

    // 10. DNS / private / reserved / IPv4-mapped IPv6 / user-info / port / path protection
    @Test
    fun urlValidator_blocksSsrfVectors_whileAllowingConfiguredLocalOllama() {
        // User-info trick
        assertTrue(ProviderUrlValidator.validate("https://trusted.com@169.254.169.254/v1", false).isFailure)
        // Path traversal / query / fragment
        assertTrue(ProviderUrlValidator.validate("https://api.example.com/v1/../admin", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://api.example.com/v1?key=leak", false).isFailure)
        // Privileged port
        assertTrue(ProviderUrlValidator.validate("https://api.example.com:22/v1", false).isFailure)
        // Private / link-local / reserved / IPv4-mapped IPv6 literals
        assertTrue(ProviderUrlValidator.validate("https://10.0.0.5/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://192.168.1.10/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://172.16.5.5/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://169.254.169.254/latest", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://[::ffff:127.0.0.1]:11434/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://[::ffff:169.254.169.254]/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://[fe80::1]/v1", false).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://[fd00::1]/v1", false).isFailure)
        // DNS resolving to private or loopback address for remote hostname
        val privateDns: (String) -> List<InetAddress> = { listOf(InetAddress.getByAddress(byteArrayOf(10, 0, 0, 9))) }
        val loopbackDns: (String) -> List<InetAddress> = { listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))) }
        val publicDns: (String) -> List<InetAddress> = { listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))) }
        assertTrue(ProviderUrlValidator.validate("https://evil.example/v1", false, resolveDns = true, dnsResolver = privateDns).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://rebind.example/v1", false, resolveDns = true, dnsResolver = loopbackDns).isFailure)
        assertTrue(ProviderUrlValidator.validate("https://api.example.com/v1", true, resolveDns = true, dnsResolver = publicDns).isSuccess)

        // Legitimate explicitly configured local Ollama / llama.cpp without API key MUST remain allowed
        assertTrue(ProviderUrlValidator.validate("http://127.0.0.1:11434/v1", hasApiKey = false).isSuccess)
        assertTrue(ProviderUrlValidator.validate("http://localhost:8080/v1", hasApiKey = false).isSuccess)
        assertTrue(ProviderUrlValidator.validate("http://10.0.2.2:11434/v1", hasApiKey = false).isSuccess)
        // Remote API keys over plain HTTP MUST still be blocked even on loopback
        assertTrue(ProviderUrlValidator.validate("http://127.0.0.1:11434/v1", hasApiKey = true).isFailure)
    }

    // 11. Redirect protection
    @Test
    fun urlValidator_blocksUnsafeRedirects() {
        val origin = URI("https://api.example.com/v1/chat/completions")
        val publicDns: (String) -> List<InetAddress> = { listOf(InetAddress.getByAddress(byteArrayOf(93.toByte(), 184.toByte(), 216.toByte(), 34))) }

        // HTTPS -> HTTP downgrade
        assertTrue(ProviderUrlValidator.validateRedirect(origin, "http://api.example.com/v1/new", hasApiKey = false, resolveDns = true, dnsResolver = publicDns).isFailure)
        // Cross-origin with API key
        assertTrue(ProviderUrlValidator.validateRedirect(origin, "https://other.example.com/v1/steal", hasApiKey = true, resolveDns = true, dnsResolver = publicDns).isFailure)
        // Redirect to metadata / private IP
        assertTrue(ProviderUrlValidator.validateRedirect(origin, "https://169.254.169.254/latest", hasApiKey = false, resolveDns = false).isFailure)
        assertTrue(ProviderUrlValidator.validateRedirect(origin, "https://127.0.0.1:11434/v1", hasApiKey = false, resolveDns = false).isFailure)
        // Same-origin HTTPS redirect allowed
        assertTrue(ProviderUrlValidator.validateRedirect(origin, "/v2/chat/completions", hasApiKey = true, resolveDns = true, dnsResolver = publicDns).isSuccess)
    }

    // 14. Database transition guard prevents overwriting COMPLETED/CANCELLED tasks
    @Test
    fun taskDao_updateResult_neverOverwritesTerminalTasks() = runTest {
        seedCompany()
        db.taskDao().upsert(
            TaskEntity("t-term", CompanySeeder.DEFAULT_COMPANY_ID, null, "dept-exec", "Done", "D", "o", "emp-ceo", status = TaskStatus.COMPLETED.name, resultSummary = "Original")
        )
        db.taskDao().updateResult("t-term", TaskStatus.QUEUED.name, "Corrupted", System.currentTimeMillis(), null)
        assertEquals(TaskStatus.COMPLETED.name, db.taskDao().getById("t-term")?.status)
        assertEquals("Original", db.taskDao().getById("t-term")?.resultSummary)
    }
}
