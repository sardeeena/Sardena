package com.example

import android.app.Application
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

    override fun onCreate() {
        super.onCreate()
        database = SardenaDatabase.getInstance(this)
        securityPrefs = SecurityPreferences(this)
        fileManager = DeliverableFileManager(this)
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
                orchestrator.syncConfiguredConcurrency()
                orchestrator.recoverInterruptedWork()
                workScheduler.enqueueRecovery()
                database.governanceDao().getAutomations().forEach { auto ->
                    if (auto.isEnabled) workScheduler.scheduleAutomation(auto)
                }
            }
        }
    }
}
