package com.example.engine.godot

import org.json.JSONArray
import org.json.JSONObject

/**
 * Versioned wire-protocol constants for the Kotlin <-> Godot 4.x visualization boundary.
 * Room + Android domain layer remain the single source of truth; Godot is read-only.
 */
object GodotBridgeProtocol {
    const val SCHEMA_VERSION = 1
    const val SIGNAL_NAME = "sardena_event"
    const val METHOD_RECEIVE_EVENT = "receive_sardena_event"
    const val METHOD_FULL_SYNC = "apply_full_sync"
    const val METHOD_SET_RENDER_MODE = "set_render_mode"
    const val METHOD_CAMERA_COMMAND = "execute_camera_command"
    const val METHOD_SET_LIFECYCLE = "set_lifecycle_state"
    const val MAX_DEDUP_CACHE = 512

    // Inbound actions that Godot is explicitly permitted to emit to Android UI.
    // All state mutations (DB writes, task execution, approvals, secrets) are forbidden.
    val ALLOWED_INBOUND_ACTIONS = setOf(
        "SELECT_EMPLOYEE",
        "SELECT_DEPARTMENT",
        "SELECT_MEETING",
        "SELECT_WORKFLOW",
        "REQUEST_RESYNC",
        "CAMERA_CHANGED",
        "RENDER_ERROR"
    )
}

enum class OfficeEventType {
    EMPLOYEE_TASK_STARTED,
    EMPLOYEE_TASK_COMPLETED,
    EMPLOYEE_TASK_FAILED,
    EMPLOYEE_MESSAGE_SENT,
    EMPLOYEE_MESSAGE_RECEIVED,
    EMPLOYEE_MEETING_REQUESTED,
    EMPLOYEE_MEETING_STARTED,
    EMPLOYEE_MEETING_COMPLETED,
    EMPLOYEE_WAITING,
    EMPLOYEE_NEEDS_APPROVAL,
    EMPLOYEE_RETURNED_TO_WORK,
    OFFICE_EMERGENCY_STOP,
    OFFICE_RESUMED,
    // M4 incremental lifecycle & synchronization events
    FULL_STATE_SYNC,
    DEPARTMENT_CREATED,
    DEPARTMENT_UPDATED,
    DEPARTMENT_PAUSED,
    DEPARTMENT_RESUMED,
    DEPARTMENT_DELETED,
    EMPLOYEE_CREATED,
    EMPLOYEE_UPDATED,
    EMPLOYEE_TRANSFERRED,
    EMPLOYEE_MANAGER_CHANGED,
    EMPLOYEE_SUSPENDED,
    EMPLOYEE_REACTIVATED,
    EMPLOYEE_REMOVED,
    TASK_QUEUED,
    TASK_PAUSED,
    TASK_CANCELLED,
    COLLABORATION_STARTED,
    COLLABORATION_ENDED,
    MEETING_UPDATED,
    OFFICE_CONFIG_UPDATED,
    // M9 autonomous workforce & collaboration events
    TEAM_FORMED,
    DISCUSSION_STARTED,
    DISCUSSION_ROUND_COMPLETED,
    DISCUSSION_CONSENSUS_REACHED,
    DISCUSSION_ESCALATED,
    REVIEW_REQUESTED,
    REVISION_REQUESTED,
    AGENT_BLOCKED,
    AGENT_ASSISTANCE_REQUESTED,
    KNOWLEDGE_SHARED,
    // M10 autonomous operations & workflow events
    WORKFLOW_CREATED,
    WORKFLOW_STARTED,
    WORKFLOW_STEP_COMPLETED,
    WORKFLOW_PAUSED,
    WORKFLOW_BLOCKED,
    WORKFLOW_COMPLETED,
    WORKFLOW_FAILED,
    TOOL_EXECUTED,
    DELIVERABLE_REVIEWED,
    UNKNOWN;

