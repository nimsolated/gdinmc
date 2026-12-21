extends Node

## The game's picture of its world, which Minecraft lays over its own frame. A camera in a SubViewport stands where each VIEW from
## the mod puts it, at Minecraft's camera with its bobbing, and draws the world the game's scene lives in on a clear background.
## A second camera at the same place gives each pixel's distance, packed by world_depth.gdshader, and on Forward+ and Mobile
## depth_effect.gd packs it from the picture's own draw instead. Both go back on the view link, the game's second connection to the mod. Godot plays the game's sound, heard from the first camera. The game's own window draws no
## 3D, and the mod keeps it behind Minecraft's window. A VIEW_BOUNDS tells the mod what the world draws, so a VIEW asks only for
## the part of Minecraft's screen that shows it, through an off-centre frustum, or for no picture at all. The window's 2D, the
## game's HUD and UI, goes on the view link too, one picture for each FRAME_CREDIT, and a CANVAS_PLACE tells the mod where it shows.
## While the player controls the game, their keys and mouse come in on the view link, as they reach the editor in Focus. When
## Minecraft offers to share the pictures on the GPU and the game can, they go through picture_share.gd's pool instead, and the 2D
## over Minecraft's screen through a pool of its own.

signal connection_lost

const BridgeConnection := preload("../bridge_connection.gd")
const BridgeProtocol := preload("../bridge_protocol.gd")
const DepthEffect := preload("depth_effect.gd")
const ColourPass := preload("colour_pass.gd")
const FrameCapture := preload("../frame_capture.gd")
const GameProtocol := preload("game_protocol.gd")
const InputInjector := preload("../input_injector.gd")
const PictureShare := preload("picture_share.gd")
const WindowFollower := preload("../window_follower.gd")
const WORLD_DEPTH_SHADER := preload("world_depth.gdshader")
## The render layer only the depth quad is on, so the picture's camera never draws it.
const DEPTH_LAYER := 1 << 19
## The game's frame rate when its project sets none, as the editor's Bridge paces the editor behind Minecraft.
const MAX_FPS_BEHIND_MINECRAFT := 240
## How often a VIEW_BOUNDS goes out. A node that moves out of the last bounds is cut off at their edge until the next.
const BOUNDS_PER_SECOND := 20
## [P] The side of the cells the bounds gather nodes in, one box per cell, so a node far from the rest, such as one that follows
## the player, has a box of its own and does not stretch the scene's box round the camera.
const BOUNDS_CELL_SIZE := 16.0
## [P] How far past its rect a Control may draw, as a shadow or an outline does, in window pixels. The 2D is read only this far
## round the visible Controls.
const CANVAS_MARGIN := 16
## The root's quality settings, which the picture's viewport takes so the world looks as the project sets it.
const QUALITY_SETTINGS: Array[StringName] = [&"msaa_3d", &"screen_space_aa", &"use_taa", &"use_debanding",
		&"scaling_3d_mode", &"scaling_3d_scale", &"fsr_sharpness", &"texture_mipmap_bias", &"anisotropic_filtering_level",
		&"mesh_lod_threshold", &"use_occlusion_culling", &"positional_shadow_atlas_size", &"positional_shadow_atlas_16_bits",
		&"vrs_mode"]

