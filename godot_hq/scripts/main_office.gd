extends Node3D

## Root orchestrator for the live Sardena OPS headquarters.
## Room snapshots remain authoritative; this scene only visualizes verified state.
const OfficeGeneratorScript = preload("res://scripts/office_generator.gd")
const AvatarControllerScript = preload("res://scripts/avatar_controller.gd")
const OfficeCameraRigScript = preload("res://scripts/camera_rig.gd")
const OfficeNavigationScript = preload("res://scripts/office_navigation.gd")

var _generator: OfficeGenerator = null
var _camera_rig: OfficeCameraRig = null
var _navigation = null
var _avatars: Dictionary = {}
var _latest_snapshot: Dictionary = {}
var _render_mode := "BALANCED"
var _show_labels := true
var _ambient_clock := 0.0
var _crowd_accum := 0.0
var _ambient_until: Dictionary = {}
var _company_paused := false
var _meeting_by_employee: Dictionary = {}
var _collaboration_links: Array = []
var _seen_conversation_message_ids: Array[String] = []

func _ready() -> void:
	_setup_environment()
	_generator = OfficeGeneratorScript.new()
	add_child(_generator)
	_camera_rig = OfficeCameraRigScript.new()
	add_child(_camera_rig)
	_navigation = OfficeNavigationScript.new()
	_camera_rig.entity_selected.connect(_on_entity_selected)
	SardenaBridge.full_sync_received.connect(_on_full_sync)
	SardenaBridge.office_event_received.connect(_on_office_event)
	SardenaBridge.render_mode_changed.connect(_on_render_mode_changed)
	SardenaBridge.camera_command_received.connect(_on_camera_command)
	SardenaBridge.lifecycle_changed.connect(_on_lifecycle_changed)

func _process(delta: float) -> void:
	if _company_paused or _avatars.is_empty():
		return
	_ambient_clock += delta
	_crowd_accum += delta
	if _crowd_accum >= 0.25:
		_crowd_accum = 0.0
		_update_crowd_avoidance()
	var now := Time.get_ticks_msec()
	for emp_id in _ambient_until.keys():
		if now >= int(_ambient_until[emp_id]) and _avatars.has(emp_id):
			var finished: AvatarController = _avatars[emp_id]
			finished.finish_ambient_walk()
			_ambient_until.erase(emp_id)
	if _ambient_clock < 8.0:
		return
	_ambient_clock = 0.0
	# Only idle staff roam, and only over the collision-aware office grid.
	var candidates: Array[String] = []
	for emp_id in _avatars.keys():
		var avatar: AvatarController = _avatars[emp_id]
		if avatar.animation_state == "IDLE" and not _ambient_until.has(emp_id) and not _meeting_by_employee.has(emp_id):
			candidates.append(str(emp_id))
	if candidates.is_empty():
		return
	candidates.shuffle()
	var selected_id := candidates[0]
	var selected: AvatarController = _avatars[selected_id]
	for raw in _latest_snapshot.get("avatars", []):
		if typeof(raw) == TYPE_DICTIONARY and str(raw.get("employeeId", "")) == selected_id:
			var zone_id := str(raw.get("zoneId", ""))
			var destination := _generator.get_random_walk_point(zone_id)
			if destination != Vector3.ZERO and destination.distance_to(selected.position) > 1.0:
				selected.set_path(_navigation.find_path(selected.position, destination), "WALKING", selected.lod_tier)
				_ambient_until[selected_id] = now + 5200
			break

func _update_crowd_avoidance() -> void:
	for employee_id in _avatars.keys():
		var avatar: AvatarController = _avatars[employee_id]
		var nearby: Array[Vector3] = []
		if avatar.animation_state == "WALKING":
			for peer_id in _avatars.keys():
				if peer_id == employee_id:
					continue
				var peer: AvatarController = _avatars[peer_id]
				if avatar.position.distance_to(peer.position) < 1.1:
					nearby.append(peer.position)
		avatar.set_crowd_positions(nearby)


