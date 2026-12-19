extends Node

## The game's picture of its world, which Minecraft lays over its own frame. A camera in a SubViewport stands where each VIEW from
## the mod puts it, at Minecraft's camera with its bobbing, and draws the world the game's scene lives in on a clear background.
## A second camera at the same place gives each pixel's distance, packed by world_depth.gdshader. Both go back on the view link, the
## game's second connection to the mod. Godot plays the game's sound, heard from the first camera. The game's own window draws no
## 3D, and the mod keeps it behind Minecraft's window.

signal connection_lost

const BridgeConnection := preload("../bridge_connection.gd")
const BridgeProtocol := preload("../bridge_protocol.gd")
const GameProtocol := preload("game_protocol.gd")
const WindowFollower := preload("../window_follower.gd")
const WORLD_DEPTH_SHADER := preload("world_depth.gdshader")
## The render layer only the depth quad is on, so the picture's camera never draws it.
const DEPTH_LAYER := 1 << 19
## The game's frame rate when its project sets none, as the editor's Bridge paces the editor behind Minecraft.
const MAX_FPS_BEHIND_MINECRAFT := 240
## The root's quality settings, which the picture's viewport takes so the world looks as the project sets it.
const QUALITY_SETTINGS: Array[StringName] = [&"msaa_3d", &"screen_space_aa", &"use_taa", &"use_debanding",
		&"scaling_3d_mode", &"scaling_3d_scale", &"fsr_sharpness", &"texture_mipmap_bias", &"anisotropic_filtering_level",
		&"mesh_lod_threshold", &"use_occlusion_culling", &"positional_shadow_atlas_size", &"positional_shadow_atlas_16_bits",
		&"vrs_mode"]

var _link := BridgeConnection.new()
var _picture := SubViewport.new()
var _depth := SubViewport.new()
var _picture_camera := Camera3D.new()
var _depth_camera := Camera3D.new()
var _depth_material := ShaderMaterial.new()
## The picture's Environment when neither the game's camera nor its world has one. Plain Godot lights such a world with the
## project's clear colour on Forward+ and Mobile, and with no ambient light on Compatibility. The picture's clear colour is
## see-through, and Compatibility would light it as the depth viewport drew last, so the picture asks for the plain light.
var _plain_environment := Environment.new()
## The newest VIEW not drawn yet, or empty. An older one waiting is dropped, as Minecraft only needs the newest.
var _next_view: Dictionary = {}
## The VIEW drawn in this frame, read once the frame is drawn, or -1.
var _drawn_view := -1


## [param game] is the id this game's WELCOME gave.
func start(port: int, token: String, game: int) -> Error:
	var window := DisplayServer.window_get_native_handle(DisplayServer.WINDOW_HANDLE)
	var error := _link.connect_to_mod(port, GameProtocol.encode_view_hello(token, game, window, OS.get_process_id()))
	if error != OK:
		return error
	_link.message_received.connect(_on_message)
	_link.connection_lost.connect(connection_lost.emit)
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
	# Mobile's clear target keeps 2 bits of alpha, so there the picture is drawn in half floats and made 8-bit sRGB when read.
	_picture.use_hdr_2d = RenderingServer.get_current_rendering_method() == "mobile"
	_picture.audio_listener_enable_3d = true
	if RenderingServer.get_current_rendering_method() == "gl_compatibility":
		_plain_environment.ambient_light_source = Environment.AMBIENT_SOURCE_DISABLED
		_plain_environment.reflected_light_source = Environment.REFLECTION_SOURCE_DISABLED
	else:
		_plain_environment.ambient_light_source = Environment.AMBIENT_SOURCE_COLOR
		_plain_environment.ambient_light_color = ProjectSettings.get_setting("rendering/environment/defaults/default_clear_color")
	_picture_camera.cull_mask &= ~DEPTH_LAYER
	_depth.debug_draw = Viewport.DEBUG_DRAW_UNSHADED
	_depth.positional_shadow_atlas_size = 0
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
	for pair: Array in [[_picture, _picture_camera], [_depth, _depth_camera]]:
		var viewport: SubViewport = pair[0]
		var camera: Camera3D = pair[1]
		viewport.render_target_update_mode = SubViewport.UPDATE_DISABLED
		viewport.add_child(camera)
		camera.current = true
		add_child(viewport)


func _exit_tree() -> void:
	_link.close()


func _on_message(message: Dictionary) -> void:
	match message[&"type"]:
		BridgeProtocol.MessageType.VIEW:
			_next_view = message
		BridgeProtocol.MessageType.WINDOW_RECT:
			WindowFollower.apply(get_window(), message[&"rect"])


func _on_process_frame() -> void:
	_link.poll()
	if _next_view.is_empty():
		return
	var view := _next_view
	_next_view = {}
	var size: Vector2i = view[&"size"]
	var near: float = view[&"near"]
	var far: float = view[&"far"]
	var tan_half_fov: float = view[&"tan_half_fov"]
	_picture.size = size
	_depth.size = size
	for camera: Camera3D in [_picture_camera, _depth_camera]:
		camera.transform = view[&"transform"]
		camera.fov = rad_to_deg(2.0 * atan(tan_half_fov))
		camera.near = near
		camera.far = far
	# The game's own camera says what its world looks like. It no longer says where it is seen from.
	var game_camera := get_tree().root.get_camera_3d()
	var environment: Environment = null
	if game_camera:
		_picture_camera.cull_mask = game_camera.cull_mask & ~DEPTH_LAYER
		_depth_camera.cull_mask = game_camera.cull_mask | DEPTH_LAYER
		environment = game_camera.environment
		_picture_camera.attributes = game_camera.attributes
		_picture_camera.compositor = game_camera.compositor
	var world := _picture.find_world_3d()
	_picture_camera.environment = environment if environment or world.environment or world.fallback_environment \
			else _plain_environment
	_depth_material.set_shader_parameter(&"near_plane", near)
	_depth_material.set_shader_parameter(&"far_plane", far)
	_picture.render_target_update_mode = SubViewport.UPDATE_ONCE
	_depth.render_target_update_mode = SubViewport.UPDATE_ONCE
	_drawn_view = view[&"view"]


## shortcut: get_image() waits for the GPU, about 4 ms a picture at 1080p; read asynchronously, as frame_capture.gd does, if that
## ever costs the game its frame rate.
func _on_frame_post_draw() -> void:
	if _drawn_view < 0:
		return
	var view := _drawn_view
	_drawn_view = -1
	var colour := _picture.get_texture().get_image()
	var depth := _depth.get_texture().get_image()
	if colour == null or depth == null or colour.get_size() != depth.get_size():
		return
	if colour.get_format() == Image.FORMAT_RGBAH:
		colour.linear_to_srgb()
	for image: Image in [colour, depth]:
		if image.get_format() != Image.FORMAT_RGBA8:
			image.convert(Image.FORMAT_RGBA8)
	_link.send(BridgeProtocol.encode_view_frame_header(view, colour.get_size()))
	_link.send(colour.get_data())
	_link.send(depth.get_data())
