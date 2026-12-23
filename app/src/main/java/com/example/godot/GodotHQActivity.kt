package com.example.godot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import org.godotengine.godot.Godot
import org.godotengine.godot.GodotActivity
import org.godotengine.godot.plugin.GodotPlugin

/**
 * Explicit runtime readiness states for the isolated Godot HQ host process.
 */
enum class GodotRuntimeState {
    INITIALIZING,
    PLUGIN_ATTACHED,
    MAIN_LOOP_READY,
    TIMED_OUT,
    DESTROYED
}

/**
 * Dedicated immersive HQ host. Isolated in its own Android process to respect Godot's
 * one-engine-instance-per-process rule. Receives read-only snapshot/event broadcasts
 * and exposes a queryable readiness handshake so late listeners or recreated hosts
 * cannot deadlock on a missed one-shot broadcast.
 */
class GodotHQActivity : GodotActivity() {
    companion object {
        private const val TAG = "GodotHQActivity"
        const val EXTRA_INITIAL_SNAPSHOT = "com.example.godot.INITIAL_SNAPSHOT"
        const val ACTION_SYNC_SNAPSHOT = "com.example.godot.SYNC_SNAPSHOT"
        const val ACTION_SYNC_EVENT = "com.example.godot.SYNC_EVENT"
        const val ACTION_CAMERA_COMMAND = "com.example.godot.CAMERA_COMMAND"
        const val ACTION_GODOT_READY = "com.example.godot.RUNTIME_READY"
        const val ACTION_QUERY_READY = "com.example.godot.QUERY_READY"
        const val ACTION_GODOT_INTENT = "com.example.godot.GODOT_INTENT"
        const val EXTRA_SYNC_PAYLOAD = "com.example.godot.SYNC_PAYLOAD"
        const val EXTRA_RUNTIME_STATE = "com.example.godot.RUNTIME_STATE"
        const val EXTRA_DIAGNOSTIC_DETAIL = "com.example.godot.DIAGNOSTIC_DETAIL"
        const val STARTUP_TIMEOUT_MS = 180_000L
    }

    private var godotPlugin: SardenaGodotPlugin? = null
    private var receiverRegistered = false
    @Volatile private var runtimeState: GodotRuntimeState = GodotRuntimeState.INITIALIZING
    @Volatile private var godotRuntimeReady = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val timeoutWatchdog = Runnable {
        if (!godotRuntimeReady && runtimeState != GodotRuntimeState.DESTROYED) {
            runtimeState = GodotRuntimeState.TIMED_OUT
            Log.e(TAG, "Godot main loop did not report ready within ${STARTUP_TIMEOUT_MS}ms (pluginAttached=${godotPlugin != null}).")
        }
    }

    fun isGodotRuntimeReady(): Boolean = godotRuntimeReady
    fun currentRuntimeState(): GodotRuntimeState = runtimeState

    private fun broadcastReadyState(reason: String) {
        sendBroadcast(
            Intent(ACTION_GODOT_READY)
                .setPackage(packageName)
                .putExtra(EXTRA_RUNTIME_STATE, runtimeState.name)
                .putExtra(EXTRA_DIAGNOSTIC_DETAIL, reason)
        )
    }

    private val officeSyncReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val payload = intent?.getStringExtra(EXTRA_SYNC_PAYLOAD).orEmpty()
            when (intent?.action) {
                ACTION_GODOT_READY -> {
                    if (intent.getStringExtra(EXTRA_RUNTIME_STATE) == null ||
                        intent.getStringExtra(EXTRA_RUNTIME_STATE) == GodotRuntimeState.MAIN_LOOP_READY.name
                    ) {
                        godotRuntimeReady = true
                        runtimeState = GodotRuntimeState.MAIN_LOOP_READY
                        mainHandler.removeCallbacks(timeoutWatchdog)
                        Log.i(TAG, "Godot HQ runtime reached MAIN_LOOP_READY.")
                    }
                }
                ACTION_QUERY_READY -> {
                    if (godotRuntimeReady || godotPlugin?.isEngineReady() == true) {
                        godotRuntimeReady = true
                        runtimeState = GodotRuntimeState.MAIN_LOOP_READY
                        broadcastReadyState("queried_ready")
                    } else {
                        Log.d(TAG, "Readiness queried while state=$runtimeState.")
                    }
                }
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
        // Register receiver before super.onCreate so an early main-loop-ready broadcast
        // emitted during Godot initialization cannot be lost.
        runtimeState = GodotRuntimeState.INITIALIZING
        val filter = IntentFilter().apply {
            addAction(ACTION_SYNC_SNAPSHOT)
            addAction(ACTION_SYNC_EVENT)
            addAction(ACTION_CAMERA_COMMAND)
            addAction(ACTION_GODOT_READY)
            addAction(ACTION_QUERY_READY)
        }
        ContextCompat.registerReceiver(this, officeSyncReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverRegistered = true
        super.onCreate(savedInstanceState)
        if (godotPlugin?.isEngineReady() == true) {
            godotRuntimeReady = true
            runtimeState = GodotRuntimeState.MAIN_LOOP_READY
            broadcastReadyState("post_onCreate_already_ready")
        } else {
            mainHandler.postDelayed(timeoutWatchdog, STARTUP_TIMEOUT_MS)
        }
        Log.i(TAG, "GodotHQActivity created (recreated=${savedInstanceState != null}, state=$runtimeState).")
    }

    override fun getHostPlugins(engine: Godot): Set<GodotPlugin> {
        val snapshot = intent?.getStringExtra(EXTRA_INITIAL_SNAPSHOT).orEmpty().ifBlank { "{}" }
        val plugin = SardenaGodotPlugin(engine, snapshot)
        godotPlugin = plugin
        if (!godotRuntimeReady) runtimeState = GodotRuntimeState.PLUGIN_ATTACHED
        Log.i(TAG, "SardenaGodotPlugin attached to Godot engine.")
        return setOf(plugin)
    }

    override fun onResume() {
        super.onResume()
        godotPlugin?.setLifecycleActive(true)
        if (godotPlugin?.isEngineReady() == true && !godotRuntimeReady) {
            godotRuntimeReady = true
            runtimeState = GodotRuntimeState.MAIN_LOOP_READY
            broadcastReadyState("resumed_ready")
        }
    }

    override fun onPause() {
        godotPlugin?.setLifecycleActive(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_INITIAL_SNAPSHOT)?.takeIf { it.isNotBlank() }?.let {
            godotPlugin?.dispatchFullSyncJson(it)
        }
    }

    override fun onDestroy() {
        runtimeState = GodotRuntimeState.DESTROYED
        godotRuntimeReady = false
        mainHandler.removeCallbacks(timeoutWatchdog)
        if (receiverRegistered) {
            unregisterReceiver(officeSyncReceiver)
            receiverRegistered = false
        }
        godotPlugin = null
        Log.i(TAG, "GodotHQActivity destroyed cleanly.")
        super.onDestroy()
    }
}