func _setup_environment() -> void:
	var env := WorldEnvironment.new()
	var e := Environment.new()
	e.background_mode = Environment.BG_COLOR
	e.background_color = Color(0.039, 0.031, 0.071)
	e.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
	e.ambient_light_color = Color(0.32, 0.28, 0.44)
	e.ambient_light_energy = 0.7
	env.environment = e
	add_child(env)
	var key_light := DirectionalLight3D.new()
	key_light.rotation_degrees = Vector3(-52.0, 32.0, 0.0)
	key_light.light_color = Color(0.95, 0.92, 1.0)
	key_light.light_energy = 1.2
	key_light.shadow_enabled = true
	add_child(key_light)
	var rim_light := DirectionalLight3D.new()
	rim_light.rotation_degrees = Vector3(-28.0, -145.0, 0.0)
	rim_light.light_color = Color(0.55, 0.42, 1.0)
	rim_light.light_energy = 0.45
	add_child(rim_light)

func _on_full_sync(snapshot: Dictionary) -> void:
	_latest_snapshot = snapshot
	_company_paused = bool(snapshot.get("isCompanyPaused", false))
	_render_mode = str(snapshot.get("renderMode", _render_mode)).to_upper()
	_show_labels = bool(snapshot.get("showLabels", true))
	_generator.rebuild_from_snapshot(snapshot, _render_mode, _show_labels)
	_navigation.rebuild(snapshot)
	_sync_avatars(snapshot)
	_apply_meeting_choreography(snapshot)
	_apply_collaboration_choreography(snapshot)
	_apply_recent_conversation_messages(snapshot)

func _sync_avatars(snapshot: Dictionary) -> void:
	var world_w := float(snapshot.get("worldWidth", 10.0)) * OfficeGenerator.CELL_SCALE
	var world_h := float(snapshot.get("worldHeight", 10.0)) * OfficeGenerator.CELL_SCALE
	var incoming: Array = snapshot.get("avatars", [])
	var alive_ids: Dictionary = {}
	var workstation_slots: Dictionary = {}
	for raw in incoming:
		if typeof(raw) != TYPE_DICTIONARY:
			continue
		var avatar_data: Dictionary = raw
		var emp_id := str(avatar_data.get("employeeId", ""))
		if emp_id.is_empty():
			continue
		alive_ids[emp_id] = true
		var world_pos := _generator.grid_to_world(float(avatar_data.get("gx", 0.0)), float(avatar_data.get("gy", 0.0)), world_w, world_h, 0.05)
		var animation_state := str(avatar_data.get("animationState", "IDLE")).to_upper()
		var zone_id := str(avatar_data.get("zoneId", ""))
		if animation_state in ["TYPING", "READING", "THINKING"]:
			var seat_index := int(workstation_slots.get(zone_id, 0))
			workstation_slots[zone_id] = seat_index + 1
			if seat_index < _generator.get_workstation_capacity(zone_id):
				world_pos = _generator.get_workstation_world_position(zone_id, seat_index)
		if _avatars.has(emp_id):
			var existing: AvatarController = _avatars[emp_id]
			_ambient_until.erase(emp_id)
			if existing.position.distance_to(world_pos) > 0.45:
				existing.set_path(_navigation.find_path(existing.position, world_pos), animation_state, str(avatar_data.get("lodTier", "FULL")))
			else:
				existing.set_target(world_pos, animation_state, str(avatar_data.get("lodTier", "FULL")))
		else:
			var controller: AvatarController = AvatarControllerScript.new()
			add_child(controller)
			controller.configure(avatar_data, world_pos, _show_labels)
			_avatars[emp_id] = controller
	for existing_id in _avatars.keys():
		if not alive_ids.has(existing_id):
			var node: Node = _avatars[existing_id]
			node.queue_free()
			_avatars.erase(existing_id)
			_ambient_until.erase(existing_id)

func _apply_recent_conversation_messages(snapshot: Dictionary) -> void:
	# Messages are supplied by the Android Room snapshot and pre-filtered to employee-only
	# conversations. The 3D layer never fabricates dialogue or reads private owner chats.
	var recent: Array = snapshot.get("recentMessages", [])
	for message in recent:
		if typeof(message) != TYPE_DICTIONARY:
			continue
		var message_id := str(message.get("messageId", ""))
		if message_id.is_empty() or _seen_conversation_message_ids.has(message_id):
			continue
		_seen_conversation_message_ids.append(message_id)
		if _seen_conversation_message_ids.size() > 256:
			_seen_conversation_message_ids.pop_front()
		var sender_id := str(message.get("senderId", ""))
		if not _avatars.has(sender_id):
			continue
		var sender_name := str(message.get("senderName", "Employee"))
		var body := str(message.get("body", "")).strip_edges()
		if body.is_empty():
			continue
		var participants: Array = message.get("participantIds", [])
		for participant in participants:
			var participant_id := str(participant)
			if _avatars.has(participant_id):
				var avatar: AvatarController = _avatars[participant_id]
				avatar.show_conversation_bubble(sender_name, body, 8.0)

