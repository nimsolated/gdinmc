extends GdUnitTestSuite
## The scene tracker sends the game's solid nodes and their changes, and frames that only move them allocate nothing.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const SceneTracker := preload("res://addons/gdinmc_bridge/game/scene_tracker.gd")
const ObjectTracker := preload("res://addons/gdinmc_bridge/game/object_tracker.gd")
const TRANSFORMS := GameProtocol.MessageType.TRANSFORMS
const BODY := GameProtocol.MessageType.BODY
## A BODY's flags byte, after the header, its id and its mask.
const BODY_FLAGS := 13
## A BODY's shape count, after its flags.
const BODY_SHAPE_COUNT := BODY_FLAGS + 1

var _connection: FakeConnection
var _tracker: SceneTracker


func after_test() -> void:
	_tracker = null
	_connection = null


func test_a_body_with_no_shapes_is_sent_with_none_and_its_moves() -> void:
	var bare: StaticBody3D = auto_free(StaticBody3D.new())
	get_tree().root.add_child(bare)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])
	assert_int(_connection.sent[0].decode_u32(BODY_SHAPE_COUNT)).is_zero()
	_connection.sent.clear()
	bare.position = Vector3(0, 7, 0)
	await _frames(1)
	assert_array(_types()).is_equal([TRANSFORMS])
	assert_array(_origin(_connection.sent[0], 0)).is_equal([0.0, 7.0, 0.0])


func test_a_body_that_leaves_the_tree_is_freed() -> void:
	var body := _box(Vector3.ZERO)
	_start()
	await _frames(3)
	_connection.sent.clear()
	body.queue_free()
	await _frames(3)
	assert_array(_connection.sent).is_equal([GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, 0)])


func test_only_a_moved_body_is_in_the_next_transforms() -> void:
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


func test_a_grid_map_is_one_body_sent_again_when_a_script_sets_a_cell() -> void:
	var library := MeshLibrary.new()
	library.create_item(0)
	library.set_item_shapes(0, [BoxShape3D.new(), Transform3D.IDENTITY])
	var grid: GridMap = auto_free(GridMap.new())
	grid.mesh_library = library
	grid.cell_size = Vector3.ONE
	grid.position = Vector3(10, 0, 0)
	grid.set_cell_item(Vector3i(2, 0, -1), 0)
	get_tree().root.add_child(grid)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])
	assert_int(_connection.sent[0].decode_u32(BODY_SHAPE_COUNT)).is_equal(1)
	# The cells' shapes are placed in the body, so TRANSFORMS carries only the GridMap's own place.
	assert_array(_origin(_connection.sent[1], 0)).is_equal([10.0, 0.0, 0.0])
	await _frames(2)
	_connection.sent.clear()
	grid.set_cell_item(Vector3i(0, 1, 0), 0)
	await _state_poll()
	assert_array(_types()).is_equal([BODY])
	assert_int(_last(BODY).decode_u32(BODY_SHAPE_COUNT)).is_equal(2)
	_connection.sent.clear()
	grid.set_cell_item(Vector3i(0, 1, 0), -1)
	await _state_poll()
	assert_array(_types()).is_equal([BODY])
	assert_int(_last(BODY).decode_u32(BODY_SHAPE_COUNT)).is_equal(1)


func test_a_csg_tree_is_one_body_that_takes_its_shape_once_built() -> void:
	var box: CSGBox3D = auto_free(CSGBox3D.new())
	var hole := CSGBox3D.new()
	hole.operation = CSGShape3D.OPERATION_SUBTRACTION
	hole.size = Vector3(0.5, 0.5, 2)
	box.add_child(hole)
	box.use_collision = true
	get_tree().root.add_child(box)
	_start()
	await _state_poll()
	for message in _connection.sent:
		if message[4] == BODY:
			assert_int(message.decode_u32(5)).is_equal(0)
	# Godot builds a CSG mesh a frame after the tree, so the root's first BODY may have no shape.
	assert_int(_last(BODY).decode_u32(BODY_SHAPE_COUNT)).is_equal(1)
	_connection.sent.clear()
	# A smaller hole no longer goes through the box, so the rebuilt root collides with other triangles.
	hole.size = Vector3(0.5, 0.5, 0.5)
	assert_bool(await _until_sent(BODY)).is_true()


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


