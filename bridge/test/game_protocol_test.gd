extends GdUnitTestSuite
## The game side encodes and decodes exactly the bytes in game_protocol_examples.txt, which the mod's tests read too.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const EXAMPLES_PATH := "res://test/game_protocol_examples.txt"

var _examples: Dictionary[String, PackedByteArray] = {}


func before() -> void:
	for line in FileAccess.get_file_as_string(EXAMPLES_PATH).split("\n"):
		var trimmed := line.strip_edges()
		if trimmed.is_empty() or trimmed.begins_with("#"):
			continue
		var parts := trimmed.split("=")
		_examples[parts[0].strip_edges()] = parts[1].strip_edges().hex_decode()


func test_hello_matches_the_example() -> void:
	assert_array(GameProtocol.encode_hello("abc123")).is_equal(_examples["hello"])


func test_welcome_matches_the_example() -> void:
	assert_dict(GameProtocol.decode(_examples["welcome"])).is_equal({&"type": GameProtocol.MessageType.WELCOME})


func test_a_welcome_with_a_payload_is_refused() -> void:
	assert_dict(GameProtocol.decode("020000006500".hex_decode())).is_empty()


func test_a_message_whose_length_disagrees_is_refused() -> void:
	assert_dict(GameProtocol.decode("0200000065".hex_decode())).is_empty()


func test_mesh_matches_the_example() -> void:
	var triangle := []
	triangle.resize(Mesh.ARRAY_MAX)
	triangle[Mesh.ARRAY_VERTEX] = PackedVector3Array([Vector3.ZERO, Vector3.RIGHT, Vector3.UP])
	triangle[Mesh.ARRAY_NORMAL] = PackedVector3Array([Vector3.BACK, Vector3.BACK, Vector3.BACK])
	triangle[Mesh.ARRAY_TEX_UV] = PackedVector2Array([Vector2.ZERO, Vector2.RIGHT, Vector2.DOWN])
	triangle[Mesh.ARRAY_COLOR] = PackedColorArray([Color.RED, Color(0, 1, 0), Color(0, 0, 1, 0.5)])
	triangle[Mesh.ARRAY_INDEX] = PackedInt32Array([0, 1, 2])
	var surfaces: Array[Array] = [triangle, []]
	assert_array(GameProtocol.encode_mesh(2, surfaces)).is_equal(_examples["mesh"])


func test_texture_matches_the_example() -> void:
	var rgba := PackedByteArray([0xff, 0, 0, 0x80, 0, 0xff, 0, 0xff])
	assert_array(GameProtocol.encode_texture(1, 2, 1, rgba)).is_equal(_examples["texture"])


func test_material_matches_the_example() -> void:
	var bytes := PackedByteArray()
	GameProtocol.write_material(bytes, 3, Color(1, 0.5, 0.25), 1, 1, 0.5, 2, 5, Vector2(2, 2), Vector2(0.5, 0))
	assert_array(bytes).is_equal(_examples["material"])


func test_object_matches_the_example() -> void:
	assert_array(GameProtocol.encode_object(7, 2, true, PackedInt32Array([3, -1]))).is_equal(_examples["object"])


func test_sprite_matches_the_example() -> void:
	var bytes := PackedByteArray()
	GameProtocol.write_sprite(bytes, 4, 1, Vector3.AXIS_Z, Rect2(-0.5, -0.25, 1, 0.5), Vector2(-0.5, 1), Vector2(1, 0),
			BaseMaterial3D.BILLBOARD_ENABLED)
	assert_array(bytes).is_equal(_examples["sprite"])


func test_instances_match_the_example() -> void:
	var floats := PackedFloat32Array([1, 0, 0, 1, 0, 1, 0, 2, 0, 0, 1, 3, 1, 0, 0, 1,
			0, 0, 1, 0, 0, 1, 0, 0, -1, 0, 0, -1, 1, 1, 1, 0.5])
	assert_array(GameProtocol.encode_instances(5, floats, 1)).is_equal(_examples["instances"])


func test_free_matches_the_example() -> void:
	assert_array(GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, 7)).is_equal(_examples["free"])


