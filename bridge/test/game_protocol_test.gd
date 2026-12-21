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
	assert_dict(GameProtocol.decode(_examples["welcome"])).is_equal({&"type": GameProtocol.MessageType.WELCOME, &"game": 3})


func test_a_welcome_without_its_game_is_refused() -> void:
	assert_dict(GameProtocol.decode("0100000065".hex_decode())).is_empty()


func test_view_hello_matches_the_example() -> void:
	assert_array(GameProtocol.encode_view_hello("abc123", 3, 0x000a0b2c, 4242)).is_equal(_examples["view_hello"])


func test_a_message_whose_length_disagrees_is_refused() -> void:
	assert_dict(GameProtocol.decode("0200000065".hex_decode())).is_empty()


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


func test_block_regions_match_the_example() -> void:
	var bytes := PackedByteArray()
	# A longer message first, so the example is written into an array that shrank.
	for i in 3:
		GameProtocol.write_block_region(bytes, i, AABB(Vector3(9, 9, 9), Vector3.ONE), 9)
	GameProtocol.write_block_region(bytes, 0, AABB(Vector3(-1, -3, -5), Vector3(4, 5, 5)), 7)
	GameProtocol.write_block_region(bytes, 1, AABB(Vector3.ZERO, Vector3.ONE), 0xfffffffe)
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


func test_casters_match_the_example() -> void:
	assert_array(GameProtocol.encode_casters(true)).is_equal(_examples["casters"])
	assert_array(GameProtocol.encode_casters(false)).is_equal("020000001000".hex_decode())


