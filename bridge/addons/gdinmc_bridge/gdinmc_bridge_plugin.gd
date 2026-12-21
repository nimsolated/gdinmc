@tool
extends EditorPlugin

## GDinMC's Bridge. It does nothing unless GDinMC started this editor, which it can
## tell from the GDINMC_PORT and GDINMC_TOKEN environment variables. Then a Play runs the
## game in the Minecraft world.

const BridgeConnection := preload("bridge_connection.gd")
const BridgeProtocol := preload("bridge_protocol.gd")
const FrameCapture := preload("frame_capture.gd")
const GameDebugger := preload("game_debugger.gd")
const GameRun := preload("game_run.gd")
const InputInjector := preload("input_injector.gd")
const MinecraftExport := preload("minecraft_export.gd")
const PictureShare := preload("game/picture_share.gd")
const TestProbe := preload("test_probe.gd")
const WindowFollower := preload("window_follower.gd")
const WindowPlacement := preload("window_placement.gd")

const FOCUSED_SLEEP_SETTING := &"interface/editor/timers/low_processor_mode_sleep_usec"
## The editor's time between frames while Minecraft shows it: 240 frames a second.
const FRAME_USEC := 4166
## Opened when GDINMC_TEST is set, which only GDinMC's client test run does.
const TEST_SCENE := "res://sample/main.tscn"

var _connection: BridgeConnection
var _frame_capture: FrameCapture
## Shares the editor's pictures on the GPU once Minecraft offers. Only then does the editor load the native library.
var _picture_share: PictureShare
var _game_debugger: GameDebugger
var _input_injector := InputInjector.new()
var _minecraft_export := MinecraftExport.new()
## The scripts the last class name check found, so a clash warns once and again only after it was gone.
var _class_name_clashes := PackedStringArray()
var _test_probe: TestProbe
var _test_scene_pending := false
## What the mod last heard about Godot's mouse capture.
var _reported_capture := false
## The pointer shape the mod last heard of. Godot's GUI sets it as the pointer moves over controls.
var _reported_shape := DisplayServer.CURSOR_ARROW
## The editor window's vsync, put back when the player gets the window back.
var _vsync_mode := DisplayServer.VSYNC_ENABLED
## The editor window's placement before it followed Minecraft's.
var _own_window: WindowPlacement
## Minecraft's window, as its last WINDOW_RECT gave it. A game in Minecraft opens its window there.
var _minecraft_window := Rect2i()


func _enter_tree() -> void:
	# Left in project.godot when Minecraft or the editor was killed during a game. Plain Godot cleans it too.
	GameRun.set_autoload(false)
	# The players export in their own editor sessions too.
	add_export_plugin(_minecraft_export)
	# The class list here is the last session's, so a class_name saved since then shows only when the scripts update.
	_warn_about_class_name_clashes()
	EditorInterface.get_resource_filesystem().script_classes_updated.connect(_warn_about_class_name_clashes)
	var port := OS.get_environment("GDINMC_PORT").to_int()
	if port <= 0:
		return
	_connection = BridgeConnection.new()
	var editor_window := DisplayServer.window_get_native_handle(DisplayServer.WINDOW_HANDLE)
	var error := _connection.connect_to_mod(port, BridgeProtocol.encode_hello(OS.get_environment("GDINMC_TOKEN"), editor_window))
	if error != OK:
		push_warning("GDinMC Bridge: could not connect to Minecraft on port %d (error %d)" % [port, error])
		_connection = null
		return
	_connection.message_received.connect(_on_message_received)
	_connection.connection_lost.connect(_on_connection_lost)
	_game_debugger = GameDebugger.new()
	_game_debugger.session_stopped.connect(_on_game_session_stopped)
	add_debugger_plugin(_game_debugger)
	# Minecraft's first WINDOW_RECT moves the window, so it is still where Godot put it.
	var layout := ConfigFile.new()
	layout.load(EditorInterface.get_editor_paths().get_project_settings_dir().path_join("editor_layout.cfg"))
	_own_window = WindowPlacement.new(get_window(), layout)
	# Behind Minecraft nobody sees the editor's window, and with vsync each of its frames waits for that
	# window's refresh: the editor drew 60 frames a second in Minecraft with vsync and 141 without.
	_vsync_mode = DisplayServer.window_get_vsync_mode()
	DisplayServer.window_set_vsync_mode(DisplayServer.VSYNC_DISABLED)
	_pace()
	_frame_capture = FrameCapture.new(get_viewport(), _connection)
	_picture_share = PictureShare.new(_connection.send, BridgeProtocol.PoolId.EDITOR)
	_frame_capture.share = _picture_share
	_frame_capture.use_share = true
	_frame_capture.start()
	if OS.get_environment("GDINMC_TEST") == "1":
		_test_probe = TestProbe.new()
		add_child(_test_probe)
		add_control_to_container(CONTAINER_TOOLBAR, _test_probe.text_field)
		_test_scene_pending = ResourceLoader.exists(TEST_SCENE)


