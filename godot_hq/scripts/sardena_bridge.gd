extends Node
class_name SardenaBridgeAutoload

## Kotlin <-> Godot 4.x read-only visualization bridge (Schema v1).
## Room SQLite and the Android domain layer remain the single source of truth.
## This autoload never performs DB writes, task execution, approvals, or network calls.

signal full_sync_received(snapshot: Dictionary)
signal office_event_received(event: Dictionary)
signal render_mode_changed(mode: String)
signal camera_command_received(command: String, target_id: String)
signal lifecycle_changed(is_active: bool)

const SCHEMA_VERSION := 1
const MAX_DEDUP_IDS := 512
const MAX_SNAPSHOT_CHARS := 2000000
const MAX_EVENT_CHARS := 32768
const ALLOWED_OUTBOUND_ACTIONS := [
	"SELECT_EMPLOYEE",
	"SELECT_DEPARTMENT",
	"SELECT_MEETING",
	"REQUEST_RESYNC",
	"CAMERA_CHANGED",
	"RENDER_ERROR",
]

var _seen_event_ids: Array[String] = []
var _last_sequence: int = 0
var _plugin: Object = null

func _ready() -> void:
	if Engine.has_singleton("SardenaGodotPlugin"):
		_plugin = Engine.get_singleton("SardenaGodotPlugin")
		if _plugin.has_signal("sardena_event"):
			_plugin.connect("sardena_event", Callable(self, "receive_sardena_event"))
		if _plugin.has_signal("sardena_full_sync"):
			_plugin.connect("sardena_full_sync", Callable(self, "apply_full_sync"))
		if _plugin.has_signal("sardena_render_mode"):
			_plugin.connect("sardena_render_mode", Callable(self, "set_render_mode"))
		if _plugin.has_signal("sardena_camera_command"):
			_plugin.connect("sardena_camera_command", Callable(self, "execute_camera_command"))
		if _plugin.has_signal("sardena_lifecycle"):
			_plugin.connect("sardena_lifecycle", Callable(self, "set_lifecycle_state"))
		emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": "godot_ready"})

func apply_full_sync(snapshot_json: String) -> void:
	if snapshot_json.length() > MAX_SNAPSHOT_CHARS:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Full sync exceeds the supported size limit"})
		return
	var parsed: Variant = JSON.parse_string(snapshot_json)
	if typeof(parsed) != TYPE_DICTIONARY:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Malformed full_sync JSON"})
		return
	var dict := parsed as Dictionary
	if int(dict.get("schemaVersion", -1)) != SCHEMA_VERSION:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Unsupported full sync schema version"})
		return
	var seq := int(dict.get("sequenceNumber", 0))
	if seq > 0 and seq < _last_sequence:
		return # Never roll the scene back to an older full-state snapshot.
	if seq > 0:
		_last_sequence = seq
	_seen_event_ids.clear()
	full_sync_received.emit(dict)

func receive_sardena_event(event_json: String) -> void:
	if event_json.length() > MAX_EVENT_CHARS:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Office event exceeds the supported size limit"})
		return
	var parsed: Variant = JSON.parse_string(event_json)
	if typeof(parsed) != TYPE_DICTIONARY:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Malformed event JSON"})
		return
	var evt := parsed as Dictionary
	if int(evt.get("schemaVersion", -1)) != SCHEMA_VERSION:
		emit_outbound_intent({"action": "RENDER_ERROR", "message": "Unsupported office event schema version"})
		return
	var event_id := str(evt.get("id", ""))
	if event_id.is_empty():
		return
	var seq := int(evt.get("sequenceNumber", 0))
	if seq > 0 and _last_sequence > 0 and seq <= _last_sequence:
		return # Stale or already covered by the last accepted event/full sync.
	if _seen_event_ids.has(event_id):
		return # Idempotent duplicate ignore
	if _last_sequence > 0 and seq > _last_sequence + 1:
		emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": "sequence_gap_" + str(_last_sequence) + "_to_" + str(seq)})
		return # Wait for full sync snapshot rather than skipping missing events.
	_seen_event_ids.append(event_id)
	if _seen_event_ids.size() > MAX_DEDUP_IDS:
		_seen_event_ids.pop_front()
	if seq > _last_sequence:
		_last_sequence = seq

	# Unknown event types are safely ignored after logging without crashing
	office_event_received.emit(evt)

func set_render_mode(mode: String) -> void:
	var upper := mode.to_upper()
	if upper in ["PERFORMANCE", "BALANCED", "HIGH_QUALITY"]:
		render_mode_changed.emit(upper)

func execute_camera_command(command: String, target_id: String = "") -> void:
	camera_command_received.emit(command.to_upper(), target_id)

func set_lifecycle_state(is_active: bool) -> void:
	lifecycle_changed.emit(is_active)

func emit_outbound_intent(payload: Dictionary) -> void:
	var action := str(payload.get("action", "")).to_upper()
	if not ALLOWED_OUTBOUND_ACTIONS.has(action):
		push_warning("SardenaBridge blocked disallowed outbound action: " + action)
		return
	if _plugin != null and _plugin.has_method("onGodotIntent"):
		_plugin.call("onGodotIntent", JSON.stringify(payload))
