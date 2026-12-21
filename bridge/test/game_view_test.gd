extends GdUnitTestSuite
## Each VIEW puts both of the view's cameras where Minecraft's camera stands, and the window leaves drawing and hearing 3D to them.
## The VIEW_BOUNDS hold what the picture would draw. The window's 2D goes to Minecraft while some of it is visible. The player's
## keys reach the game, and the mod hears of a change of the mouse's capture once.

const BridgeConnection := preload("res://addons/gdinmc_bridge/bridge_connection.gd")
const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const DepthEffect := preload("res://addons/gdinmc_bridge/game/depth_effect.gd")
const FrameCapture := preload("res://addons/gdinmc_bridge/frame_capture.gd")
const GameView := preload("res://addons/gdinmc_bridge/game/game_view.gd")
const InputInjector := preload("res://addons/gdinmc_bridge/input_injector.gd")

var _root_disables_3d: bool
var _root_hears_3d: bool
var _root_transparent: bool
var _current_scene: Node
var _root_size: Vector2i


func before_test() -> void:
	_root_disables_3d = get_tree().root.disable_3d
	_root_hears_3d = get_tree().root.audio_listener_enable_3d
	_root_transparent = get_tree().root.transparent_bg
	_current_scene = get_tree().current_scene
	_root_size = get_tree().root.size


func after_test() -> void:
	get_tree().root.disable_3d = _root_disables_3d
	get_tree().root.audio_listener_enable_3d = _root_hears_3d
	get_tree().root.transparent_bg = _root_transparent
	get_tree().current_scene = _current_scene
	get_tree().root.size = _root_size
	# A failed key test must not leave R held for the suites after it.
	if Input.is_physical_key_pressed(KEY_R):
		Input.parse_input_event(InputInjector.key_event(_key(KEY_R, false)))
		Input.flush_buffered_events()


func test_a_view_places_both_cameras_and_the_window_leaves_3d_to_them() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var place := Transform3D(Basis.from_euler(Vector3(0.3, 2.2, 0)), Vector3(1, 2, 3))
	# Off centre, with the picture's edges at the tangents -0.5 left, 1.1 right, -0.25 bottom and 0.65 top: as wide as 64x36.
	view._on_message({&"type": BridgeProtocol.MessageType.VIEW, &"view": 4, &"size": Vector2i(64, 36), &"transform": place,
			&"window": Rect2(-0.5, -0.25, 1.6, 0.9), &"near": 0.05, &"far": 256.0})
	view._on_process_frame()

	assert_bool(get_tree().root.disable_3d).is_true()
	assert_bool(get_tree().root.audio_listener_enable_3d).is_false()
	assert_bool(view._picture.audio_listener_enable_3d).is_true()
	assert_int(view._drawn_view).is_equal(4)
	var frustum := Projection.create_frustum(-0.5 * 0.05, 1.1 * 0.05, -0.25 * 0.05, 0.65 * 0.05, 0.05, 256.0)
	for camera: Camera3D in [view._picture_camera, view._depth_camera]:
		assert_bool(camera.global_transform.is_equal_approx(place)).is_true()
		var projection := camera.get_camera_projection()
		for column in 4:
			assert_vector(projection[column]).is_equal_approx(frustum[column], Vector4.ONE * 0.0001)
	assert_that(view._picture.size).is_equal(Vector2i(64, 36))
	assert_that(view._depth.size).is_equal(Vector2i(64, 36))
	assert_int(view._picture_camera.cull_mask & GameView.DEPTH_LAYER).is_equal(0)
	assert_int(view._depth_camera.cull_mask & GameView.DEPTH_LAYER).is_equal(GameView.DEPTH_LAYER)


func test_a_view_with_no_picture_moves_the_cameras_and_draws_nothing() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var picture_size := view._picture.size
	var place := Transform3D(Basis.from_euler(Vector3(0.3, 2.2, 0)), Vector3(1, 2, 3))
	view._on_message({&"type": BridgeProtocol.MessageType.VIEW, &"view": 5, &"size": Vector2i.ZERO, &"transform": place,
			&"window": Rect2(), &"near": 0.05, &"far": 256.0})
	view._on_process_frame()

	# The picture's camera is the game's ear, so it follows Minecraft's camera even when nothing is drawn.
	for camera: Camera3D in [view._picture_camera, view._depth_camera]:
		assert_bool(camera.global_transform.is_equal_approx(place)).is_true()
	assert_int(view._drawn_view).is_equal(-1)
	for viewport: SubViewport in [view._picture, view._depth]:
		assert_that(viewport.size).is_equal(picture_size)
		assert_int(viewport.render_target_update_mode).is_equal(SubViewport.UPDATE_DISABLED)


