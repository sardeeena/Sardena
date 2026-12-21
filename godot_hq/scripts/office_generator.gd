extends Node3D
class_name OfficeGenerator

## Dynamic 3D headquarters generator for Sardena OPS.
## Architecture: dark obsidian & charcoal floors, glass meeting rooms, restrained violet
## accent lighting, and subtle gold executive trim.
## Zero hardcoded department or employee counts — expands deterministically from snapshots.

const CELL_SCALE := 2.4
const WALL_HEIGHT := 1.65

var _zone_nodes: Dictionary = {}
var _floor_mesh: MeshInstance3D = null
var _hierarchy_root: Node3D = null

func rebuild_from_snapshot(snapshot: Dictionary, render_mode: String, show_labels: bool) -> void:
	for child in get_children():
		child.queue_free()
	_zone_nodes.clear()

	var world_w := float(snapshot.get("worldWidth", 10.0)) * CELL_SCALE
	var world_h := float(snapshot.get("worldHeight", 10.0)) * CELL_SCALE
	var is_paused := bool(snapshot.get("isCompanyPaused", false))

	_build_base_slab(world_w, world_h, render_mode)

	var zones: Array = snapshot.get("zones", [])
	for z_var in zones:
		if typeof(z_var) != TYPE_DICTIONARY:
			continue
		var z := z_var as Dictionary
		var zone_node := _build_zone(z, world_w, world_h, render_mode, show_labels, is_paused)
		add_child(zone_node)
		_zone_nodes[str(z.get("id", ""))] = zone_node

	_hierarchy_root = Node3D.new()
	_hierarchy_root.name = "HierarchyLinks"
	add_child(_hierarchy_root)

func get_zone_world_center(zone_id: String) -> Vector3:
	if _zone_nodes.has(zone_id):
		var node: Node3D = _zone_nodes[zone_id]
		return node.position
	return Vector3.ZERO

func grid_to_world(gx: float, gy: float, world_w: float, world_h: float, elev: float = 0.0) -> Vector3:
	return Vector3(
		gx * CELL_SCALE - world_w * 0.5,
		elev,
		gy * CELL_SCALE - world_h * 0.5
	)

func _build_base_slab(world_w: float, world_h: float, render_mode: String) -> void:
	var pad := 2.4
	var slab := MeshInstance3D.new()
	var box := BoxMesh.new()
	box.size = Vector3(world_w + pad * 2.0, 0.35, world_h + pad * 2.0)
	slab.mesh = box
	slab.position = Vector3(0.0, -0.22, 0.0)
	var mat := StandardMaterial3D.new()
	mat.albedo_color = Color(0.055, 0.048, 0.090) # Obsidian slate
	mat.metallic = 0.35 if render_mode != "PERFORMANCE" else 0.0
	mat.roughness = 0.62
	slab.material_override = mat
	add_child(slab)
	_floor_mesh = slab