func _exit_tree() -> void:
	EditorInterface.get_resource_filesystem().script_classes_updated.disconnect(_warn_about_class_name_clashes)
	remove_export_plugin(_minecraft_export)
	if _test_probe:
		remove_control_from_container(CONTAINER_TOOLBAR, _test_probe.text_field)
		_test_probe.text_field.queue_free()
		_test_probe.queue_free()
		_test_probe = null
	if _frame_capture:
		_frame_capture.stop()
		_frame_capture = null
	if _picture_share:
		_picture_share.close()
		_picture_share = null
	if _connection:
		_connection.close()
		_connection = null
	if _game_debugger:
		remove_debugger_plugin(_game_debugger)
		_game_debugger = null
	GameRun.set_autoload(false)


func _process(_delta: float) -> void:
	if not _connection:
		return
	_connection.poll()
	_frame_capture.flush_reads()
	var captured := _mouse_captured()
	if captured != _reported_capture:
		_reported_capture = captured
		_connection.send(BridgeProtocol.encode_mouse_mode(captured))
	var shape := DisplayServer.cursor_get_shape()
	if shape != _reported_shape:
		_reported_shape = shape
		_connection.send(BridgeProtocol.encode_cursor_shape(shape))


func _notification(what: int) -> void:
	# The editor sets its own time between frames whenever it gains or loses focus: 6.9 ms, at most 145
	# frames a second, with focus and 100 ms without, which behind Minecraft is always. Plugins are
	# children of the editor, so this runs after it.
	if what in [NOTIFICATION_APPLICATION_FOCUS_IN, NOTIFICATION_APPLICATION_FOCUS_OUT] and _connection and not _connection.is_lost():
		_pace()


## Paces the editor at 240 frames a second, or faster if the player set a shorter time between frames.
func _pace() -> void:
	OS.low_processor_usage_mode_sleep_usec = mini(_focused_sleep_usec(), FRAME_USEC)


func _focused_sleep_usec() -> int:
	return EditorInterface.get_editor_settings().get_setting(FOCUSED_SLEEP_SETTING)


