extends Node3D
class_name OfficeCameraRig

## Touch-friendly orbit / pan / zoom / follow / focus camera controller for Android.
## Emits read-only raycast selection intents back to SardenaBridge.

signal entity_selected(kind: String, id: String)

var yaw: float = 0.55
var pitch: float = 0.72
var distance: float = 28.0
var focus_point: Vector3 = Vector3.ZERO
var _follow_node: Node3D = null
var _camera: Camera3D = null
var _touch_points: Dictionary = {}
var _last_pinch_dist: float = 0.0
var _last_pinch_center: Vector2 = Vector2.ZERO
var _drag_moved: bool = false

func _ready() -> void:
	_camera = Camera3D.new()
	_camera.fov = 48.0
	_camera.near = 0.2
	_camera.far = 180.0
	add_child(_camera)
	_apply_transform()

func reset_overview() -> void:
	_follow_node = null
	focus_point = Vector3.ZERO
	yaw = 0.55
	pitch = 0.72
	distance = 28.0

func focus_position(target: Vector3, zoom_dist: float = 14.0) -> void:
	_follow_node = null
	focus_point = target
	distance = clamp(zoom_dist, 7.0, 48.0)

func follow_node(node: Node3D) -> void:
	_follow_node = node
	distance = min(distance, 12.0)

func _process(delta: float) -> void:
	if _follow_node != null and is_instance_valid(_follow_node):
		focus_point = focus_point.lerp(_follow_node.global_position, min(1.0, delta * 5.0))
	_apply_transform()

func _apply_transform() -> void:
	if _camera == null:
		return
	var offset := Vector3(
		cos(pitch) * sin(yaw) * distance,
		sin(pitch) * distance,
		cos(pitch) * cos(yaw) * distance
	)
	_camera.global_position = focus_point + offset
	_camera.look_at(focus_point, Vector3.UP)

func _unhandled_input(event: InputEvent) -> void:
	if event is InputEventScreenTouch:
		var touch := event as InputEventScreenTouch
		if touch.pressed:
			_touch_points[touch.index] = touch.position
			_drag_moved = false
		else:
			if _touch_points.size() == 1 and not _drag_moved:
				_raycast_select(touch.position)
			_touch_points.erase(touch.index)
			if _touch_points.size() < 2:
				_last_pinch_dist = 0.0
				_last_pinch_center = Vector2.ZERO
	elif event is InputEventScreenDrag:
		var drag := event as InputEventScreenDrag
		_touch_points[drag.index] = drag.position
		_drag_moved = true
		if _touch_points.size() == 1:
			yaw -= drag.relative.x * 0.006
			pitch = clamp(pitch + drag.relative.y * 0.005, 0.30, 1.35)
		elif _touch_points.size() >= 2:
			var pts := _touch_points.values()
			var first := pts[0] as Vector2
			var second := pts[1] as Vector2
			var d := first.distance_to(second)
			var center := (first + second) * 0.5
			if _last_pinch_dist > 0.0:
				distance = clamp(distance - (d - _last_pinch_dist) * 0.06, 7.0, 56.0)
				var drag_delta := center - _last_pinch_center
				var camera_right := _camera.global_transform.basis.x
				var camera_up := _camera.global_transform.basis.y
				focus_point -= camera_right * drag_delta.x * distance * 0.0018
				focus_point += camera_up * drag_delta.y * distance * 0.0018
			_last_pinch_dist = d
			_last_pinch_center = center

func _raycast_select(screen_pos: Vector2) -> void:
	if _camera == null:
		return
	var from := _camera.project_ray_origin(screen_pos)
	var to := from + _camera.project_ray_normal(screen_pos) * 120.0
	var query := PhysicsRayQueryParameters3D.create(from, to)
	query.collide_with_areas = true
	query.collide_with_bodies = false
	var hit := get_world_3d().direct_space_state.intersect_ray(query)
	if hit.is_empty():
		return
	var collider: Object = hit.get("collider")
	if collider == null:
		return
	var kind := str(collider.get_meta("kind", ""))
	if kind == "EMPLOYEE":
		entity_selected.emit(kind, str(collider.get_meta("employee_id", "")))
	elif kind == "DEPARTMENT":
		entity_selected.emit(kind, str(collider.get_meta("department_id", "")))
