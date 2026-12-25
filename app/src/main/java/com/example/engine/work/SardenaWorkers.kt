package com.example.engine.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.SardenaApplication
import com.example.data.db.AuditLogEntity
import com.example.data.db.TaskStatus
import kotlinx.coroutines.CancellationException
import java.util.UUID

/**
 * Idempotent WorkManager worker for executing a single queued task.
 * Safe under retries, app restarts, and competing triggers because the underlying
 * OrchestrationEngine uses atomic Room claims (WHERE status = 'QUEUED').
 */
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
            val now = System.currentTimeMillis()
            val stuck = app.database.taskDao().getById(taskId)
            val errMsg = t.message ?: t::class.java.simpleName
            if (stuck != null && stuck.status == TaskStatus.IN_PROGRESS.name) {
                app.database.taskDao().recordFailureFromInProgress(
                    id = stuck.id,
                    summary = "Worker error: $errMsg",
                    lastError = errMsg,
                    nextRetryAt = null,
                    updatedAt = now
                )
            }
            kotlin.Result.failure(t)
        }
        if (outcome.isSuccess) {
            return Result.success()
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
        app.database.governanceDao().upsertAutomation(
            auto.copy(
                lastRunAt = now,
                nextRunAt = now + auto.intervalMinutes.coerceAtLeast(15) * 60_000L
            )
        )
        // Run safe recovery / runnable check on each periodic tick
        app.orchestrator.recoverInterruptedWork()
        app.database.taskDao().getRunnableTasks()
            .filter { it.companyId == company.id && it.status == TaskStatus.QUEUED.name }
            .take(company.maxConcurrency.coerceAtLeast(1))
            .forEach { app.workScheduler.enqueueTask(it.id) }

        app.database.governanceDao().insertAuditLog(
            AuditLogEntity(
                id = UUID.randomUUID().toString(),
                companyId = company.id,
                actorId = "SYSTEM",
                actorName = "WorkManager Scheduler",
                action = "AUTOMATION_TICK",
                targetType = "AUTOMATION",
                targetId = auto.id,
                details = "Periodic automation \"${auto.name}\" ran safely (OS-permitted window).",
                severity = "INFO",
                timestamp = now
            )
        )
        return Result.success()
    }
}