    companion object {
        fun fromWireName(raw: String): OfficeEventType =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

/**
 * Deterministic animation states supported by Godot 4.x avatars and the native fallback.
 * Mapped exclusively from verified Room/domain state — never randomized.
 */
enum class AvatarAnimationState {
    IDLE,
    WALKING,
    SITTING,
    TYPING,
    READING,
    THINKING,
    TALKING,
    COLLABORATING,
    ATTENDING_MEETING,
    PRESENTING,
    WAITING,
    CELEBRATING,
    PAUSED,
    SUSPENDED
}

enum class OfficeLodTier {
    FULL,
    SIMPLIFIED,
    MARKER
}

data class OfficeEvent(
    val id: String,
    val type: OfficeEventType,
    val employeeId: String,
    val targetEmployeeId: String? = null,
    val targetZone: String,
    val label: String,
    val timestamp: Long = System.currentTimeMillis(),
    val schemaVersion: Int = GodotBridgeProtocol.SCHEMA_VERSION,
    val sequenceNumber: Long = 0L,
    val departmentId: String? = null,
    val taskId: String? = null,
    val meetingId: String? = null,
    val metadata: Map<String, String> = emptyMap()
) {
    /**
     * Strict versioned JSON wire contract forwarded to Godot 4.x Android plugin via
     * SardenaGodotPlugin.emitSignal("sardena_event", event.toBridgeJson()).
     */
    fun toBridgeJson(): String = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("sequenceNumber", sequenceNumber)
        put("id", id)
        put("type", type.name)
        put("employeeId", employeeId)
        put("targetEmployeeId", targetEmployeeId ?: JSONObject.NULL)
        put("targetZone", targetZone)
        put("label", label)
        put("departmentId", departmentId ?: JSONObject.NULL)
        put("taskId", taskId ?: JSONObject.NULL)
        put("meetingId", meetingId ?: JSONObject.NULL)
        put("timestamp", timestamp)
        if (metadata.isNotEmpty()) {
            val metaObj = JSONObject()
            metadata.forEach { (k, v) -> metaObj.put(k, v) }
            put("metadata", metaObj)
        }
    }.toString()

    companion object {
        fun fromBridgeJson(raw: String): Result<OfficeEvent> = runCatching {
            val obj = JSONObject(raw)
            val id = obj.optString("id").ifBlank {
                throw IllegalArgumentException("OfficeEvent missing required 'id'")
            }
            val typeRaw = obj.optString("type").ifBlank { "UNKNOWN" }
            val meta = mutableMapOf<String, String>()
            obj.optJSONObject("metadata")?.let { m ->
                val keys = m.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    meta[k] = m.optString(k)
                }
            }
            OfficeEvent(
                id = id,
                type = OfficeEventType.fromWireName(typeRaw),
                employeeId = obj.optString("employeeId"),
                targetEmployeeId = obj.optString("targetEmployeeId").takeIf { it.isNotBlank() && !obj.isNull("targetEmployeeId") },
                targetZone = obj.optString("targetZone", "OPERATIONS"),
                label = obj.optString("label"),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                schemaVersion = obj.optInt("schemaVersion", GodotBridgeProtocol.SCHEMA_VERSION),
                sequenceNumber = obj.optLong("sequenceNumber", 0L),
                departmentId = obj.optString("departmentId").takeIf { it.isNotBlank() && !obj.isNull("departmentId") },
                taskId = obj.optString("taskId").takeIf { it.isNotBlank() && !obj.isNull("taskId") },
                meetingId = obj.optString("meetingId").takeIf { it.isNotBlank() && !obj.isNull("meetingId") },
                metadata = meta
            )
        }
    }
}

/**
 * Validated read-only inbound event emitted from Godot back to Android UI.
 * Any action outside ALLOWED_INBOUND_ACTIONS is rejected by the bridge security boundary.
 */
sealed class GodotInboundAction {
    data class SelectEmployee(val employeeId: String) : GodotInboundAction()
    data class SelectDepartment(val departmentId: String) : GodotInboundAction()
    data class SelectMeeting(val meetingId: String) : GodotInboundAction()
    data class SelectWorkflow(val workflowId: String) : GodotInboundAction()
    data class RequestResync(val reason: String) : GodotInboundAction()
    data class CameraChanged(val yawDeg: Float, val zoom: Float, val focusZone: String?) : GodotInboundAction()
    data class RenderError(val message: String) : GodotInboundAction()
    data class Rejected(val rawAction: String, val reason: String) : GodotInboundAction()

