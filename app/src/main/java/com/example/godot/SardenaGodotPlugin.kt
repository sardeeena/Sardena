package com.example.godot

import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot
import org.json.JSONObject

/**
 * Read-only, bounded bridge for the immersive HQ. The Android Room/domain layer remains
 * authoritative; Godot can request/resync snapshots and render events but cannot mutate data.
 */
class SardenaGodotPlugin(
    godot: Godot,
    private val initialSnapshot: String
) : GodotPlugin(godot) {

    companion object {
        val ALLOWED_INTENT_ACTIONS: Set<String> = setOf(
            "SELECT_EMPLOYEE",
            "SELECT_DEPARTMENT",
            "SELECT_MEETING",
            "SELECT_WORKFLOW",
            "CAMERA_CHANGED",
            "RENDER_ERROR"
        )
    }

    @Volatile private var engineReady = false
    @Volatile private var latestSnapshot: String = initialSnapshot
    private var pendingSnapshot: String? = null
    private val pendingEvents = ArrayDeque<String>()

    override fun getPluginName(): String = "SardenaGodotPlugin"

    fun isEngineReady(): Boolean = engineReady

    override fun getPluginSignals(): Set<SignalInfo> = setOf(
        SignalInfo("sardena_full_sync", String::class.java),
        SignalInfo("sardena_event", String::class.java),
        SignalInfo("sardena_render_mode", String::class.java),
        SignalInfo("sardena_camera_command", String::class.java, String::class.java),
        SignalInfo("sardena_lifecycle", java.lang.Boolean::class.java)
    )

    override fun onGodotMainLoopStarted() {
        val snapshot: String
        val queuedEvents: List<String>
        synchronized(pendingEvents) {
            engineReady = true
            snapshot = pendingSnapshot ?: initialSnapshot
            pendingSnapshot = null
            queuedEvents = pendingEvents.toList()
            pendingEvents.clear()
        }
        emitSignal("sardena_full_sync", snapshot)
        queuedEvents.forEach { emitSignal("sardena_event", it) }
        getActivity()?.let { activity ->
            activity.sendBroadcast(
                android.content.Intent(GodotHQActivity.ACTION_GODOT_READY)
                    .setPackage(activity.packageName)
                    .putExtra(GodotHQActivity.EXTRA_RUNTIME_STATE, GodotRuntimeState.MAIN_LOOP_READY.name)
                    .putExtra(GodotHQActivity.EXTRA_DIAGNOSTIC_DETAIL, "onGodotMainLoopStarted")
            )
        }
    }

    @UsedByGodot
    fun onGodotIntent(payload: String) {
        val action = runCatching { JSONObject(payload).optString("action").uppercase() }.getOrDefault("")
        when (action) {
            "REQUEST_RESYNC" -> dispatchFullSyncJson(latestSnapshot)
            in ALLOWED_INTENT_ACTIONS -> {
                getActivity()?.let { activity ->
                    activity.sendBroadcast(
                        android.content.Intent(GodotHQActivity.ACTION_GODOT_INTENT)
                            .setPackage(activity.packageName)
                            .putExtra(GodotHQActivity.EXTRA_SYNC_PAYLOAD, payload)
                    )
                }
            }
        }
    }

    fun dispatchFullSyncJson(snapshotJson: String) {
        val readyNow: Boolean
        synchronized(pendingEvents) {
            latestSnapshot = snapshotJson
            readyNow = engineReady
            if (!readyNow) pendingSnapshot = snapshotJson
        }
        if (readyNow) emitSignal("sardena_full_sync", snapshotJson)
    }

    fun dispatchCameraCommand(command: String, targetId: String = "") {
        val allowed = setOf("RESET", "FOCUS_ZONE", "FOLLOW_EMPLOYEE")
        val normalized = command.trim().uppercase()
        if (normalized !in allowed) return
        if (engineReady) emitSignal("sardena_camera_command", normalized, targetId.take(128))
    }

    fun dispatchEventJson(eventJson: String) {
        val readyNow: Boolean
        synchronized(pendingEvents) {
            readyNow = engineReady
            if (!readyNow) {
                if (pendingEvents.size >= 128) pendingEvents.removeFirst()
                pendingEvents.addLast(eventJson)
            }
        }
        if (readyNow) emitSignal("sardena_event", eventJson)
    }

    @UsedByGodot
    fun setRenderMode(mode: String) {
        if (engineReady) emitSignal("sardena_render_mode", mode)
    }

    @UsedByGodot
    fun focusZone(zoneId: String) {
        if (engineReady) emitSignal("sardena_camera_command", "FOCUS_ZONE", zoneId)
    }

    @UsedByGodot
    fun followEmployee(employeeId: String) {
        if (engineReady) emitSignal("sardena_camera_command", "FOLLOW_EMPLOYEE", employeeId)
    }

    @UsedByGodot
    fun setLifecycleActive(isActive: Boolean) {
        if (engineReady) emitSignal("sardena_lifecycle", isActive)
    }

    @UsedByGodot
    fun resetCamera() {
        if (engineReady) emitSignal("sardena_camera_command", "RESET", "")
    }
}
