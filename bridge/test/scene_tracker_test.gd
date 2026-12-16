extends GdUnitTestSuite
## The scene tracker sends the game's drawn nodes and solid nodes and their changes, and frames that only move them
## allocate nothing.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const SceneTracker := preload("res://addons/gdinmc_bridge/game/scene_tracker.gd")
const MESH := GameProtocol.MessageType.MESH
const TEXTURE := GameProtocol.MessageType.TEXTURE
const OBJECT := GameProtocol.MessageType.OBJECT
const SPRITE := GameProtocol.MessageType.SPRITE
const INSTANCES := GameProtocol.MessageType.INSTANCES
const FREE := GameProtocol.MessageType.FREE
const TRANSFORMS := GameProtocol.MessageType.TRANSFORMS
const BODY := GameProtocol.MessageType.BODY
const POINTS := GameProtocol.MessageType.POINTS
## A BODY's flags byte, after the header, its id and its mask.
const BODY_FLAGS := 13

var _mesh := BoxMesh.new()
var _connection: FakeConnection
var _tracker: SceneTracker


func after_test() -> void:
	_tracker = null
	_connection = null


func test_an_added_node_sends_its_mesh_object_and_first_transform_together() -> void:
	_start()
	_box(Vector3(1, 2, 3))
	await _frames(1)
	assert_array(_types()).is_equal([MESH, OBJECT, TRANSFORMS])
	assert_array(_connection.sent[1]).is_equal(GameProtocol.encode_object(0, 0, true, PackedInt32Array([-1])))
	assert_array(_moved_ids()).is_equal([0])
	assert_float(_connection.sent[2].decode_float(9 + 44)).is_equal(2.0)


func test_a_freed_node_sends_free_for_it_and_its_last_mesh() -> void:
	var node := _box(Vector3.ZERO)
	_start()
	await _frames(3)
	_connection.sent.clear()
	node.queue_free()
	await _frames(3)
	assert_array(_connection.sent).is_equal([
		GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, 0),
		GameProtocol.encode_free(GameProtocol.FreeKind.MESH, 0),
	])


func test_only_a_moved_node_is_in_the_next_transforms() -> void:
	var moved := _box(Vector3.ZERO)
	_box(Vector3.ONE)
	_start()
	await _frames(3)
	_connection.sent.clear()
	moved.position = Vector3(4, 5, 6)
	await _frames(3)
	assert_array(_types()).is_equal([TRANSFORMS])
	assert_array(_moved_ids()).is_equal([0])
	assert_float(_connection.sent[0].decode_float(9 + 48)).is_equal(6.0)


func test_a_backlog_holds_transforms_back_and_the_next_carries_the_newest_places() -> void:
	var moved := _box(Vector3.ZERO)
	_box(Vector3.ONE)
	_start()
	await _frames(3)
	_connection.sent.clear()
	_connection.stuck = true
	moved.position = Vector3(1, 0, 0)
	await _frames(2)
	moved.position = Vector3(4, 5, 6)
	await _frames(2)
	assert_array(_connection.sent).is_empty()
	_connection.stuck = false
	await _frames(1)
	assert_array(_types()).is_equal([TRANSFORMS])
	assert_array(_moved_ids()).is_equal([0])
	assert_array(_origin(_connection.sent[0], 0)).is_equal([4.0, 5.0, 6.0])


func test_hiding_a_node_sends_its_object_again() -> void:
	var node := _box(Vector3.ZERO)
	_start()
	await _frames(3)
	_connection.sent.clear()
	node.visible = false
	await _frames(3)
	assert_array(_connection.sent).is_equal([GameProtocol.encode_object(0, 0, false, PackedInt32Array([-1]))])