    companion object {
        fun parseSecurely(rawJson: String): GodotInboundAction = runCatching {
            val obj = JSONObject(rawJson)
            val action = obj.optString("action").uppercase()
            if (action !in GodotBridgeProtocol.ALLOWED_INBOUND_ACTIONS) {
                return Rejected(action.ifBlank { "EMPTY" }, "Action blocked by Godot read-only security boundary.")
            }
            when (action) {
                "SELECT_EMPLOYEE" -> {
                    val id = obj.optString("employeeId")
                    if (id.isBlank()) Rejected(action, "Missing employeeId") else SelectEmployee(id)
                }
                "SELECT_DEPARTMENT" -> {
                    val id = obj.optString("departmentId")
                    if (id.isBlank()) Rejected(action, "Missing departmentId") else SelectDepartment(id)
                }
                "SELECT_MEETING" -> {
                    val id = obj.optString("meetingId")
                    if (id.isBlank()) Rejected(action, "Missing meetingId") else SelectMeeting(id)
                }
                "SELECT_WORKFLOW" -> {
                    val id = obj.optString("workflowId")
                    if (id.isBlank()) Rejected(action, "Missing workflowId") else SelectWorkflow(id)
                }
                "REQUEST_RESYNC" -> RequestResync(obj.optString("reason", "godot_request"))
                "CAMERA_CHANGED" -> CameraChanged(
                    yawDeg = obj.optDouble("yawDeg", 32.0).toFloat(),
                    zoom = obj.optDouble("zoom", 1.0).toFloat(),
                    focusZone = obj.optString("focusZone").takeIf { it.isNotBlank() && !obj.isNull("focusZone") }
                )
                "RENDER_ERROR" -> RenderError(obj.optString("message", "Unknown renderer error"))
                else -> Rejected(action, "Unsupported inbound action.")
            }
        }.getOrElse { err ->
            Rejected("MALFORMED_JSON", err.message ?: "Invalid JSON")
        }
    }
}

enum class GodotBridgeAvailability {
    NOT_BUNDLED_IN_BUILD,
    READY_AAR_PRESENT,
    ACTIVE,
    FAILED_FALLBACK
}

data class GodotRuntimeDiagnostics(
    val availability: GodotBridgeAvailability,
    val godotClassFound: Boolean,
    val pckAssetFound: Boolean,
    val activeRenderMode: String,
    val schemaVersion: Int = GodotBridgeProtocol.SCHEMA_VERSION,
    val detail: String
)

interface GodotBridgeContract {
    val availability: GodotBridgeAvailability
    fun dispatchEvent(event: OfficeEvent)
    fun setRenderMode(mode: String)
    fun focusZone(zoneId: String)
    fun followEmployee(employeeId: String?)
    fun syncFullState(snapshotJson: String) = Unit
    fun setLifecycleState(isActive: Boolean) = Unit
    fun resetCamera() = Unit
    fun diagnostics(): GodotRuntimeDiagnostics = GodotRuntimeDiagnostics(
        availability = availability,
        godotClassFound = false,
        pckAssetFound = false,
        activeRenderMode = "BALANCED",
        detail = "Godot 4.x Android AAR is not bundled in this build; native interactive HQ fallback active."
    )
}

/**
 * Honest fallback implementation used when the compiled Godot 4.x Android AAR / PCK
 * is not bundled (e.g., cloud build environments without Godot editor / export templates / NDK).
 * Events remain fully buffered & observable by the native Jetpack Compose Virtual HQ.
 */
class UnavailableGodotBridge(
    private val reason: String = "Godot 4.x editor/export templates and Android NDK are absent in this build environment."
) : GodotBridgeContract {
    override val availability: GodotBridgeAvailability = GodotBridgeAvailability.NOT_BUNDLED_IN_BUILD
    private var currentMode: String = "BALANCED"

    override fun dispatchEvent(event: OfficeEvent) = Unit
    override fun setRenderMode(mode: String) { currentMode = mode }
    override fun focusZone(zoneId: String) = Unit
    override fun followEmployee(employeeId: String?) = Unit
    override fun diagnostics(): GodotRuntimeDiagnostics = GodotRuntimeDiagnostics(
        availability = availability,
        godotClassFound = false,
        pckAssetFound = false,
        activeRenderMode = currentMode,
        detail = "$reason Native interactive fallback is active."
    )
}

/**
 * Helper to serialize string collections cleanly for bridge snapshots.
 */
internal fun List<String>.toJsonArray(): JSONArray = JSONArray().also { arr ->
    forEach { arr.put(it) }
}
