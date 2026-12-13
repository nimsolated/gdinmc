@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the mod's checks a
## text field to type into and reports, in answer to a TEST_COMMAND, the input that
## reached the editor.

const BridgeProtocol := preload("bridge_protocol.gd")
const FrameCapture := preload("frame_capture.gd")
const FOCUSED_SLEEP_SETTING := &"interface/editor/timers/low_processor_mode_sleep_usec"

var text_field := LineEdit.new()
## On Windows a real capture would take the player's pointer during a local test run, so
## the probe only tells the Bridge the mouse is captured. CI captures for real.
var fakes_capture := false
var frame_capture: FrameCapture
var _keys := PackedStringArray()
var _last_click := []
var _last_captured_motion := []


func _init() -> void:
	text_field.custom_minimum_size.x = 120
	text_field.placeholder_text = "GDinMC test"


func _input(event: InputEvent) -> void:
	var key := event as InputEventKey
	if key and key.pressed and not key.echo and key.keycode != KEY_NONE:
		_keys.append(OS.get_keycode_string(key.keycode))
	var button := event as InputEventMouseButton
	if button and button.pressed:
		_last_click = [button.position.x, button.position.y, button.button_index]
	var motion := event as InputEventMouseMotion
	if motion and (fakes_capture or DisplayServer.mouse_get_mode() == DisplayServer.MOUSE_MODE_CAPTURED):
		_last_captured_motion = [motion.relative.x, motion.relative.y]


func _process(_delta: float) -> void:
	# Keeps the editor drawing, so the frame rate shows the editor's own limit.
	text_field.queue_redraw()


## Runs a TEST_COMMAND and returns the TEST_STATE that answers it.
func run(command: String) -> PackedByteArray:
	match command:
		"focus_text_field":
			text_field.grab_focus()
		"lose_focus":
			# What the editor gets when its window loses focus.
			get_tree().notification(NOTIFICATION_APPLICATION_FOCUS_OUT)
		"capture":
			_last_captured_motion = []
			if OS.get_name() == "Windows":
				fakes_capture = true
			else:
				Input.mouse_mode = Input.MOUSE_MODE_CAPTURED
		"release":
			fakes_capture = false
			Input.mouse_mode = Input.MOUSE_MODE_VISIBLE
		"idle":
			# Nothing left to draw, as in an editor nobody touches.
			set_process(false)
			text_field.release_focus()
		"state":
			pass
		_:
			push_warning("GDinMC Bridge: unknown test command %s" % command)
	var window_size := get_window().size
	var ui_size := EditorInterface.get_base_control().size
	return BridgeProtocol.encode_test_state(JSON.stringify({
		"text": text_field.text,
		"text_field_focused": text_field.has_focus(),
		"keys": _keys,
		"last_click": _last_click,
		"last_captured_motion": _last_captured_motion,
		"window_size": [window_size.x, window_size.y],
		"ui_size": [ui_size.x, ui_size.y],
		"sleep_usec": OS.low_processor_usage_mode_sleep_usec,
		"focused_sleep_usec": EditorInterface.get_editor_settings().get_setting(FOCUSED_SLEEP_SETTING),
		"frames_drawn": Engine.get_frames_drawn(),
		"frames_sent": frame_capture.frames_sent,
		"capture_usec": frame_capture.capture_usec,
		"send_usec": frame_capture.send_usec,
		"renderer": RenderingServer.get_current_rendering_method(),
	}))