func test_a_grid_map_sends_a_cell_set_by_script_at_its_place_and_frees_a_cleared_one() -> void:
	var library := MeshLibrary.new()
	library.create_item(0)
	library.set_item_mesh(0, _mesh)
	var grid: GridMap = auto_free(GridMap.new())
	grid.mesh_library = library
	grid.cell_size = Vector3.ONE
	grid.position = Vector3(10, 0, 0)
	grid.set_cell_item(Vector3i(2, 0, -1), 0)
	get_tree().root.add_child(grid)
	_start()
	await _frames(1)
	# The cells draw, and the GridMap collides through an id of its own.
	assert_array(_types()).is_equal([MESH, OBJECT, BODY, TRANSFORMS])
	assert_int(_connection.sent[2].decode_u32(5)).is_equal(1)
	# A cell's centre: the GridMap's place, plus the cell times its size, plus half a cell.
	assert_array(_origin(_connection.sent[3], 0)).is_equal([12.5, 0.5, -0.5])
	await _frames(2)
	_connection.sent.clear()
	grid.set_cell_item(Vector3i(0, 1, 0), 0)
	await _state_poll()
	assert_array(_types()).is_equal([OBJECT, TRANSFORMS])
	assert_array(_moved_ids()).is_equal([0, 2])
	assert_array(_origin(_connection.sent[1], 1)).is_equal([10.5, 1.5, 0.5])
	_connection.sent.clear()
	grid.set_cell_item(Vector3i(0, 1, 0), -1)
	await _state_poll()
	assert_array(_connection.sent[0]).is_equal(GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, 2))
	assert_array(_types()).is_equal([FREE, TRANSFORMS])


func test_a_csg_tree_is_one_object_that_takes_its_mesh_once_built() -> void:
	var box: CSGBox3D = auto_free(CSGBox3D.new())
	var hole := CSGBox3D.new()
	hole.operation = CSGShape3D.OPERATION_SUBTRACTION
	hole.size = Vector3(0.5, 0.5, 2)
	box.add_child(hole)
	box.use_collision = true
	get_tree().root.add_child(box)
	_start()
	await _state_poll()
	var last_object := PackedByteArray()
	var bodies: Array[PackedByteArray] = []
	for message in _connection.sent:
		if message[4] == OBJECT:
			assert_int(message.decode_u32(5)).is_equal(0)
			last_object = message
		elif message[4] == BODY:
			# The root collides through an id of its own.
			assert_int(message.decode_u32(5)).is_equal(1)
			bodies.push_back(message)
	# Godot builds a CSG mesh a frame after the tree, so the object's first OBJECT names none.
	assert_int(last_object.decode_s32(9)).is_greater_equal(0)
	assert_int(bodies.size()).is_greater(0)
	_connection.sent.clear()
	# A smaller hole no longer goes through the box, so the rebuilt root collides with other triangles.
	hole.size = Vector3(0.5, 0.5, 0.5)
	assert_bool(await _until_sent(BODY)).is_true()


func test_a_frame_shown_before_sends_only_its_sprite_and_a_new_billboard_mode_sends_it_again() -> void:
	var frames := SpriteFrames.new()
	frames.add_frame(&"default", _gradient(8, 8))
	frames.add_frame(&"default", _gradient(16, 8))
	var sprite: AnimatedSprite3D = auto_free(AnimatedSprite3D.new())
	sprite.sprite_frames = frames
	sprite.billboard = BaseMaterial3D.BILLBOARD_ENABLED
	get_tree().root.add_child(sprite)
	_start()
	await _frames(3)
	_connection.sent.clear()
	sprite.frame = 1
	sprite.frame = 0
	assert_array(_types()).is_equal([TEXTURE, SPRITE, SPRITE])
	_connection.sent.clear()
	sprite.frame = 1
	assert_array(_types()).is_equal([SPRITE])
	assert_int(_connection.sent[0].size()).is_equal(47)
	_connection.sent.clear()
	# A sprite's billboard mode changes with no signal, so the state poll finds it.
	sprite.billboard = BaseMaterial3D.BILLBOARD_FIXED_Y
	assert_bool(await _until_sent(SPRITE)).is_true()
	assert_int(_last(SPRITE)[46]).is_equal(BaseMaterial3D.BILLBOARD_FIXED_Y)


func test_a_multimesh_sends_its_instances_and_again_when_its_buffer_changes() -> void:
	var multimesh := MultiMesh.new()
	multimesh.transform_format = MultiMesh.TRANSFORM_3D
	multimesh.mesh = _mesh
	multimesh.instance_count = 3
	var buffer := PackedFloat32Array()
	buffer.resize(3 * 12)
	multimesh.buffer = buffer
	var node: MultiMeshInstance3D = auto_free(MultiMeshInstance3D.new())
	node.multimesh = multimesh
	get_tree().root.add_child(node)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([MESH, OBJECT, INSTANCES, TRANSFORMS])
	assert_int(_connection.sent[2].decode_u32(9)).is_equal(3)
	await _frames(2)
	_connection.sent.clear()
	buffer[3] = 5.0
	multimesh.buffer = buffer
	await _state_poll()
	assert_array(_types()).is_equal([INSTANCES])
