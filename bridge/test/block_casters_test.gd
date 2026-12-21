extends GdUnitTestSuite
## Minecraft's cubes cast shadows in the game only while a visible light there casts shadows, and are an occluder while the game
## culls.

const BlockCasters := preload("res://addons/gdinmc_bridge/game/block_casters.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")

var _connection: FakeConnection
var _casters: BlockCasters


func before_test() -> void:
	_connection = FakeConnection.new()
	_casters = BlockCasters.new(_connection)
	add_child(_casters)


func after_test() -> void:
	_casters.free()


func test_it_asks_while_a_visible_light_casts_shadows() -> void:
	var lamp: OmniLight3D = auto_free(OmniLight3D.new())
	add_child(lamp)
	_casters._check_lights()
	# A light with no shadows does not need them.
	assert_array(_connection.sent).is_empty()

	lamp.shadow_enabled = true
	_casters._check_lights()
	assert_array(_connection.sent).is_equal([GameProtocol.encode_casters(true)])

	lamp.visible = false
	_casters._check_lights()
	assert_array(_connection.sent).is_equal([GameProtocol.encode_casters(true), GameProtocol.encode_casters(false)])

	lamp.visible = true
	_casters._check_lights()
	remove_child(lamp)
	_casters._check_lights()
	assert_int(_connection.sent.size()).is_equal(4)
	assert_array(_connection.sent[3]).is_equal(GameProtocol.encode_casters(false))


func test_its_cubes_only_cast_shadows_and_go_when_it_stops_asking() -> void:
	var sun: DirectionalLight3D = auto_free(DirectionalLight3D.new())
	sun.shadow_enabled = true
	add_child(sun)
	_casters._check_lights()
	_casters.take(GameProtocol.decode(_cubes([Vector3(1.5, -0.5, -2.5), Vector3(0.5, 0.5, 0.5)])))
	assert_int(_casters.cast_shadow).is_equal(GeometryInstance3D.SHADOW_CASTING_SETTING_SHADOWS_ONLY)
	# The headless test's renderer keeps no transforms, so the client test run checks where the shadows fall.
	assert_int(_casters.multimesh.instance_count).is_equal(2)

	sun.shadow_enabled = false
	_casters._check_lights()
	assert_int(_casters.multimesh.instance_count).is_equal(0)
	# Cubes that crossed the stop on the way are left out.
	_casters.take(GameProtocol.decode(_cubes([Vector3.ZERO])))
	assert_int(_casters.multimesh.instance_count).is_equal(0)


func test_with_occlusion_culling_its_cubes_are_an_occluder_too() -> void:
	_casters.free()
	var root := get_tree().root
	var culled_before := root.use_occlusion_culling
	root.use_occlusion_culling = true
	_casters = BlockCasters.new(_connection)
	add_child(_casters)
	root.use_occlusion_culling = culled_before
	# It asks with no light at all.
	assert_array(_connection.sent).is_equal([GameProtocol.encode_casters(true)])

	_casters.take(GameProtocol.decode(_cubes([Vector3(1.5, -0.5, -2.5), Vector3(0.5, 0.5, 0.5)])))
	var occluder: ArrayOccluder3D = _casters._occluder.occluder
	# 8 corners and 36 indices a cube.
	assert_int(occluder.vertices.size()).is_equal(16)
	assert_int(occluder.indices.size()).is_equal(72)
	assert_vector(occluder.vertices[0]).is_equal(Vector3(1, -1, -3))
	assert_vector(occluder.vertices[14]).is_equal(Vector3(1, 1, 1))
	assert_int(occluder.indices[36]).is_equal(BlockCasters.CUBE_TRIANGLES[0] + 8)

	# Cubes that come within OCCLUDER_BUILD_MSEC of a build wait for the light check's timer.
	_casters.take(GameProtocol.decode(_cubes([Vector3.ZERO])))
	assert_int(occluder.vertices.size()).is_equal(16)
	_casters._occluder_built_msec -= BlockCasters.OCCLUDER_BUILD_MSEC
	_casters._build_due_occluder()
	assert_int(occluder.vertices.size()).is_equal(8)
	assert_int(occluder.indices.size()).is_equal(36)


## A CASTER_CUBES of cubes centred at [param centres].
func _cubes(centres: Array[Vector3]) -> PackedByteArray:
	var transforms := PackedFloat32Array()
	for centre in centres:
		transforms.append_array([1, 0, 0, centre.x, 0, 1, 0, centre.y, 0, 0, 1, centre.z])
	var message := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.CASTER_CUBES, 0, 0, 0, 0])
	message.encode_u32(GameProtocol.HEADER_BYTES, centres.size())
	message.append_array(transforms.to_byte_array())
	message.encode_u32(0, message.size() - 4)
	return message


class FakeConnection extends "res://addons/gdinmc_bridge/game/game_connection.gd":
	var sent: Array[PackedByteArray] = []

	func send(bytes: PackedByteArray) -> void:
		sent.append(bytes.duplicate())