var _link := BridgeConnection.new()
var _picture := SubViewport.new()
var _picture_camera := Camera3D.new()
## The second camera's viewport, its camera and its quad's material, made only where the picture's draw cannot pack its own depth.
var _depth: SubViewport
var _depth_camera: Camera3D
var _depth_material: ShaderMaterial
## On Forward+ and Mobile: the pass that packs the depth, the picture camera's Compositor that runs it after the game's effects, and the
## game's effects it last took.
var _depth_effect: DepthEffect
## On Mobile: the pass that makes the half-float picture into the bytes the share and the view link take.
var _colour_pass: ColourPass
var _compositor := Compositor.new()
var _game_effects: Array[CompositorEffect] = []
## Every WorldEnvironment in the tree, as a set: a camera's Compositor replaces the world's, so the picture camera's takes its effects.
var _world_environments: Dictionary[WorldEnvironment, bool] = {}
## On Forward+ and Mobile: the textures the pass writes, the packed bytes and the distances as floats, on the RenderingDevice and as
## the RenderingServer's, and their size.
var _depth_texture := RID()
var _depth_picture := RID()
var _distance_texture := RID()
var _distance_picture := RID()
var _depth_size := Vector2i.ZERO
## The picture's Environment when neither the game's camera nor its world has one. Plain Godot lights such a world with the
## project's clear colour on Forward+ and Mobile, and with no ambient light on Compatibility. The picture's clear colour is
## see-through, and Compatibility would light it as the depth viewport drew last, so the picture asks for the plain light.
## Its ambient light follows Minecraft's, where it has some.
var plain_environment := Environment.new()
## The newest VIEW not drawn yet, or empty. An older one waiting is dropped, as Minecraft only needs the newest.
var _next_view: Dictionary = {}
## The VIEW drawn in this frame, read once the frame is drawn, or -1.
var _drawn_view := -1
## Every GeometryInstance3D and FogVolume in the tree but this node's own, as a set: what the world's bounds are made of.
var _drawables: Dictionary[VisualInstance3D, bool] = {}
## Per cell of BOUNDS_CELL_SIZE, the box round the nodes whose centre is in it. Kept to be cleared, not made, at each VIEW_BOUNDS.
var _cell_boxes: Dictionary[Vector3i, AABB] = {}
var _next_bounds_usec := 0
## Every CanvasItem in the tree but this node's own, as a set: what the window's 2D may be made of.
var _canvas_items: Dictionary[CanvasItem, bool] = {}
## Sends the window's 2D, as the editor's Bridge sends the editor's. Made once the view link is up.
var _canvas_capture: FrameCapture
## The CanvasPlace the mod last heard of, or -1 before the first.
var _canvas_place := -1
## FRAME_CREDITs that came while the mod had no 2D to show, kept for when it has.
var _held_credits := 0
var _input_injector := InputInjector.new()
var _picture_share := PictureShare.new(_link.send, BridgeProtocol.PoolId.WORLD)
## The 2D's pool, which [member _canvas_capture] copies into while the 2D shows over Minecraft's screen.
var _canvas_share := PictureShare.new(_link.send, BridgeProtocol.PoolId.CANVAS)
## What the mod last heard about the game's mouse capture. Before the first MOUSE_MODE it takes the mouse as free.
var _reported_capture := false
## The pointer shape the mod last heard of. Before the first CURSOR_SHAPE it takes the arrow.
var _reported_shape := DisplayServer.CURSOR_ARROW


## [param game] is the id this game's WELCOME gave.
func start(port: int, token: String, game: int) -> Error:
	var window := DisplayServer.window_get_native_handle(DisplayServer.WINDOW_HANDLE)
	var error := _link.connect_to_mod(port, GameProtocol.encode_view_hello(token, game, window, OS.get_process_id()))
	if error != OK:
		return error
	_canvas_capture = FrameCapture.new(get_tree().root, _link)
	_canvas_capture.region = _canvas_rect
	_canvas_capture.share = _canvas_share
	_canvas_capture.start()
	_link.message_received.connect(_on_message)
	_link.connection_lost.connect(_on_connection_lost)
	# process_frame comes while Minecraft's pause suspends the tree, so the picture follows the camera then too.
	get_tree().process_frame.connect(_on_process_frame)
	RenderingServer.frame_post_draw.connect(_on_frame_post_draw)
	return OK