func test_a_body_s_changed_or_disabled_shape_is_sent_again() -> void:
	var wall: StaticBody3D = _body(StaticBody3D.new())
	_start()
	await _frames(1)
	_connection.sent.clear()
	var shape := wall.get_child(0) as CollisionShape3D
	(shape.shape as BoxShape3D).size = Vector3(2, 2, 2)
	assert_bool(await _until_sent(BODY)).is_true()
	# After the id, mask, flags and shape count, the shape's type, transform and value count.
	assert_float(_last(BODY).decode_float(GameProtocol.HEADER_BYTES + 13 + 1 + 48 + 4)).is_equal(2.0)
	_connection.sent.clear()
	shape.disabled = true
	assert_bool(await _until_sent(BODY)).is_true()
	assert_int(_last(BODY).decode_u32(BODY_SHAPE_COUNT)).is_zero()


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


func test_a_body_in_a_subviewport_of_the_root_s_world_is_sent_at_its_global_transform() -> void:
	# A SubViewport is not a Node3D, so the body's global transform, the one Godot places it with, skips the holder's.
	var holder: Node3D = auto_free(Node3D.new())
	holder.position = Vector3(100, 0, 0)
	var viewport := SubViewport.new()
	holder.add_child(viewport)
	var body := StaticBody3D.new()
	body.add_child(_box_shape())
	body.position = Vector3(1, 2, 3)
	viewport.add_child(body)
	get_tree().root.add_child(holder)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])
	assert_vector(body.global_position).is_equal(Vector3(1, 2, 3))
	assert_array(_origin(_connection.sent[1], 0)).is_equal([1.0, 2.0, 3.0])


func test_a_subviewport_with_a_world_of_its_own_is_left_out() -> void:
	_start()
	var viewport: SubViewport = auto_free(SubViewport.new())
	viewport.own_world_3d = true
	var body := StaticBody3D.new()
	body.add_child(_box_shape())
	viewport.add_child(body)
	get_tree().root.add_child(viewport)
	await _frames(2)
	assert_array(_connection.sent).is_empty()
	# Dropping its world brings the body into the root's.
	viewport.own_world_3d = false
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])


func test_a_subviewport_that_takes_a_world_of_its_own_frees_its_body_until_it_drops_it() -> void:
	var viewport: SubViewport = auto_free(SubViewport.new())
	var body := StaticBody3D.new()
	body.add_child(_box_shape())
	viewport.add_child(body)
	get_tree().root.add_child(viewport)
	_start()
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])
	_connection.sent.clear()
	viewport.own_world_3d = true
	await _frames(1)
	assert_array(_connection.sent).is_equal([GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, 0)])
	_connection.sent.clear()
	viewport.own_world_3d = false
	await _frames(1)
	assert_array(_types()).is_equal([BODY, TRANSFORMS])
	assert_int(body.get_children(true).filter(func(child: Node) -> bool: return child is ObjectTracker).size()).is_equal(1)


## Frames are driven by hand for 150 ms, so the 20-a-second state poll runs at least twice inside the measured block. The
## peak catches an allocation freed again before the next frame; arming puts usage at the peak so any allocation raises it.
func test_frames_that_only_move_bodies_allocate_nothing() -> void:
	for i in 20:
		_box(Vector3(i, 0, 0))
	# Polled too: a CSG root's mesh.
	get_tree().root.add_child(auto_free(CSGBox3D.new()))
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


## A StaticBody3D with a unit box shape at [param position].
func _box(position: Vector3) -> StaticBody3D:
	var body := StaticBody3D.new()
	body.position = position
	return _body(body) as StaticBody3D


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