func test_a_moving_rigid_body_is_flagged_and_a_frozen_one_is_not() -> void:
	_body(RigidBody3D.new())
	var frozen: RigidBody3D = _body(RigidBody3D.new())
	frozen.freeze = true
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([BODY, BODY, TRANSFORMS])
	assert_int(_connection.sent[0][BODY_FLAGS]).is_equal(GameProtocol.MOVING_RIGID_BODY)
	assert_int(_connection.sent[1][BODY_FLAGS]).is_equal(0)
	_connection.sent.clear()
	frozen.freeze = false
	assert_bool(await _until_sent(BODY)).is_true()
	assert_int(_last(BODY).decode_u32(5)).is_equal(1)
	assert_int(_last(BODY)[BODY_FLAGS]).is_equal(GameProtocol.MOVING_RIGID_BODY)


func test_a_body_s_changed_shape_is_sent_again() -> void:
	var wall: StaticBody3D = _body(StaticBody3D.new())
	_start()
	await _frames(1)
	_connection.sent.clear()
	((wall.get_child(0) as CollisionShape3D).shape as BoxShape3D).size = Vector3(2, 2, 2)
	assert_bool(await _until_sent(BODY)).is_true()
	# After the id, mask, flags and shape count, the shape's type, transform and value count.
	assert_float(_last(BODY).decode_float(GameProtocol.HEADER_BYTES + 13 + 1 + 48 + 4)).is_equal(2.0)


func test_an_area_and_gdinmc_s_own_bodies_are_not_sent() -> void:
	_body(Area3D.new())
	var own: Node3D = auto_free(Node3D.new())
	var inside := StaticBody3D.new()
	inside.add_child(_box_shape())
	own.add_child(inside)
	get_tree().root.add_child(own)
	_connection = FakeConnection.new()
	_tracker = SceneTracker.new(get_tree(), _connection, own)
	await _frames(2)
	assert_array(_connection.sent).is_empty()


func test_a_node_in_a_subviewport_of_the_root_s_world_is_sent_at_its_global_transform() -> void:
	# A SubViewport is not a Node3D, so the box's global transform, the one Godot draws it with, skips the holder's.
	var holder: Node3D = auto_free(Node3D.new())
	holder.position = Vector3(100, 0, 0)
	var viewport := SubViewport.new()
	holder.add_child(viewport)
	var node := MeshInstance3D.new()
	node.mesh = _mesh
	node.position = Vector3(1, 2, 3)
	viewport.add_child(node)
	get_tree().root.add_child(holder)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([MESH, OBJECT, TRANSFORMS])
	assert_vector(node.global_position).is_equal(Vector3(1, 2, 3))
	assert_array(_origin(_connection.sent[2], 0)).is_equal([1.0, 2.0, 3.0])


func test_a_subviewport_with_a_world_of_its_own_is_left_out() -> void:
	_start()
	var viewport: SubViewport = auto_free(SubViewport.new())
	viewport.own_world_3d = true
	var node := MeshInstance3D.new()
	node.mesh = _mesh
	viewport.add_child(node)
	var body := StaticBody3D.new()
	body.add_child(_box_shape())
	viewport.add_child(body)
	get_tree().root.add_child(viewport)
	await _frames(2)
	assert_array(_connection.sent).is_empty()


## A sphere's vertices do not come in the order of its points in the physics server, on either engine.
func test_a_soft_body_sends_each_vertex_where_its_point_is_in_the_game_s_space() -> void:
	var start := Transform3D(Basis(Vector3(1, 1, 0).normalized(), 0.7), Vector3(1, 2, 3))
	var plane := PlaneMesh.new()
	plane.subdivide_width = 3
	plane.subdivide_depth = 3
	var sphere := SphereMesh.new()
	sphere.radial_segments = 8
	sphere.rings = 4
	var bodies: Array[SoftBody3D] = []
	for mesh: Mesh in [plane, BoxMesh.new(), sphere]:
		var body: SoftBody3D = auto_free(SoftBody3D.new())
		body.mesh = mesh
		body.transform = start
		get_tree().root.add_child(body)
		bodies.append(body)
	_start()
	for id in bodies.size():
		var points := await _until_points(id)
		var rest: PackedVector3Array = bodies[id].mesh.surface_get_arrays(0)[Mesh.ARRAY_VERTEX]
		assert_int(points.decode_u32(GameProtocol.HEADER_BYTES + 4)).is_equal(rest.size())
		# Gravity has moved every point by the same amount by then, more after a slow frame's catch-up steps; a vertex given
		# another's point would be off by a good part of the mesh.
		var fall := _point(points, 0) - start * rest[0]
		var worst := 0.0
		for v in rest.size():
			worst = maxf(worst, _point(points, v).distance_to(start * rest[v] + fall))
		assert_float(worst).is_less(0.01)