func _build_zone(z: Dictionary, world_w: float, world_h: float, render_mode: String, show_labels: bool, company_paused: bool) -> Node3D:
	var zone_id := str(z.get("id", ""))
	var title := str(z.get("title", zone_id))
	var zone_type := str(z.get("zoneType", "DEPARTMENT"))
	var gx := float(z.get("gx", 0.0))
	var gy := float(z.get("gy", 0.0))
	var gw := float(z.get("gw", 2.5))
	var gh := float(z.get("gh", 2.0))
	var accent := Color.from_string(str(z.get("accentHex", "#8B6CFF")), Color(0.545, 0.424, 1.0))
	var paused := company_paused or bool(z.get("isPaused", false))

	var root := Node3D.new()
	root.name = "Zone_" + zone_id
	var w := gw * CELL_SCALE
	var h := gh * CELL_SCALE
	root.position = grid_to_world(gx + gw * 0.5, gy + gh * 0.5, world_w, world_h, 0.0)
	root.set_meta("zone_width", w)
	root.set_meta("zone_depth", h)

	# Zone floor plate
	var floor_mi := MeshInstance3D.new()
	var floor_box := BoxMesh.new()
	floor_box.size = Vector3(w, 0.08, h)
	floor_mi.mesh = floor_box
	var fmat := StandardMaterial3D.new()
	fmat.albedo_color = Color(0.11, 0.10, 0.16).lerp(accent, 0.08 if paused else 0.16)
	fmat.roughness = 0.55
	fmat.metallic = 0.2 if render_mode == "HIGH_QUALITY" else 0.0
	floor_mi.material_override = fmat
	root.add_child(floor_mi)

	# Perimeter accent trim strip (gold for executive/reception, violet/dept accent otherwise)
	if render_mode != "PERFORMANCE":
		var trim := MeshInstance3D.new()
		var trim_box := BoxMesh.new()
		trim_box.size = Vector3(w, 0.05, 0.08)
		trim.mesh = trim_box
		trim.position = Vector3(0.0, 0.05, -h * 0.5 + 0.04)
		var tmat := StandardMaterial3D.new()
		tmat.albedo_color = accent
		tmat.emission_enabled = true
		tmat.emission = accent
		tmat.emission_energy_multiplier = 0.25 if paused else 0.9
		trim.material_override = tmat
		root.add_child(trim)

	# Translucent glass partitions for meeting rooms & executive suite (or balanced/high quality)
	if render_mode != "PERFORMANCE" and (zone_type == "MEETING_ROOM" or zone_id == "EXEC_SUITE"):
		var wall := MeshInstance3D.new()
		var wall_box := BoxMesh.new()
		wall_box.size = Vector3(w, WALL_HEIGHT, 0.08)
		wall.mesh = wall_box
		wall.position = Vector3(0.0, WALL_HEIGHT * 0.5, -h * 0.5 + 0.04)
		var gmat := StandardMaterial3D.new()
		gmat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
		gmat.albedo_color = Color(accent.r, accent.g, accent.b, 0.18)
		gmat.roughness = 0.15
		gmat.metallic = 0.1
		wall.material_override = gmat
		root.add_child(wall)

	# Conference table or workstation cluster furniture
	var desk := MeshInstance3D.new()
	var desk_box := BoxMesh.new()
	desk_box.size = Vector3(w * (0.58 if zone_type == "MEETING_ROOM" else 0.42), 0.10, h * 0.24)
	desk.mesh = desk_box
	desk.position = Vector3(0.0, 0.72, -h * 0.10)
	var dmat := StandardMaterial3D.new()
	dmat.albedo_color = Color(0.15, 0.13, 0.22)
	dmat.roughness = 0.45
	desk.material_override = dmat
	root.add_child(desk)

	# Rich room dressing: workstations, meeting seating, plants, storage, screens and lighting.
	_decorate_zone(root, w, h, zone_type, accent, render_mode)

	# Interactive collision area for raycast department selection
	var area := Area3D.new()
	area.set_meta("kind", "DEPARTMENT")
	area.set_meta("zone_id", zone_id)
	area.set_meta("department_id", str(z.get("departmentId", "")))
	var col := CollisionShape3D.new()
	var shape := BoxShape3D.new()
	shape.size = Vector3(w, 0.4, h)
	col.shape = shape
	area.add_child(col)
	root.add_child(area)

	if show_labels:
		var lbl := Label3D.new()
		lbl.text = title.to_upper() + (" [PAUSED]" if paused else "")
		lbl.position = Vector3(0.0, WALL_HEIGHT + 0.35 if zone_type == "MEETING_ROOM" else 1.45, -h * 0.38)
		lbl.font_size = 28
		lbl.pixel_size = 0.008
		lbl.billboard = BaseMaterial3D.BILLBOARD_ENABLED
		lbl.modulate = Color(0.92, 0.89, 0.98) if not paused else Color(0.93, 0.37, 0.45)
		root.add_child(lbl)

	return root

func get_random_walk_point(zone_id: String) -> Vector3:
	if not _zone_nodes.has(zone_id):
		return Vector3.ZERO
	var zone: Node3D = _zone_nodes[zone_id]
	var half_w := float(zone.get_meta("zone_width", 4.0)) * 0.34
	var half_d := float(zone.get_meta("zone_depth", 4.0)) * 0.30
	return zone.position + Vector3(randf_range(-half_w, half_w), 0.04, randf_range(-half_d, half_d))

func get_workstation_capacity(zone_id: String) -> int:
	if not _zone_nodes.has(zone_id):
		return 0
	var zone: Node3D = _zone_nodes[zone_id]
	var width := float(zone.get_meta("zone_width", 4.0))
	return clampi(int(width / 3.0), 1, 5)


func get_workstation_world_position(zone_id: String, seat_index: int) -> Vector3:
	if not _zone_nodes.has(zone_id):
		return Vector3.ZERO
	var zone: Node3D = _zone_nodes[zone_id]
	var width := float(zone.get_meta("zone_width", 4.0))
	var depth := float(zone.get_meta("zone_depth", 4.0))
	var count := get_workstation_capacity(zone_id)
	var spacing := width / float(count + 1)
	var slot := clampi(seat_index, 0, count - 1)
	var x := (float(slot) - float(count - 1) * 0.5) * spacing
	# Chair is positioned in front of the desk, facing the monitor wall.
	return zone.position + Vector3(x, 0.05, -depth * 0.12 + 1.02)