func test_a_world_with_no_environment_gets_plain_godot_s_light() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var world := view._picture.find_world_3d()
	var message := {&"type": BridgeProtocol.MessageType.VIEW, &"view": 1, &"size": Vector2i(64, 36),
			&"transform": Transform3D.IDENTITY, &"window": Rect2(-0.5, -0.5, 1, 1), &"near": 0.05, &"far": 256.0}
	view._on_message(message)
	view._on_process_frame()
	assert_object(view._picture_camera.environment).is_same(view.plain_environment)

	world.environment = Environment.new()
	view._on_message(message)
	view._on_process_frame()
	world.environment = null
	# The world's own Environment lights the picture, as it lights the game's camera.
	assert_object(view._picture_camera.environment).is_null()


func test_view_bounds_hold_a_box_per_cell_round_the_visible_meshes() -> void:
	# One mesh is there before the view, the others come after it. The first and the third share a cell.
	var first := _box_at(self, Vector3(3, 4, 5))
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var second := _box_at(self, Vector3(-6, 0, 1))
	var third := _box_at(self, Vector3(5, 4, 5))
	var first_and_third := AABB(Vector3(2.5, 3.5, 4.5), Vector3(3, 1, 1))
	var second_box := AABB(Vector3(-6.5, -0.5, 0.5), Vector3.ONE)
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.BOXES, [first_and_third, second_box]))

	first.visible = false
	third.visible = false
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.BOXES, [second_box]))
	second.visible = false
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.NOTHING, []))


func test_more_cells_than_the_most_boxes_give_one_box_round_them_all() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	for cell in BridgeProtocol.MAX_VIEW_BOUNDS_BOXES + 1:
		_box_at(self, Vector3(cell * GameView.BOUNDS_CELL_SIZE, 0, 0))
	var all := AABB(Vector3(-0.5, -0.5, -0.5), Vector3(BridgeProtocol.MAX_VIEW_BOUNDS_BOXES * GameView.BOUNDS_CELL_SIZE + 1, 1, 1))
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.BOXES, [all]))


func test_a_world_of_its_own_is_left_out_of_view_bounds() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var viewport: SubViewport = auto_free(SubViewport.new())
	viewport.own_world_3d = true
	add_child(viewport)
	_box_at(viewport, Vector3.ZERO)
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.NOTHING, []))


func test_a_mesh_that_only_casts_shadows_is_left_out_of_view_bounds() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var shadow := _box_at(self, Vector3.ZERO)
	shadow.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_SHADOWS_ONLY
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.NOTHING, []))


func test_a_sky_draws_everywhere() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	_box_at(self, Vector3.ZERO)
	var environment := Environment.new()
	environment.background_mode = Environment.BG_SKY
	var world_environment: WorldEnvironment = auto_free(WorldEnvironment.new())
	world_environment.environment = environment
	add_child(world_environment)
	assert_array(view._view_bounds()).is_equal(_bounds(BridgeProtocol.ViewBoundsKind.EVERYWHERE, []))


func test_the_depth_pass_runs_after_the_transparent_surfaces_on_the_resolved_depth() -> void:
	var effect := DepthEffect.new()
	assert_int(effect.effect_callback_type).is_equal(CompositorEffect.EFFECT_CALLBACK_TYPE_POST_TRANSPARENT)
	assert_bool(effect.access_resolved_depth).is_true()


func test_the_picture_camera_runs_the_game_camera_s_effects_then_the_depth_pass() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._depth_effect = DepthEffect.new()
	var game_effect := CompositorEffect.new()
	var game_compositor := Compositor.new()
	game_compositor.compositor_effects = [game_effect]
	view._follow_game_effects(game_compositor, null)

	assert_array(view._compositor.compositor_effects).is_equal([game_effect, view._depth_effect])
	assert_array(game_compositor.compositor_effects).is_equal([game_effect])


func test_without_a_camera_compositor_the_picture_takes_the_world_environment_s() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._depth_effect = DepthEffect.new()
	var game_effect := CompositorEffect.new()
	var world_environment: WorldEnvironment = auto_free(WorldEnvironment.new())
	world_environment.compositor = Compositor.new()
	world_environment.compositor.compositor_effects = [game_effect]
	add_child(world_environment)
	view._follow_game_effects(null, view._picture.find_world_3d())

	assert_array(view._compositor.compositor_effects).is_equal([game_effect, view._depth_effect])
	world_environment.compositor = null
	view._follow_game_effects(null, view._picture.find_world_3d())
	assert_array(view._compositor.compositor_effects).is_equal([view._depth_effect])


