package com.example

import android.app.Application
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.app.PendingIntent
import android.os.Build
import android.os.Process
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.data.backup.BackupManager
import com.example.data.db.SardenaDatabase
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.GodotBridgeSyncManager
import com.example.engine.godot.ReflectiveGodotBridge
import com.example.engine.orchestrator.DynamicConcurrencyController
import com.example.engine.orchestrator.OrchestrationEngine
import com.example.engine.work.SardenaWorkScheduler
import com.example.engine.work.WorkScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SardenaApplication : Application() {
    lateinit var database: SardenaDatabase
        private set
    lateinit var securityPrefs: SecurityPreferences
        private set
    lateinit var fileManager: DeliverableFileManager
        private set
    lateinit var backupManager: BackupManager
        private set
    lateinit var godotBridge: GodotBridgeContract
        private set
    lateinit var godotSyncManager: GodotBridgeSyncManager
        private set
    lateinit var workScheduler: WorkScheduler
        private set
    lateinit var concurrencyController: DynamicConcurrencyController
        private set
    lateinit var orchestrator: OrchestrationEngine
        private set

    fun showConversationNotification(title: String, body: String, conversationId: String) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val openConversation = Intent(this, MainActivity::class.java).apply {
                putExtra(MainActivity.EXTRA_CONVERSATION_ID, conversationId)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            }
            val pendingIntent = PendingIntent.getActivity(
                this, conversationId.hashCode(), openConversation,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(this, MESSAGE_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentTitle(title.take(80))
                .setContentText(body.take(180))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body.take(500)))
                .setAutoCancel(true)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(pendingIntent)
                .build()
            NotificationManagerCompat.from(this).notify(conversationId.hashCode(), notification)
        }
    }

    companion object {
        const val MESSAGE_CHANNEL_ID = "sardena_messages_v1"
    }

    override fun onCreate() {
        super.onCreate()
        // Godot runs in :godot to isolate its native engine. Do not initialize Room,
        // WorkManager, the orchestration engine or startup recovery a second time there.
        val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Application.getProcessName()
        } else {
            (getSystemService(ACTIVITY_SERVICE) as? ActivityManager)
                ?.runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }
                ?.processName ?: packageName
        }
        if (processName.endsWith(":godot")) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                MESSAGE_CHANNEL_ID,
                "Sardena messages",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Replies and updates from your AI workforce" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        database = SardenaDatabase.getInstance(this)
        securityPrefs = SecurityPreferences(this)
        fileManager = DeliverableFileManager(this, database)
        backupManager = BackupManager(database, fileManager)
        godotBridge = ReflectiveGodotBridge(this)
        godotSyncManager = GodotBridgeSyncManager(godotBridge)
        workScheduler = SardenaWorkScheduler(this)
        concurrencyController = DynamicConcurrencyController(context = this, initialConfiguredMax = 2)
        orchestrator = OrchestrationEngine(
            db = database,
            prefs = securityPrefs,
            files = fileManager,
            godotBridge = godotBridge,
            godotSyncManager = godotSyncManager,
            concurrencyController = concurrencyController,
            workScheduler = workScheduler
        )
        // Startup recovery & background sync coordinated safely via atomic DB claims + WorkManager unique work
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                // Reconcile files orphaned by process death before normal recovery/sync.
                runCatching { fileManager.cleanupOrphanedFiles() }
                orchestrator.syncConfiguredConcurrency()
                orchestrator.recoverInterruptedWork()
                database.companyDao().getPrimaryCompany()?.let { company ->
                    orchestrator.approvalPolicyEngine.ensureDefaultPolicies(company.id)
                    orchestrator.workflowTemplates.ensureDefaultTemplates(company.id)
                }
                workScheduler.enqueueRecovery()
                database.governanceDao().getAutomations().forEach { auto ->
                    if (auto.isEnabled) workScheduler.scheduleAutomation(auto)
                }
            }
        }
    }
}