func _apply_meeting_choreography(snapshot: Dictionary) -> void:
	_meeting_by_employee.clear()
	if _company_paused:
		return
	var zones_by_id: Dictionary = {}
	for zone in snapshot.get("zones", []):
		zones_by_id[str(zone.get("id", "").to_upper())] = zone
	for meeting in snapshot.get("meetings", []):
		if str(meeting.get("status", "")).to_upper() != "ACTIVE":
			continue
		var meeting_id := str(meeting.get("meetingId", ""))
		var zone_id := str(meeting.get("roomZone", "CONFERENCE")).to_upper()
		if not zones_by_id.has(zone_id):
			zone_id = "CONFERENCE"
		var zone: Dictionary = zones_by_id.get(zone_id, {})
		if zone.is_empty():
			continue
		var participants: Array = meeting.get("participantIds", [])
		var valid_ids: Array[String] = []
		for participant in participants:
			var emp_id := str(participant)
			if _avatars.has(emp_id):
				valid_ids.append(emp_id)
		for index in range(valid_ids.size()):
			var emp_id := valid_ids[index]
			var controller: AvatarController = _avatars[emp_id]
			var destination: Vector3 = _navigation.meeting_seat(zone, index, valid_ids.size())
			var route: Array[Vector3] = _navigation.find_path(controller.position, destination)
			var is_presenter := bool(meeting.get("isPresentation", false)) and emp_id == str(meeting.get("organizerId", ""))
			controller.set_path(route, "ATTENDING_MEETING", controller.lod_tier)
			controller.set_meeting_pose("MEETING · " + str(meeting.get("title", "Active meeting")), is_presenter)
			controller.face_world_point(_generator.get_zone_world_center(zone_id))
			_meeting_by_employee[emp_id] = meeting_id

func _apply_collaboration_choreography(snapshot: Dictionary) -> void:
	_collaboration_links = snapshot.get("collaborations", [])
	if _company_paused:
		return
	var zones_by_id: Dictionary = {}
	for zone in snapshot.get("zones", []):
		zones_by_id[str(zone.get("id", "").to_upper())] = zone
	var placed: Dictionary = {}
	for link in _collaboration_links:
		if link.get("meetingId") != null and not str(link.get("meetingId", "")).is_empty():
			continue
		var from_id := str(link.get("fromEmployeeId", ""))
		var to_id := str(link.get("toEmployeeId", ""))
		if not _avatars.has(from_id) or not _avatars.has(to_id):
			continue
		if _meeting_by_employee.has(from_id) or _meeting_by_employee.has(to_id):
			continue
		var a: AvatarController = _avatars[from_id]
		var b: AvatarController = _avatars[to_id]
		# Do not pull busy, waiting, paused or suspended employees away from their real work.
		if a.animation_state != "COLLABORATING" or b.animation_state != "COLLABORATING":
			continue
		var zone_id := str(link.get("zoneId", "LOUNGE")).to_upper()
		if zone_id == "CONFERENCE" or not zones_by_id.has(zone_id):
			zone_id = "LOUNGE"
		if not zones_by_id.has(zone_id):
			continue
		var zone: Dictionary = zones_by_id[zone_id]
		var group_key := from_id + "|" + to_id if from_id < to_id else to_id + "|" + from_id
		if placed.has(group_key):
			continue
		placed[group_key] = true
		var center := _generator.get_zone_world_center(zone_id)
		var a_spot: Vector3 = center + Vector3(-0.72, 0.05, 0.0)
		var b_spot: Vector3 = center + Vector3(0.72, 0.05, 0.0)
		a.set_path(_navigation.find_path(a.position, a_spot), "COLLABORATING", a.lod_tier)
		b.set_path(_navigation.find_path(b.position, b_spot), "COLLABORATING", b.lod_tier)
		var context := str(link.get("label", "Shared workstream"))
		a.set_activity_bubble("COLLAB · " + context)
		b.set_activity_bubble("COLLAB · " + context)
		a.face_world_point(b_spot)
		b.face_world_point(a_spot)

