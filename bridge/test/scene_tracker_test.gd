extends GdUnitTestSuite
## The scene tracker sends the game's MeshInstance3D nodes and their changes, and frames that only move them allocate nothing.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const SceneTracker := preload("res://addons/gdinmc_bridge/game/scene_tracker.gd")
const MESH := GameProtocol.MessageType.MESH
const OBJECT := GameProtocol.MessageType.OBJECT
const TRANSFORMS := GameProtocol.MessageType.TRANSFORMS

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


func test_hiding_a_node_sends_its_object_again() -> void:
	var node := _box(Vector3.ZERO)
	_start()
	await _frames(3)
	_connection.sent.clear()
	node.visible = false
	await _frames(3)
	assert_array(_connection.sent).is_equal([GameProtocol.encode_object(0, 0, false, PackedInt32Array([-1]))])


## Frames are driven by hand for 150 ms, so the 20-a-second state poll runs at least twice inside the measured block. The
## peak catches an allocation freed again before the next frame; arming puts usage at the peak so any allocation raises it.
func test_frames_that_only_move_objects_allocate_nothing() -> void:
	var material := StandardMaterial3D.new()
	material.albedo_texture = ImageTexture.create_from_image(Image.create(4, 4, false, Image.FORMAT_RGBA8))
	for i in 20:
		_box(Vector3(i, 0, 0)).material_override = material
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

	func send(bytes: PackedByteArray) -> void:
		count += 1
		if keep:
			sent.append(bytes.duplicate())
