extends RefCounted
class_name OfficeNavigation

## Deterministic, collision-aware grid routing for the generated office.
## Grid coordinates are world metres; all obstacles are derived from the current room layout.
const CELL := 0.60
const WORLD_SCALE := 2.4

var _grid: AStarGrid2D
var _world_w := 0.0
var _world_h := 0.0
var _cell_size := CELL

func rebuild(snapshot: Dictionary) -> void:
	_world_w = maxf(4.0, float(snapshot.get("worldWidth", 10.0)) * WORLD_SCALE)
	_world_h = maxf(4.0, float(snapshot.get("worldHeight", 10.0)) * WORLD_SCALE)
	# Scale cell size softly for very large headquarters so grid rebuild stays bounded on Android.
	var max_dim := maxf(_world_w, _world_h)
	_cell_size = maxf(CELL, max_dim / 120.0)
	_grid = AStarGrid2D.new()
	_grid.region = Rect2i(0, 0, clampi(ceili(_world_w / _cell_size), 2, 160), clampi(ceili(_world_h / _cell_size), 2, 160))
	_grid.cell_size = Vector2(_cell_size, _cell_size)
	_grid.diagonal_mode = AStarGrid2D.DIAGONAL_MODE_NEVER
	_grid.default_compute_heuristic = AStarGrid2D.HEURISTIC_MANHATTAN
	_grid.default_estimate_heuristic = AStarGrid2D.HEURISTIC_MANHATTAN
	_grid.update()

	for raw in snapshot.get("zones", []):
		if typeof(raw) != TYPE_DICTIONARY:
			continue
		var zone: Dictionary = raw
		_mark_zone_obstacles(zone)


func find_path(from_world: Vector3, to_world: Vector3) -> Array[Vector3]:
	var result: Array[Vector3] = []
	if _grid == null:
		result.append(to_world)
		return result

	var start := _world_to_cell(from_world)
	var finish := _world_to_cell(to_world)
	start = _nearest_walkable(start)
	finish = _nearest_walkable(finish)
	if start == Vector2i(-1, -1) or finish == Vector2i(-1, -1):
		result.append(to_world)
		return result

	var ids: Array[Vector2i] = _grid.get_id_path(start, finish)
	if ids.is_empty():
		result.append(to_world)
		return result
	for i in range(1, ids.size()):
		result.append(_cell_to_world(ids[i]))
	if result.is_empty() or result.back().distance_to(to_world) > 0.35:
		result.append(to_world)
	return result

func meeting_seat(zone: Dictionary, seat_index: int, participant_count: int) -> Vector3:
	var gx := float(zone.get("gx", 0.0))
	var gy := float(zone.get("gy", 0.0))
	var gw := float(zone.get("gw", 2.5))
	var gh := float(zone.get("gh", 2.0))
	var count := maxi(1, participant_count)
	var row := seat_index % 2
	var col := int(seat_index / 2)
	var per_side := maxi(1, ceili(float(count) / 2.0))
	var x_offset := (float(col) - float(per_side - 1) * 0.5) * minf(1.0, gw * 0.22)
	var z_offset := (0.32 if row == 0 else -0.32) * gh * WORLD_SCALE
	return _logical_to_world(gx + gw * 0.5 + x_offset / WORLD_SCALE, gy + gh * 0.5 + z_offset / WORLD_SCALE)

func collaboration_spot(zone: Dictionary, index: int, total: int) -> Vector3:
	var gx := float(zone.get("gx", 0.0))
	var gy := float(zone.get("gy", 0.0))
	var gw := float(zone.get("gw", 2.5))
	var gh := float(zone.get("gh", 2.0))
	var side := -1.0 if index % 2 == 0 else 1.0
	var lane := float(int(index / 2)) * 0.42
	return _logical_to_world(gx + gw * 0.5 + side * minf(gw * 0.22, 0.65) / WORLD_SCALE, gy + gh * 0.54 + lane / WORLD_SCALE)

func _mark_zone_obstacles(zone: Dictionary) -> void:
	var gx := float(zone.get("gx", 0.0)) * WORLD_SCALE
	var gy := float(zone.get("gy", 0.0)) * WORLD_SCALE
	var w := float(zone.get("gw", 2.5)) * WORLD_SCALE
	var h := float(zone.get("gh", 2.0)) * WORLD_SCALE
	var left := gx - _world_w * 0.5
	var top := gy - _world_h * 0.5
	_mark_segment(Vector2(left, top), Vector2(left, top + h))
	_mark_segment(Vector2(left + w, top), Vector2(left + w, top + h))
	_mark_segment(Vector2(left, top), Vector2(left + w, top))
	# Front wall has a real doorway gap in the middle.
	var door_half := minf(0.72, w * 0.18)
	_mark_segment(Vector2(left, top + h), Vector2(left + w * 0.5 - door_half, top + h))
	_mark_segment(Vector2(left + w * 0.5 + door_half, top + h), Vector2(left + w, top + h))

	var zone_type := str(zone.get("zoneType", "DEPARTMENT"))
	var furniture_center := Vector2(left + w * 0.5, top + h * 0.40)
	var furniture_w := minf(w * (0.48 if zone_type == "MEETING_ROOM" else 0.34), 2.1)
	var furniture_h := minf(h * 0.22, 0.9)
	_mark_rect(furniture_center - Vector2(furniture_w * 0.5, furniture_h * 0.5), furniture_center + Vector2(furniture_w * 0.5, furniture_h * 0.5))

func _mark_segment(a: Vector2, b: Vector2) -> void:
	var distance := a.distance_to(b)
	var steps := maxi(1, ceili(distance / (_cell_size * 0.45)))
	for i in range(steps + 1):
		var p := a.lerp(b, float(i) / float(steps))
		var id := _world_to_cell(Vector3(p.x, 0.0, p.y))
		if _grid.is_in_boundsv(id):
			_grid.set_point_solid(id, true)

func _mark_rect(a: Vector2, b: Vector2) -> void:
	var min_id := _world_to_cell(Vector3(a.x, 0.0, a.y))
	var max_id := _world_to_cell(Vector3(b.x, 0.0, b.y))
	for x in range(min_id.x, max_id.x + 1):
		for y in range(min_id.y, max_id.y + 1):
			var id := Vector2i(x, y)
			if _grid.is_in_boundsv(id):
				_grid.set_point_solid(id, true)

func _nearest_walkable(origin: Vector2i) -> Vector2i:
	if _grid.is_in_boundsv(origin) and not _grid.is_point_solid(origin):
		return origin
	for radius in range(1, 7):
		for x in range(-radius, radius + 1):
			for y in range(-radius, radius + 1):
				if absi(x) != radius and absi(y) != radius:
					continue
				var candidate := origin + Vector2i(x, y)
				if _grid.is_in_boundsv(candidate) and not _grid.is_point_solid(candidate):
					return candidate
	return Vector2i(-1, -1)

func _world_to_cell(pos: Vector3) -> Vector2i:
	return Vector2i(roundi((pos.x + _world_w * 0.5) / _cell_size), roundi((pos.z + _world_h * 0.5) / _cell_size))

func _cell_to_world(id: Vector2i) -> Vector3:
	return Vector3(float(id.x) * _cell_size - _world_w * 0.5, 0.05, float(id.y) * _cell_size - _world_h * 0.5)

func _logical_to_world(gx: float, gy: float) -> Vector3:
	return Vector3(gx * WORLD_SCALE - _world_w * 0.5, 0.05, gy * WORLD_SCALE - _world_h * 0.5)
