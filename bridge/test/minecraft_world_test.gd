extends GdUnitTestSuite
## The world's values, the point queries and the entities' handles once the game autoload set a world, fed Minecraft's
## messages from game_protocol_examples.txt and built here.

const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const GameConnection := preload("res://addons/gdinmc_bridge/game/game_connection.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const MinecraftWorld := preload("res://addons/gdinmc_bridge/game/minecraft_world.gd")
const EXAMPLES_PATH := "res://test/game_protocol_examples.txt"
const Group := GameProtocol.EntityGroup
const Kind := GameProtocol.EntityKind
## The texts this suite's STRINGS gives, from index 1, the first after the empty text. From index 6, those the
## entities and item examples name, and from index 15 the server_values example's.
const TEXTS: Array[String] = ["minecraft:pig", "minecraft:cow", "minecraft:player", "minecraft:item", "standing",
		"minecraft:player", "standing", "creative", "minecraft:diamond_sword", "minecraft:sharpness",
		"minecraft:generic.attack_damage", "add_value", "mainhand", "minecraft:generic.movement_speed",
		"minecraft:slowness", "minecraft:night_vision"]
const PIG := 1
const COW := 2
const PLAYER := 3
const ITEM := 4

var _examples: Dictionary[String, PackedByteArray] = {}
var _connection: FakeConnection
var _world: MinecraftWorld


func before() -> void:
	for line in FileAccess.get_file_as_string(EXAMPLES_PATH).split("\n"):
		var trimmed := line.strip_edges()
		if trimmed.is_empty() or trimmed.begins_with("#"):
			continue
		var parts := trimmed.split("=")
		_examples[parts[0].strip_edges()] = parts[1].strip_edges().hex_decode()


func before_test() -> void:
	_connection = FakeConnection.new()
	_world = MinecraftWorld.new(_connection, null)
	Minecraft._world = _world


func after_test() -> void:
	Minecraft._world = null
	for connection in Minecraft.entity_entered.get_connections() + Minecraft.entity_exited.get_connections() \
			+ Minecraft.write_failed.get_connections():
		(connection[&"signal"] as Signal).disconnect(connection[&"callable"])


func test_a_fed_world_sets_every_getter_and_names_its_dimension_from_an_earlier_strings() -> void:
	_feed("strings")
	_feed("world")
	assert_int(Minecraft.get_time_of_day()).is_equal(6000)
	assert_int(Minecraft.get_day()).is_equal(3)
	assert_float(Minecraft.get_rain()).is_equal(0.5)
	assert_float(Minecraft.get_thunder()).is_equal(0.25)
	assert_that(Minecraft.get_dimension()).is_equal(&"minecraft:overworld")


func test_strings_split_over_several_messages_fill_the_table_at_the_right_indices() -> void:
	# As the mod sends 100 texts of 60,000 bytes: a message ends after the text that takes its texts past 256 KiB,
	# the fifth.
	for first in range(1, 101, 5):
		var bytes := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.STRINGS, 0, 0, 0, 0, 5, 0, 0, 0])
		bytes.encode_u32(GameProtocol.HEADER_BYTES, first)
		for index in range(first, first + 5):
			bytes.append_array(_text(_long_text(index)))
		bytes.encode_u32(0, bytes.size() - 4)
		assert_int(BridgeProtocol.complete_message_size(bytes, GameConnection.MAX_INCOMING_MESSAGE_BYTES)) \
				.is_equal(bytes.size())
		_world.take(GameProtocol.decode(bytes))
	for index in range(1, 101):
		assert_that(_world._text(index)).is_equal(StringName(_long_text(index)))


func test_a_fed_answer_ends_the_right_await_among_three() -> void:
	_feed("strings")
	var answers := {}
	var ask_block := func() -> void: answers[&"block"] = await Minecraft.get_block(Vector3(1.5, -2, 0.25))
	var ask_biome := func() -> void: answers[&"biome"] = await Minecraft.get_biome(Vector3.ZERO)
	var ask_light := func() -> void: answers[&"light"] = await Minecraft.get_light(Vector3.ZERO)
	ask_block.call()
	ask_biome.call()
	ask_light.call()
	# Requests 0, 1 and 2, each of its own kind.
	assert_array(_connection.sent.map(func(query: PackedByteArray) -> Array: return [query.decode_u32(5), query[9]])) \
			.is_equal([[0, GameProtocol.QueryKind.BLOCK], [1, GameProtocol.QueryKind.BIOME], [2, GameProtocol.QueryKind.LIGHT]])
	_feed("answer_biome", 1)
	assert_dict(answers).is_equal({&"biome": &"minecraft:plains"})
	_feed("answer_light", 2)
	_feed("answer_block", 0)
	assert_that(answers[&"light"]).is_equal({&"block": 3, &"sky": 15})
	assert_that(answers[&"block"][&"id"]).is_equal(&"minecraft:oak_stairs")
	assert_that(answers[&"block"][&"state"]).is_equal({&"facing": &"east"})


func test_an_answer_of_not_found_gives_null() -> void:
	var answers: Array = []
	var ask := func() -> void: answers.append(await Minecraft.get_block(Vector3.ZERO))
	ask.call()
	_feed("answer_not_found", 0)
	assert_array(answers).is_equal([null])


