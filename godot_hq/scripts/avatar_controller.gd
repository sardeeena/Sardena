extends Node3D
class_name AvatarController

## Original procedural PBR humanoid avatar controller (CC0 / first-party geometry).
## Supports all Sardena OPS animation states mapped exclusively from verified domain state,
## plus LOD tiers and animation throttling for distant employees on mobile devices.

var employee_id: String = ""
var animation_state: String = "IDLE"
var lod_tier: String = "FULL"
var _anim_time: float = 0.0
var _target_pos: Vector3 = Vector3.ZERO
var _body: Node3D = null
var _head: MeshInstance3D = null
var _left_arm: MeshInstance3D = null
var _right_arm: MeshInstance3D = null
var _aura_ring: MeshInstance3D = null
var _label: Label3D = null
var _throttle_accum: float = 0.0
var _ambient_walk: bool = false

func configure(avatar: Dictionary, world_pos: Vector3, show_labels: bool) -> void:
	employee_id = str(avatar.get("employeeId", ""))
	animation_state = str(avatar.get("animationState", "IDLE"))
	lod_tier = str(avatar.get("lodTier", "FULL"))
	_target_pos = world_pos
	if position == Vector3.ZERO:
		position = world_pos

	if _body == null:
		_build_mesh(avatar, show_labels)
	else:
		_update_visual_state(avatar, show_labels)

func set_target(world_pos: Vector3, new_state: String, new_lod: String) -> void:
	_ambient_walk = false
	_target_pos = world_pos
	animation_state = new_state
	lod_tier = new_lod
	_apply_aura_color()
	_apply_lod_visibility()

## Ambient movement is visual-only and is used exclusively while the domain state is idle.
## It never changes tasks, employee status, or any persisted Sardena data.
func set_ambient_target(world_pos: Vector3) -> void:
	_ambient_walk = true
	_target_pos = world_pos
	animation_state = "WALKING"
	_apply_aura_color()

func finish_ambient_walk() -> void:
	if _ambient_walk:
		_ambient_walk = false
		animation_state = "IDLE"
		_apply_aura_color()

func _build_mesh(avatar: Dictionary, show_labels: bool) -> void:
	var accent := Color.from_string(str(avatar.get("avatarColorHex", "#8B6CFF")), Color(0.545, 0.424, 1.0))
	var seniority := str(avatar.get("seniority", "SPECIALIST"))

	_body = Node3D.new()
	add_child(_body)

	# Torso
	var torso := MeshInstance3D.new()
	var t_mesh := CapsuleMesh.new()
	t_mesh.radius = 0.24
	t_mesh.height = 0.92
	torso.mesh = t_mesh
	torso.position = Vector3(0.0, 0.72, 0.0)
	var t_mat := StandardMaterial3D.new()
	t_mat.albedo_color = accent
	t_mat.roughness = 0.48
	torso.material_override = t_mat
	_body.add_child(torso)

	# Head
	_head = MeshInstance3D.new()
	var h_mesh := SphereMesh.new()
	h_mesh.radius = 0.19
	h_mesh.height = 0.38
	_head.mesh = h_mesh
	_head.position = Vector3(0.0, 1.38, 0.0)
	var h_mat := StandardMaterial3D.new()
	h_mat.albedo_color = Color(0.95, 0.92, 0.87)
	h_mat.roughness = 0.65
	_head.material_override = h_mat
	_body.add_child(_head)

	# Arms (for typing / presenting / celebrating / talking)
	var arm_mesh := CapsuleMesh.new()
	arm_mesh.radius = 0.075
	arm_mesh.height = 0.48
	_left_arm = MeshInstance3D.new()
	_left_arm.mesh = arm_mesh
	_left_arm.position = Vector3(-0.30, 0.84, 0.0)
	_left_arm.material_override = t_mat
	_body.add_child(_left_arm)

	_right_arm = MeshInstance3D.new()
	_right_arm.mesh = arm_mesh
	_right_arm.position = Vector3(0.30, 0.84, 0.0)
	_right_arm.material_override = t_mat
	_body.add_child(_right_arm)

	# Subtle gold crown marker for OWNER / C_LEVEL
	if seniority == "OWNER" or seniority == "C_LEVEL":
		var crown := MeshInstance3D.new()
		var c_mesh := CylinderMesh.new()
		c_mesh.top_radius = 0.08
		c_mesh.bottom_radius = 0.12
		c_mesh.height = 0.09
		crown.mesh = c_mesh
		crown.position = Vector3(0.0, 1.62, 0.0)
		var c_mat := StandardMaterial3D.new()
		c_mat.albedo_color = Color(0.831, 0.686, 0.388)
		c_mat.metallic = 0.8
		c_mat.roughness = 0.25
		crown.material_override = c_mat
		_body.add_child(crown)

	# Ground status aura ring
	_aura_ring = MeshInstance3D.new()
	var r_mesh := TorusMesh.new()
	r_mesh.inner_radius = 0.36
	r_mesh.outer_radius = 0.45
	_aura_ring.mesh = r_mesh
	_aura_ring.position = Vector3(0.0, 0.08, 0.0)
	add_child(_aura_ring)

	# Nameplate
	_label = Label3D.new()
	_label.text = str(avatar.get("avatarInitials", "AI"))
	_label.position = Vector3(0.0, 1.88, 0.0)
	_label.font_size = 24
	_label.pixel_size = 0.008
	_label.billboard = BaseMaterial3D.BILLBOARD_ENABLED
	_label.visible = show_labels
	add_child(_label)

	# Raycast hit collider
	var area := Area3D.new()
	area.set_meta("kind", "EMPLOYEE")
	area.set_meta("employee_id", employee_id)
	var col := CollisionShape3D.new()
	var shape := CapsuleShape3D.new()
	shape.radius = 0.38
	shape.height = 1.65
	col.shape = shape
	col.position = Vector3(0.0, 0.9, 0.0)
	area.add_child(col)
	add_child(area)

	_apply_aura_color()
	_apply_lod_visibility()