func _on_office_event(evt: Dictionary) -> void:
	var emp_id := str(evt.get("employeeId", ""))
	var type_name := str(evt.get("type", "UNKNOWN")).to_upper()
	if not _avatars.has(emp_id):
		if type_name in ["EMPLOYEE_TRANSFERRED", "EMPLOYEE_MANAGER_CHANGED", "DEPARTMENT_CREATED", "DEPARTMENT_DELETED"]:
			SardenaBridge.emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": type_name.to_lower()})
		return
	var controller: AvatarController = _avatars[emp_id]
	var target_zone := str(evt.get("targetZone", ""))
	var zone_pos := _generator.get_zone_world_center(target_zone) if not target_zone.is_empty() else controller.position
	match type_name:
		"EMPLOYEE_TASK_STARTED":
			controller.set_target(zone_pos, "TYPING", controller.lod_tier)
			controller.set_activity_bubble("WORKING · " + str(evt.get("label", "Task started")))
		"EMPLOYEE_TASK_COMPLETED":
			controller.set_target(zone_pos, "CELEBRATING", controller.lod_tier)
			controller.set_activity_bubble("VERIFIED · " + str(evt.get("label", "Task completed")))
		"EMPLOYEE_TASK_FAILED":
			controller.set_target(zone_pos, "THINKING", controller.lod_tier)
			controller.set_activity_bubble("NEEDS REVIEW · " + str(evt.get("label", "Task failed")))
		"EMPLOYEE_MEETING_STARTED":
			SardenaBridge.emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": "meeting_started"})
		"EMPLOYEE_MESSAGE_SENT", "EMPLOYEE_MESSAGE_RECEIVED":
			controller.set_activity_bubble("MESSAGE · " + str(evt.get("label", "Message activity")))
			var peer_id := str(evt.get("targetEmployeeId", ""))
			if _avatars.has(peer_id):
				var peer: AvatarController = _avatars[peer_id]
				peer.set_activity_bubble("MESSAGE · " + str(evt.get("label", "Message activity")))
		"EMPLOYEE_NEEDS_APPROVAL", "EMPLOYEE_WAITING", "TASK_QUEUED":
			controller.set_target(zone_pos, "WAITING", controller.lod_tier)
		"EMPLOYEE_SUSPENDED":
			controller.set_target(controller.position, "SUSPENDED", controller.lod_tier)
		"OFFICE_EMERGENCY_STOP", "TASK_PAUSED", "DEPARTMENT_PAUSED":
			controller.set_target(controller.position, "PAUSED", controller.lod_tier)
		"EMPLOYEE_REMOVED":
			controller.queue_free()
			_avatars.erase(emp_id)
		"EMPLOYEE_TRANSFERRED", "EMPLOYEE_MANAGER_CHANGED", "DEPARTMENT_CREATED", "DEPARTMENT_DELETED":
			SardenaBridge.emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": type_name.to_lower()})
		_:
			pass

func _on_render_mode_changed(mode: String) -> void:
	_render_mode = mode
	if not _latest_snapshot.is_empty():
		_on_full_sync(_latest_snapshot)

func _on_camera_command(cmd: String, target_id: String) -> void:
	match cmd:
		"RESET":
			_camera_rig.reset_overview()
		"FOCUS_ZONE":
			_camera_rig.focus_position(_generator.get_zone_world_center(target_id))
		"FOLLOW_EMPLOYEE":
			if _avatars.has(target_id):
				_camera_rig.follow_node(_avatars[target_id])
			else:
				_camera_rig.reset_overview()

func _on_lifecycle_changed(is_active: bool) -> void:
	set_process(is_active)
	RenderingServer.render_loop_enabled = is_active

func _on_entity_selected(kind: String, id: String) -> void:
	if kind == "EMPLOYEE":
		SardenaBridge.emit_outbound_intent({"action": "SELECT_EMPLOYEE", "employeeId": id})
	elif kind == "DEPARTMENT":
		SardenaBridge.emit_outbound_intent({"action": "SELECT_DEPARTMENT", "departmentId": id})