func test_a_saved_data_answer_ends_its_entity_s_await_and_not_found_gives_null() -> void:
	_take([_entry(42, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	var pig := Minecraft.get_entity(_uuid(1))
	var answers: Array = []
	var ask := func() -> void: answers.append(await pig.get_saved_data())
	ask.call()
	ask.call()
	assert_array(_connection.sent).is_equal([_saved_data_query(0, 42), _saved_data_query(1, 42)])
	_feed("answer_saved_data", 1)
	assert_array(answers).has_size(1)
	assert_that(answers[0]["UUID"]).is_equal(PackedInt32Array([1, 2, 3, 4]))
	var not_found := GameProtocol.decode(_examples["answer_not_found"])
	not_found[&"kind"] = GameProtocol.QueryKind.SAVED_DATA
	not_found[&"request"] = 0
	_world.take(not_found)
	assert_that(answers[1]).is_null()


func test_an_absent_entity_s_saved_data_is_null_in_the_same_frame() -> void:
	_take([_entry(42, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	var pig := Minecraft.get_entity(_uuid(1))
	_take([_entry(42, Group.GONE, PackedByteArray())])
	var frame := Engine.get_process_frames()
	assert_that(await pig.get_saved_data()).is_null()
	assert_int(Engine.get_process_frames()).is_equal(frame)
	assert_array(_connection.sent).is_empty()


func test_changes_go_out_together_on_the_next_frame_and_each_result_ends_its_own_await() -> void:
	var done := {}
	var failures: Array = []
	Minecraft.write_failed.connect(func(reason: StringName, detail: String) -> void: failures.append([reason, detail]))
	var set_time := func() -> void: done[&"time"] = await Minecraft.set_time(1, 18000)
	var set_weather := func() -> void: done[&"weather"] = await Minecraft.set_weather(&"thunder", 600)
	set_time.call()
	set_weather.call()
	assert_array(_connection.sent).is_empty()
	_world.step()
	# Requests 0 and 1, as the example's 7 and 8 but numbered from the world's first request.
	var expected := _examples["actions"].duplicate()
	expected.encode_u32(GameProtocol.HEADER_BYTES + 2, 0)
	expected.encode_u32(GameProtocol.HEADER_BYTES + 2 + GameProtocol.ACTION_HEADER_BYTES + 8, 1)
	assert_array(_connection.sent).is_equal([expected])
	_world.step()
	assert_int(_connection.sent.size()).is_equal(1)
	_feed_result("action_result_invalid", 1)
	assert_dict(done).is_equal({&"weather": false})
	assert_array(failures).is_equal([[&"invalid", "bad"]])
	_feed_result("action_result_ok", 0)
	assert_dict(done).is_equal({&"weather": false, &"time": true})
	assert_array(failures).has_size(1)


func test_a_command_s_result_ends_its_await_with_a_dictionary_and_a_refusal_with_null() -> void:
	var ran: Array = []
	var failures: Array = []
	Minecraft.write_failed.connect(func(reason: StringName, detail: String) -> void: failures.append([reason, detail]))
	var run := func() -> void: ran.append(await Minecraft.run_command("time set 1000"))
	run.call()
	run.call()
	_world.step()
	var command := [GameProtocol.ActionOp.COMMAND, "time set 1000".to_utf8_buffer()]
	assert_array(_sent_actions()).is_equal([command, command])
	_feed_result("command_result", 0)
	_feed_result("action_result_invalid", 1)
	assert_array(ran).is_equal([{&"success": true, &"result": 1000, &"output": "Set the time to 1000"}, null])
	assert_array(failures).is_equal([[&"invalid", "bad"]])
	run.call()
	_connection.connection_lost.emit()
	assert_array(ran).has_size(3)
	assert_object(ran[2]).is_null()


func test_a_path_s_value_ends_its_await_and_a_set_sends_its_value_as_json() -> void:
	var values: Array = []
	var hidden: Array = []
	var failures: Array = []
	Minecraft.write_failed.connect(func(reason: StringName, detail: String) -> void: failures.append([reason, detail]))
	var ask := func() -> void: values.append(await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "player.getHealth()"))
	var hide_gui := func() -> void:
		hidden.append(await Minecraft.set_value(Minecraft.ValueSide.CLIENT, "minecraft.options.hideGui", true))
	ask.call()
	ask.call()
	hide_gui.call()
	_world.step()
	var read_health := [GameProtocol.ActionOp.PATH_GET, GameProtocol.path_action(0, "player.getHealth()")]
	assert_array(_sent_actions()).is_equal([read_health, read_health,
			[GameProtocol.ActionOp.PATH_SET, GameProtocol.path_action(0, "minecraft.options.hideGui = true")]])
	_feed_result("path_value_result", 0)
	_feed_result("action_result_invalid", 1)
	_feed_result("action_result_ok", 2)
	assert_array(values).is_equal([[20.0, true, null], null])
	assert_array(hidden).is_equal([true])
	assert_array(failures).is_equal([[&"invalid", "bad"]])
	ask.call()
	_connection.connection_lost.emit()
	assert_array(values).has_size(3)
	assert_object(values[2]).is_null()


func test_a_set_value_of_another_type_gives_false_and_sends_nothing() -> void:
	assert_bool(await Minecraft.set_value(Minecraft.ValueSide.CLIENT, "player.position", Vector3.ONE)).is_false()
	_world.step()
	assert_array(_connection.sent).is_empty()


func test_can_use_values_follows_each_side_s_flag() -> void:
	var world := GameProtocol.decode(_examples["world"])
	world[&"flags"] = GameProtocol.WorldFlag.WRITES
	_world.take(world)
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.CLIENT)).is_false()
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.SERVER)).is_false()
	world[&"flags"] = GameProtocol.WorldFlag.CLIENT_PATHS
	_world.take(world)
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.CLIENT)).is_true()
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.SERVER)).is_false()
	world[&"flags"] = GameProtocol.WorldFlag.SERVER_PATHS
	_world.take(world)
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.CLIENT)).is_false()
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.SERVER)).is_true()


