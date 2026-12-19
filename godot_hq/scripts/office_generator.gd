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