func _on_message_received(message: Dictionary) -> void:
	match message[&"type"]:
		BridgeProtocol.MessageType.FRAME_CREDIT, BridgeProtocol.MessageType.FRAME_BYTES_CREDIT:
			if _test_scene_pending:
				_test_scene_pending = false
				EditorInterface.open_scene_from_path(TEST_SCENE)
				EditorInterface.set_main_screen_editor("3D")
			_frame_capture.add_credit(message[&"type"] == BridgeProtocol.MessageType.FRAME_BYTES_CREDIT)
		BridgeProtocol.MessageType.SHARE_OFFER:
			if message[&"pool"] == BridgeProtocol.PoolId.EDITOR:
				_connection.send_all(_picture_share.answer(message))
		BridgeProtocol.MessageType.SHARE_RESULT:
			if message[&"pool"] == BridgeProtocol.PoolId.EDITOR:
				_picture_share.take_result(message)
		BridgeProtocol.MessageType.SLOT_RETURN:
			if message[&"pool"] == BridgeProtocol.PoolId.EDITOR:
				_picture_share.return_slot(message[&"generation"], message[&"slot"])
				_frame_capture.slot_returned()
		BridgeProtocol.MessageType.WINDOW_RECT:
			_minecraft_window = message[&"rect"]
			WindowFollower.apply(get_window(), _minecraft_window)
		BridgeProtocol.MessageType.KEY:
			_input_injector.key(message)
		BridgeProtocol.MessageType.MOUSE_BUTTON:
			_input_injector.mouse_button(message)
		BridgeProtocol.MessageType.MOUSE_MOTION:
			_input_injector.mouse_motion(message, _mouse_captured())
		BridgeProtocol.MessageType.MOUSE_RELATIVE:
			_input_injector.mouse_relative(message, _mouse_captured())
		BridgeProtocol.MessageType.QUIT_REQUEST:
			# The editor quits as if its window's close button was pressed, so it asks about unsaved work.
			# Deferred, because a quit frees this plugin at once and the message arrives inside _process.
			get_parent().notification.call_deferred(NOTIFICATION_WM_CLOSE_REQUEST)
		BridgeProtocol.MessageType.PICTURE_SCALE:
			_frame_capture.set_divisor(message[&"divisor"])
		BridgeProtocol.MessageType.STOP_GAME:
			EditorInterface.stop_playing_scene()
		BridgeProtocol.MessageType.GAME_SUSPEND:
			_game_debugger.suspend(message[&"suspended"])


func _on_connection_lost() -> void:
	_frame_capture.stop()
	_picture_share.close()
	# Minecraft can no longer finish a freelook or a drag, and the player needs the window back.
	_input_injector.release_buttons()
	DisplayServer.window_set_vsync_mode(_vsync_mode)
	OS.low_processor_usage_mode_sleep_usec = _focused_sleep_usec()
	var window := get_window()
	window.borderless = false
	_own_window.put_back(window)
	window.move_to_foreground()
	# The game's own link to Minecraft is gone too, so the game quits.
	GameRun.set_autoload(false)


## Godot calls this at every Play, after the build and before the game starts.
func _run_scene(_scene: String, args: PackedStringArray) -> PackedStringArray:
	var in_minecraft := _connection != null and not _connection.is_lost()
	GameRun.set_autoload(in_minecraft)
	return GameRun.windowed(args, _minecraft_window) if in_minecraft else args


## Deferred, because a Play during a game stops the old game right before it starts the new one,
## and the new game's autoload must stay.
func _on_game_session_stopped() -> void:
	_remove_autoload_after_play.call_deferred()


func _remove_autoload_after_play() -> void:
	if not EditorInterface.is_playing_scene():
		GameRun.set_autoload(false)


## Godot calls this while it saves the project's editor layout, right after it wrote its
## window's placement, which is Minecraft's while the editor follows it.
func _get_window_layout(configuration: ConfigFile) -> void:
	if _connection and not _connection.is_lost():
		_own_window.write_saved(configuration)


func _warn_about_class_name_clashes(classes: Array[Dictionary] = ProjectSettings.get_global_class_list()) -> void:
	var clashes := GameRun.class_name_clashes(classes)
	for path in clashes:
		if path not in _class_name_clashes:
			push_warning(("GDinMC Bridge: %s takes the name of one of the Bridge's Minecraft classes, so scripts that use"
					+ " the name fail to parse. Rename its class_name.") % path)
	_class_name_clashes = clashes


## Godot captures the mouse for freelook and some drags.
func _mouse_captured() -> bool:
	return DisplayServer.mouse_get_mode() == DisplayServer.MOUSE_MODE_CAPTURED
