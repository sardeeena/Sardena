extends Node3D
class_name AvatarController

## Procedural, fully dressed humanoid employee. All meshes are original primitives;
## appearance is deterministic per employee and does not require external licensed assets.

var employee_id: String = ""
var animation_state: String = "IDLE"
var lod_tier: String = "FULL"
var _anim_time := 0.0
var _target_pos := Vector3.ZERO
var _body: Node3D
var _head: MeshInstance3D
var _left_arm: MeshInstance3D
var _right_arm: MeshInstance3D
var _left_leg: MeshInstance3D
var _right_leg: MeshInstance3D
var _aura_ring: MeshInstance3D
var _label: Label3D
var _throttle_accum := 0.0
var _ambient_walk := false
var _base_body_y := 0.0
var _waypoints: Array[Vector3] = []
var _activity_bubble: Label3D = null
var _seated_pose := false

func configure(avatar: Dictionary, world_pos: Vector3, show_labels: bool) -> void:
	employee_id = str(avatar.get("employeeId", ""))
	animation_state = str(avatar.get("animationState", "IDLE"))
	lod_tier = str(avatar.get("lodTier", "FULL"))
	_target_pos = world_pos
	position = world_pos
	if _body == null:
		_build_humanoid(avatar, show_labels)
	_update_visual_state(avatar, show_labels)

func set_target(world_pos: Vector3, new_state: String, new_lod: String) -> void:
	_ambient_walk = false
	_waypoints.clear()
	_target_pos = world_pos
	animation_state = new_state
	lod_tier = new_lod
	_apply_aura_color()
	_apply_lod_visibility()

func set_path(points: Array[Vector3], new_state: String, new_lod: String) -> void:
	_ambient_walk = false
	_waypoints.clear()
	for point in points:
		_waypoints.append(point)
	_target_pos = points.back() if not points.is_empty() else position
	animation_state = new_state
	lod_tier = new_lod
	_seated_pose = false
	_apply_aura_color()
	_apply_lod_visibility()

func set_meeting_pose(activity_text: String, is_presenter: bool) -> void:
	_seated_pose = not is_presenter
	animation_state = "PRESENTING" if is_presenter else "ATTENDING_MEETING"
	set_activity_bubble(activity_text)
	_apply_aura_color()

func set_activity_bubble(activity_text: String) -> void:
	if _activity_bubble == null:
		_activity_bubble = Label3D.new()
		_activity_bubble.name = "LiveActivityBubble"
		_activity_bubble.position = Vector3(0.0, 2.38, 0.0)
		_activity_bubble.font_size = 22
		_activity_bubble.pixel_size = 0.006
		_activity_bubble.billboard = BaseMaterial3D.BILLBOARD_ENABLED
		_activity_bubble.outline_size = 8
		_activity_bubble.modulate = Color(0.96, 0.92, 1.0)
		add_child(_activity_bubble)
	_activity_bubble.text = activity_text.left(72)
	_activity_bubble.visible = lod_tier != "MARKER" and not activity_text.is_empty()

func face_world_point(target: Vector3) -> void:
	var direction := target - global_position
	if direction.length_squared() > 0.01:
		rotation.y = atan2(direction.x, direction.z)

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

func _material(color: Color, roughness := 0.55, metallic := 0.0) -> StandardMaterial3D:
	var mat := StandardMaterial3D.new()
	mat.albedo_color = color
	mat.roughness = roughness
	mat.metallic = metallic
	return mat

func _mesh(parent: Node3D, shape: PrimitiveMesh, at: Vector3, mat: Material, scale_value := Vector3.ONE) -> MeshInstance3D:
	var node := MeshInstance3D.new()
	node.mesh = shape
	node.position = at
	node.scale = scale_value
	node.material_override = mat
	parent.add_child(node)
	return node