func _update_visual_state(avatar: Dictionary, show_labels: bool) -> void:
	if _label != null:
		_label.visible = show_labels and lod_tier != "MARKER"
		_label.text = str(avatar.get("avatarInitials", "AI"))
	_apply_aura_color()
	_apply_lod_visibility()

func _apply_lod_visibility() -> void:
	var show_limbs := lod_tier == "FULL"
	if _left_arm != null:
		_left_arm.visible = show_limbs
	if _right_arm != null:
		_right_arm.visible = show_limbs
	if _body != null:
		_body.visible = lod_tier != "MARKER"

func _apply_aura_color() -> void:
	if _aura_ring == null:
		return
	var mat := StandardMaterial3D.new()
	var col: Color
	match animation_state:
		"TYPING", "READING", "THINKING":
			col = Color(0.545, 0.424, 1.0) # Violet active
		"ATTENDING_MEETING", "PRESENTING", "COLLABORATING", "TALKING":
			col = Color(0.831, 0.686, 0.388) # Gold collaboration
		"CELEBRATING":
			col = Color(0.263, 0.788, 0.639) # Emerald verified completion
		"WAITING":
			col = Color(0.902, 0.663, 0.298) # Amber waiting/approval
		"PAUSED", "SUSPENDED":
			col = Color(0.42, 0.39, 0.50) # Muted slate
		_:
			col = Color(0.263, 0.788, 0.639, 0.75) # Idle ready
	mat.albedo_color = col
	mat.emission_enabled = animation_state != "PAUSED" and animation_state != "SUSPENDED"
	mat.emission = col
	mat.emission_energy_multiplier = 1.0 if animation_state in ["TYPING", "PRESENTING", "CELEBRATING"] else 0.4
	_aura_ring.material_override = mat

func _process(delta: float) -> void:
	# Smooth movement when transferring departments or entering meetings
	var dist := position.distance_to(_target_pos)
	if dist > 0.05:
		position = position.lerp(_target_pos, min(1.0, delta * 2.8))
		var direction := _target_pos - position
		if direction.length_squared() > 0.01:
			rotation.y = lerp_angle(rotation.y, atan2(direction.x, direction.z), min(1.0, delta * 5.0))
	else:
		position = _target_pos

	# Animation throttling for distant / simplified / marker LODs
	var interval := 0.0 if lod_tier == "FULL" else (0.12 if lod_tier == "SIMPLIFIED" else 0.35)
	if interval > 0.0:
		_throttle_accum += delta
		if _throttle_accum < interval:
			return
		_anim_time += _throttle_accum
		_throttle_accum = 0.0
	else:
		_anim_time += delta

	if _body == null or lod_tier == "MARKER":
		return

	# Deterministic state-driven procedural animation
	match animation_state:
		"WALKING":
			_body.position.y = abs(sin(_anim_time * 7.0)) * 0.08
			_left_arm.rotation.x = sin(_anim_time * 7.0) * 0.4
			_right_arm.rotation.x = -sin(_anim_time * 7.0) * 0.4
		"SITTING":
			_body.position.y = -0.18
			_left_arm.rotation.x = -0.4
			_right_arm.rotation.x = -0.4
		"TYPING":
			_body.position.y = -0.15
			_left_arm.rotation.x = -0.95 + sin(_anim_time * 12.0) * 0.14
			_right_arm.rotation.x = -0.95 + cos(_anim_time * 12.0) * 0.14
		"READING":
			_body.position.y = -0.12
			_head.rotation.x = 0.25 + sin(_anim_time * 1.4) * 0.05
			_left_arm.rotation.x = -0.7
			_right_arm.rotation.x = -0.7
		"THINKING":
			_body.position.y = 0.0
			_head.rotation.y = sin(_anim_time * 1.1) * 0.28
			_right_arm.rotation.x = -1.35
		"TALKING", "COLLABORATING", "ATTENDING_MEETING":
			_body.position.y = sin(_anim_time * 3.0) * 0.02
			_left_arm.rotation.x = -0.45 + sin(_anim_time * 4.5) * 0.18
			_right_arm.rotation.x = -0.45 - sin(_anim_time * 4.5) * 0.18
		"PRESENTING":
			_body.position.y = abs(sin(_anim_time * 2.2)) * 0.04
			_right_arm.rotation.x = -1.8 + sin(_anim_time * 3.2) * 0.25
			_left_arm.rotation.x = -0.35
		"CELEBRATING":
			_body.position.y = abs(sin(_anim_time * 6.5)) * 0.24
			_left_arm.rotation.x = -2.6 + sin(_anim_time * 8.0) * 0.15
			_right_arm.rotation.x = -2.6 - sin(_anim_time * 8.0) * 0.15
		"WAITING":
			_body.position.y = sin(_anim_time * 1.8) * 0.015
			_left_arm.rotation.x = 0.0
			_right_arm.rotation.x = 0.0
		"PAUSED", "SUSPENDED":
			_body.position.y = -0.05
			_head.rotation.x = 0.22
			_left_arm.rotation.x = 0.0
			_right_arm.rotation.x = 0.0
		_: # IDLE
			_body.position.y = sin(_anim_time * 2.0) * 0.02
			_head.rotation.y = 0.0
			_head.rotation.x = 0.0
			_left_arm.rotation.x = 0.0
			_right_arm.rotation.x = 0.0
