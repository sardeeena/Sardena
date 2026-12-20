package com.example.godot

import org.godotengine.godot.Godot
import org.godotengine.godot.plugin.GodotPlugin
import org.godotengine.godot.plugin.SignalInfo
import org.godotengine.godot.plugin.UsedByGodot
import org.json.JSONObject

/**
 * Narrow read-only bridge for the immersive HQ screen.
 * Room remains authoritative; the activity receives a serialized snapshot and Godot
 * can request that same snapshot again. No domain mutations are exposed to GDScript.
 */
class SardenaGodotPlugin(
    godot: Godot,
    private val initialSnapshot: String
) : GodotPlugin(godot) {

    override fun getPluginName(): String = "SardenaGodotPlugin"

    override fun getPluginSignals(): Set<SignalInfo> = setOf(
        SignalInfo("sardena_full_sync", String::class.java),
        SignalInfo("sardena_event", String::class.java),
        SignalInfo("sardena_render_mode", String::class.java),
        SignalInfo("sardena_camera_command", String::class.java, String::class.java),
        SignalInfo("sardena_lifecycle", java.lang.Boolean::class.java)
    )

    @UsedByGodot
    fun onGodotIntent(payload: String) {
        val action = runCatching { JSONObject(payload).optString("action").uppercase() }.getOrDefault("")
        when (action) {
            "REQUEST_RESYNC" -> emitSignal("sardena_full_sync", initialSnapshot)
            // Selection intents are deliberately not granted write permissions. The native
            // fallback remains available for detailed employee/department/task interactions.
            else -> Unit
        }
    }

    @UsedByGodot
    fun dispatchFullSyncJson(snapshotJson: String) {
        emitSignal("sardena_full_sync", snapshotJson)
    }

    @UsedByGodot
    fun dispatchEventJson(eventJson: String) {
        emitSignal("sardena_event", eventJson)
    }

    @UsedByGodot
    fun setRenderMode(mode: String) {
        emitSignal("sardena_render_mode", mode)
    }

    @UsedByGodot
    fun focusZone(zoneId: String) {
        emitSignal("sardena_camera_command", "FOCUS_ZONE", zoneId)
    }

    @UsedByGodot
    fun followEmployee(employeeId: String) {
        emitSignal("sardena_camera_command", "FOLLOW_EMPLOYEE", employeeId)
    }

    @UsedByGodot
    fun setLifecycleActive(isActive: Boolean) {
        emitSignal("sardena_lifecycle", isActive)
    }

    @UsedByGodot
    fun resetCamera() {
        emitSignal("sardena_camera_command", "RESET", "")
    }
}