func test_a_still_soft_body_sends_its_points_once_and_again_after_its_object() -> void:
	var body: SoftBody3D = auto_free(SoftBody3D.new())
	body.mesh = PlaneMesh.new()
	# Each of its four points pinned, so it holds still.
	body.pinned_points = PackedInt32Array([0, 1, 2, 3])
	get_tree().root.add_child(body)
	_start()
	assert_bool((await _until_points(0)).is_empty()).is_false()
	_connection.sent.clear()
	for i in 3:
		await get_tree().physics_frame
	await _frames(1)
	assert_array(_types()).not_contains([POINTS])
	body.visible = false
	await _frames(1)
	# A soft body sets its own transform again as it simulates, so a TRANSFORMS may go too.
	assert_array(_types().filter(func(type: int) -> bool: return type != TRANSFORMS)).is_equal([OBJECT, POINTS])


func test_a_backlog_holds_points_back_until_minecraft_reads_again() -> void:
	var body: SoftBody3D = auto_free(SoftBody3D.new())
	body.mesh = PlaneMesh.new()
	get_tree().root.add_child(body)
	_start()
	assert_bool((await _until_points(0)).is_empty()).is_false()
	_connection.stuck = true
	_connection.sent.clear()
	# Falling, its points move at every step.
	for i in 3:
		await get_tree().physics_frame
	await _frames(1)
	assert_array(_connection.sent).is_empty()
	_connection.stuck = false
	assert_bool((await _until_points(0)).is_empty()).is_false()


## Frames are driven by hand for 150 ms, so the 20-a-second state poll runs at least twice inside the measured block. The
## peak catches an allocation freed again before the next frame; arming puts usage at the peak so any allocation raises it.
func test_frames_that_only_move_objects_allocate_nothing() -> void:
	var material := StandardMaterial3D.new()
	material.albedo_texture = ImageTexture.create_from_image(Image.create(4, 4, false, Image.FORMAT_RGBA8))
	for i in 20:
		_box(Vector3(i, 0, 0)).material_override = material
	# Polled too: a sprite's look and frame, and a CSG root's mesh.
	var sprite: Sprite3D = auto_free(Sprite3D.new())
	sprite.texture = material.albedo_texture
	get_tree().root.add_child(sprite)
	get_tree().root.add_child(auto_free(CSGBox3D.new()))
	# At the identity from the start, so it is read every hand-driven frame below, which has no physics step, as if each had one.
	var soft_body: SoftBody3D = auto_free(SoftBody3D.new())
	soft_body.mesh = PlaneMesh.new()
	get_tree().root.add_child(soft_body)
	_start()
	_connection.keep = false
	_tracker.flush()
	var ids := PackedInt32Array(range(20))
	_move_for(ids, 100_000)
	var padding := _arm()
	var usage := OS.get_static_memory_usage()
	var peak := OS.get_static_memory_peak_usage()
	var sent := _connection.count
	var frames_that_changed_usage := _move_for(ids, 150_000)
	# Read before any assert, which allocates.
	var peak_after := OS.get_static_memory_peak_usage()
	var usage_after := OS.get_static_memory_usage()
	# The control: the same check sees a 16-byte array that lives for one call.
	_allocate_briefly()
	var peak_after_control := OS.get_static_memory_peak_usage()
	assert_int(frames_that_changed_usage).is_zero()
	assert_int(peak_after).is_equal(peak)
	assert_int(usage_after).is_equal(usage)
	assert_int(peak_after_control).is_greater_equal(peak + 16)
	assert_int(_connection.count).is_greater(sent)
	assert_int(padding.size()).is_greater(0)


func _start() -> void:
	_connection = FakeConnection.new()
	_tracker = SceneTracker.new(get_tree(), _connection)


