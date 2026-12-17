extends GdUnitTestSuite
## The world's values and the point queries once the game autoload set a world, fed Minecraft's messages from
## game_protocol_examples.txt.

const GameConnection := preload("res://addons/gdinmc_bridge/game/game_connection.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const MinecraftWorld := preload("res://addons/gdinmc_bridge/game/minecraft_world.gd")
const EXAMPLES_PATH := "res://test/game_protocol_examples.txt"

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


func test_a_fed_world_sets_every_getter_and_names_its_dimension_from_an_earlier_strings() -> void:
	_feed("strings")
	_feed("world")
	assert_int(Minecraft.get_time_of_day()).is_equal(6000)
	assert_int(Minecraft.get_day()).is_equal(3)
	assert_float(Minecraft.get_rain()).is_equal(0.5)
	assert_float(Minecraft.get_thunder()).is_equal(0.25)
	assert_that(Minecraft.get_dimension()).is_equal(&"minecraft:overworld")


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


func test_a_lost_link_ends_every_await_with_null() -> void:
	var answers: Array = []
	var ask := func() -> void: answers.append(await Minecraft.get_light(Vector3.ZERO))
	ask.call()
	ask.call()
	assert_array(answers).is_empty()
	_connection.connection_lost.emit()
	assert_array(answers).is_equal([null, null])


## Hands the world the example [param name], answering [param request] when it is an ANSWER.
func _feed(name: String, request := -1) -> void:
	var message := GameProtocol.decode(_examples[name])
	if request >= 0:
		message[&"request"] = request
	_world.take(message)


## Keeps what the world sends instead of sending it.
class FakeConnection extends GameConnection:
	var sent: Array[PackedByteArray] = []

	func send(bytes: PackedByteArray) -> void:
		sent.append(bytes.duplicate())
