package com.example.engine.work

import android.content.Context
import androidx.work.*
import com.example.data.db.AutomationEntity
import java.util.concurrent.TimeUnit

/**
 * Abstraction for scheduling persistent background work via AndroidX WorkManager.
 *
 * Uses deterministic unique work names and ExistingWorkPolicy.KEEP so competing
 * triggers (app startup, UI actions, dependency unlocks, recovery worker) cannot
 * enqueue duplicate executions for the same task.
 *
 * Android OS Limitations (honest contract):
 * - WorkManager does NOT guarantee 24/7 continuous execution.
 * - Doze mode, App Standby Buckets, battery optimization, and OEM killers can
 *   defer periodic/one-time jobs.
 * - PeriodicWorkRequest enforces a minimum 15-minute OS interval.
 */
interface WorkScheduler {
    fun enqueueTask(taskId: String, delaySeconds: Long = 0L, requireNetwork: Boolean = false)
    fun enqueueWorkflow(workflowId: String, delaySeconds: Long = 0L) = Unit
    fun enqueueRecovery()
    fun scheduleAutomation(automation: AutomationEntity)
    fun cancelAutomation(automationId: String)
    fun cancelTask(taskId: String)
    fun cancelWorkflow(workflowId: String) = Unit
    fun cancelAllTaskWork()
}

class SardenaWorkScheduler(private val context: Context) : WorkScheduler {

    companion object {
        const val TAG_TASK_WORK = "sardena_task_work"
        const val TAG_WORKFLOW_WORK = "sardena_workflow_work"
        const val TAG_AUTOMATION_WORK = "sardena_automation_work"
        const val TAG_RECOVERY_WORK = "sardena_recovery_work"
        const val UNIQUE_RECOVERY = "sardena_recovery_startup"

        fun uniqueTaskName(taskId: String): String = "sardena_task_$taskId"
        fun uniqueWorkflowName(workflowId: String): String = "sardena_workflow_$workflowId"
        fun uniqueAutomationName(automationId: String): String = "sardena_automation_$automationId"
    }

    private fun workManager(): WorkManager? = runCatching { WorkManager.getInstance(context) }.getOrNull()

    override fun enqueueTask(taskId: String, delaySeconds: Long, requireNetwork: Boolean) {
        val wm = workManager() ?: return
        val constraints = Constraints.Builder().apply {
            if (requireNetwork) setRequiredNetworkType(NetworkType.CONNECTED)
            setRequiresBatteryNotLow(false)
        }.build()

        val data = workDataOf(TaskExecutionWorker.KEY_TASK_ID to taskId)
        val req = OneTimeWorkRequestBuilder<TaskExecutionWorker>()
            .setInputData(data)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_TASK_WORK)
            .addTag(uniqueTaskName(taskId))
            .apply {
                if (delaySeconds > 0L) setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            }
            .build()

        // KEEP ensures duplicate concurrent enqueue requests never spawn duplicate workers
        wm.enqueueUniqueWork(uniqueTaskName(taskId), ExistingWorkPolicy.KEEP, req)
    }

    override fun enqueueWorkflow(workflowId: String, delaySeconds: Long) {
        val wm = workManager() ?: return
        val data = workDataOf(WorkflowExecutionWorker.KEY_WORKFLOW_ID to workflowId)
        val req = OneTimeWorkRequestBuilder<WorkflowExecutionWorker>()
            .setInputData(data)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .addTag(TAG_WORKFLOW_WORK)
            .addTag(uniqueWorkflowName(workflowId))
            .apply {
                if (delaySeconds > 0L) setInitialDelay(delaySeconds, TimeUnit.SECONDS)
            }
            .build()
        wm.enqueueUniqueWork(uniqueWorkflowName(workflowId), ExistingWorkPolicy.KEEP, req)
    }

    override fun enqueueRecovery() {
        val wm = workManager() ?: return
        val req = OneTimeWorkRequestBuilder<RecoveryWorker>()
            .addTag(TAG_RECOVERY_WORK)
            .build()
        wm.enqueueUniqueWork(UNIQUE_RECOVERY, ExistingWorkPolicy.KEEP, req)
    }

    override fun scheduleAutomation(automation: AutomationEntity) {
        val wm = workManager() ?: return
        if (!automation.isEnabled) {
            cancelAutomation(automation.id)
            return
        }
        val intervalMin = automation.intervalMinutes.toLong().coerceAtLeast(15L)
        val data = workDataOf(AutomationWorker.KEY_AUTOMATION_ID to automation.id)
        val req = PeriodicWorkRequestBuilder<AutomationWorker>(intervalMin, TimeUnit.MINUTES)
            .setInputData(data)
            .addTag(TAG_AUTOMATION_WORK)
            .build()
        wm.enqueueUniquePeriodicWork(
            uniqueAutomationName(automation.id),
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
    }

    override fun cancelAutomation(automationId: String) {
        workManager()?.cancelUniqueWork(uniqueAutomationName(automationId))
    }

    override fun cancelTask(taskId: String) {
        workManager()?.cancelUniqueWork(uniqueTaskName(taskId))
    }

    override fun cancelWorkflow(workflowId: String) {
        workManager()?.cancelUniqueWork(uniqueWorkflowName(workflowId))
    }

    override fun cancelAllTaskWork() {
        val wm = workManager() ?: return
        wm.cancelAllWorkByTag(TAG_TASK_WORK)
        wm.cancelAllWorkByTag(TAG_WORKFLOW_WORK)
        wm.cancelAllWorkByTag(TAG_AUTOMATION_WORK)
    }
}

class NoOpWorkScheduler : WorkScheduler {
    val enqueuedTasks = mutableListOf<String>()
    val enqueuedWorkflows = mutableListOf<String>()
    var recoveryEnqueuedCount = 0
    var cancelledAllCount = 0

    override fun enqueueTask(taskId: String, delaySeconds: Long, requireNetwork: Boolean) {
        enqueuedTasks.add(taskId)
    }

    override fun enqueueWorkflow(workflowId: String, delaySeconds: Long) {
        enqueuedWorkflows.add(workflowId)
    }

    override fun enqueueRecovery() {
        recoveryEnqueuedCount++
    }

    override fun scheduleAutomation(automation: AutomationEntity) = Unit
    override fun cancelAutomation(automationId: String) = Unit
    override fun cancelTask(taskId: String) {
        enqueuedTasks.remove(taskId)
    }

    override fun cancelWorkflow(workflowId: String) {
        enqueuedWorkflows.remove(workflowId)
    }

    override fun cancelAllTaskWork() {
        cancelledAllCount++
        enqueuedTasks.clear()
        enqueuedWorkflows.clear()
    }
}