func _build_humanoid(avatar: Dictionary, show_labels: bool) -> void:
	var seed_value := abs(employee_id.hash())
	var accent := Color.from_string(str(avatar.get("avatarColorHex", "#8B6CFF")), Color(0.545, 0.424, 1.0))
	var skin_palette := [Color("#E8BFA0"), Color("#C98F6B"), Color("#F0D1B5"), Color("#A96F50"), Color("#D9A783")]
	var skin: Color = skin_palette[seed_value % skin_palette.size()]
	var hair_palette := [Color("#211B24"), Color("#49352B"), Color("#171923"), Color("#6B4937"), Color("#A58A62")]
	var hair: Color = hair_palette[(seed_value / 7) % hair_palette.size()]
	var suit_colors := [accent, Color("#27344A"), Color("#34313F"), Color("#34443F"), Color("#51404A")]
	var suit: Color = suit_colors[(seed_value / 13) % suit_colors.size()]
	var shirt := Color("#F0EEE9")
	var dark := Color("#171923")
	var skin_mat := _material(skin)
	var suit_mat := _material(suit, 0.42)
	var shirt_mat := _material(shirt, 0.38)
	var hair_mat := _material(hair, 0.82)
	var shoe_mat := _material(dark, 0.32)
	var metal_mat := _material(Color("#B99A5B"), 0.28, 0.72)

	_body = Node3D.new()
	add_child(_body)

	# Legs, tailored trousers and polished shoes.
	var leg_mesh := CapsuleMesh.new()
	leg_mesh.radius = 0.105
	leg_mesh.height = 0.76
	_left_leg = _mesh(_body, leg_mesh, Vector3(-0.115, 0.43, 0.0), suit_mat)
	_right_leg = _mesh(_body, leg_mesh, Vector3(0.115, 0.43, 0.0), suit_mat)
	var shoe_mesh := BoxMesh.new()
	shoe_mesh.size = Vector3(0.19, 0.12, 0.34)
	_mesh(_body, shoe_mesh, Vector3(-0.115, 0.075, -0.065), shoe_mat)
	_mesh(_body, shoe_mesh, Vector3(0.115, 0.075, -0.065), shoe_mat)

	# Torso, shirt inset, jacket panels and optional executive tie.
	var torso_mesh := CapsuleMesh.new()
	torso_mesh.radius = 0.235
	torso_mesh.height = 0.82
	_mesh(_body, torso_mesh, Vector3(0.0, 1.00, 0.0), suit_mat)
	var shirt_mesh := BoxMesh.new()
	shirt_mesh.size = Vector3(0.17, 0.48, 0.055)
	_mesh(_body, shirt_mesh, Vector3(0.0, 1.02, -0.218), shirt_mat)
	var lapel := BoxMesh.new()
	lapel.size = Vector3(0.075, 0.34, 0.035)
	var lapel_left := _mesh(_body, lapel, Vector3(-0.105, 1.12, -0.235), metal_mat)
	lapel_left.rotation.z = -0.22
	var lapel_right := _mesh(_body, lapel, Vector3(0.105, 1.12, -0.235), metal_mat)
	lapel_right.rotation.z = 0.22
	var tie_mesh := BoxMesh.new()
	tie_mesh.size = Vector3(0.055, 0.28, 0.035)
	_mesh(_body, tie_mesh, Vector3(0.0, 0.94, -0.255), metal_mat)

	# Neck and detailed head with hair, ears, eyes and nose.
	var neck := CylinderMesh.new()
	neck.top_radius = 0.075
	neck.bottom_radius = 0.085
	neck.height = 0.18
	_mesh(_body, neck, Vector3(0.0, 1.47, 0.0), skin_mat)
	_head = _mesh(_body, SphereMesh.new(), Vector3(0.0, 1.70, 0.0), skin_mat, Vector3(0.82, 1.0, 0.78))
	var hair_cap := SphereMesh.new()
	_mesh(_body, hair_cap, Vector3(0.0, 1.80, 0.035), hair_mat, Vector3(0.84, 0.52, 0.82))
	var eye_mesh := SphereMesh.new()
	eye_mesh.radius = 0.025
	eye_mesh.height = 0.04
	var eye_mat := _material(Color("#29232A"), 0.25)
	_mesh(_body, eye_mesh, Vector3(-0.073, 1.70, -0.145), eye_mat)
	_mesh(_body, eye_mesh, Vector3(0.073, 1.70, -0.145), eye_mat)
	var nose := SphereMesh.new()
	nose.radius = 0.035
	nose.height = 0.07
	_mesh(_body, nose, Vector3(0.0, 1.655, -0.17), skin_mat, Vector3(0.7, 1.0, 0.7))
	var ear := SphereMesh.new()
	ear.radius = 0.055
	ear.height = 0.09
	_mesh(_body, ear, Vector3(-0.16, 1.69, 0.0), skin_mat)
	_mesh(_body, ear, Vector3(0.16, 1.69, 0.0), skin_mat)

	# Sleeves, articulated-looking arms and hands.
	var arm_mesh := CapsuleMesh.new()
	arm_mesh.radius = 0.085
	arm_mesh.height = 0.58
	_left_arm = _mesh(_body, arm_mesh, Vector3(-0.30, 1.04, 0.0), suit_mat)
	_right_arm = _mesh(_body, arm_mesh, Vector3(0.30, 1.04, 0.0), suit_mat)
	_left_arm.rotation.z = -0.12
	_right_arm.rotation.z = 0.12
	var hand_mesh := SphereMesh.new()
	hand_mesh.radius = 0.075
	hand_mesh.height = 0.13
	_mesh(_body, hand_mesh, Vector3(-0.31, 0.68, -0.01), skin_mat)
	_mesh(_body, hand_mesh, Vector3(0.31, 0.68, -0.01), skin_mat)

	# Status ring and readable employee nameplate.
	_aura_ring = MeshInstance3D.new()
	var ring := TorusMesh.new()
	ring.inner_radius = 0.36
	ring.outer_radius = 0.43
	_aura_ring.mesh = ring
	_aura_ring.position = Vector3(0.0, 0.045, 0.0)
	add_child(_aura_ring)
	_label = Label3D.new()
	_label.text = str(avatar.get("displayName", avatar.get("avatarInitials", "AI")))
	_label.position = Vector3(0.0, 2.05, 0.0)
	_label.font_size = 28
	_label.pixel_size = 0.007
	_label.billboard = BaseMaterial3D.BILLBOARD_ENABLED
	_label.visible = show_labels
	add_child(_label)

	var area := Area3D.new()
	area.set_meta("kind", "EMPLOYEE")
	area.set_meta("employee_id", employee_id)
	var col := CollisionShape3D.new()
	var shape := CapsuleShape3D.new()
	shape.radius = 0.40
	shape.height = 1.95
	col.shape = shape
	col.position = Vector3(0.0, 1.0, 0.0)
	area.add_child(col)
	add_child(area)

