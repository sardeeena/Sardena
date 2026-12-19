package com.example

import android.app.Application
import com.example.data.backup.BackupManager
import com.example.data.db.SardenaDatabase
import com.example.data.files.DeliverableFileManager
import com.example.data.prefs.SecurityPreferences
import com.example.engine.godot.GodotBridgeContract
import com.example.engine.godot.UnavailableGodotBridge
import com.example.engine.orchestrator.OrchestrationEngine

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
    lateinit var orchestrator: OrchestrationEngine
        private set

    override fun onCreate() {
        super.onCreate()
        database = SardenaDatabase.getInstance(this)
        securityPrefs = SecurityPreferences(this)
        fileManager = DeliverableFileManager(this)
        backupManager = BackupManager(database)
        godotBridge = UnavailableGodotBridge()
        orchestrator = OrchestrationEngine(
            db = database,
            prefs = securityPrefs,
            files = fileManager,
            godotBridge = godotBridge
        )
    }
}