func test_transforms_match_the_example() -> void:
	var pool: Array[PackedByteArray] = []
	# A longer message first, so the example is written into an array that shrank.
	GameProtocol.transforms_buffer(pool, 3)
	var bytes := GameProtocol.transforms_buffer(pool, 2)
	GameProtocol.write_transform(bytes, 0, 7, Transform3D(Basis.IDENTITY, Vector3(1, 2, -3)))
	var quarter_turn := Basis(Vector3(0, 0, -1), Vector3.UP, Vector3.RIGHT)
	GameProtocol.write_transform(bytes, 1, 9, Transform3D(quarter_turn, Vector3(0.5, 0, 0)))
	assert_array(bytes).is_equal(_examples["transforms"])


func test_points_match_the_example() -> void:
	var bytes := PackedByteArray()
	# A longer message first, so the example is written into an array that shrank.
	GameProtocol.begin_points(bytes, 9, 3)
	GameProtocol.begin_points(bytes, 3, 2)
	var points := PackedVector3Array([Vector3(1, 2, -3), Vector3(0.5, 0, 0)])
	for i in points.size():
		for axis in 3:
			bytes.encode_float(GameProtocol.POINTS_FIRST_BYTE + i * 12 + axis * 4, points[i][axis])
	assert_array(bytes).is_equal(_examples["points"])


func test_block_regions_match_the_example() -> void:
	var bytes := PackedByteArray()
	# A longer message first, so the example is written into an array that shrank.
	for i in 3:
		GameProtocol.write_block_region(bytes, i, AABB(Vector3(9, 9, 9), Vector3.ONE))
	GameProtocol.write_block_region(bytes, 0, AABB(Vector3(-1, -3, -5), Vector3(4, 5, 5)))
	GameProtocol.write_block_region(bytes, 1, AABB(Vector3.ZERO, Vector3.ONE))
	GameProtocol.finish_block_regions(bytes, 2)
	assert_array(bytes).is_equal(_examples["block_regions"])


func test_block_shapes_match_the_example() -> void:
	var message := GameProtocol.decode(_examples["block_shapes"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.BLOCK_SHAPES)
	var shapes: Dictionary[int, PackedFloat32Array] = message[&"shapes"]
	assert_array(shapes.keys()).is_equal([0, 1])
	assert_array(shapes[0]).is_equal(PackedFloat32Array([0, 0, 0, 1, 1, 1]))
	assert_array(shapes[1]).is_equal(PackedFloat32Array([0, 0, 0, 1, 0.5, 1, 0, 0.5, 0.5, 1, 1, 1]))


func test_block_shapes_whose_count_runs_past_the_message_are_refused() -> void:
	var bytes := _examples["block_shapes"].duplicate()
	bytes.encode_u32(GameProtocol.HEADER_BYTES, 3)
	assert_dict(GameProtocol.decode(bytes)).is_empty()


func test_block_cells_match_the_example() -> void:
	var message := GameProtocol.decode(_examples["block_cells"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.BLOCK_CELLS)
	assert_array(message[&"cells"]).is_equal(PackedInt32Array([1, -1, -3, 0, -2, 5, 7, -1]))


func test_owner_matches_the_example() -> void:
	var message := GameProtocol.decode(_examples["owner"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.OWNER)
	assert_bool(message[&"present"]).is_true()
	var box: AABB = message[&"box"]
	assert_vector(box.position).is_equal_approx(Vector3(0.2, 0, 0.2), Vector3.ONE * 1e-6)
	assert_vector(box.end).is_equal_approx(Vector3(0.8, 1.8, 0.8), Vector3.ONE * 1e-6)
	assert_vector(message[&"lead"]).is_equal_approx(Vector3(0.5, 0.9, 0.5), Vector3.ONE * 1e-6)


func test_body_matches_the_example() -> void:
	var shapes: Array[Array] = [
		[GameProtocol.ShapeType.BOX, Transform3D(Basis.IDENTITY, Vector3(0, 0.5, 0)), PackedFloat32Array([1, 2, 3])],
		[GameProtocol.ShapeType.SPHERE, Transform3D.IDENTITY, PackedFloat32Array([0.5])],
	]
	assert_array(GameProtocol.encode_body(4, 0x80000001, GameProtocol.MOVING_RIGID_BODY, shapes)).is_equal(_examples["body"])