func test_can_run_commands_follows_world_s_flag() -> void:
	var world := GameProtocol.decode(_examples["world"])
	world[&"flags"] = GameProtocol.WorldFlag.WRITES
	_world.take(world)
	assert_bool(Minecraft.can_run_commands()).is_false()
	world[&"flags"] = GameProtocol.WorldFlag.WRITES | GameProtocol.WorldFlag.COMMANDS
	_world.take(world)
	assert_bool(Minecraft.can_run_commands()).is_true()


func test_a_lit_environment_follows_minecraft_s_light_and_gets_its_energy_back() -> void:
	assert_float(Minecraft.get_brightness()).is_equal(1.0)
	var environment := Environment.new()
	environment.ambient_light_energy = 2.0
	Minecraft.light_environment(environment)
	assert_float(environment.ambient_light_energy).is_equal(2.0)
	var world := GameProtocol.decode(_examples["world"])
	_world.take(world)
	assert_float(Minecraft.get_brightness()).is_equal(0.5)
	assert_float(environment.ambient_light_energy).is_equal(1.0)
	# Lit twice, it still has the energy it had before the first.
	Minecraft.light_environment(environment)
	world[&"brightness"] = 0.25
	_world.take(world)
	assert_float(environment.ambient_light_energy).is_equal(0.5)
	Minecraft.light_environment(environment, false)
	assert_float(environment.ambient_light_energy).is_equal(2.0)
	world[&"brightness"] = 1.0
	_world.take(world)
	assert_float(environment.ambient_light_energy).is_equal(2.0)

	Minecraft.light_environment(environment)
	world[&"brightness"] = 0.1
	_world.take(world)
	_world.end()
	assert_float(environment.ambient_light_energy).is_equal(2.0)


func test_can_write_follows_world_s_flag() -> void:
	var world := GameProtocol.decode(_examples["world"])
	world[&"flags"] = GameProtocol.WorldFlag.SERVER_VALUES
	_world.take(world)
	assert_bool(Minecraft.can_write()).is_false()
	world[&"flags"] = GameProtocol.WorldFlag.WRITES
	_world.take(world)
	assert_bool(Minecraft.can_write()).is_true()


func test_a_lost_link_ends_a_change_with_false_and_drops_those_not_sent() -> void:
	var done: Array = []
	var set_time := func() -> void: done.append(await Minecraft.set_time(0, 0))
	set_time.call()
	_world.step()
	set_time.call()
	_connection.connection_lost.emit()
	assert_array(done).is_equal([false, false])
	_world.step()
	assert_int(_connection.sent.size()).is_equal(1)


func test_a_lost_link_ends_every_await_with_null() -> void:
	var answers: Array = []
	var ask := func() -> void: answers.append(await Minecraft.get_light(Vector3.ZERO))
	ask.call()
	ask.call()
	assert_array(answers).is_empty()
	_connection.connection_lost.emit()
	assert_array(answers).is_equal([null, null])


func test_the_example_fills_a_player_s_handle_and_makes_it_the_owner() -> void:
	_feed("entities")
	var steve: MinecraftPlayer = Minecraft.get_entity("00112233-4455-6677-8899-AABBCCDDEEFF")
	assert_object(steve).is_not_null()
	assert_object(Minecraft.get_owner()).is_same(steve)
	assert_bool(steve.is_owner).is_true()
	assert_str(steve.uuid).is_equal("00112233-4455-6677-8899-aabbccddeeff")
	assert_vector(steve.position).is_equal(Vector3(1.5, 0, -2.25))
	assert_vector(steve.velocity).is_equal(Vector3(5, 0, -2.5))
	assert_float(steve.minecraft_yaw).is_equal(90.0)
	assert_vector(steve.hitbox_size).is_equal_approx(Vector3(0.6, 1.8, 0.6), Vector3.ONE * 1e-6)
	assert_bool(steve.on_ground and steve.sprinting).is_true()
	assert_bool(steve.invisible or steve.baby).is_false()
	assert_int(steve.air).is_equal(300)
	assert_object(steve.vehicle).is_null()
	# Its passenger, entity 9, is not tracked.
	assert_array(steve.passengers).is_empty()
	assert_str(steve.name).is_equal("Steve")
	assert_that(steve.custom_name).is_null()
	assert_array([steve.health, steve.max_health, steve.absorption, steve.armor, steve.arrows_stuck]) \
			.is_equal([20.0, 20.0, 4.0, 7, 2])
	assert_str(steve.player_name).is_equal("Steve")
	assert_array([steve.hunger, steve.saturation, steve.xp_level, steve.xp_progress, steve.selected_slot]) \
			.is_equal([18, 5.5, 30, 0.5, 4])
	assert_array(Minecraft.get_players()).is_equal([steve])


