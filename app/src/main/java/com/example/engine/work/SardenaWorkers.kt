package com.example.engine.work

import android.content.Context
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.SardenaApplication
import com.example.data.db.AuditLogEntity
import com.example.data.db.TaskStatus
import com.example.engine.ai.ModelRouter
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Idempotent WorkManager worker for executing a single queued task.
 * Safe under retries, app restarts, and competing triggers because the underlying
 * OrchestrationEngine uses atomic Room claims (WHERE status = 'QUEUED').
 */
/**
 * Atomically records a worker exception without making an ambiguous approved
 * external action retryable. Kept independent of WorkManager for direct Room tests.
 */
internal suspend fun recordTaskExecutionWorkerFailure(
    db: com.example.data.db.SardenaDatabase,
    taskId: String,
    error: Throwable,
    now: Long
) {
    val errMsg = ModelRouter.redactSecrets(error.message ?: error::class.java.simpleName)
    db.withTransaction {
        val current = db.taskDao().getById(taskId) ?: return@withTransaction
        if (current.status !in setOf(TaskStatus.IN_PROGRESS.name, TaskStatus.FAILED.name)) return@withTransaction
        val approvalInFlight = db.governanceDao()
            .getApprovalsForTask(current.id)
            .firstOrNull { it.executionStatus == "EXECUTING" }
        if (approvalInFlight != null) {
            val blocked = db.taskDao().transitionIfStatus(
                id = current.id,
                expectedStatus = current.status,
                toStatus = TaskStatus.BLOCKED.name,
                summary = "Approved action outcome is ambiguous after worker error; manual reconciliation is required.",
                lastError = errMsg,
                origin = current.executionOrigin,
                now = now
            )
            if (blocked > 0) {
                db.governanceDao().insertAuditLog(
                    AuditLogEntity(
                        id = UUID.randomUUID().toString(),
                        companyId = current.companyId,
                        actorId = "SYSTEM",
                        actorName = "Task Execution Worker",
                        action = "APPROVED_ACTION_RECONCILIATION_REQUIRED",
                        targetType = "TASK",
                        targetId = current.id,
                        details = "Worker failed while approval ${approvalInFlight.id} remained EXECUTING. Remote side effects are unknown; automatic retry is forbidden. Error: $errMsg",
                        severity = "CRITICAL",
                        timestamp = now
                    )
                )
            }
        } else {
            db.taskDao().recordFailureFromInProgress(
                id = current.id,
                summary = "Worker error: $errMsg",
                lastError = errMsg,
                nextRetryAt = null,
                updatedAt = now
            )
        }
    }
}

class TaskExecutionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_TASK_ID = "task_id"
    }

    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val app = applicationContext as? SardenaApplication ?: return Result.failure()
        val company = app.database.companyDao().getPrimaryCompany() ?: return Result.success()

        // Emergency Stop blocks worker execution immediately
        if (company.isPaused) {
            return Result.success()
        }

        val task = app.database.taskDao().getById(taskId) ?: return Result.success()
        if (task.companyId != company.id) return Result.success()
        if (task.status != TaskStatus.QUEUED.name) {
            // Already running, completed, cancelled, waiting, or paused — idempotent no-op
            return Result.success()
        }

        val outcome = try {
            app.orchestrator.runTaskNow(taskId)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            recordTaskExecutionWorkerFailure(app.database, taskId, t, System.currentTimeMillis())
            kotlin.Result.failure(t)
        }
        if (outcome.isSuccess) {
            return Result.success()
        }

        // A failed Result can be just as ambiguous as a thrown exception: runTaskNow
        // may have persisted FAILED after a connector's remote side effect. Reconcile
        // before the retry branch so an EXECUTING approval can never be re-queued.
        outcome.exceptionOrNull()?.let { failure ->
            recordTaskExecutionWorkerFailure(app.database, taskId, failure, System.currentTimeMillis())
        }

        // Re-check Emergency Stop before deciding retry vs stop
        if (app.database.companyDao().getPrimaryCompany()?.isPaused == true) {
            return Result.success()
        }

        val updated = app.database.taskDao().getById(taskId) ?: return Result.success()
        val err = outcome.exceptionOrNull()?.message.orEmpty()
        return when (updated.status) {
            TaskStatus.FAILED.name -> {
                val retryEligible = updated.retryCount < updated.maxRetries &&
                    !err.contains("Emergency Stop", ignoreCase = true) &&
                    !err.contains("duplicate", ignoreCase = true) &&
                    !err.contains("terminal", ignoreCase = true)
                if (retryEligible) {
                    val requeued = app.database.taskDao().transitionIfStatus(
                        id = updated.id,
                        expectedStatus = TaskStatus.FAILED.name,
                        toStatus = TaskStatus.QUEUED.name,
                        summary = "Scheduled retry via WorkManager (${updated.retryCount}/${updated.maxRetries}).",
                        lastError = updated.lastError,
                        origin = updated.executionOrigin,
                        now = System.currentTimeMillis()
                    )
                    if (requeued > 0) Result.retry() else Result.failure()
                } else {
                    // Reflect exhausted/non-retryable failure honestly in WorkManager state
                    Result.failure()
                }
            }
            else -> Result.success()
        }
    }
}