func _box(position: Vector3) -> MeshInstance3D:
	var node: MeshInstance3D = auto_free(MeshInstance3D.new())
	node.mesh = _mesh
	node.position = position
	get_tree().root.add_child(node)
	return node


func _gradient(width: int, height: int) -> GradientTexture2D:
	var texture := GradientTexture2D.new()
	texture.gradient = Gradient.new()
	texture.width = width
	texture.height = height
	return texture


## Waits past one state poll and the flush after it.
func _state_poll() -> void:
	await get_tree().create_timer(2.0 / SceneTracker.STATE_POLLS_PER_SECOND).timeout
	await _frames(1)


func _origin(transforms: PackedByteArray, entry: int) -> Array[float]:
	var at := 9 + entry * GameProtocol.TRANSFORM_ENTRY_BYTES + 40
	return [transforms.decode_float(at), transforms.decode_float(at + 4), transforms.decode_float(at + 8)]
## Adds [param body] with a unit box shape.
func _body(body: CollisionObject3D) -> CollisionObject3D:
	body.add_child(_box_shape())
	get_tree().root.add_child(auto_free(body))
	return body


func _box_shape() -> CollisionShape3D:
	var shape := CollisionShape3D.new()
	shape.shape = BoxShape3D.new()
	return shape


## Waits frames, a poll's worth of time at most a few times over, until a message of [param type] went.
func _until_sent(type: int) -> bool:
	var end := Time.get_ticks_msec() + 500
	while Time.get_ticks_msec() < end:
		await get_tree().process_frame
		if _types().has(type):
			return true
	return false


## Waits until a POINTS for object [param id] went and returns the first, or an empty array after half a second.
func _until_points(id: int) -> PackedByteArray:
	var end := Time.get_ticks_msec() + 500
	while Time.get_ticks_msec() < end:
		for message in _connection.sent:
			if message[4] == POINTS and message.decode_u32(GameProtocol.HEADER_BYTES) == id:
				return message
		await get_tree().process_frame
	return PackedByteArray()


func _point(points: PackedByteArray, vertex: int) -> Vector3:
	var at := GameProtocol.POINTS_FIRST_BYTE + vertex * 12
	return Vector3(points.decode_float(at), points.decode_float(at + 4), points.decode_float(at + 8))


func _frames(count: int) -> void:
	for i in count:
		await get_tree().process_frame


## Marks every object moved and sends a frame, until [param usec] passed. Returns how many frames changed the memory in use.
func _move_for(ids: PackedInt32Array, usec: int) -> int:
	var usage := OS.get_static_memory_usage()
	var changed := 0
	var end := Time.get_ticks_usec() + usec
	while Time.get_ticks_usec() < end:
		for id in ids:
			_tracker.mark_moved(id)
		_tracker._points_frame = -1
		_tracker.flush()
		if OS.get_static_memory_usage() != usage:
			changed += 1
	return changed


func _arm() -> PackedByteArray:
	var padding := PackedByteArray()
	padding.resize(OS.get_static_memory_peak_usage() - OS.get_static_memory_usage() + 64)
	return padding


func _allocate_briefly() -> void:
	var bytes := PackedByteArray()
	bytes.resize(16)


func _types() -> Array[int]:
	var types: Array[int] = []
	for message in _connection.sent:
		types.append(message[4])
	return types


func _last(type: int) -> PackedByteArray:
	for i in range(_connection.sent.size() - 1, -1, -1):
		if _connection.sent[i][4] == type:
			return _connection.sent[i]
	return PackedByteArray()


func _moved_ids() -> Array[int]:
	var ids: Array[int] = []
	for message in _connection.sent:
		if message[4] == TRANSFORMS:
			for i in message.decode_u32(5):
				ids.append(message.decode_u32(9 + i * GameProtocol.TRANSFORM_ENTRY_BYTES))
	return ids


class FakeConnection extends "res://addons/gdinmc_bridge/game/game_connection.gd":
	var sent: Array[PackedByteArray] = []
	## Off for the allocation check, which must see only the tracker's own work.
	var keep := true
	var count := 0
	## A Minecraft that reads too slowly.
	var stuck := false

	func backlogged() -> bool:
		return stuck

	func send(bytes: PackedByteArray) -> void:
		count += 1
		if keep:
			sent.append(bytes.duplicate())