func test_the_2d_shows_on_the_screen_of_a_3d_scene_while_some_is_visible() -> void:
	_set_current_scene(Node3D.new())
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	assert_int(view._canvas_place_now()).is_equal(BridgeProtocol.CanvasPlace.NONE)

	var layer: CanvasLayer = auto_free(CanvasLayer.new())
	add_child(layer)
	var hud: Control = auto_free(Control.new())
	layer.add_child(hud)
	assert_int(view._canvas_place_now()).is_equal(BridgeProtocol.CanvasPlace.SCREEN)
	layer.visible = false
	assert_int(view._canvas_place_now()).is_equal(BridgeProtocol.CanvasPlace.NONE)
	layer.visible = true
	hud.visible = false
	assert_int(view._canvas_place_now()).is_equal(BridgeProtocol.CanvasPlace.NONE)


func test_the_2d_of_a_canvas_item_scene_shows_on_the_panel_with_its_clear_colour() -> void:
	var scene := Control.new()
	_set_current_scene(scene)
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._on_process_frame()
	assert_int(view._canvas_place).is_equal(BridgeProtocol.CanvasPlace.PANEL)
	assert_bool(get_tree().root.transparent_bg).is_false()

	scene.visible = false
	view._next_bounds_usec = 0
	view._on_process_frame()
	assert_int(view._canvas_place).is_equal(BridgeProtocol.CanvasPlace.NONE)
	assert_bool(get_tree().root.transparent_bg).is_true()


func test_a_credit_held_while_no_2d_is_visible_goes_to_the_capture_a_frame_after_some_is() -> void:
	_set_current_scene(Node3D.new())
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._canvas_capture = FrameCapture.new(get_tree().root, view._link)
	# The last picture went out, so a credit waits in the capture for the next frame instead of reading the window at once.
	view._canvas_capture._unsent_picture = false
	view._on_process_frame()
	view._on_message({&"type": BridgeProtocol.MessageType.FRAME_CREDIT})
	assert_int(view._held_credits).is_equal(1)
	assert_int(view._canvas_capture._credits).is_equal(0)

	var layer: CanvasLayer = auto_free(CanvasLayer.new())
	layer.add_child(Control.new())
	add_child(layer)
	view._next_bounds_usec = 0
	view._on_process_frame()
	assert_int(view._canvas_place).is_equal(BridgeProtocol.CanvasPlace.SCREEN)
	assert_bool(get_tree().root.transparent_bg).is_true()
	assert_int(view._canvas_capture._credits).is_equal(0)
	view._on_process_frame()
	assert_int(view._held_credits).is_equal(0)
	assert_int(view._canvas_capture._credits).is_equal(1)
	view._on_message({&"type": BridgeProtocol.MessageType.FRAME_CREDIT})
	assert_int(view._canvas_capture._credits).is_equal(2)


func test_the_2d_is_read_only_round_the_visible_controls() -> void:
	# A headless root is 64x64, which would cut the rects.
	get_tree().root.size = Vector2i(1280, 720)
	_set_current_scene(Node3D.new())
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	assert_bool(view._canvas_rect().has_area()).is_false()

	var layer: CanvasLayer = auto_free(CanvasLayer.new())
	add_child(layer)
	var label := Label.new()
	label.position = Vector2(24, 24)
	label.size = Vector2(96, 32)
	layer.add_child(label)
	var button := Button.new()
	button.position = Vector2(24, 72)
	button.size = Vector2(96, 32)
	layer.add_child(button)
	var margin := GameView.CANVAS_MARGIN
	assert_that(view._canvas_rect()).is_equal(Rect2i(24 - margin, 24 - margin, 96 + 2 * margin, 80 + 2 * margin))
	layer.offset = Vector2(100, 0)
	assert_that(view._canvas_rect().position.x).is_equal(124 - margin)
	button.visible = false
	assert_that(view._canvas_rect().size.y).is_equal(32 + 2 * margin)


