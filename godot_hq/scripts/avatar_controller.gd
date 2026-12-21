extends Node3D
class_name AvatarController

## First-party articulated humanoid rig built from modular meshes and a Skeleton3D.
## No licensed third-party character assets are required. All motion is visual-only and
## driven by the authoritative Room-backed office snapshot.

var employee_id := ""
var animation_state := "IDLE"
var lod_tier := "FULL"
var _anim_time := 0.0
var _target_pos := Vector3.ZERO
var _body: Node3D
var _skeleton: Skeleton3D
var _bone_ids: Dictionary = {}
var _head: MeshInstance3D
var _mouth: MeshInstance3D
var _left_arm: MeshInstance3D
var _right_arm: MeshInstance3D
var _left_leg: MeshInstance3D
var _right_leg: MeshInstance3D
var _aura_ring: MeshInstance3D
var _label: Label3D
var _activity_bubble: Label3D
var _throttle_accum := 0.0
var _ambient_walk := false
var _waypoints: Array[Vector3] = []
var _seated_pose := false
var _bubble_revision := 0
var _is_speaking := false
var _crowd_positions: Array[Vector3] = []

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
	_seated_pose = false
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

func set_crowd_positions(positions: Array[Vector3]) -> void:
	_crowd_positions = positions


func set_ambient_target(world_pos: Vector3) -> void:
	_ambient_walk = true
	_waypoints.clear()
	_target_pos = world_pos
	animation_state = "WALKING"
	_apply_aura_color()

func finish_ambient_walk() -> void:
	if _ambient_walk:
		_ambient_walk = false
		_waypoints.clear()
		animation_state = "IDLE"
		_apply_aura_color()

func set_meeting_pose(activity_text: String, is_presenter: bool) -> void:
	_seated_pose = not is_presenter
	animation_state = "PRESENTING" if is_presenter else "ATTENDING_MEETING"
	set_activity_bubble(activity_text)
	_apply_aura_color()

func set_activity_bubble(activity_text: String) -> void:
	_bubble_revision += 1
	_is_speaking = false
	if _activity_bubble == null:
		_activity_bubble = Label3D.new()
		_activity_bubble.name = "LiveActivityBubble"
		_activity_bubble.position = Vector3(0.0, 2.48, 0.0)
		_activity_bubble.font_size = 22
		_activity_bubble.pixel_size = 0.006
		_activity_bubble.billboard = BaseMaterial3D.BILLBOARD_ENABLED
		_activity_bubble.outline_size = 8
		_activity_bubble.modulate = Color(0.96, 0.92, 1.0)
		add_child(_activity_bubble)
	_activity_bubble.text = activity_text.left(72)
	_activity_bubble.visible = lod_tier != "MARKER" and not activity_text.is_empty()

func show_conversation_bubble(sender_name: String, message_body: String, duration_seconds := 8.0) -> void:
	var clean_sender := sender_name.strip_edges().left(28)
	var clean_body := message_body.strip_edges().replace("\n", " ").replace("\r", " ").left(120)
	set_activity_bubble(clean_sender + ": " + clean_body)
	var revision := _bubble_revision
	_is_speaking = true
	await get_tree().create_timer(maxf(2.0, duration_seconds)).timeout
	if is_inside_tree() and revision == _bubble_revision:
		_is_speaking = false
		if _activity_bubble != null:
			_activity_bubble.visible = false

func face_world_point(target: Vector3) -> void:
	var direction := target - global_position
	if direction.length_squared() > 0.01:
		rotation.y = atan2(direction.x, direction.z)

func _material(color: Color, roughness := 0.55, metallic := 0.0) -> StandardMaterial3D:
	var mat := StandardMaterial3D.new()
	mat.albedo_color = color
	mat.roughness = roughness
	mat.metallic = metallic
	return mat

func _add_bone(bone_name: String, parent_name: String, rest_position: Vector3) -> void:
	_skeleton.add_bone(bone_name)
	var index := _skeleton.get_bone_count() - 1
	_bone_ids[bone_name] = index
	_skeleton.set_bone_parent(index, int(_bone_ids.get(parent_name, -1)))
	_skeleton.set_bone_rest(index, Transform3D(Basis.IDENTITY, rest_position))

func _attach_mesh(bone_name: String, shape: PrimitiveMesh, offset: Vector3, mat: Material, scale_value := Vector3.ONE) -> MeshInstance3D:
	var attachment := BoneAttachment3D.new()
	attachment.name = bone_name + "_Attachment"
	attachment.bone_name = bone_name
	_skeleton.add_child(attachment)
	return _mesh(attachment, shape, offset, mat, scale_value)

