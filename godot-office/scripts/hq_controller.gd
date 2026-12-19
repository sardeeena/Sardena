extends Node3D
# Sardena OPS Virtual Headquarters Controller (Godot 4.x)
# Receives JSON events from Android OrchestrationEngine via GodotBridgeContract:
#   EMPLOYEE_TASK_STARTED, EMPLOYEE_TASK_COMPLETED, EMPLOYEE_TASK_FAILED,
#   EMPLOYEE_MESSAGE_SENT, EMPLOYEE_MEETING_STARTED, EMPLOYEE_NEEDS_APPROVAL,
#   EMPLOYEE_RETURNED_TO_WORK, OFFICE_EMERGENCY_STOP, OFFICE_RESUMED

@export var default_zone := "EXEC_SUITE"
var avatars: Dictionary = {}
var render_mode := "BALANCED"

func handle_sardena_event(event_json: String) -> void:
	var parser := JSON.new()
	if parser.parse(event_json) != OK:
		return
	var data: Dictionary = parser.get_data()
	var event_type: String = str(data.get("type", ""))
	var employee_id: String = str(data.get("employeeId", ""))
	var target_zone: String = str(data.get("targetZone", default_zone))
	var label: String = str(data.get("label", ""))

	if not avatars.has(employee_id):
		return

	var avatar = avatars[employee_id]
	match event_type:
		"EMPLOYEE_TASK_STARTED":
			avatar.call("navigate_and_play", target_zone, "typing", label)
		"EMPLOYEE_MEETING_STARTED":
			avatar.call("navigate_and_play", "CONFERENCE", "meeting", label)
		"EMPLOYEE_NEEDS_APPROVAL":
			avatar.call("set_badge", "APPROVAL", label)
		"EMPLOYEE_TASK_COMPLETED":
			avatar.call("play_transient", "celebrating", "idle")
		"EMPLOYEE_TASK_FAILED":
			avatar.call("set_badge", "ERROR", label)
		"OFFICE_EMERGENCY_STOP":
			for id in avatars:
				avatars[id].call("play_state", "waiting")
		"OFFICE_RESUMED":
			for id in avatars:
				avatars[id].call("play_state", "idle")

func set_render_mode(mode: String) -> void:
	render_mode = mode
	match mode:
		"PERFORMANCE":
			Engine.max_fps = 30
		"BALANCED":
			Engine.max_fps = 45
		"HIGH_QUALITY":
			Engine.max_fps = 60