func test_caster_cubes_match_the_example() -> void:
	var message := GameProtocol.decode(_examples["caster_cubes"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.CASTER_CUBES)
	assert_int(message[&"count"]).is_equal(2)
	assert_array(message[&"transforms"]).is_equal(PackedFloat32Array([1, 0, 0, 1.25, 0, 1, 0, -1.125, 0, 0, 1, -2,
			1, 0, 0, -1.75, 0, 1, 0, -0.125, 0, 0, 1, 0]))
	# A count that does not fit the length is malformed.
	var short := _examples["caster_cubes"].slice(0, GameProtocol.HEADER_BYTES + 4 + GameProtocol.CASTER_CUBE_BYTES)
	short.encode_u32(0, short.size() - 4)
	assert_dict(GameProtocol.decode(short)).is_empty()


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

func test_query_matches_the_example() -> void:
	var bytes := PackedByteArray()
	GameProtocol.write_query(bytes, 7, GameProtocol.QueryKind.BLOCK, Vector3(1.5, -2, 0.25))
	assert_array(bytes).is_equal(_examples["query"])


func test_a_saved_data_query_matches_the_example() -> void:
	var bytes := PackedByteArray()
	GameProtocol.write_saved_data_query(bytes, 11, 42)
	assert_array(bytes).is_equal(_examples["query_saved_data"])


func test_strings_match_the_example() -> void:
	var message := GameProtocol.decode(_examples["strings"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.STRINGS)
	assert_int(message[&"first"]).is_equal(1)
	assert_array(message[&"texts"]).is_equal(PackedStringArray(["minecraft:oak_stairs", "facing", "east",
			"minecraft:overworld", "minecraft:plains"]))


func test_strings_whose_count_runs_past_the_message_are_refused() -> void:
	var bytes := _examples["strings"].duplicate()
	bytes.encode_u32(GameProtocol.HEADER_BYTES + 4, 6)
	assert_dict(GameProtocol.decode(bytes)).is_empty()


func test_world_matches_the_example() -> void:
	assert_dict(GameProtocol.decode(_examples["world"])).is_equal({
		&"type": GameProtocol.MessageType.WORLD,
		&"tick": 1234,
		&"flags": 0,
		&"time_of_day": 6000,
		&"day": 3,
		&"rain": 0.5,
		&"thunder": 0.25,
		&"dimension": 4,
		&"volume": 0.75,
		&"brightness": 0.5,
	})


func test_placement_matches_the_example_and_a_cut_one_is_dropped() -> void:
	var placement: PackedByteArray = _examples["placement"]
	assert_dict(GameProtocol.decode(placement)).is_equal({
		&"type": GameProtocol.MessageType.PLACEMENT,
		&"corner": Vector3i(10, -59, -5),
		&"cell_origin": Vector3(-0.25, -0.625, -0.5),
		&"turns": 2,
	})
	var cut := placement.slice(0, placement.size() - 1)
	cut.encode_u32(0, cut.size() - 4)
	assert_dict(GameProtocol.decode(cut)).is_empty()


func test_entities_match_the_example_and_come_whole_for_the_world_to_read() -> void:
	var message := GameProtocol.decode(_examples["entities"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.ENTITIES)
	assert_array(message[&"bytes"]).is_equal(_examples["entities"])


func test_entities_that_run_past_the_message_or_carry_an_unknown_group_are_refused() -> void:
	var more := _examples["entities"].duplicate()
	more.encode_u32(GameProtocol.HEADER_BYTES, 3)
	assert_dict(GameProtocol.decode(more)).is_empty()
	# Entity 5's passenger count, after its id, mask, SPAWN, MOVE, STATE, vehicle and leash holder.
	var passengers := _examples["entities"].duplicate()
	passengers[GameProtocol.HEADER_BYTES + 4 + 8 + 22 + 36 + 18 + 8] = 200
	assert_dict(GameProtocol.decode(passengers)).is_empty()
	var unknown := _examples["entities"].duplicate()
	unknown.encode_u32(GameProtocol.HEADER_BYTES + 8, 0x7FD | 1 << 14)
	assert_dict(GameProtocol.decode(unknown)).is_empty()
	var gone_moving := _examples["entities"].duplicate()
	gone_moving.encode_u32(gone_moving.size() - 4, GameProtocol.EntityGroup.GONE | GameProtocol.EntityGroup.MOVE)
	assert_dict(GameProtocol.decode(gone_moving)).is_empty()
	var cut := _examples["entities"].slice(0, -1)
	cut.encode_u32(0, cut.size() - 4)
	assert_dict(GameProtocol.decode(cut)).is_empty()


func test_entities_whose_items_run_past_the_message_or_name_a_slot_past_the_last_are_refused() -> void:
	# Entity 5's EQUIPMENT, after its id, mask, SPAWN, MOVE, STATE, LINKS with one passenger, NAME "Steve" and LIVING.
	const EQUIPMENT_AT := GameProtocol.HEADER_BYTES + 4 + 8 + 22 + 36 + 18 + 13 + 10 + 17
	# Its INVENTORY, after EQUIPMENT with the sword and five empty slots, ATTRIBUTES with one and PLAYER "Steve".
	const INVENTORY_AT := EQUIPMENT_AT + 1 + 62 + 5 + 2 + 12 + 2 + 5 + 22
	var seventh_slot := _examples["entities"].duplicate()
	seventh_slot[EQUIPMENT_AT] = 0x7F
	assert_dict(GameProtocol.decode(seventh_slot)).is_empty()
	# The sword's enchantment count, after its present byte, id, count, name "Diamond Sword", damage and max damage.
	var enchantments := _examples["entities"].duplicate()
	enchantments[EQUIPMENT_AT + 1 + 32] = 200
	assert_dict(GameProtocol.decode(enchantments)).is_empty()
	var slot_36 := _examples["entities"].duplicate()
	assert_int(slot_36[INVENTORY_AT]).is_equal(36)
	slot_36[INVENTORY_AT + 1] = 36
	assert_dict(GameProtocol.decode(slot_36)).is_empty()
	var attributes := _examples["entities"].duplicate()
	attributes.encode_u16(EQUIPMENT_AT + 68, 1000)
	assert_dict(GameProtocol.decode(attributes)).is_empty()


func test_server_values_match_the_example_and_a_count_past_the_message_is_refused() -> void:
	var message := GameProtocol.decode(_examples["server_values"])
	assert_int(message[&"type"]).is_equal(GameProtocol.MessageType.ENTITIES)
	assert_array(message[&"bytes"]).is_equal(_examples["server_values"])
	# The effect count, after the entry's id and mask.
	var more := _examples["server_values"].duplicate()
	more.encode_u16(GameProtocol.HEADER_BYTES + 4 + 8, 3)
	assert_dict(GameProtocol.decode(more)).is_empty()
	var cut := _examples["server_values"].slice(0, -1)
	cut.encode_u32(0, cut.size() - 4)
	assert_dict(GameProtocol.decode(cut)).is_empty()


func test_answers_match_the_examples() -> void:
	var answer := GameProtocol.MessageType.ANSWER
	assert_dict(GameProtocol.decode(_examples["answer_block"])).is_equal({&"type": answer, &"request": 7,
			&"kind": GameProtocol.QueryKind.BLOCK, &"found": true, &"id": 1, &"state": PackedInt32Array([2, 3])})
	assert_dict(GameProtocol.decode(_examples["answer_biome"])).is_equal({&"type": answer, &"request": 8,
			&"kind": GameProtocol.QueryKind.BIOME, &"found": true, &"id": 5})
	assert_dict(GameProtocol.decode(_examples["answer_light"])).is_equal({&"type": answer, &"request": 9,
			&"kind": GameProtocol.QueryKind.LIGHT, &"found": true, &"block": 3, &"sky": 15})
	assert_dict(GameProtocol.decode(_examples["answer_not_found"])).is_equal({&"type": answer, &"request": 10,
			&"kind": GameProtocol.QueryKind.BLOCK, &"found": false})


func test_actions_match_the_example() -> void:
	var actions := GameProtocol.begin_actions()
	GameProtocol.put_action(actions, 7, GameProtocol.ActionOp.SET_TIME, GameProtocol.time_action(24000 + 18000))
	GameProtocol.put_action(actions, 8, GameProtocol.ActionOp.SET_WEATHER, GameProtocol.weather_action(&"thunder", 600))
	assert_array(GameProtocol.end_actions(actions, 2)).is_equal(_examples["actions"])


func test_block_and_entity_actions_match_the_example() -> void:
	const Op := GameProtocol.ActionOp
	var actions := GameProtocol.begin_actions()
	GameProtocol.put_action(actions, 1, Op.SET_BLOCK, GameProtocol.block_action(Vector3i(1, -60, 2), "minecraft:gold_block"))
	GameProtocol.put_action(actions, 2, Op.TELEPORT, GameProtocol.vector_action(42, Vector3(0.5, -60, 2.5)))
	GameProtocol.put_action(actions, 3, Op.LOOK, GameProtocol.look_action(42, 90, -45))
	GameProtocol.put_action(actions, 4, Op.VELOCITY, GameProtocol.vector_action(42, Vector3(0, 0.5, 0)))
	GameProtocol.put_action(actions, 5, Op.CUSTOM_NAME, GameProtocol.name_action(42, "Pig"))
	GameProtocol.put_action(actions, 6, Op.FLAG, GameProtocol.switch_action(42, GameProtocol.EntitySwitch.GLOWING, true))
	GameProtocol.put_action(actions, 7, Op.TICKS, GameProtocol.ticks_action(42, GameProtocol.EntityTicks.FIRE, 100))
	GameProtocol.put_action(actions, 8, Op.VEHICLE, GameProtocol.int_action(42, 7))
	GameProtocol.put_action(actions, 9, Op.LEASH, GameProtocol.int_action(42, -1))
	assert_array(GameProtocol.end_actions(actions, 9)).is_equal(_examples["block_and_entity_actions"])


func test_living_and_player_actions_match_the_example() -> void:
	const Op := GameProtocol.ActionOp
	const Value := GameProtocol.PlayerValue
	var payloads: Array[Array] = [
		[Op.MERGE_DATA, GameProtocol.text_action(42, "{NoAI:1b}")],
		[Op.HEALTH, GameProtocol.float_action(42, 3)],
		[Op.ABSORPTION, GameProtocol.float_action(42, 4)],
		[Op.DAMAGE, GameProtocol.float_action(42, 1.5)],
		[Op.ATTRIBUTE_BASE, GameProtocol.attribute_action(42, 30, "minecraft:generic.max_health")],
		[Op.ADD_EFFECT, GameProtocol.effect_action(42, -1, 1, "minecraft:night_vision")],
		[Op.REMOVE_EFFECT, GameProtocol.text_action(42, "minecraft:slowness")],
		[Op.TARGET, GameProtocol.int_action(42, 7)],
		[Op.EQUIPMENT, GameProtocol.slot_item_action(42, GameProtocol.EquipmentSlot.HEAD, 1, "minecraft:diamond_helmet")],
		[Op.BABY, GameProtocol.byte_action(42, 1)],
		[Op.ARROWS, GameProtocol.int_action(42, 2)],
		[Op.GAME_MODE, GameProtocol.byte_action(7, GameProtocol.GAME_MODES.find(&"creative"))],
		[Op.FOOD, GameProtocol.player_value_action(7, Value.HUNGER, 7)],
		[Op.XP, GameProtocol.player_value_action(7, Value.XP_PROGRESS, 0.5)],
		[Op.SELECTED_SLOT, GameProtocol.byte_action(7, 3)],
		[Op.INVENTORY_SLOT, GameProtocol.slot_item_action(7, 8, 5, "minecraft:golden_apple")],
		[Op.ITEM, GameProtocol.item_action(9, 3, "minecraft:apple")],
	]
	var actions := GameProtocol.begin_actions()
	for i in payloads.size():
		GameProtocol.put_action(actions, i + 1, payloads[i][0], payloads[i][1])
	assert_array(GameProtocol.end_actions(actions, payloads.size())).is_equal(_examples["living_and_player_actions"])


func test_an_unknown_weather_and_ticks_below_minus_one_stay_for_minecraft_to_refuse() -> void:
	var payload := GameProtocol.weather_action(&"snow", -(1 << 40))
	assert_int(payload[0]).is_equal(255)
	assert_int(payload.decode_s32(1)).is_equal(-2)


func test_action_results_match_the_examples() -> void:
	var results := GameProtocol.MessageType.ACTION_RESULTS
	var no_detail: Array[PackedByteArray] = [PackedByteArray()]
	var bad: Array[PackedByteArray] = ["bad".to_utf8_buffer()]
	assert_dict(GameProtocol.decode(_examples["action_result_ok"])).is_equal({&"type": results,
			&"requests": PackedInt64Array([7]), &"codes": PackedByteArray([0]), &"details": no_detail})
	assert_dict(GameProtocol.decode(_examples["action_result_invalid"])).is_equal({&"type": results,
			&"requests": PackedInt64Array([9]), &"codes": PackedByteArray([6]), &"details": bad})


func test_a_command_and_its_result_match_the_examples() -> void:
	var actions := GameProtocol.begin_actions()
	GameProtocol.put_action(actions, 1, GameProtocol.ActionOp.COMMAND, "time set 1000".to_utf8_buffer())
	assert_array(GameProtocol.end_actions(actions, 1)).is_equal(_examples["command_action"])
	var result := GameProtocol.decode(_examples["command_result"])
	assert_dict(GameProtocol.command_result(result[&"details"][0])).is_equal(
			{&"success": true, &"result": 1000, &"output": "Set the time to 1000"})
	assert_object(GameProtocol.command_result(PackedByteArray([1, 0, 0, 0]))).is_null()


func test_path_actions_and_a_path_s_value_match_the_examples() -> void:
	var actions := GameProtocol.begin_actions()
	GameProtocol.put_action(actions, 1, GameProtocol.ActionOp.PATH_GET, GameProtocol.path_action(0, "player.getHealth()"))
	GameProtocol.put_action(actions, 2, GameProtocol.ActionOp.PATH_SET,
			GameProtocol.path_action(0, "minecraft.options.hideGui = true"))
	assert_array(GameProtocol.end_actions(actions, 2)).is_equal(_examples["path_actions"])
	var result := GameProtocol.decode(_examples["path_value_result"])
	assert_array(GameProtocol.path_value(result[&"details"][0])).is_equal([20.0, true, null])


func test_a_path_s_value_may_be_null_or_a_bool_and_a_broken_tree_gives_null() -> void:
	assert_bool(GameProtocol.path_value(PackedByteArray([GameProtocol.ValueTag.BOOL, 1]))).is_true()
	assert_object(GameProtocol.path_value(PackedByteArray([GameProtocol.ValueTag.NULL]))).is_null()
	# A dictionary of one null, whose key "a" comes before it.
	var one_null := PackedByteArray([GameProtocol.ValueTag.DICTIONARY, 1, 0, 0, 0, 1, 0, 97, GameProtocol.ValueTag.NULL])
	assert_dict(GameProtocol.path_value(one_null)).is_equal({"a": null})
	assert_object(GameProtocol.path_value(PackedByteArray([GameProtocol.ValueTag.BOOL]))).is_null()
	assert_object(GameProtocol.path_value(PackedByteArray([GameProtocol.ValueTag.NULL, 0]))).is_null()
	assert_object(GameProtocol.path_value(one_null.slice(0, 8))).is_null()


func test_action_results_whose_detail_runs_past_the_message_or_with_bytes_after_it_are_refused() -> void:
	var longer := _examples["action_result_invalid"].duplicate()
	longer.encode_u32(GameProtocol.HEADER_BYTES + 7, 4)
	assert_dict(GameProtocol.decode(longer)).is_empty()
	var trailing := _examples["action_result_ok"].duplicate()
	trailing.append(0)
	trailing.encode_u32(0, trailing.size() - 4)
	assert_dict(GameProtocol.decode(trailing)).is_empty()


func test_an_answer_whose_state_runs_past_the_message_is_refused() -> void:
	var bytes := _examples["answer_block"].duplicate()
	# The state's property count, after the request, the kind, the found byte and the id.
	bytes[GameProtocol.HEADER_BYTES + 10] = 2
	assert_dict(GameProtocol.decode(bytes)).is_empty()


func test_saved_data_matches_the_example_in_godot_s_types() -> void:
	var answer := GameProtocol.decode(_examples["answer_saved_data"])
	assert_int(answer[&"kind"]).is_equal(GameProtocol.QueryKind.SAVED_DATA)
	assert_bool(answer[&"found"]).is_true()
	var data: Dictionary = answer[&"value"]
	assert_dict(data).is_equal({"OnGround": 1, "Fire": -1, "Air": 300, "Time": 1 << 40, "Health": 5.0, "Pos": [1.5, -2.0],
			"Data": PackedByteArray([1, 2]), "Name": "Pig", "Brain": {"memories": {}}, "UUID": PackedInt32Array([1, 2, 3, 4]),
			"Seeds": PackedInt64Array([-1])})
	var types := {}
	for key: String in data:
		types[key] = typeof(data[key])
	assert_dict(types).is_equal({"OnGround": TYPE_INT, "Fire": TYPE_INT, "Air": TYPE_INT, "Time": TYPE_INT,
			"Health": TYPE_FLOAT, "Pos": TYPE_ARRAY, "Data": TYPE_PACKED_BYTE_ARRAY, "Name": TYPE_STRING,
			"Brain": TYPE_DICTIONARY, "UUID": TYPE_PACKED_INT32_ARRAY, "Seeds": TYPE_PACKED_INT64_ARRAY})
	assert_int(typeof(data["Pos"][0])).is_equal(TYPE_FLOAT)


func test_empty_texts_and_arrays_read_as_empty() -> void:
	var tree := PackedByteArray([GameProtocol.ValueTag.DICTIONARY, 4, 0, 0, 0])
	tree.append_array(_tree_key("a") + PackedByteArray([GameProtocol.ValueTag.TEXT, 0, 0]))
	tree.append_array(_tree_key("b") + PackedByteArray([GameProtocol.ValueTag.BYTES, 0, 0, 0, 0]))
	tree.append_array(_tree_key("c") + PackedByteArray([GameProtocol.ValueTag.INTS, 0, 0, 0, 0]))
	tree.append_array(_tree_key("d") + PackedByteArray([GameProtocol.ValueTag.ARRAY, 0, 0, 0, 0]))
	assert_dict(GameProtocol.decode(_saved_data(tree))[&"value"]).is_equal({"a": "", "b": PackedByteArray(),
			"c": PackedInt32Array(), "d": []})


func test_a_tree_at_the_deepest_level_is_read_and_one_deeper_is_refused() -> void:
	assert_dict(GameProtocol.decode(_saved_data(_nested(GameProtocol.MAX_TREE_DEPTH)))).is_not_empty()
	assert_dict(GameProtocol.decode(_saved_data(_nested(GameProtocol.MAX_TREE_DEPTH + 1)))).is_empty()


func test_a_tree_whose_count_runs_past_the_message_or_with_bytes_after_it_is_refused() -> void:
	var data := _examples["answer_saved_data"].slice(GameProtocol.HEADER_BYTES + 6)
	# The root dictionary's count, the array "Pos"'s and the bytes "Data"'s.
	for count_at in [1, 91, 120]:
		var bigger := data.duplicate()
		bigger.encode_u32(count_at, 1 << 30)
		assert_dict(GameProtocol.decode(_saved_data(bigger))).is_empty()
	assert_dict(GameProtocol.decode(_saved_data(data + PackedByteArray([0])))).is_empty()
	assert_dict(GameProtocol.decode(_saved_data(data.slice(0, -1)))).is_empty()


## A found saved-data ANSWER to request 1 of [param tree].
func _saved_data(tree: PackedByteArray) -> PackedByteArray:
	var bytes := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.ANSWER, 1, 0, 0, 0, GameProtocol.QueryKind.SAVED_DATA, 1])
	bytes.append_array(tree)
	bytes.encode_u32(0, bytes.size() - 4)
	return bytes


## A tree of [param levels] dictionaries, each the only value of the one before under the key "in".
func _nested(levels: int) -> PackedByteArray:
	var tree := PackedByteArray()
	for level in levels:
		tree.append_array([GameProtocol.ValueTag.DICTIONARY, 1 if level < levels - 1 else 0, 0, 0, 0])
		if level < levels - 1:
			tree.append_array(_tree_key("in"))
	return tree


func _tree_key(key: String) -> PackedByteArray:
	var utf8 := key.to_utf8_buffer()
	var bytes := PackedByteArray([utf8.size(), 0])
	return bytes + utf8