func test_the_example_fills_the_owner_s_equipment_attributes_and_inventory() -> void:
	_take_strings()
	_feed("entities")
	var steve := Minecraft.get_owner()
	_assert_is_the_example_item(steve.held_item)
	assert_object(steve.offhand_item).is_null()
	assert_array(steve.armor_items).is_equal([null, null, null, null])
	assert_dict(steve.attributes).is_equal({&"minecraft:generic.movement_speed": 0.1})
	var inventory: Array[MinecraftItem] = steve.inventory
	assert_int(inventory.size()).is_equal(36)
	# The hotbar comes first, so the example's selected slot 4 holds what the main hand holds.
	_assert_is_the_example_item(inventory[4])
	assert_int(inventory.count(null)).is_equal(35)
	assert_bool(inventory.is_read_only() and steve.attributes.is_read_only()).is_true()


func test_a_dropped_item_s_stack_has_every_field() -> void:
	_take_strings()
	_take([_entry(1, Group.SPAWN | Group.STACK, _spawn(1, Kind.ITEM, ITEM) + _examples["item"])])
	var dropped := Minecraft.get_entity(_uuid(1)) as MinecraftItemEntity
	_assert_is_the_example_item(dropped.item)
	assert_bool(dropped.item.enchantments.is_read_only() and dropped.item.attributes.is_read_only()).is_true()


func test_an_emptied_slot_is_null_in_a_new_inventory_array() -> void:
	_take_strings()
	_feed("entities")
	var steve := Minecraft.get_owner()
	var before: Array[MinecraftItem] = steve.inventory
	# The example's entity 5: EQUIPMENT with the main hand empty, then INVENTORY with slot 4 empty.
	_take([_entry(5, Group.EQUIPMENT | Group.INVENTORY, PackedByteArray([1, 0, 1, 4, 0]))])
	assert_object(steve.held_item).is_null()
	assert_object(steve.inventory[4]).is_null()
	assert_object(before[4]).is_not_null()


func test_a_spawn_makes_a_handle_of_its_kind_s_class_and_lists_it_read_only() -> void:
	_take_strings()
	_take([_entry(1, Group.SPAWN, _spawn(1, Kind.ENTITY, COW)), _entry(2, Group.SPAWN, _spawn(2, Kind.LIVING, PIG)),
			_entry(3, Group.SPAWN, _spawn(3, Kind.PLAYER, PLAYER)), _entry(4, Group.SPAWN, _spawn(4, Kind.ITEM, ITEM))])
	var classes := Minecraft.get_entities().map(func(entity: MinecraftEntity) -> Script: return entity.get_script())
	assert_array(classes).contains_exactly_in_any_order([MinecraftEntity, MinecraftLivingEntity, MinecraftPlayer,
			MinecraftItemEntity])
	assert_bool(Minecraft.get_entities().is_read_only() and Minecraft.get_players().is_read_only()).is_true()
	assert_array(Minecraft.get_players()).is_equal([Minecraft.get_entity(_uuid(3))])
	assert_that(Minecraft.get_entity(_uuid(2)).type_id).is_equal(&"minecraft:pig")
	# A player who is not the Owner has no hunger or inventory the client knows.
	assert_that((Minecraft.get_entity(_uuid(3)) as MinecraftPlayer).hunger).is_null()
	assert_that((Minecraft.get_entity(_uuid(3)) as MinecraftPlayer).inventory).is_null()