func _make_box(parent: Node3D, size: Vector3, at: Vector3, color: Color, metallic: float = 0.0, emission: bool = false) -> MeshInstance3D:
	var item := MeshInstance3D.new()
	var mesh := BoxMesh.new()
	mesh.size = size
	item.mesh = mesh
	item.position = at
	var mat := StandardMaterial3D.new()
	mat.albedo_color = color
	mat.roughness = 0.48
	mat.metallic = metallic
	if color.a < 0.99:
		mat.transparency = BaseMaterial3D.TRANSPARENCY_ALPHA
		mat.depth_draw_mode = BaseMaterial3D.DEPTH_DRAW_DISABLED
	if emission:
		mat.emission_enabled = true
		mat.emission = color
		mat.emission_energy_multiplier = 0.65
	item.material_override = mat
	parent.add_child(item)
	return item

func _make_plant(parent: Node3D, at: Vector3, scale_factor: float = 1.0) -> void:
	var pot := MeshInstance3D.new()
	var pot_mesh := CylinderMesh.new()
	pot_mesh.top_radius = 0.22 * scale_factor
	pot_mesh.bottom_radius = 0.18 * scale_factor
	pot_mesh.height = 0.34 * scale_factor
	pot.mesh = pot_mesh
	pot.position = at + Vector3(0.0, 0.17 * scale_factor, 0.0)
	var pot_mat := StandardMaterial3D.new()
	pot_mat.albedo_color = Color(0.16, 0.13, 0.20)
	pot_mat.roughness = 0.7
	pot.material_override = pot_mat
	parent.add_child(pot)
	var stem := MeshInstance3D.new()
	var leaf_mesh := SphereMesh.new()
	leaf_mesh.radius = 0.38 * scale_factor
	leaf_mesh.height = 0.72 * scale_factor
	stem.mesh = leaf_mesh
	stem.position = at + Vector3(0.0, 0.62 * scale_factor, 0.0)
	var leaf_mat := StandardMaterial3D.new()
	leaf_mat.albedo_color = Color(0.12, 0.38, 0.29)
	leaf_mat.roughness = 0.8
	stem.material_override = leaf_mat
	parent.add_child(stem)

