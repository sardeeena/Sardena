extends Node3D

## Root orchestrator for the Sardena OPS 3D Virtual Headquarters scene.
## Connects SardenaBridge events to OfficeGenerator, AvatarController instances,
## and OfficeCameraRig with lifecycle-aware rendering suspension.

const OfficeGeneratorScript = preload("res://scripts/office_generator.gd")
const AvatarControllerScript = preload("res://scripts/avatar_controller.gd")
const OfficeCameraRigScript = preload("res://scripts/camera_rig.gd")

var _generator: OfficeGenerator = null
var _camera_rig: OfficeCameraRig = null
var _avatars: Dictionary = {}
var _latest_snapshot: Dictionary = {}
var _render_mode: String = "BALANCED"
var _show_labels: bool = true
var _ambient_clock: float = 0.0
var _ambient_until: Dictionary = {}
var _company_paused: bool = false

func _ready() -> void:
	_setup_environment()
	_generator = OfficeGeneratorScript.new()
	add_child(_generator)
	_camera_rig = OfficeCameraRigScript.new()
	add_child(_camera_rig)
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
	var now := Time.get_ticks_msec()
	for emp_id in _ambient_until.keys():
		if now >= int(_ambient_until[emp_id]) and _avatars.has(emp_id):
			var finished: AvatarController = _avatars[emp_id]
			finished.finish_ambient_walk()
			_ambient_until.erase(emp_id)
	if _ambient_clock < 7.5:
		return
	_ambient_clock = 0.0
	# Only genuinely idle agents take short autonomous walks around their own department.
	# Busy, waiting, paused, suspended, meeting and task states remain entirely domain-driven.
	var candidates: Array[String] = []
	for emp_id in _avatars.keys():
		var avatar: AvatarController = _avatars[emp_id]
		if avatar.animation_state == "IDLE" and not _ambient_until.has(emp_id):
			candidates.append(str(emp_id))
	if candidates.is_empty():
		return
	candidates.shuffle()
	var selected_id := candidates[0]
	var selected: AvatarController = _avatars[selected_id]
	var snapshot_avatars: Array = _latest_snapshot.get("avatars", [])
	for raw in snapshot_avatars:
		if typeof(raw) == TYPE_DICTIONARY and str(raw.get("employeeId", "")) == selected_id:
			var zone_id := str(raw.get("zoneId", ""))
			var destination := _generator.get_random_walk_point(zone_id)
			if destination != Vector3.ZERO and destination.distance_to(selected.position) > 1.0:
				selected.set_ambient_target(destination)
				_ambient_until[selected_id] = now + 4200
			break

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
	rim_light.light_color = Color(0.55, 0.42, 1.0) # Subtle violet rim light
	rim_light.light_energy = 0.45
	rim_light.shadow_enabled = false
	add_child(rim_light)

func _on_full_sync(snapshot: Dictionary) -> void:
	_latest_snapshot = snapshot
	_company_paused = bool(snapshot.get("isCompanyPaused", false))
	_render_mode = str(snapshot.get("renderMode", _render_mode)).to_upper()
	_show_labels = bool(snapshot.get("showLabels", true))
	_generator.rebuild_from_snapshot(snapshot, _render_mode, _show_labels)
	_sync_avatars(snapshot)

func _sync_avatars(snapshot: Dictionary) -> void:
	var world_w := float(snapshot.get("worldWidth", 10.0)) * OfficeGenerator.CELL_SCALE
	var world_h := float(snapshot.get("worldHeight", 10.0)) * OfficeGenerator.CELL_SCALE
	var incoming: Array = snapshot.get("avatars", [])
	var alive_ids: Dictionary = {}

	for a_var in incoming:
		if typeof(a_var) != TYPE_DICTIONARY:
			continue
		var a := a_var as Dictionary
		var emp_id := str(a.get("employeeId", ""))
		if emp_id.is_empty():
			continue
		alive_ids[emp_id] = true
		var world_pos := _generator.grid_to_world(float(a.get("gx", 0.0)), float(a.get("gy", 0.0)), world_w, world_h, 0.05)
		if _avatars.has(emp_id):
			var existing: AvatarController = _avatars[emp_id]
			_ambient_until.erase(emp_id)
			existing.set_target(world_pos, str(a.get("animationState", "IDLE")), str(a.get("lodTier", "FULL")))
		else:
			var ctrl: AvatarController = AvatarControllerScript.new()
			add_child(ctrl)
			ctrl.configure(a, world_pos, _show_labels)
			_avatars[emp_id] = ctrl

	# Remove deleted / archived employees safely
	for existing_id in _avatars.keys():
		if not alive_ids.has(existing_id):
			var node: Node = _avatars[existing_id]
			node.queue_free()
			_avatars.erase(existing_id)
			_ambient_until.erase(existing_id)

func _on_office_event(evt: Dictionary) -> void:
	var emp_id := str(evt.get("employeeId", ""))
	var type_name := str(evt.get("type", "UNKNOWN")).to_upper()
	if _avatars.has(emp_id):
		var ctrl: AvatarController = _avatars[emp_id]
		var target_zone := str(evt.get("targetZone", ""))
		var zone_pos := _generator.get_zone_world_center(target_zone) if not target_zone.is_empty() else ctrl.position
		match type_name:
			"EMPLOYEE_TASK_STARTED":
				ctrl.set_target(zone_pos, "TYPING", ctrl.lod_tier)
			"EMPLOYEE_TASK_COMPLETED":
				ctrl.set_target(zone_pos, "CELEBRATING", ctrl.lod_tier)
			"EMPLOYEE_TASK_FAILED":
				ctrl.set_target(zone_pos, "THINKING", ctrl.lod_tier)
			"EMPLOYEE_MEETING_STARTED":
				ctrl.set_target(zone_pos, "ATTENDING_MEETING", ctrl.lod_tier)
			"EMPLOYEE_NEEDS_APPROVAL", "EMPLOYEE_WAITING", "TASK_QUEUED":
				ctrl.set_target(zone_pos, "WAITING", ctrl.lod_tier)
			"EMPLOYEE_SUSPENDED":
				ctrl.set_target(ctrl.position, "SUSPENDED", ctrl.lod_tier)
			"OFFICE_EMERGENCY_STOP", "TASK_PAUSED", "DEPARTMENT_PAUSED":
				ctrl.set_target(ctrl.position, "PAUSED", ctrl.lod_tier)
			"EMPLOYEE_REMOVED":
				ctrl.queue_free()
				_avatars.erase(emp_id)
			"EMPLOYEE_TRANSFERRED", "EMPLOYEE_MANAGER_CHANGED", "DEPARTMENT_CREATED", "DEPARTMENT_DELETED":
				SardenaBridge.emit_outbound_intent({"action": "REQUEST_RESYNC", "reason": type_name.to_lower()})
			_:
				pass # Safe ignore for unknown or non-visual event types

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