func _ready() -> void:
	var root := get_tree().root
	# Nobody sees the window's 3D, and the sound is heard from the picture's camera, which stands where Minecraft's does.
	root.disable_3d = true
	root.audio_listener_enable_3d = false
	# With V-Sync each VIEW waited for the hidden window's refresh: 42.6 ms from VIEW to picture with it, 37.0 without.
	DisplayServer.window_set_vsync_mode(DisplayServer.VSYNC_DISABLED)
	# Without a cap the game would spin while no VIEW comes. A project's own Max FPS still holds, as in plain Godot.
	if Engine.max_fps == 0:
		Engine.max_fps = MAX_FPS_BEHIND_MINECRAFT
	for setting in QUALITY_SETTINGS:
		_picture.set(setting, root.get(setting))
	_picture.transparent_bg = true
	# Mobile's clear target keeps 2 bits of alpha, so there the picture is drawn in half floats and colour_pass.gd makes it bytes.
	_picture.use_hdr_2d = RenderingServer.get_current_rendering_method() == "mobile"
	if _picture.use_hdr_2d:
		_colour_pass = ColourPass.new()
	_picture.audio_listener_enable_3d = true
	if RenderingServer.get_current_rendering_method() == "gl_compatibility":
		plain_environment.ambient_light_source = Environment.AMBIENT_SOURCE_DISABLED
		plain_environment.reflected_light_source = Environment.REFLECTION_SOURCE_DISABLED
	else:
		plain_environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
		plain_environment.ambient_light_color = ProjectSettings.get_setting("rendering/environment/defaults/default_clear_color")
	_picture_camera.cull_mask &= ~DEPTH_LAYER
	var pairs: Array[Array] = [[_picture, _picture_camera]]
	if RenderingServer.get_current_rendering_method() in ["forward_plus", "mobile"]:
		_depth_effect = DepthEffect.new()
		_compositor.compositor_effects = [_depth_effect]
		_picture_camera.compositor = _compositor
	else:
		_make_depth_viewport()
		pairs.append([_depth, _depth_camera])
	for pair: Array in pairs:
		var viewport: SubViewport = pair[0]
		var camera: Camera3D = pair[1]
		viewport.render_target_update_mode = SubViewport.UPDATE_DISABLED
		# The frustum's height is set and its width follows the picture's aspect, which Minecraft makes the window's own.
		camera.keep_aspect = Camera3D.KEEP_HEIGHT
		viewport.add_child(camera)
		camera.current = true
		add_child(viewport)
	var tree := get_tree()
	for node in tree.root.find_children("*", "", true, false):
		_on_node_added(node)
	tree.node_added.connect(_on_node_added)
	tree.node_removed.connect(_on_node_removed)


func _make_depth_viewport() -> void:
	_depth = SubViewport.new()
	_depth_camera = Camera3D.new()
	_depth_material = ShaderMaterial.new()
	_depth.debug_draw = Viewport.DEBUG_DRAW_UNSHADED
	_depth.positional_shadow_atlas_size = 0
	# What Minecraft's blocks hide needs no depth either.
	_depth.use_occlusion_culling = _picture.use_occlusion_culling
	# Godot's own environment would tone map and fog the packed distances. Plain clear colour and linear keep the bytes whole.
	_depth_camera.environment = Environment.new()
	_depth_camera.attributes = CameraAttributesPractical.new()
	_depth_material.shader = WORLD_DEPTH_SHADER
	_depth_material.render_priority = Material.RENDER_PRIORITY_MAX
	var screen := QuadMesh.new()
	screen.size = Vector2(2, 2)
	var quad := MeshInstance3D.new()
	quad.mesh = screen
	quad.material_override = _depth_material
	quad.layers = DEPTH_LAYER
	quad.cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_OFF
	# It fills the screen from the camera's own place, which culling would take as out of view.
	quad.extra_cull_margin = 16384
	_depth_camera.add_child(quad)


func _exit_tree() -> void:
	# The mod can no longer finish a drag once the link closes.
	_input_injector.release_buttons()
	if _canvas_capture:
		_canvas_capture.stop()
	_picture_share.close()
	_canvas_share.close()
	_free_depth_texture()
	_link.close()


func _on_message(message: Dictionary) -> void:
	match message[&"type"]:
		BridgeProtocol.MessageType.VIEW:
			_next_view = message
		BridgeProtocol.MessageType.FRAME_CREDIT:
			if _canvas_place > BridgeProtocol.CanvasPlace.NONE:
				_canvas_capture.add_credit()
			else:
				_held_credits += 1
		BridgeProtocol.MessageType.WINDOW_RECT:
			WindowFollower.apply(get_window(), message[&"rect"])
		BridgeProtocol.MessageType.KEY:
			_input_injector.key(message)
		BridgeProtocol.MessageType.MOUSE_BUTTON:
			_input_injector.mouse_button(message)
		BridgeProtocol.MessageType.MOUSE_MOTION:
			_input_injector.mouse_motion(message, _mouse_captured())
		BridgeProtocol.MessageType.MOUSE_RELATIVE:
			_input_injector.mouse_relative(message, _mouse_captured())
		BridgeProtocol.MessageType.SHARE_OFFER:
			var share := _share_of(message[&"pool"])
			if share:
				_link.send_all(share.answer(message))
		BridgeProtocol.MessageType.SHARE_RESULT:
			var share := _share_of(message[&"pool"])
			if share:
				share.take_result(message)
		BridgeProtocol.MessageType.SLOT_RETURN:
			var share := _share_of(message[&"pool"])
			if share:
				share.return_slot(message[&"generation"], message[&"slot"])


