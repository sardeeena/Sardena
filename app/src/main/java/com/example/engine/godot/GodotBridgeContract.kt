package com.example.engine.godot

import org.json.JSONObject

enum class OfficeEventType {
    EMPLOYEE_TASK_STARTED,
    EMPLOYEE_TASK_COMPLETED,
    EMPLOYEE_TASK_FAILED,
    EMPLOYEE_MESSAGE_SENT,
    EMPLOYEE_MEETING_REQUESTED,
    EMPLOYEE_MEETING_STARTED,
    EMPLOYEE_MEETING_COMPLETED,
    EMPLOYEE_WAITING,
    EMPLOYEE_NEEDS_APPROVAL,
    EMPLOYEE_RETURNED_TO_WORK,
    OFFICE_EMERGENCY_STOP,
    OFFICE_RESUMED
}

data class OfficeEvent(
    val id: String,
    val type: OfficeEventType,
    val employeeId: String,
    val targetEmployeeId: String? = null,
    val targetZone: String,
    val label: String,
    val timestamp: Long = System.currentTimeMillis()
) {
    /**
     * Strict JSON wire contract forwarded to Godot 4.x Android plugin via
     * GodoBridge.emitSignal("sardena_event", event.toBridgeJson()).
     */
    fun toBridgeJson(): String = JSONObject().apply {
        put("id", id)
        put("type", type.name)
        put("employeeId", employeeId)
        put("targetEmployeeId", targetEmployeeId ?: JSONObject.NULL)
        put("targetZone", targetZone)
        put("label", label)
        put("timestamp", timestamp)
    }.toString()
}

enum class GodotBridgeAvailability {
    NOT_BUNDLED_IN_BUILD,
    READY_AAR_PRESENT,
    ACTIVE
}

interface GodotBridgeContract {
    val availability: GodotBridgeAvailability
    fun dispatchEvent(event: OfficeEvent)
    fun setRenderMode(mode: String)
    fun focusZone(zoneId: String)
    fun followEmployee(employeeId: String?)
}

/**
 * Honest stub implementation used when the compiled Godot 4.x Android AAR
 * is not bundled (as in this cloud build environment without Godot SDK/NDK).
 * Events remain fully buffered & observable by the native Jetpack Compose
 * Isometric Virtual HQ view.
 */
class UnavailableGodotBridge : GodotBridgeContract {
    override val availability: GodotBridgeAvailability = GodotBridgeAvailability.NOT_BUNDLED_IN_BUILD
    override fun dispatchEvent(event: OfficeEvent) = Unit
    override fun setRenderMode(mode: String) = Unit
    override fun focusZone(zoneId: String) = Unit
    override fun followEmployee(employeeId: String?) = Unit
}