/**
 * Idempotent WorkManager worker that recovers interrupted IN_PROGRESS tasks
 * and re-enqueues eligible QUEUED tasks without duplicating work.
 */
class RecoveryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? SardenaApplication ?: return Result.failure()
        val company = app.database.companyDao().getPrimaryCompany() ?: return Result.success()
        if (company.isPaused) return Result.success()

        app.orchestrator.recoverInterruptedWork()
        val runnable = app.database.taskDao().getRunnableTasks()
        runnable.filter { it.companyId == company.id && it.status == TaskStatus.QUEUED.name }.forEach { task ->
            app.workScheduler.enqueueTask(task.id)
        }
        app.database.m10Dao().getAllWorkflows()
            .filter { it.companyId == company.id && it.status == com.example.data.db.WorkflowStatus.READY.name }
            .forEach { wf -> app.workScheduler.enqueueWorkflow(wf.id) }
        return Result.success()
    }
}

/**
 * Idempotent WorkManager worker executing a single M10 workflow safely under
 * Emergency Stop, retries, and app restarts.
 */
class WorkflowExecutionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_WORKFLOW_ID = "workflow_id"
    }

    override suspend fun doWork(): Result {
        val workflowId = inputData.getString(KEY_WORKFLOW_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val app = applicationContext as? SardenaApplication ?: return Result.failure()
        val company = app.database.companyDao().getPrimaryCompany() ?: return Result.success()
        if (company.isPaused) return Result.success()

        return try {
            val outcome = app.orchestrator.workflowEngine.executeWorkflow(workflowId)
            when (outcome.finalStatus) {
                com.example.data.db.WorkflowStatus.FAILED -> Result.failure()
                else -> Result.success()
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            Result.retry()
        }
    }
}

/**
 * Periodic automation worker respecting Owner pause / Emergency Stop and
 * Android background execution limits.
 */
class AutomationWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    companion object {
        const val KEY_AUTOMATION_ID = "automation_id"
    }

    override suspend fun doWork(): Result {
        val autoId = inputData.getString(KEY_AUTOMATION_ID)?.takeIf { it.isNotBlank() }
            ?: return Result.failure()
        val app = applicationContext as? SardenaApplication ?: return Result.failure()
        val company = app.database.companyDao().getPrimaryCompany() ?: return Result.success()
        if (company.isPaused) return Result.success()

        val auto = app.database.governanceDao().getAutomations().firstOrNull { it.id == autoId }
            ?: return Result.success()
        if (auto.companyId != company.id || !auto.isEnabled) return Result.success()

        val now = System.currentTimeMillis()
        val governance = app.database.governanceDao()
        val tasks = app.database.taskDao().getAll().filter { it.companyId == company.id }
        val projects = app.database.projectDao().getAll().filter { it.companyId == company.id }
        val approvals = governance.getAllApprovals().filter { it.companyId == company.id }
        val notifications = mutableListOf<com.example.data.db.AppNotificationEntity>()
        val dayBucket = now / 86_400_000L
        val weekBucket = now / 604_800_000L
        val intervalBucket = now / (auto.intervalMinutes.coerceAtLeast(15).toLong() * 60_000L)
        val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)

        fun addNotification(key: String, category: String, title: String, body: String, relatedId: String? = null) {
            val notificationId = UUID.nameUUIDFromBytes(
                ("sardena:" + company.id + ":" + auto.id + ":" + key).toByteArray()
            ).toString()
            notifications += com.example.data.db.AppNotificationEntity(
                id = notificationId, companyId = company.id, category = category,
                title = title, body = body, relatedId = relatedId, timestamp = now
            )
        }

        val summary = when (auto.automationType.uppercase()) {
            "DAILY_BRIEFING" -> {
                val inactive = setOf(TaskStatus.COMPLETED.name, TaskStatus.CANCELLED.name)
                val openTasks = tasks.count { it.status !in inactive }
                val overdueTasks = tasks.count { it.dueAt != null && it.dueAt < now && it.status !in inactive }
                val activeProjects = projects.count { it.status !in setOf("COMPLETED", "CANCELLED") }
                val pendingApprovals = approvals.count { it.status == "PENDING" }
                addNotification("daily:" + dayBucket, "AUTOMATION_BRIEFING", "Executive Daily Briefing",
                    "Persisted operations snapshot: " + openTasks + " open tasks (" + overdueTasks +
                        " overdue), " + activeProjects + " active projects, and " + pendingApprovals +
                        " pending Owner approvals. Snapshot time: " + dateFormat.format(java.util.Date(now)) + ".")
                "Created daily briefing notification."
            }
            "DEADLINE_CHECK" -> {
                val inactive = setOf(TaskStatus.COMPLETED.name, TaskStatus.CANCELLED.name)
                val dueSoon = tasks.filter { it.dueAt != null && it.dueAt in now..(now + 86_400_000L) && it.status !in inactive }
                val overdue = tasks.filter { it.dueAt != null && it.dueAt < now && it.status !in inactive }
                val projectDeadlines = projects.filter { it.deadlineAt != null && it.deadlineAt in now..(now + 86_400_000L) && it.status !in setOf("COMPLETED", "CANCELLED") }
                dueSoon.forEach { task ->
                    addNotification("deadline:task:" + task.id + ":" + dayBucket, "DEADLINE", "Task due within 24 hours",
                        "\"" + task.title + "\" is due " + dateFormat.format(java.util.Date(task.dueAt!!)) + ". Current status: " + task.status + ".", task.id)
                }
                overdue.forEach { task ->
                    addNotification("overdue:task:" + task.id + ":" + dayBucket, "DEADLINE_OVERDUE", "Task is overdue",
                        "\"" + task.title + "\" passed its due date and remains " + task.status + ".", task.id)
                }
                projectDeadlines.forEach { project ->
                    addNotification("deadline:project:" + project.id + ":" + dayBucket, "PROJECT_DEADLINE", "Project deadline approaching",
                        "\"" + project.title + "\" has a deadline within 24 hours.", project.id)
                }
                "Checked " + tasks.size + " company tasks and " + projects.size + " projects; " +
                    dueSoon.size + " tasks due soon, " + overdue.size + " overdue, " +
                    projectDeadlines.size + " project deadlines approaching."
            }
            "APPROVAL_REMINDER" -> {
                val pending = approvals.filter { it.status == "PENDING" }
                pending.forEach { approval ->
                    addNotification("approval:" + approval.id + ":" + intervalBucket, "APPROVAL_REMINDER",
                        "Owner approval pending",
                        "\"" + approval.title + "\" is awaiting Owner review (requested " +
                            dateFormat.format(java.util.Date(approval.requestedAt)) + ").", approval.id)
                }
                "Checked " + approvals.size + " company approvals; " + pending.size + " are pending."
            }
            "RECURRING_REPORT" -> {
                val budgets = governance.getAllBudgets().filter { it.companyId == company.id }
                val allocated = budgets.sumOf { it.allocatedAmount }
                val spent = budgets.sumOf { it.spentAmount }
                val remaining = allocated - spent
                val money = java.text.DecimalFormat("#,##0.00")
                addNotification("budget:" + weekBucket, "BUDGET_REPORT", "Weekly Budget & Variance Report",
                    "Persisted budget snapshot (" + budgets.size + " records): allocated " +
                        money.format(allocated) + ", recorded spend " + money.format(spent) +
                        ", remaining " + money.format(remaining) +
                        ". Snapshot only; this is not a forecast and missing expenses are not inferred.")
                "Created weekly budget snapshot notification."
            }
            else -> {
                governance.insertAuditLog(
                    AuditLogEntity(
                        id = UUID.randomUUID().toString(), companyId = company.id, actorId = "SYSTEM",
                        actorName = "WorkManager Scheduler", action = "AUTOMATION_UNSUPPORTED",
                        targetType = "AUTOMATION", targetId = auto.id,
                        details = "Automation type '" + auto.automationType + "' is not implemented; no business action was claimed.",
                        severity = "WARNING", timestamp = now
                    )
                )
                return Result.success()
            }
        }

        notifications.forEach { governance.insertNotificationIfAbsent(it) }
        app.orchestrator.recoverInterruptedWork()
        tasks.asSequence().filter { it.status == TaskStatus.QUEUED.name }
            .take(company.maxConcurrency.coerceAtLeast(1))
            .forEach { app.workScheduler.enqueueTask(it.id) }

        governance.upsertAutomation(
            auto.copy(lastRunAt = now, nextRunAt = now + auto.intervalMinutes.coerceAtLeast(15) * 60_000L)
        )
        governance.insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(), companyId = company.id, actorId = "SYSTEM",
                actorName = "WorkManager Automation", action = "AUTOMATION_EXECUTED",
                targetType = "AUTOMATION", targetId = auto.id,
                details = summary + " Notifications written: " + notifications.size + ".",
                severity = "INFO", timestamp = now
            )
        )
        return Result.success()
    }
}