## The share of [param pool], a [enum BridgeProtocol.PoolId], or null for a pool this game has none of.
func _share_of(pool: int) -> PictureShare:
	match pool:
		BridgeProtocol.PoolId.WORLD:
			return _picture_share
		BridgeProtocol.PoolId.CANVAS:
			return _canvas_share
	return null


func _on_connection_lost() -> void:
	_input_injector.release_buttons()
	connection_lost.emit()


func _on_process_frame() -> void:
	_link.poll()
	var captured := _mouse_captured()
	if captured != _reported_capture:
		_reported_capture = captured
		_link.send(BridgeProtocol.encode_mouse_mode(captured))
	var shape := DisplayServer.cursor_get_shape()
	if shape != _reported_shape:
		_reported_shape = shape
		_link.send(BridgeProtocol.encode_cursor_shape(shape))
	if _canvas_capture:
		_canvas_capture.flush_reads()
	# Held credits go out a frame after the place left NONE: given at once, they would capture the frame drawn before, which
	# lacks the place's background.
	if _canvas_place > BridgeProtocol.CanvasPlace.NONE:
		for _credit in _held_credits:
			_canvas_capture.add_credit()
		_held_credits = 0
	var now := Time.get_ticks_usec()
	if now >= _next_bounds_usec:
		_next_bounds_usec = now + 1000000 / BOUNDS_PER_SECOND
		_link.send(_view_bounds())
		_place_canvas(_canvas_place_now())
	if _next_view.is_empty():
		return
	var view := _next_view
	_next_view = {}
	_picture_camera.transform = view[&"transform"]
	if _depth_camera:
		_depth_camera.transform = view[&"transform"]
	# A VIEW with no picture still moves the cameras, as the game's sound is heard from the picture's.
	var size: Vector2i = view[&"size"]
	if size.x == 0 or size.y == 0:
		return
	var window: Rect2 = view[&"window"]
	var near: float = view[&"near"]
	var far: float = view[&"far"]
	_picture.size = size
	_picture_camera.set_frustum(window.size.y * near, window.get_center() * near, near, far)
	if _depth:
		_depth.size = size
		_depth_camera.set_frustum(window.size.y * near, window.get_center() * near, near, far)
	# The game's own camera says what its world looks like. It no longer says where it is seen from.
	var game_camera := get_tree().root.get_camera_3d()
	var environment: Environment = null
	if game_camera:
		_picture_camera.cull_mask = game_camera.cull_mask & ~DEPTH_LAYER
		if _depth_camera:
			_depth_camera.cull_mask = game_camera.cull_mask | DEPTH_LAYER
		environment = game_camera.environment
		_picture_camera.attributes = game_camera.attributes
		if not _depth_effect:
			_picture_camera.compositor = game_camera.compositor
	var world := _picture.find_world_3d()
	_picture_camera.environment = environment if environment or world.environment or world.fallback_environment \
			else plain_environment
	if _depth_effect:
		_follow_game_effects(game_camera.compositor if game_camera else null, world)
		_make_depth_texture(size)
		_depth_effect.aim(_depth_texture, _distance_texture, near, far)
	else:
		_depth_material.set_shader_parameter(&"near_plane", near)
		_depth_material.set_shader_parameter(&"far_plane", far)
		_depth.render_target_update_mode = SubViewport.UPDATE_ONCE
	_picture.render_target_update_mode = SubViewport.UPDATE_ONCE
	_drawn_view = view[&"view"]


## Gives the picture camera's Compositor the game's own effects, from [param camera_compositor] or else from a WorldEnvironment of
## [param world], then the depth pass, so the pass sees the depth as the game's effects leave it.
func _follow_game_effects(camera_compositor: Compositor, world: World3D) -> void:
	var game_compositor := camera_compositor
	if game_compositor == null:
		for node: WorldEnvironment in _world_environments:
			if node.compositor and node.is_inside_tree() and node.get_viewport().find_world_3d() == world:
				game_compositor = node.compositor
				break
	var effects: Array[CompositorEffect] = []
	if game_compositor:
		effects = game_compositor.compositor_effects
	if effects == _game_effects:
		return
	_game_effects = effects.duplicate()
	# A copy, so the game's own Compositor never gets the pass.
	var with_depth := effects.duplicate()
	with_depth.append(_depth_effect)
	_compositor.compositor_effects = with_depth