func _update_visual_state(avatar: Dictionary, show_labels: bool) -> void:
	if _label != null:
		_label.visible = show_labels and lod_tier != "MARKER"
		_label.text = str(avatar.get("displayName", avatar.get("avatarInitials", "AI")))
	_apply_aura_color()
	_apply_lod_visibility()

func _apply_lod_visibility() -> void:
	var detailed := lod_tier == "FULL"
	for node in [_left_arm, _right_arm, _left_leg, _right_leg]:
		if node != null:
			node.visible = lod_tier != "MARKER" and (detailed or node in [_left_leg, _right_leg])
	if _body != null:
		_body.visible = lod_tier != "MARKER"

func _apply_aura_color() -> void:
	if _aura_ring == null:
		return
	var mat := StandardMaterial3D.new()
	var col: Color
	match animation_state:
		"TYPING", "READING", "THINKING":
			col = Color(0.545, 0.424, 1.0)
		"ATTENDING_MEETING", "PRESENTING", "COLLABORATING", "TALKING":
			col = Color(0.831, 0.686, 0.388)
		"CELEBRATING":
			col = Color(0.263, 0.788, 0.639)
		"WAITING":
			col = Color(0.902, 0.663, 0.298)
		"PAUSED", "SUSPENDED":
			col = Color(0.42, 0.39, 0.50)
		_:
			col = Color(0.263, 0.788, 0.639, 0.75)
	mat.albedo_color = col
	mat.emission_enabled = animation_state != "PAUSED" and animation_state != "SUSPENDED"
	mat.emission = col
	mat.emission_energy_multiplier = 0.8 if animation_state in ["TYPING", "PRESENTING", "CELEBRATING"] else 0.3
	_aura_ring.material_override = mat