func _mesh(parent: Node3D, shape: PrimitiveMesh, at: Vector3, mat: Material, scale_value := Vector3.ONE) -> MeshInstance3D:
	var node := MeshInstance3D.new()
	node.mesh = shape
	node.position = at
	node.scale = scale_value
	node.material_override = mat
	parent.add_child(node)
	return node

func _build_humanoid(avatar: Dictionary, show_labels: bool) -> void:
	var seed_value: int = absi(employee_id.hash())
	var accent := Color.from_string(str(avatar.get("avatarColorHex", "#8B6CFF")), Color(0.545, 0.424, 1.0))
	var skin_palette := [Color("#E8BFA0"), Color("#C98F6B"), Color("#F0D1B5"), Color("#A96F50"), Color("#D9A783")]
	var skin: Color = skin_palette[seed_value % skin_palette.size()]
	var hair_palette := [Color("#211B24"), Color("#49352B"), Color("#171923"), Color("#6B4937"), Color("#A58A62")]
	var hair: Color = hair_palette[(seed_value / 7) % hair_palette.size()]
	var suit_colors := [accent, Color("#27344A"), Color("#34313F"), Color("#34443F"), Color("#51404A")]
	var suit: Color = suit_colors[(seed_value / 13) % suit_colors.size()]
	var skin_mat := _material(skin)
	var suit_mat := _material(suit, 0.42)
	var shirt_mat := _material(Color("#F0EEE9"), 0.38)
	var hair_mat := _material(hair, 0.82)
	var shoe_mat := _material(Color("#171923"), 0.32)
	var trim_mat := _material(Color("#B99A5B"), 0.28, 0.72)
	var eye_mat := _material(Color("#29232A"), 0.25)

	_body = Node3D.new()
	_body.name = "ArticulatedHumanoid"
	add_child(_body)
	_skeleton = Skeleton3D.new()
	_skeleton.name = "EmployeeSkeleton"
	_body.add_child(_skeleton)

	# Hierarchical bone rig: pelvis/spine/chest/head, upper/lower arms and legs.
	_add_bone("Root", "", Vector3.ZERO)
	_add_bone("Hips", "Root", Vector3(0.0, 0.98, 0.0))
	_add_bone("Spine", "Hips", Vector3(0.0, 0.10, 0.0))
	_add_bone("Chest", "Spine", Vector3(0.0, 0.24, 0.0))
	_add_bone("Neck", "Chest", Vector3(0.0, 0.30, 0.0))
	_add_bone("Head", "Neck", Vector3(0.0, 0.13, 0.0))
	_add_bone("Shoulder_L", "Chest", Vector3(-0.25, 0.08, 0.0))
	_add_bone("Elbow_L", "Shoulder_L", Vector3(0.0, -0.31, 0.0))
	_add_bone("Hand_L", "Elbow_L", Vector3(0.0, -0.29, 0.0))
	_add_bone("Shoulder_R", "Chest", Vector3(0.25, 0.08, 0.0))
	_add_bone("Elbow_R", "Shoulder_R", Vector3(0.0, -0.31, 0.0))
	_add_bone("Hand_R", "Elbow_R", Vector3(0.0, -0.29, 0.0))
	_add_bone("Thigh_L", "Hips", Vector3(-0.115, -0.08, 0.0))
	_add_bone("Knee_L", "Thigh_L", Vector3(0.0, -0.37, 0.0))
	_add_bone("Foot_L", "Knee_L", Vector3(0.0, -0.34, -0.05))
	_add_bone("Thigh_R", "Hips", Vector3(0.115, -0.08, 0.0))
	_add_bone("Knee_R", "Thigh_R", Vector3(0.0, -0.37, 0.0))
	_add_bone("Foot_R", "Knee_R", Vector3(0.0, -0.34, -0.05))

	# Tailored jacket, shirt front, lapels and tie.
	var torso := CapsuleMesh.new()
	torso.radius = 0.235
	torso.height = 0.72
	_attach_mesh("Chest", torso, Vector3(0.0, -0.02, 0.0), suit_mat)
	var shirt := BoxMesh.new()
	shirt.size = Vector3(0.16, 0.47, 0.045)
	_attach_mesh("Chest", shirt, Vector3(0.0, -0.04, -0.222), shirt_mat)
	var lapel := BoxMesh.new()
	lapel.size = Vector3(0.075, 0.32, 0.035)
	var lapel_l := _attach_mesh("Chest", lapel, Vector3(-0.105, 0.02, -0.235), trim_mat)
	lapel_l.rotation.z = -0.22
	var lapel_r := _attach_mesh("Chest", lapel, Vector3(0.105, 0.02, -0.235), trim_mat)
	lapel_r.rotation.z = 0.22
	var tie := BoxMesh.new()
	tie.size = Vector3(0.055, 0.28, 0.035)
	_attach_mesh("Chest", tie, Vector3(0.0, -0.15, -0.255), trim_mat)
	var pelvis_mesh := CapsuleMesh.new()
	pelvis_mesh.radius = 0.18
	pelvis_mesh.height = 0.30
	_attach_mesh("Hips", pelvis_mesh, Vector3(0.0, -0.04, 0.0), suit_mat)

	# Neck, head, hair, ears and facial features.
	var neck := CylinderMesh.new()
	neck.top_radius = 0.07
	neck.bottom_radius = 0.08
	neck.height = 0.17
	_attach_mesh("Neck", neck, Vector3.ZERO, skin_mat)
	_head = _attach_mesh("Head", SphereMesh.new(), Vector3.ZERO, skin_mat, Vector3(0.82, 1.0, 0.78))
	_attach_mesh("Head", SphereMesh.new(), Vector3(0.0, 0.105, 0.035), hair_mat, Vector3(0.86, 0.52, 0.84))
	var side_hair := CapsuleMesh.new()
	side_hair.radius = 0.07
	side_hair.height = 0.24
	_attach_mesh("Head", side_hair, Vector3(-0.135, 0.0, 0.02), hair_mat)
	_attach_mesh("Head", side_hair, Vector3(0.135, 0.0, 0.02), hair_mat)
	var eye := SphereMesh.new()
	eye.radius = 0.023
	eye.height = 0.04
	_attach_mesh("Head", eye, Vector3(-0.073, -0.015, -0.145), eye_mat)
	_attach_mesh("Head", eye, Vector3(0.073, -0.015, -0.145), eye_mat)
	var nose := SphereMesh.new()
	nose.radius = 0.032
	nose.height = 0.065
	_attach_mesh("Head", nose, Vector3(0.0, -0.065, -0.17), skin_mat)
	var ear := SphereMesh.new()
	ear.radius = 0.05
	ear.height = 0.085
	_attach_mesh("Head", ear, Vector3(-0.16, -0.02, 0.0), skin_mat)
	_attach_mesh("Head", ear, Vector3(0.16, -0.02, 0.0), skin_mat)

	# Face detailing: brows, mouth and collar give the low-poly rig readable expressions.
	var brow := BoxMesh.new()
	brow.size = Vector3(0.075, 0.018, 0.025)
	var brow_l := _attach_mesh("Head", brow, Vector3(-0.073, 0.045, -0.145), hair_mat)
	brow_l.rotation.z = -0.10
	var brow_r := _attach_mesh("Head", brow, Vector3(0.073, 0.045, -0.145), hair_mat)
	brow_r.rotation.z = 0.10
	var mouth := BoxMesh.new()
	mouth.size = Vector3(0.075, 0.018, 0.024)
	_mouth = _attach_mesh("Head", mouth, Vector3(0.0, -0.115, -0.16), _material(Color("#573B3A"), 0.5))
	var collar := BoxMesh.new()
	collar.size = Vector3(0.19, 0.075, 0.055)
	_attach_mesh("Chest", collar, Vector3(0.0, 0.245, -0.205), shirt_mat)

	# Two-segment arms with wrists and hands.
	var upper_arm := CapsuleMesh.new()
	upper_arm.radius = 0.078
	upper_arm.height = 0.38
	_left_arm = _attach_mesh("Shoulder_L", upper_arm, Vector3(0.0, -0.17, 0.0), suit_mat)
	_right_arm = _attach_mesh("Shoulder_R", upper_arm, Vector3(0.0, -0.17, 0.0), suit_mat)
	var forearm := CapsuleMesh.new()
	forearm.radius = 0.067
	forearm.height = 0.34
	_attach_mesh("Elbow_L", forearm, Vector3(0.0, -0.15, 0.0), suit_mat)
	_attach_mesh("Elbow_R", forearm, Vector3(0.0, -0.15, 0.0), suit_mat)
	var hand := SphereMesh.new()
	hand.radius = 0.07
	hand.height = 0.12
	_attach_mesh("Hand_L", hand, Vector3(0.0, -0.025, -0.015), skin_mat)
	_attach_mesh("Hand_R", hand, Vector3(0.0, -0.025, -0.015), skin_mat)

	# Jointed trousers, articulated knees and shoes.
	var upper_leg := CapsuleMesh.new()
	upper_leg.radius = 0.105
	upper_leg.height = 0.43
	_left_leg = _attach_mesh("Thigh_L", upper_leg, Vector3(0.0, -0.18, 0.0), suit_mat)
	_right_leg = _attach_mesh("Thigh_R", upper_leg, Vector3(0.0, -0.18, 0.0), suit_mat)
	var lower_leg := CapsuleMesh.new()
	lower_leg.radius = 0.085
	lower_leg.height = 0.39
	_attach_mesh("Knee_L", lower_leg, Vector3(0.0, -0.17, 0.0), suit_mat)
	_attach_mesh("Knee_R", lower_leg, Vector3(0.0, -0.17, 0.0), suit_mat)
	var shoe := BoxMesh.new()
	shoe.size = Vector3(0.19, 0.12, 0.32)
	_attach_mesh("Foot_L", shoe, Vector3(0.0, 0.0, -0.07), shoe_mat)
	_attach_mesh("Foot_R", shoe, Vector3(0.0, 0.0, -0.07), shoe_mat)

	# Selection aura, employee nameplate and collision target.
	_aura_ring = MeshInstance3D.new()
	var ring := TorusMesh.new()
	ring.inner_radius = 0.36
	ring.outer_radius = 0.43
	_aura_ring.mesh = ring
	_aura_ring.position = Vector3(0.0, 0.045, 0.0)
	add_child(_aura_ring)
	_label = Label3D.new()
	_label.text = str(avatar.get("displayName", avatar.get("avatarInitials", "AI")))
	_label.position = Vector3(0.0, 2.08, 0.0)
	_label.font_size = 28
	_label.pixel_size = 0.007
	_label.billboard = BaseMaterial3D.BILLBOARD_ENABLED
	_label.visible = show_labels
	add_child(_label)
	var area := Area3D.new()
	area.set_meta("kind", "EMPLOYEE")
	area.set_meta("employee_id", employee_id)
	var collision := CollisionShape3D.new()
	var capsule := CapsuleShape3D.new()
	capsule.radius = 0.40
	capsule.height = 1.95
	collision.shape = capsule
	collision.position = Vector3(0.0, 1.0, 0.0)
	area.add_child(collision)
	add_child(area)