func _make_depth_texture(size: Vector2i) -> void:
	if size == _depth_size:
		return
	_free_depth_texture()
	var device := RenderingServer.get_rendering_device()
	var format := RDTextureFormat.new()
	format.width = size.x
	format.height = size.y
	format.usage_bits = RenderingDevice.TEXTURE_USAGE_STORAGE_BIT | RenderingDevice.TEXTURE_USAGE_SAMPLING_BIT \
			| RenderingDevice.TEXTURE_USAGE_CAN_COPY_FROM_BIT
	format.format = RenderingDevice.DATA_FORMAT_R8G8B8A8_UNORM
	_depth_texture = device.texture_create(format, RDTextureView.new())
	_depth_picture = RenderingServer.texture_rd_create(_depth_texture)
	format.format = RenderingDevice.DATA_FORMAT_R32_SFLOAT
	_distance_texture = device.texture_create(format, RDTextureView.new())
	_distance_picture = RenderingServer.texture_rd_create(_distance_texture)
	_depth_size = size


func _free_depth_texture() -> void:
	for picture: RID in [_depth_picture, _distance_picture]:
		if picture.is_valid():
			RenderingServer.free_rid(picture)
	for texture: RID in [_depth_texture, _distance_texture]:
		if texture.is_valid():
			RenderingServer.get_rendering_device().free_rid(texture)
	_depth_picture = RID()
	_depth_texture = RID()
	_distance_picture = RID()
	_distance_texture = RID()
	_depth_size = Vector2i.ZERO


## The VIEW_BOUNDS of what the picture would draw now, in the world's global space.
func _view_bounds() -> PackedByteArray:
	var game_camera := get_tree().root.get_camera_3d()
	var world := _picture.find_world_3d()
	var environment := game_camera.environment if game_camera and game_camera.environment else world.environment
	if environment == null:
		environment = world.fallback_environment
	# A background or volumetric fog covers the whole picture, wherever the nodes are.
	if environment and (environment.background_mode != Environment.BG_CLEAR_COLOR or environment.volumetric_fog_enabled):
		return BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.EVERYWHERE, [])
	var cull_mask := game_camera.cull_mask if game_camera else 0xFFFFFFFF
	_cell_boxes.clear()
	for node: VisualInstance3D in _drawables:
		# A shadows-only instance, such as Minecraft's cubes, draws no pixel of the picture.
		if node is GeometryInstance3D \
				and (node as GeometryInstance3D).cast_shadow == GeometryInstance3D.SHADOW_CASTING_SETTING_SHADOWS_ONLY:
			continue
		if node.is_visible_in_tree() and (node.layers & cull_mask) != 0 and node.get_world_3d() == world:
			var box := node.global_transform * node.get_aabb()
			if not box.is_finite():
				return BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.EVERYWHERE, [])
			var cell := Vector3i((box.get_center() / BOUNDS_CELL_SIZE).floor())
			var cell_box: AABB = _cell_boxes.get(cell, box)
			_cell_boxes[cell] = cell_box.merge(box)
	if _cell_boxes.is_empty():
		return BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.NOTHING, [])
	var boxes: Array[AABB] = []
	boxes.assign(_cell_boxes.values())
	# shortcut: past the most boxes one box goes round them all, so a scene spread over that many cells asks for the space
	# between them too; merge the nearest boxes instead if that ever matters.
	if boxes.size() > BridgeProtocol.MAX_VIEW_BOUNDS_BOXES:
		var all := boxes[0]
		for box in boxes:
			all = all.merge(box)
		boxes = [all]
	return BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.BOXES, boxes)


## Where the window's 2D shows now: over Minecraft's screen as a HUD when the scene is 3D, on the Editor Monitor's panel when
## the scene's root is 2D or Control, as it fills the window in plain Godot, and nowhere while none of it is visible.
func _canvas_place_now() -> int:
	var tree := get_tree()
	for item: CanvasItem in _canvas_items:
		if item.is_visible_in_tree() and item.get_viewport() == tree.root:
			return BridgeProtocol.CanvasPlace.PANEL if tree.current_scene is CanvasItem else BridgeProtocol.CanvasPlace.SCREEN
	return BridgeProtocol.CanvasPlace.NONE


