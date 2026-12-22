package com.example.godot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.core.content.ContextCompat
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotActivity
import org.godotengine.godot.plugin.GodotPlugin

/**
 * Dedicated immersive HQ host. Isolated in its own Android process to respect Godot's
 * one-engine-instance-per-process rule. Receives read-only snapshot/event broadcasts.
 */
class GodotHQActivity : GodotActivity() {
    companion object {
        const val EXTRA_INITIAL_SNAPSHOT = "com.example.godot.INITIAL_SNAPSHOT"
        const val ACTION_SYNC_SNAPSHOT = "com.example.godot.SYNC_SNAPSHOT"
        const val ACTION_SYNC_EVENT = "com.example.godot.SYNC_EVENT"
        const val ACTION_CAMERA_COMMAND = "com.example.godot.CAMERA_COMMAND"
        const val ACTION_GODOT_READY = "com.example.godot.RUNTIME_READY"
        const val ACTION_GODOT_INTENT = "com.example.godot.GODOT_INTENT"
        const val EXTRA_SYNC_PAYLOAD = "com.example.godot.SYNC_PAYLOAD"
    }

    private var godotPlugin: SardenaGodotPlugin? = null
    private var receiverRegistered = false
    @Volatile private var godotRuntimeReady = false

    fun isGodotRuntimeReady(): Boolean = godotRuntimeReady

    private val officeSyncReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val payload = intent?.getStringExtra(EXTRA_SYNC_PAYLOAD).orEmpty()
            when (intent?.action) {
                ACTION_GODOT_READY -> godotRuntimeReady = true
                ACTION_SYNC_SNAPSHOT -> if (payload.isNotBlank()) godotPlugin?.dispatchFullSyncJson(payload)
                ACTION_SYNC_EVENT -> if (payload.isNotBlank()) godotPlugin?.dispatchEventJson(payload)
                ACTION_CAMERA_COMMAND -> {
                    val command = intent.getStringExtra("com.example.godot.CAMERA_ACTION").orEmpty()
                    val target = intent.getStringExtra("com.example.godot.CAMERA_TARGET").orEmpty()
                    godotPlugin?.dispatchCameraCommand(command, target)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Register before GodotActivity.onCreate(): the superclass starts engine setup,
        // and Godot may report its main loop ready before super.onCreate() returns.
        // Registering afterwards can lose the one-shot readiness broadcast and make
        // the host appear permanently unready even though Godot started successfully.
        val filter = IntentFilter().apply {
            addAction(ACTION_SYNC_SNAPSHOT)
            addAction(ACTION_SYNC_EVENT)
            addAction(ACTION_CAMERA_COMMAND)
            addAction(ACTION_GODOT_READY)
        }
        ContextCompat.registerReceiver(this, officeSyncReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true

        super.onCreate(savedInstanceState)
        godotRuntimeReady = godotRuntimeReady || godotPlugin?.isEngineReady() == true
    }

    override fun getHostPlugins(engine: Godot): Set<GodotPlugin> {
        val snapshot = intent.getStringExtra(EXTRA_INITIAL_SNAPSHOT).orEmpty().ifBlank { "{}" }
        val plugin = SardenaGodotPlugin(engine, snapshot)
        godotPlugin = plugin
        return setOf(plugin)
    }

    override fun onResume() {
        super.onResume()
        godotPlugin?.setLifecycleActive(true)
    }

    override fun onPause() {
        godotPlugin?.setLifecycleActive(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(EXTRA_INITIAL_SNAPSHOT)?.takeIf { it.isNotBlank() }?.let {
            godotPlugin?.dispatchFullSyncJson(it)
        }
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            unregisterReceiver(officeSyncReceiver)
            receiverRegistered = false
        }
        godotPlugin = null
        super.onDestroy()
    }
}