func _update_visual_state(avatar: Dictionary, show_labels: bool) -> void:
	if _label != null:
		_label.visible = show_labels and lod_tier != "MARKER"
		_label.text = str(avatar.get("displayName", avatar.get("avatarInitials", "AI")))
	_apply_aura_color()
	_apply_lod_visibility()

func _apply_lod_visibility() -> void:
	var visible_detail := lod_tier != "MARKER"
	if _body != null:
		_body.visible = visible_detail
	if _label != null:
		_label.visible = visible_detail
	if _activity_bubble != null:
		_activity_bubble.visible = visible_detail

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

func _set_bone_x(bone_name: String, angle: float) -> void:
	if _skeleton != null and _bone_ids.has(bone_name):
		_skeleton.set_bone_pose_rotation(int(_bone_ids[bone_name]), Quaternion(Vector3.RIGHT, angle))

func _set_bone_y(bone_name: String, angle: float) -> void:
	if _skeleton != null and _bone_ids.has(bone_name):
		_skeleton.set_bone_pose_rotation(int(_bone_ids[bone_name]), Quaternion(Vector3.UP, angle))

func _process(delta: float) -> void:
	var next_target := _target_pos
	if not _waypoints.is_empty():
		next_target = _waypoints[0]
	# Small local separation steering prevents walking agents from occupying the
	# same corridor point. The routed AStar path remains the primary movement constraint.
	if animation_state == "WALKING" and not _crowd_positions.is_empty():
		var separation := Vector3.ZERO
		for peer_position in _crowd_positions:
			var away := position - peer_position
			var peer_distance := away.length()
			if peer_distance > 0.01 and peer_distance < 0.95:
				separation += away.normalized() * (0.95 - peer_distance)
		if separation.length_squared() > 0.001:
			next_target += separation.limit_length(0.18)
	var distance := position.distance_to(next_target)
	if distance > 0.10:
		var direction := next_target - position
		position = position.move_toward(next_target, delta * (2.2 if animation_state == "WALKING" else 2.8))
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
	if _skeleton == null or lod_tier == "MARKER":
		return

	for bone_name in _bone_ids.keys():
		_skeleton.set_bone_pose_rotation(int(_bone_ids[bone_name]), Quaternion.IDENTITY)
	_skeleton.position.y = 0.0

	if _mouth != null:
		_mouth.scale.y = 0.75 + abs(sin(_anim_time * 8.0)) * 1.8 if _is_speaking else 1.0

	var gait := sin(_anim_time * 7.0) * 0.42
	if not _waypoints.is_empty() or animation_state == "WALKING":
		_set_bone_x("Thigh_L", gait)
		_set_bone_x("Thigh_R", -gait)
		_set_bone_x("Shoulder_L", -gait * 0.65)
		_set_bone_x("Shoulder_R", gait * 0.65)

	match animation_state:
		"TYPING":
			if _waypoints.is_empty():
				_skeleton.position.y = -0.34
				_set_bone_x("Thigh_L", -1.02)
				_set_bone_x("Thigh_R", -1.02)
				_set_bone_x("Knee_L", 1.28)
				_set_bone_x("Knee_R", 1.28)
				_set_bone_x("Shoulder_L", -0.95 + sin(_anim_time * 9.0) * 0.08)
				_set_bone_x("Shoulder_R", -0.95 + cos(_anim_time * 9.0) * 0.08)
				_set_bone_x("Elbow_L", -0.20)
				_set_bone_x("Elbow_R", -0.20)
			else:
				_set_bone_x("Shoulder_L", -0.35)
				_set_bone_x("Shoulder_R", -0.35)
		"SITTING", "ATTENDING_MEETING":
			if _waypoints.is_empty():
				_skeleton.position.y = -0.34
				_set_bone_x("Thigh_L", -1.02)
				_set_bone_x("Thigh_R", -1.02)
				_set_bone_x("Knee_L", 1.28)
				_set_bone_x("Knee_R", 1.28)
				_set_bone_x("Shoulder_L", -0.45 + sin(_anim_time * 2.3) * 0.08)
				_set_bone_x("Shoulder_R", -0.45 - sin(_anim_time * 2.3) * 0.08)
			else:
				_set_bone_x("Shoulder_L", -0.28 + sin(_anim_time * 3.0) * 0.10)
				_set_bone_x("Shoulder_R", -0.28 - sin(_anim_time * 3.0) * 0.10)
		"READING":
			if _waypoints.is_empty():
				_skeleton.position.y = -0.34
				_set_bone_x("Thigh_L", -1.02)
				_set_bone_x("Thigh_R", -1.02)
				_set_bone_x("Knee_L", 1.28)
				_set_bone_x("Knee_R", 1.28)
			_set_bone_x("Neck", 0.16 + sin(_anim_time * 1.4) * 0.025)
			_set_bone_x("Shoulder_L", -0.55)
			_set_bone_x("Shoulder_R", -0.55)
		"THINKING":
			if _waypoints.is_empty():
				_skeleton.position.y = -0.34
				_set_bone_x("Thigh_L", -1.02)
				_set_bone_x("Thigh_R", -1.02)
				_set_bone_x("Knee_L", 1.28)
				_set_bone_x("Knee_R", 1.28)
			_set_bone_y("Head", sin(_anim_time) * 0.22)
			_set_bone_x("Shoulder_R", -0.92)
		"TALKING", "COLLABORATING":
			_set_bone_x("Shoulder_L", -0.30 + sin(_anim_time * 4.0) * 0.24)
			_set_bone_x("Shoulder_R", -0.30 - sin(_anim_time * 4.0) * 0.24)
			_set_bone_y("Head", sin(_anim_time * 2.1) * 0.08)
			if _mouth != null:
				_mouth.scale.y = 0.75 + abs(sin(_anim_time * 8.0)) * 1.8
		"PRESENTING":
			if _waypoints.is_empty():
				_set_bone_x("Shoulder_R", -1.45 + sin(_anim_time * 2.8) * 0.16)
				_set_bone_x("Shoulder_L", -0.25)
		"CELEBRATING":
			_set_bone_x("Shoulder_L", -2.2)
			_set_bone_x("Shoulder_R", -2.2)
			_skeleton.position.y = abs(sin(_anim_time * 5.0)) * 0.12
		"PAUSED", "SUSPENDED":
			_skeleton.position.y = -0.025
		_:
			_set_bone_y("Head", sin(_anim_time * 1.7) * 0.035)
