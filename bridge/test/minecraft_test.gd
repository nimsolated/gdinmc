extends GdUnitTestSuite
## The six Minecraft classes outside Minecraft, where the game autoload never set a world, and the one call that reaches
## the world's blocks once it does.

const GameBlocks := preload("res://addons/gdinmc_bridge/game/game_blocks.gd")
const MinecraftWorld := preload("res://addons/gdinmc_bridge/game/minecraft_world.gd")


func after_test() -> void:
	Minecraft._world = null


func test_outside_minecraft_every_finder_gives_null_or_an_empty_typed_array_and_logs_nothing() -> void:
	await assert_error(_read_everything).is_success()


func test_a_point_query_outside_minecraft_ends_in_the_same_frame() -> void:
	var frame := Engine.get_process_frames()
	assert_that(await Minecraft.get_block(Vector3.ZERO)).is_null()
	assert_that(await Minecraft.get_biome(Vector3.ZERO)).is_null()
	assert_that(await Minecraft.get_light(Vector3.ZERO)).is_null()
	assert_that(await MinecraftEntity.new().get_saved_data()).is_null()
	assert_int(Engine.get_process_frames()).is_equal(frame)


func test_changes_outside_minecraft_give_false_in_the_same_frame() -> void:
	var frame := Engine.get_process_frames()
	assert_bool(Minecraft.can_write()).is_false()
	assert_bool(await Minecraft.set_time(1, 18000)).is_false()
	assert_bool(await Minecraft.set_weather(&"rain")).is_false()
	assert_bool(await Minecraft.set_block(Vector3.ZERO, &"minecraft:stone")).is_false()
	assert_bool(await MinecraftEntity.new().set_glowing(true)).is_false()
	assert_bool(await MinecraftPlayer.new().set_inventory_slot(8, "minecraft:golden_apple", 5)).is_false()
	assert_object(await Minecraft.run_command("time set 1000")).is_null()
	assert_bool(Minecraft.can_run_commands()).is_false()
	assert_object(await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "player.getHealth()")).is_null()
	assert_bool(await Minecraft.set_value(Minecraft.ValueSide.CLIENT, "minecraft.options.hideGui", true)).is_false()
	assert_bool(Minecraft.can_use_values(Minecraft.ValueSide.CLIENT)).is_false()
	assert_int(Engine.get_process_frames()).is_equal(frame)


func test_both_signals_connect_and_disconnect() -> void:
	var on_entity := func(_entity: MinecraftEntity) -> void: pass
	for entity_signal: Signal in [Minecraft.entity_entered, Minecraft.entity_exited]:
		entity_signal.connect(on_entity)
		assert_bool(entity_signal.is_connected(on_entity)).is_true()
		entity_signal.disconnect(on_entity)
		assert_bool(entity_signal.is_connected(on_entity)).is_false()


func test_the_handle_classes_extend_each_other_as_designed() -> void:
	assert_object(MinecraftLivingEntity.new()).is_instanceof(MinecraftEntity)
	assert_object(MinecraftPlayer.new()).is_instanceof(MinecraftLivingEntity)
	assert_object(MinecraftItemEntity.new()).is_instanceof(MinecraftEntity)
	assert_object(MinecraftItemEntity.new()).is_not_instanceof(MinecraftLivingEntity)
	assert_object(MinecraftItem.new()).is_not_instanceof(MinecraftEntity)


func test_need_blocks_along_reaches_the_world_s_blocks_only_once_there_is_a_world() -> void:
	var blocks: FakeBlocks = auto_free(FakeBlocks.new())
	Minecraft.need_blocks_along(Vector3.ZERO, Vector3.ONE)
	Minecraft._world = MinecraftWorld.new(null, blocks)
	Minecraft.need_blocks_along(Vector3.UP, Vector3.DOWN, 1.5)
	assert_array(blocks.paths).is_equal(PackedVector3Array([Vector3.UP, Vector3.DOWN]))
	assert_array(blocks.radii).is_equal(PackedFloat32Array([1.5]))


func _read_everything() -> void:
	assert_bool(Minecraft.is_in_minecraft()).is_false()
	assert_bool(Minecraft.has_server_values()).is_false()
	assert_object(Minecraft.get_owner()).is_null()
	assert_object(Minecraft.get_entity("00000000-0000-0000-0000-000000000000")).is_null()
	assert_object(Minecraft.get_entity_from(self)).is_null()
	_assert_empty_of(Minecraft.get_players(), MinecraftPlayer)
	_assert_empty_of(Minecraft.get_entities(), MinecraftEntity)
	_assert_empty_of(Minecraft.get_entities_near(Vector3.ZERO, 100.0), MinecraftEntity)
	_assert_empty_of(Minecraft.get_entities_near(Vector3.ZERO, 100.0, &"minecraft:pig"), MinecraftEntity)
	assert_int(Minecraft.get_time_of_day()).is_zero()
	assert_int(Minecraft.get_day()).is_zero()
	assert_float(Minecraft.get_rain()).is_zero()
	assert_float(Minecraft.get_thunder()).is_zero()
	assert_str(Minecraft.get_dimension()).is_empty()
	assert_float(Minecraft.get_brightness()).is_equal(1.0)
	var environment := Environment.new()
	Minecraft.light_environment(environment)
	assert_float(environment.ambient_light_energy).is_equal(1.0)
	Minecraft.need_blocks_along(Vector3.ZERO, Vector3.ONE)


func _assert_empty_of(array: Array, type: Script) -> void:
	assert_array(array).is_empty()
	assert_object(array.get_typed_script()).is_same(type)


## Records the paths it is asked for instead of keeping blocks along them.
class FakeBlocks extends GameBlocks:
	var paths := PackedVector3Array()
	var radii := PackedFloat32Array()

	func _init() -> void:
		super(null)

	func need_path(from: Vector3, to: Vector3, radius: float = 0.0) -> void:
		paths.append(from)
		paths.append(to)
		radii.append(radius)