func _process(delta: float) -> void:
	var next_target := _target_pos
	if not _waypoints.is_empty():
		next_target = _waypoints[0]
	var dist := position.distance_to(next_target)
	if dist > 0.10:
		var direction := next_target - position
		var speed := 2.2 if animation_state == "WALKING" else 3.0
		position = position.move_toward(next_target, delta * speed)
		if direction.length_squared() > 0.01:
			rotation.y = lerp_angle(rotation.y, atan2(direction.x, direction.z), minf(1.0, delta * 5.0))
	elif not _waypoints.is_empty():
		position = next_target
		_waypoints.pop_front()
	else:
		position = _target_pos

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

	# State-driven body language: no invented work or conversation state.
	if not _waypoints.is_empty():
		var gait := sin(_anim_time * 7.0) * 0.38
		_left_leg.rotation.x = gait
		_right_leg.rotation.x = -gait
		_left_arm.rotation.x = -gait * 0.65
		_right_arm.rotation.x = gait * 0.65
	match animation_state:
		"WALKING":
			_left_leg.rotation.x = sin(_anim_time * 7.0) * 0.42
			_right_leg.rotation.x = -sin(_anim_time * 7.0) * 0.42
			_left_arm.rotation.x = -sin(_anim_time * 7.0) * 0.30
			_right_arm.rotation.x = sin(_anim_time * 7.0) * 0.30
			_body.position.y = abs(sin(_anim_time * 7.0)) * 0.035
		"TYPING", "SITTING":
			_body.position.y = -0.12
			_left_arm.rotation.x = -0.82 + sin(_anim_time * 10.0) * 0.08
			_right_arm.rotation.x = -0.82 + cos(_anim_time * 10.0) * 0.08
		"READING":
			_head.rotation.x = 0.18 + sin(_anim_time * 1.4) * 0.035
			_left_arm.rotation.x = -0.55
			_right_arm.rotation.x = -0.55
		"THINKING":
			_head.rotation.y = sin(_anim_time) * 0.25
			_right_arm.rotation.x = -1.0
		"TALKING", "COLLABORATING":
			_body.position.y = sin(_anim_time * 2.8) * 0.015
			_left_arm.rotation.x = -0.30 + sin(_anim_time * 4.0) * 0.22
			_right_arm.rotation.x = -0.30 - sin(_anim_time * 4.0) * 0.22
		"ATTENDING_MEETING", "SITTING":
			if _waypoints.is_empty():
				_body.position.y = -0.16
				_left_leg.rotation.x = -0.72
				_right_leg.rotation.x = -0.72
				_left_arm.rotation.x = -0.48 + sin(_anim_time * 2.4) * 0.10
				_right_arm.rotation.x = -0.48 - sin(_anim_time * 2.4) * 0.10
		"PRESENTING":
			if _waypoints.is_empty():
				_right_arm.rotation.x = -1.45 + sin(_anim_time * 2.8) * 0.18
				_left_arm.rotation.x = -0.25
		"CELEBRATING":
			_left_arm.rotation.x = -2.2
			_right_arm.rotation.x = -2.2
			_body.position.y = abs(sin(_anim_time * 5.0)) * 0.12
		"PAUSED", "SUSPENDED":
			_body.position.y = -0.025
		_:
			_body.position.y = sin(_anim_time * 1.7) * 0.012
			_head.rotation = Vector3.ZERO
			_left_arm.rotation = Vector3.ZERO
			_right_arm.rotation = Vector3.ZERO
			_left_leg.rotation = Vector3.ZERO
			_right_leg.rotation = Vector3.ZERO