func test_the_2d_is_read_whole_where_something_may_draw_anywhere() -> void:
	get_tree().root.size = Vector2i(1280, 720)
	_set_current_scene(Node3D.new())
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	var window := Rect2i(Vector2i.ZERO, get_tree().root.size)
	var layer: CanvasLayer = auto_free(CanvasLayer.new())
	add_child(layer)
	var label := Label.new()
	label.size = Vector2(10, 10)
	layer.add_child(label)
	assert_that(view._canvas_rect()).is_not_equal(window)

	var sprite := Sprite2D.new()
	layer.add_child(sprite)
	assert_that(view._canvas_rect()).is_equal(window)
	sprite.visible = false
	label.material = CanvasItemMaterial.new()
	assert_that(view._canvas_rect()).is_equal(window)
	label.material = null
	label.draw.connect(func() -> void: pass)
	assert_that(view._canvas_rect()).is_equal(window)


func test_a_2d_on_the_panel_is_read_whole() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._canvas_place = BridgeProtocol.CanvasPlace.PANEL
	assert_that(view._canvas_rect()).is_equal(Rect2i(Vector2i.ZERO, get_tree().root.size))


func test_the_2d_s_rect_goes_out_and_an_unchanged_one_goes_out_as_such() -> void:
	var link := BridgeConnection.new()
	var capture := FrameCapture.new(get_tree().root, link)
	capture.region = func() -> Rect2i: return Rect2i(3, 4, 2, 1)
	var pixels := "ff00008000ff00ff".hex_decode()
	var window := Vector2i(1280, 720)
	capture._send(window, Rect2i(3, 4, 2, 1), pixels)
	assert_array(link._outgoing).is_equal([BridgeProtocol.encode_canvas_frame_header(Rect2i(3, 4, 2, 1), window), pixels])
	capture._send(window, Rect2i(3, 4, 2, 1), pixels.duplicate())
	assert_array(link._outgoing.back()).is_equal(BridgeProtocol.encode_canvas_frame_header(Rect2i(), window))
	var other := "0000000000ff00ff".hex_decode()
	capture._send(window, Rect2i(3, 4, 2, 1), other)
	assert_array(link._outgoing.back()).is_equal(other)
	capture._send(window, Rect2i(5, 4, 2, 1), other)
	assert_array(link._outgoing.back()).is_equal(other)
	capture._send(Vector2i(1920, 1080), Rect2i(5, 4, 2, 1), other)
	assert_array(link._outgoing.back()).is_equal(other)
	capture.stop()
	link.close()


func test_a_key_from_the_mod_reaches_the_game_s_input() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._on_message(_key(KEY_R, true))
	# Godot hands parsed events on at the frame's flush.
	Input.flush_buffered_events()
	assert_bool(Input.is_physical_key_pressed(KEY_R)).is_true()

	view._on_message(_key(KEY_R, false))
	Input.flush_buffered_events()
	assert_bool(Input.is_physical_key_pressed(KEY_R)).is_false()


func test_a_change_of_the_mouse_s_capture_is_sent_once() -> void:
	var view: GameView = auto_free(GameView.new())
	add_child(view)
	view._on_process_frame()
	assert_array(_sent(view, BridgeProtocol.MessageType.MOUSE_MODE)).is_empty()

	# As if the mod had heard of a capture that has ended since.
	view._reported_capture = true
	view._on_process_frame()
	view._on_process_frame()
	assert_array(_sent(view, BridgeProtocol.MessageType.MOUSE_MODE)).is_equal([BridgeProtocol.encode_mouse_mode(false)])


## [param scene] becomes a child of the root, as the tree's current scene must be.
func _set_current_scene(scene: Node) -> void:
	auto_free(scene)
	get_tree().root.add_child(scene)
	get_tree().current_scene = scene


func _box_at(parent: Node, place: Vector3) -> MeshInstance3D:
	var mesh: MeshInstance3D = auto_free(MeshInstance3D.new())
	mesh.mesh = BoxMesh.new()
	mesh.position = place
	parent.add_child(mesh)
	return mesh


func _bounds(kind: int, boxes: Array[AABB]) -> PackedByteArray:
	return BridgeProtocol.encode_view_bounds(kind, boxes)


## A KEY as the view link decodes it.
func _key(key: Key, pressed: bool) -> Dictionary:
	return {
		&"type": BridgeProtocol.MessageType.KEY, &"keycode": key, &"label": key, &"unicode": 0,
		&"location": KEY_LOCATION_UNSPECIFIED, &"pressed": pressed, &"echo": false, &"modifiers": 0,
	}


## The messages of [param type] the view queued on its link, which never connects in these tests.
func _sent(view: GameView, type: int) -> Array[PackedByteArray]:
	var sent: Array[PackedByteArray] = []
	sent.assign(view._link._outgoing.filter(func(bytes: PackedByteArray) -> bool: return bytes[BridgeProtocol.LENGTH_BYTES] == type))
	return sent
