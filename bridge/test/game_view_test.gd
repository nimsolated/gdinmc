extends GdUnitTestSuite
## Each VIEW puts both of the view's cameras where Minecraft's camera stands, and the window leaves drawing and hearing 3D to them.

const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const GameView := preload("res://addons/gdinmc_bridge/game/game_view.gd")

var _root_disables_3d: bool
var _root_hears_3d: bool


func before_test() -> void:
	_root_disables_3d = get_tree().root.disable_3d
	_root_hears_3d = get_tree().root.audio_listener_enable_3d


func after_test() -> void:
	get_tree().root.disable_3d = _root_disables_3d
	get_tree().root.audio_listener_enable_3d = _root_hears_3d


func test_a_view_places_both_cameras_and_the_window_leaves_3d_to_them() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var place := Transform3D(Basis.from_euler(Vector3(0.3, 2.2, 0)), Vector3(1, 2, 3))
	view._on_message({&"type": BridgeProtocol.MessageType.VIEW, &"view": 4, &"size": Vector2i(64, 36), &"transform": place,
			&"tan_half_fov": tan(deg_to_rad(35.0)), &"near": 0.05, &"far": 256.0})
	view._on_process_frame()

	assert_bool(get_tree().root.disable_3d).is_true()
	assert_bool(get_tree().root.audio_listener_enable_3d).is_false()
	assert_bool(view._picture.audio_listener_enable_3d).is_true()
	assert_int(view._drawn_view).is_equal(4)
	for camera: Camera3D in [view._picture_camera, view._depth_camera]:
		assert_bool(camera.global_transform.is_equal_approx(place)).is_true()
		assert_float(camera.fov).is_equal_approx(70.0, 0.001)
		assert_float(camera.far).is_equal(256.0)
	assert_that(view._picture.size).is_equal(Vector2i(64, 36))
	assert_that(view._depth.size).is_equal(Vector2i(64, 36))
	assert_int(view._picture_camera.cull_mask & GameView.DEPTH_LAYER).is_equal(0)
	assert_int(view._depth_camera.cull_mask & GameView.DEPTH_LAYER).is_equal(GameView.DEPTH_LAYER)


func test_a_world_with_no_environment_gets_plain_godot_s_light() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var world := view._picture.find_world_3d()
	var message := {&"type": BridgeProtocol.MessageType.VIEW, &"view": 1, &"size": Vector2i(64, 36),
			&"transform": Transform3D.IDENTITY, &"tan_half_fov": 0.5, &"near": 0.05, &"far": 256.0}
	view._on_message(message)
	view._on_process_frame()
	assert_object(view._picture_camera.environment).is_same(view._plain_environment)

	world.environment = Environment.new()
	view._on_message(message)
	view._on_process_frame()
	world.environment = null
	# The world's own Environment lights the picture, as it lights the game's camera.
	assert_object(view._picture_camera.environment).is_null()