func test_a_known_uuid_under_a_new_id_gets_its_old_handle_back() -> void:
	_take([_entry(1, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	var pig := Minecraft.get_entity(_uuid(1))
	_take([_entry(1, Group.GONE, PackedByteArray())])
	_take([_entry(7, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	assert_object(Minecraft.get_entity(_uuid(1))).is_same(pig)
	assert_bool(pig.is_present).is_true()
	assert_array(Minecraft.get_entities()).is_equal([pig])


func test_gone_keeps_the_handle_and_clears_is_present() -> void:
	_take([_entry(1, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	var pig := Minecraft.get_entity(_uuid(1))
	_take([_entry(1, Group.GONE, PackedByteArray())])
	assert_object(Minecraft.get_entity(_uuid(1))).is_same(pig)
	assert_bool(pig.is_present).is_false()
	assert_array(Minecraft.get_entities()).is_empty()


func test_entered_hurt_died_and_exited_fire_once_each_on_the_next_frame() -> void:
	# Uuids, not handles, as the pig's own signals keep these lambdas, and a handle among what they heard would make a
	# cycle that outlives the test.
	var heard: Array = []
	Minecraft.entity_entered.connect(func(entity: MinecraftEntity) -> void: heard.append([&"entered", entity.uuid]))
	Minecraft.entity_exited.connect(func(entity: MinecraftEntity) -> void: heard.append([&"exited", entity.uuid]))
	_take([_entry(1, Group.SPAWN | Group.LIVING, _spawn(1, Kind.LIVING, PIG) + _living(10, 2))])
	var pig := Minecraft.get_entity(_uuid(1)) as MinecraftLivingEntity
	pig.hurt.connect(func(amount: float) -> void: heard.append([&"hurt", amount]))
	pig.died.connect(func() -> void: heard.append([&"died"]))
	assert_array(heard).is_empty()
	_world.step()
	_take([_entry(1, Group.LIVING, _living(9, 0))])
	_take([_entry(1, Group.STATE | Group.LIVING, _state(GameProtocol.EntityFlag.DEAD) + _living(0, 0))])
	_take([_entry(1, Group.STATE, _state(GameProtocol.EntityFlag.DEAD | GameProtocol.EntityFlag.ON_GROUND))])
	_take([_entry(1, Group.GONE, PackedByteArray())])
	_world.step()
	assert_array(heard).is_equal([[&"entered", _uuid(1)], [&"hurt", 3.0], [&"hurt", 9.0], [&"died"], [&"exited", _uuid(1)]])


func test_a_move_glides_across_one_tick_on_either_frame_s_clock() -> void:
	await get_tree().process_frame
	_take([_entry(1, Group.SPAWN | Group.MOVE, _spawn(1, Kind.LIVING, PIG) + _move(Vector3.ZERO))])
	var pig := Minecraft.get_entity(_uuid(1))
	assert_vector(pig.position).is_equal(Vector3.ZERO)
	_take([_entry(1, Group.MOVE, _move(Vector3(2, 0, 0), Vector3(40, 0, 0), Vector3(90, 0, 0)))])
	assert_vector(pig.position).is_equal(Vector3.ZERO)
	_world.process_clock += 0.025
	assert_vector(pig.position).is_equal_approx(Vector3(1, 0, 0), Vector3.ONE * 1e-4)
	assert_vector(pig.velocity).is_equal_approx(Vector3(20, 0, 0), Vector3.ONE * 1e-3)
	assert_float(pig.minecraft_yaw).is_equal_approx(45.0, 1e-3)
	_world.process_clock += 0.05
	assert_vector(pig.position).is_equal(Vector3(2, 0, 0))
	# A physics frame reads its own clock, which the test steps by hand, as the world here is not the autoload's.
	_world.physics_clock += 0.0125
	await get_tree().physics_frame
	assert_bool(Engine.is_in_physics_frame()).is_true()
	assert_vector(pig.position).is_equal_approx(Vector3(0.5, 0, 0), Vector3.ONE * 1e-4)
	await get_tree().process_frame


func test_a_jump_past_eight_blocks_snaps() -> void:
	_take([_entry(1, Group.SPAWN | Group.MOVE, _spawn(1, Kind.LIVING, PIG) + _move(Vector3.ZERO))])
	var pig := Minecraft.get_entity(_uuid(1))
	_take([_entry(1, Group.MOVE, _move(Vector3(0, 9, 0)))])
	assert_vector(pig.position).is_equal(Vector3(0, 9, 0))


func test_directions_and_minecraft_s_coordinates_follow_the_placement_for_each_facing() -> void:
	# The example's cells count from the block corner (10, -59, -5), which sits at (-0.25, -0.625, -0.5) in the game.
	_feed("placement")
	# By the Owner's facing at the start: south, west, north, east. The game's -Z is that facing and its +X the Owner's
	# right. Minecraft's yaw 0 looks south, +Z, and 90 looks west, -X.
	var south: Array[Vector3] = [Vector3(0, 0, -1), Vector3(-1, 0, 0), Vector3(0, 0, 1), Vector3(1, 0, 0)]
	var west: Array[Vector3] = [Vector3(1, 0, 0), Vector3(0, 0, -1), Vector3(-1, 0, 0), Vector3(0, 0, 1)]
	# The game's (1, 2, -3), which is (1.25, 2.625, -2.5) from that corner, turned and added to it.
	var in_minecraft: Array[Vector3] = [Vector3(8.75, -56.375, -2.5), Vector3(7.5, -56.375, -6.25),
			Vector3(11.25, -56.375, -7.5), Vector3(12.5, -56.375, -3.75)]
	_take([_entry(1, Group.SPAWN | Group.MOVE, _spawn(1, Kind.LIVING, PIG) + _move(Vector3(1, 2, -3), Vector3.ZERO,
			Vector3(0, 0, 90)))])
	var pig := Minecraft.get_entity(_uuid(1))
	for turns in 4:
		_world.turns = turns
		assert_vector(pig.look_direction).is_equal_approx(south[turns], Vector3.ONE * 1e-6)
		assert_vector(pig.head_direction).is_equal_approx(west[turns], Vector3.ONE * 1e-6)
		assert_vector(pig.minecraft_position).is_equal(in_minecraft[turns])
	_take([_entry(1, Group.MOVE, _move(Vector3.ZERO, Vector3.ZERO, Vector3(0, -90, 0)))])
	# Both clocks, as a test may run inside either kind of frame.
	_world.process_clock += 0.05
	_world.physics_clock += 0.05
	assert_vector(pig.look_direction).is_equal_approx(Vector3.UP, Vector3.ONE * 1e-6)


func test_a_block_and_an_entity_s_changes_go_out_in_minecraft_s_coordinates_for_each_facing() -> void:
	_feed("placement")
	_take([_entry(1, Group.SPAWN, _spawn(1, Kind.LIVING, PIG))])
	var pig := Minecraft.get_entity(_uuid(1))
	# As in the test above: Minecraft's south and west in the game, and the game's (1, 2, -3) in Minecraft, by facing.
	var south: Array[Vector3] = [Vector3(0, 0, -1), Vector3(-1, 0, 0), Vector3(0, 0, 1), Vector3(1, 0, 0)]
	var west: Array[Vector3] = [Vector3(1, 0, 0), Vector3(0, 0, -1), Vector3(-1, 0, 0), Vector3(0, 0, 1)]
	var in_minecraft: Array[Vector3] = [Vector3(8.75, -56.375, -2.5), Vector3(7.5, -56.375, -6.25),
			Vector3(11.25, -56.375, -7.5), Vector3(12.5, -56.375, -3.75)]
	for turns in 4:
		_world.turns = turns
		_connection.sent.clear()
		var block := func() -> void: await Minecraft.set_block(Vector3(1, 2, -3), &"minecraft:oak_stairs", {&"facing": &"east"})
		var move := func() -> void: await pig.set_position(Vector3(1, 2, -3))
		# West and 45 degrees up.
		var look := func() -> void: await pig.set_look_direction(west[turns] + Vector3.UP)
		# 20 blocks a second south, so one block a tick.
		var push := func() -> void: await pig.set_velocity(south[turns] * 20)
		for change: Callable in [block, move, look, push]:
			change.call()
		_world.step()
		var sent := _sent_actions()
		assert_array(sent.map(func(action: Array) -> int: return action[0])).is_equal([GameProtocol.ActionOp.SET_BLOCK,
				GameProtocol.ActionOp.TELEPORT, GameProtocol.ActionOp.LOOK, GameProtocol.ActionOp.VELOCITY])
		var cell := Vector3i(in_minecraft[turns].floor())
		var expected_block := GameProtocol.block_action(cell, "minecraft:oak_stairs[facing=east]")
		assert_array(sent[0][1]).is_equal(expected_block)
		assert_vector(_vector_of(sent[1][1])).is_equal(in_minecraft[turns])
		var angles := Vector2(sent[2][1].decode_float(4), sent[2][1].decode_float(8))
		assert_vector(angles).is_equal_approx(Vector2(90, -45), Vector2.ONE * 1e-3)
		assert_vector(_vector_of(sent[3][1])).is_equal_approx(Vector3(0, 0, 1), Vector3.ONE * 1e-6)
		for action: Array in sent.slice(1):
			assert_int(action[1].decode_s32(0)).is_equal(1)


func test_names_and_levels_go_out_as_minecraft_s_numbers_and_unknown_names_as_255_for_minecraft_to_refuse() -> void:
	_take([_entry(1, Group.SPAWN, _spawn(1, Kind.PLAYER, PLAYER))])
	var player := Minecraft.get_entity(_uuid(1)) as MinecraftPlayer
	var changes: Array[Callable] = [
		func() -> void: await player.set_armor_item(&"head", "minecraft:diamond_helmet"),
		func() -> void: await player.set_armor_item(&"tail", "minecraft:diamond_helmet"),
		func() -> void: await player.set_game_mode(&"spectator"),
		func() -> void: await player.set_game_mode(&"hardcore"),
		func() -> void: await player.add_effect(&"minecraft:night_vision", -1),
		func() -> void: await player.add_effect(&"minecraft:slowness", 600, 3),
	]
	for change in changes:
		change.call()
	_world.step()
	var sent := _sent_actions()
	# The slot and the mode follow the id, and an effect's level less 1 follows its ticks.
	var numbers := sent.map(func(action: Array) -> int:
		return action[1][8] if action[0] == GameProtocol.ActionOp.ADD_EFFECT else action[1][4])
	assert_array(numbers).is_equal([5, 255, 3, 255, 0, 2])


func test_an_absent_entity_s_change_gives_false_in_the_same_frame_and_sends_nothing() -> void:
	_take([_entry(42, Group.SPAWN, _spawn(1, Kind.LIVING, PIG)), _entry(43, Group.SPAWN, _spawn(2, Kind.LIVING, COW))])
	var pig := Minecraft.get_entity(_uuid(1))
	var cow := Minecraft.get_entity(_uuid(2))
	_take([_entry(42, Group.GONE, PackedByteArray())])
	var frame := Engine.get_process_frames()
	assert_bool(await pig.set_glowing(true)).is_false()
	assert_bool(await cow.set_vehicle(pig)).is_false()
	assert_bool(await cow.set_leash_holder(pig)).is_false()
	assert_int(Engine.get_process_frames()).is_equal(frame)
	_world.step()
	assert_array(_connection.sent).is_empty()


func test_entities_near_a_point_filter_by_radius_and_type() -> void:
	_take_strings()
	_take([_entry(1, Group.SPAWN | Group.MOVE, _spawn(1, Kind.LIVING, PIG) + _move(Vector3.ZERO)),
			_entry(2, Group.SPAWN | Group.MOVE, _spawn(2, Kind.LIVING, PIG) + _move(Vector3(5, 0, 0))),
			_entry(3, Group.SPAWN | Group.MOVE, _spawn(3, Kind.LIVING, COW) + _move(Vector3(0, 1, 1)))])
	var pigs := [Minecraft.get_entity(_uuid(1)), Minecraft.get_entity(_uuid(2))]
	var cow := Minecraft.get_entity(_uuid(3))
	assert_array(Minecraft.get_entities_near(Vector3.ZERO, 2)).contains_exactly_in_any_order([pigs[0], cow])
	assert_array(Minecraft.get_entities_near(Vector3.ZERO, 2, &"minecraft:pig")).is_equal([pigs[0]])
	assert_array(Minecraft.get_entities_near(Vector3(1, 0, 0), 4, &"minecraft:pig")).contains_exactly_in_any_order(pigs)


## Checks that [param item] has every field of the item example.
func test_without_the_server_flag_effects_target_and_another_player_s_hunger_are_null() -> void:
	_take_strings()
	_take([_entry(4, Group.SPAWN, _spawn(4, Kind.LIVING, PIG)), _entry(5, Group.SPAWN | Group.PLAYER,
			_spawn(5, Kind.PLAYER, PLAYER) + _player(0, 0))])
	_feed("server_values")
	_world_at(100, 0)
	var zombie := Minecraft.get_entity(_uuid(4)) as MinecraftLivingEntity
	var alex := Minecraft.get_entity(_uuid(5)) as MinecraftPlayer
	assert_bool(Minecraft.has_server_values()).is_false()
	assert_that(zombie.effects).is_null()
	assert_object(zombie.target).is_null()
	assert_that(alex.hunger).is_null()
	# With the flag, the same values show, but another player's hunger is still not the game's to know.
	_world_at(100, GameProtocol.WorldFlag.SERVER_VALUES)
	assert_bool(Minecraft.has_server_values()).is_true()
	assert_object(zombie.target).is_same(alex)
	assert_that(zombie.effects).is_not_null()
	assert_that(alex.hunger).is_null()


func test_with_the_server_flag_and_no_values_yet_effects_and_target_are_null() -> void:
	_take_strings()
	_take([_entry(4, Group.SPAWN, _spawn(4, Kind.LIVING, PIG))])
	_world_at(100, GameProtocol.WorldFlag.SERVER_VALUES)
	var zombie := Minecraft.get_entity(_uuid(4)) as MinecraftLivingEntity
	assert_that(zombie.effects).is_null()
	assert_object(zombie.target).is_null()


func test_effects_give_level_and_ticks_left_counting_down_with_world_s_tick_and_minus_one_for_endless() -> void:
	_take_strings()
	_take([_entry(4, Group.SPAWN, _spawn(4, Kind.LIVING, PIG))])
	_feed("server_values")
	_world_at(100, GameProtocol.WorldFlag.SERVER_VALUES)
	var zombie := Minecraft.get_entity(_uuid(4)) as MinecraftLivingEntity
	assert_dict(zombie.effects).is_equal({&"minecraft:slowness": {&"level": 3, &"ticks_left": 600},
			&"minecraft:night_vision": {&"level": 1, &"ticks_left": -1}})
	_world_at(250, GameProtocol.WorldFlag.SERVER_VALUES)
	assert_int(zombie.effects[&"minecraft:slowness"][&"ticks_left"]).is_equal(450)
	_world_at(800, GameProtocol.WorldFlag.SERVER_VALUES)
	assert_int(zombie.effects[&"minecraft:slowness"][&"ticks_left"]).is_equal(0)
	assert_int(zombie.effects[&"minecraft:night_vision"][&"ticks_left"]).is_equal(-1)


func test_another_player_s_effects_and_inventory_show_once_the_server_lets_players_read_each_other() -> void:
	_take_strings()
	_world_at(100, GameProtocol.WorldFlag.SERVER_VALUES)
	var effects := PackedByteArray([1, 0, 15, 0, 0, 0, 0, 0xFF, 0xFF, 0xFF, 0xFF])
	_take([_entry(5, Group.SPAWN | Group.PLAYER | Group.INVENTORY | Group.EFFECTS, _spawn(5, Kind.PLAYER, PLAYER)
			+ _player(0, 0) + PackedByteArray([1, 0, 0]) + effects)])
	var alex := Minecraft.get_entity(_uuid(5)) as MinecraftPlayer
	assert_that(alex.effects).is_null()
	assert_that(alex.inventory).is_null()
	_take([_entry(5, Group.PLAYER, _player(GameProtocol.PlayerKnown.STATS | GameProtocol.PlayerKnown.SLOT, 17))])
	assert_that(alex.hunger).is_equal(17)
	assert_dict(alex.effects).is_equal({&"minecraft:slowness": {&"level": 1, &"ticks_left": -1}})
	assert_int((alex.inventory as Array).size()).is_equal(GameProtocol.INVENTORY_SLOTS)


func test_a_handle_that_comes_back_forgets_its_effects_and_target_until_the_server_sends_them() -> void:
	_take_strings()
	_world_at(100, GameProtocol.WorldFlag.SERVER_VALUES)
	_take([_entry(4, Group.SPAWN, _spawn(4, Kind.LIVING, PIG)), _entry(5, Group.SPAWN, _spawn(5, Kind.PLAYER, PLAYER))])
	_feed("server_values")
	var zombie := Minecraft.get_entity(_uuid(4)) as MinecraftLivingEntity
	_take([_entry(4, Group.GONE, PackedByteArray())])
	_take([_entry(4, Group.SPAWN, _spawn(4, Kind.LIVING, PIG))])
	assert_that(zombie.effects).is_null()
	assert_object(zombie.target).is_null()


func _assert_is_the_example_item(item: MinecraftItem) -> void:
	assert_object(item).is_not_null()
	assert_that(item.id).is_equal(&"minecraft:diamond_sword")
	assert_str(item.name).is_equal("Diamond Sword")
	assert_array([item.count, item.damage, item.max_damage]).is_equal([1, 5, 1561])
	assert_dict(item.enchantments).is_equal({&"minecraft:sharpness": 3})
	assert_array(item.attributes).is_equal([{&"attribute": &"minecraft:generic.attack_damage", &"amount": 6.0,
			&"operation": &"add_value", &"slot": &"mainhand"}])


## Hands the world the example [param name], answering [param request] when it is an ANSWER.
func _feed(name: String, request := -1) -> void:
	var message := GameProtocol.decode(_examples[name])
	if request >= 0:
		message[&"request"] = request
	_world.take(message)


## Hands the world the ACTION_RESULTS example [param name], answering [param request].
func _feed_result(name: String, request: int) -> void:
	var message := GameProtocol.decode(_examples[name])
	message[&"requests"] = PackedInt64Array([request])
	_world.take(message)


## The actions of the one ACTIONS message the world sent, each as its op and its payload.
func _sent_actions() -> Array:
	assert_int(_connection.sent.size()).is_equal(1)
	var message: PackedByteArray = _connection.sent[0]
	var actions: Array = []
	var at := GameProtocol.HEADER_BYTES + 2
	for i in message.decode_u16(GameProtocol.HEADER_BYTES):
		var bytes := message.decode_u16(at + 5)
		actions.append([message[at + 4], message.slice(at + GameProtocol.ACTION_HEADER_BYTES,
				at + GameProtocol.ACTION_HEADER_BYTES + bytes)])
		at += GameProtocol.ACTION_HEADER_BYTES + bytes
	return actions


## TELEPORT's or VELOCITY's three doubles after the entity's id.
func _vector_of(payload: PackedByteArray) -> Vector3:
	return Vector3(payload.decode_double(4), payload.decode_double(12), payload.decode_double(20))


## A saved-data QUERY of [param request] about entity [param id], as the world sends it.
func _saved_data_query(request: int, id: int) -> PackedByteArray:
	var bytes := PackedByteArray()
	GameProtocol.write_saved_data_query(bytes, request, id)
	return bytes


## Hands the world STRINGS of [constant TEXTS].
func _take_strings() -> void:
	var bytes := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.STRINGS, 1, 0, 0, 0, TEXTS.size(), 0, 0, 0])
	for text in TEXTS:
		bytes.append_array(_text(text))
	bytes.encode_u32(0, bytes.size() - 4)
	_world.take(GameProtocol.decode(bytes))


## Hands the world an ENTITIES message of [param entries], checked by the game's decoder first.
func _take(entries: Array[PackedByteArray]) -> void:
	var bytes := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.ENTITIES, entries.size(), 0, 0, 0])
	for entry in entries:
		bytes.append_array(entry)
	bytes.encode_u32(0, bytes.size() - 4)
	var message := GameProtocol.decode(bytes)
	assert_dict(message).is_not_empty()
	_world.take(message)


func _entry(id: int, mask: int, groups: PackedByteArray) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(8)
	bytes.encode_s32(0, id)
	bytes.encode_u32(4, mask)
	return bytes + groups


## A uuid whose last byte is [param tail], all others 0.
func _uuid(tail: int) -> String:
	return "00000000-0000-0000-0000-0000000000%02x" % tail


func _spawn(tail: int, kind: int, type_index: int) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(GameProtocol.SPAWN_BYTES)
	bytes[15] = tail
	bytes[16] = kind
	bytes.encode_u32(18, type_index)
	return bytes


## MOVE's values: [param angles] is yaw, pitch and head yaw.
func _move(position: Vector3, velocity := Vector3.ZERO, angles := Vector3.ZERO) -> PackedByteArray:
	return PackedFloat32Array([position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, angles.x, angles.y,
			angles.z]).to_byte_array()


func _state(flags: int) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(GameProtocol.STATE_BYTES)
	bytes.encode_u16(0, flags)
	return bytes


func _living(health: float, absorption: float) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(GameProtocol.LIVING_BYTES)
	bytes.encode_float(0, health)
	bytes.encode_float(4, 20)
	bytes.encode_float(8, absorption)
	return bytes


## Hands the world a WORLD at [param tick] with [param flags], its other values 0.
func _world_at(tick: int, flags: int) -> void:
	var bytes := PackedByteArray()
	bytes.resize(GameProtocol.WORLD_MESSAGE_BYTES)
	bytes.encode_u32(0, bytes.size() - 4)
	bytes[4] = GameProtocol.MessageType.WORLD
	bytes.encode_u32(5, tick)
	bytes[9] = flags
	_world.take(GameProtocol.decode(bytes))


## PLAYER's values for "Alex" with [param known] and [param hunger], the others 0.
func _player(known: int, hunger: int) -> PackedByteArray:
	var values := PackedByteArray()
	values.resize(GameProtocol.PLAYER_BYTES)
	values[4] = known
	values.encode_s32(5, hunger)
	return _text("Alex") + values


func _text(text: String) -> PackedByteArray:
	var utf8 := text.to_utf8_buffer()
	var bytes := PackedByteArray([0, 0])
	bytes.encode_u16(0, utf8.size())
	return bytes + utf8


## A text of 60,000 bytes, its [param index] as three digits again and again.
func _long_text(index: int) -> String:
	return ("%03d" % index).repeat(20000)


## Keeps what the world sends instead of sending it.
class FakeConnection extends GameConnection:
	var sent: Array[PackedByteArray] = []

	func send(bytes: PackedByteArray) -> void:
		sent.append(bytes.duplicate())
