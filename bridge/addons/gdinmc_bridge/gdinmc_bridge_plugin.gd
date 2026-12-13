@tool
extends EditorPlugin

## GDinMC's Bridge. It does nothing unless GDinMC started this editor, which it can
## tell from the GDINMC_PORT and GDINMC_TOKEN environment variables.

const BridgeConnection := preload("bridge_connection.gd")
const BridgeProtocol := preload("bridge_protocol.gd")
const FrameCapture := preload("frame_capture.gd")
const WindowFollower := preload("window_follower.gd")

const FOCUSED_SLEEP_SETTING := &"interface/editor/timers/low_processor_mode_sleep_usec"
## Opened when GDINMC_TEST is set, which only GDinMC's client test run does.
const TEST_SCENE := "res://sample/main.tscn"

var _connection: BridgeConnection
var _frame_capture: FrameCapture
var _test_scene_pending := false


func _enter_tree() -> void:
	var port := OS.get_environment("GDINMC_PORT").to_int()
	if port <= 0:
		return
	_connection = BridgeConnection.new()
	var error := _connection.connect_to_mod(port, OS.get_environment("GDINMC_TOKEN"))
	if error != OK:
		push_warning("GDinMC Bridge: could not connect to Minecraft on port %d (error %d)" % [port, error])
		_connection = null
		return
	_connection.message_received.connect(_on_message_received)
	_connection.connection_lost.connect(_on_connection_lost)
	_frame_capture = FrameCapture.new(get_viewport(), _connection)
	_frame_capture.start()
	_test_scene_pending = OS.get_environment("GDINMC_TEST") == "1" and ResourceLoader.exists(TEST_SCENE)


func _exit_tree() -> void:
	if _frame_capture:
		_frame_capture.stop()
		_frame_capture = null
	if _connection:
		_connection.close()
		_connection = null


func _process(_delta: float) -> void:
	if _connection:
		_connection.poll()


func _notification(what: int) -> void:
	# The editor drops to its unfocused rate, 10 fps by default, whenever it loses focus, and
	# behind Minecraft it never has focus. Plugins are children of the editor, so this runs after it.
	if what == NOTIFICATION_APPLICATION_FOCUS_OUT and _connection and not _connection.is_lost():
		OS.low_processor_usage_mode_sleep_usec = EditorInterface.get_editor_settings().get_setting(FOCUSED_SLEEP_SETTING)


func _on_message_received(message: Dictionary) -> void:
	match message[&"type"]:
		BridgeProtocol.MessageType.FRAME_CREDIT:
			if _test_scene_pending:
				_test_scene_pending = false
				EditorInterface.open_scene_from_path(TEST_SCENE)
				EditorInterface.set_main_screen_editor("3D")
			_frame_capture.add_credit()
		BridgeProtocol.MessageType.WINDOW_RECT:
			WindowFollower.apply(get_window(), message[&"rect"])


func _on_connection_lost() -> void:
	_frame_capture.stop()