## The part of the window the 2D may draw in, so only that is read and sent: the box round the root viewport's visible Controls,
## grown by [constant CANVAS_MARGIN]. It is the whole window on the Editor Monitor's panel, and when something may draw anywhere: a
## visible CanvasItem that is not a Control, has a material or its own drawing, or an embedded window. Empty when nothing shows.
func _canvas_rect() -> Rect2i:
	var root := get_tree().root
	var window := Rect2i(Vector2i.ZERO, root.size)
	if _canvas_place == BridgeProtocol.CanvasPlace.PANEL or not root.get_embedded_subwindows().is_empty():
		return window
	var to_window := root.get_final_transform()
	var box := Rect2()
	var found := false
	for item: CanvasItem in _canvas_items:
		if not item.is_visible_in_tree() or item.get_viewport() != root:
			continue
		if item is not Control or item.material or item.has_method(&"_draw") or item.has_connections(&"draw"):
			return window
		var rect := to_window * item.get_global_transform_with_canvas() * Rect2(Vector2.ZERO, (item as Control).size)
		box = box.merge(rect) if found else rect
		found = true
	if not found:
		return Rect2i()
	var low := Vector2i((box.position - Vector2(CANVAS_MARGIN, CANVAS_MARGIN)).floor())
	var high := Vector2i((box.end + Vector2(CANVAS_MARGIN, CANVAS_MARGIN)).ceil())
	return Rect2i(low, high - low).intersection(window)


func _place_canvas(place: int) -> void:
	if place == _canvas_place:
		return
	_canvas_place = place
	_link.send(BridgeProtocol.encode_canvas_place(place))
	# The mod draws a shared 2D only over its screen. The Editor Monitor's panel takes the 2D's bytes.
	if _canvas_capture:
		_canvas_capture.use_share = place == BridgeProtocol.CanvasPlace.SCREEN
	# Over the screen Minecraft's world shows through where the 2D draws nothing. A 2D scene keeps its clear colour, as in
	# its own window.
	get_tree().root.transparent_bg = place != BridgeProtocol.CanvasPlace.PANEL


func _mouse_captured() -> bool:
	return DisplayServer.mouse_get_mode() == DisplayServer.MOUSE_MODE_CAPTURED


func _on_node_added(node: Node) -> void:
	if (node is GeometryInstance3D or node is FogVolume) and not is_ancestor_of(node):
		_drawables[node as VisualInstance3D] = true
	elif node is WorldEnvironment:
		_world_environments[node as WorldEnvironment] = true
	elif node is CanvasItem and not is_ancestor_of(node):
		_canvas_items[node as CanvasItem] = true


func _on_node_removed(node: Node) -> void:
	# A typed Dictionary refuses a key of another type, even to erase it.
	if node is VisualInstance3D:
		_drawables.erase(node)
	elif node is WorldEnvironment:
		_world_environments.erase(node)
	elif node is CanvasItem:
		_canvas_items.erase(node)


## shortcut: get_image() waits for the GPU, about 4 ms a picture at 1080p; read asynchronously, as frame_capture.gd does, if that
## ever costs the game its frame rate.
func _on_frame_post_draw() -> void:
	_picture_share.submit_copies()
	if _drawn_view < 0:
		return
	var view := _drawn_view
	_drawn_view = -1
	var colour_picture := _picture.get_texture().get_rid()
	if _colour_pass:
		colour_picture = _colour_pass.run(colour_picture, _picture.size)
	# A pool keeps the distances as floats. Only the renderers with the depth pass share, so Compatibility never needs them.
	var route := _picture_share.copy([colour_picture, _distance_picture], Vector2i.ZERO, _picture.size,
			{&"view": view, &"size": _picture.size})
	if route == PictureShare.Route.SHARED:
		return
	# A ViewportTexture's RID is a proxy, which Compatibility reads as empty, so a viewport's picture is read through its texture.
	var colour := RenderingServer.texture_2d_get(colour_picture) if _colour_pass else _picture.get_texture().get_image()
	var depth := RenderingServer.texture_2d_get(_depth_picture) if _depth_effect else _depth.get_texture().get_image()
	if colour == null or depth == null or colour.get_size() != depth.get_size():
		return
	for image: Image in [colour, depth]:
		if image.get_format() != Image.FORMAT_RGBA8:
			image.convert(Image.FORMAT_RGBA8)
	if route == PictureShare.Route.PROOF:
		_picture_share.prove([colour.get_data(), RenderingServer.texture_2d_get(_distance_picture).get_data()])
	_link.send_all([BridgeProtocol.encode_view_frame_header(view, colour.get_size()), colour.get_data(), depth.get_data()])