func _decorate_zone(root: Node3D, w: float, h: float, zone_type: String, accent: Color, render_mode: String) -> void:
	var is_meeting := zone_type == "MEETING_ROOM"
	_make_box(root, Vector3(w * 0.88, 0.025, h * 0.84), Vector3(0.0, 0.055, 0.0), Color(0.16, 0.14, 0.20))

	# Architectural perimeter: solid side walls, glass frontage and a deliberate doorway.
	var wall_color := Color(0.19, 0.18, 0.25)
	_make_box(root, Vector3(0.10, WALL_HEIGHT, h), Vector3(-w * 0.5, WALL_HEIGHT * 0.5, 0.0), wall_color)
	_make_box(root, Vector3(0.10, WALL_HEIGHT, h), Vector3(w * 0.5, WALL_HEIGHT * 0.5, 0.0), wall_color)
	_make_box(root, Vector3(w * 0.34, WALL_HEIGHT, 0.09), Vector3(-w * 0.33, WALL_HEIGHT * 0.5, h * 0.5), wall_color)
	_make_box(root, Vector3(w * 0.34, WALL_HEIGHT, 0.09), Vector3(w * 0.33, WALL_HEIGHT * 0.5, h * 0.5), wall_color)
	# Glass front and rear panels make the rooms visibly enclosed without hiding the interior.
	if render_mode != "PERFORMANCE":
		var glass := Color(0.18, 0.34, 0.48, 0.24)
		_make_box(root, Vector3(w * 0.98, WALL_HEIGHT * 0.78, 0.045), Vector3(0.0, WALL_HEIGHT * 0.55, -h * 0.5), glass, 0.25)
		_make_box(root, Vector3(w * 0.28, WALL_HEIGHT * 0.78, 0.045), Vector3(-w * 0.36, WALL_HEIGHT * 0.55, h * 0.5), glass, 0.2)
		_make_box(root, Vector3(w * 0.28, WALL_HEIGHT * 0.78, 0.045), Vector3(w * 0.36, WALL_HEIGHT * 0.55, h * 0.5), glass, 0.2)
		# Ceiling light panels and a department identity sign.
		for light_x in [-w * 0.25, w * 0.25]:
			_make_box(root, Vector3(minf(1.25, w * 0.24), 0.045, 0.42), Vector3(light_x, WALL_HEIGHT + 0.22, 0.0), Color(0.82, 0.78, 0.66), 0.0, true)
		_make_box(root, Vector3(minf(1.7, w * 0.30), 0.48, 0.07), Vector3(0.0, 1.35, -h * 0.47), accent, 0.25, true)

	var metal := Color(0.24, 0.23, 0.29)
	var wood := Color(0.19, 0.15, 0.19)
	var screen_frame := Color(0.035, 0.045, 0.072)
	var screen_glow := Color(0.20, 0.55, 0.76)
	var chair_color := Color(0.10, 0.095, 0.14)
	var desk_count := 1 if is_meeting else clampi(int(w / 3.0), 1, 5)
	var spacing := w / float(desk_count + 1)

	if is_meeting:
		# Large boardroom table, central conference display and six upholstered seats.
		_make_box(root, Vector3(minf(w * 0.62, 4.6), 0.16, minf(h * 0.30, 1.65)), Vector3(0.0, 0.82, 0.0), wood, 0.16)
		for side in [-1.0, 1.0]:
			for n in range(3):
				var px := (float(n) - 1.0) * minf(1.25, w * 0.20)
				var pz: float = float(side) * minf(h * 0.31, 1.5)
				_make_box(root, Vector3(0.68, 0.14, 0.62), Vector3(px, 0.50, pz), chair_color)
				_make_box(root, Vector3(0.68, 0.62, 0.14), Vector3(px, 0.83, pz + side * 0.22), chair_color)
				_make_box(root, Vector3(0.10, 0.42, 0.10), Vector3(px, 0.25, pz), metal)
		_make_box(root, Vector3(minf(w * 0.50, 3.0), 1.15, 0.09), Vector3(0.0, 1.45, -h * 0.43), screen_frame, 0.2)
		_make_box(root, Vector3(minf(w * 0.45, 2.7), 0.88, 0.025), Vector3(0.0, 1.45, -h * 0.37), screen_glow, 0.0, true)
	else:
		for i in range(desk_count):
			var x := (float(i) - float(desk_count - 1) * 0.5) * spacing
			var z := -h * 0.12
			var desk_w := minf(1.75, spacing * 0.82)
			# Desk top, side pedestals and cable channel.
			_make_box(root, Vector3(desk_w, 0.13, 0.86), Vector3(x, 0.78, z), wood, 0.12)
			for leg_x in [-desk_w * 0.40, desk_w * 0.40]:
				_make_box(root, Vector3(0.055, 0.72, 0.055), Vector3(x + leg_x, 0.38, z), metal)
			_make_box(root, Vector3(0.45, 0.48, 0.50), Vector3(x - desk_w * 0.30, 0.39, z + 0.04), metal)
			# Monitor housing, lit display, stand, keyboard and mouse.
			_make_box(root, Vector3(0.82, 0.54, 0.075), Vector3(x, 1.16, z - 0.27), screen_frame, 0.2)
			_make_box(root, Vector3(0.73, 0.43, 0.018), Vector3(x, 1.16, z - 0.225), screen_glow, 0.0, true)
			_make_box(root, Vector3(0.07, 0.22, 0.07), Vector3(x, 0.91, z - 0.27), metal)
			_make_box(root, Vector3(0.42, 0.035, 0.16), Vector3(x, 0.87, z + 0.20), Color(0.055, 0.06, 0.085))
			_make_box(root, Vector3(0.07, 0.035, 0.11), Vector3(x + 0.31, 0.87, z + 0.18), Color(0.07, 0.07, 0.10))
			# Proper office chair with backrest, seat, stem and five-star base.
			var chair_z := z + 1.02
			_make_box(root, Vector3(0.62, 0.15, 0.58), Vector3(x, 0.54, chair_z), chair_color)
			_make_box(root, Vector3(0.62, 0.68, 0.14), Vector3(x, 0.91, chair_z + 0.22), chair_color)
			_make_box(root, Vector3(0.12, 0.40, 0.12), Vector3(x, 0.27, chair_z), metal)
			for wheel_angle in range(5):
				var a := TAU * float(wheel_angle) / 5.0
				_make_box(root, Vector3(0.34, 0.045, 0.07), Vector3(x + cos(a) * 0.20, 0.08, chair_z + sin(a) * 0.20), metal)

	# Storage, framed wall art, plants and warm accent lighting.
	_make_box(root, Vector3(w * 0.28, 1.18, 0.34), Vector3(-w * 0.34, 0.64, h * 0.40), metal)
	for shelf_y in [0.42, 0.82, 1.18]:
		_make_box(root, Vector3(w * 0.27, 0.045, 0.39), Vector3(-w * 0.34, shelf_y, h * 0.40), Color(0.36, 0.29, 0.25))
	_make_box(root, Vector3(minf(1.15, w * 0.22), 0.78, 0.08), Vector3(w * 0.32, 1.20, -h * 0.46), accent, 0.25, true)
	_make_plant(root, Vector3(-w * 0.41, 0.06, -h * 0.34), 0.92)
	_make_plant(root, Vector3(w * 0.41, 0.06, h * 0.34), 0.82)
	if render_mode != "PERFORMANCE":
		var lamp := OmniLight3D.new()
		lamp.position = Vector3(0.0, 2.45, 0.0)
		lamp.light_color = accent
		lamp.light_energy = 0.34
		lamp.omni_range = 5.5
		root.add_child(lamp)
