@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the mod's checks a
## text field to type into and reports, in answer to a TEST_COMMAND, the input that
## reached the editor.

const BridgeProtocol := preload("bridge_protocol.gd")
const FrameCapture := preload("frame_capture.gd")

var text_field := LineEdit.new()
var frame_capture: FrameCapture
## On Windows a real capture would take the player's pointer during a local test run, so
## the probe only tells the Bridge the mouse is captured. CI captures for real.
var fakes_capture := false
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
	# Keeps the editor drawing, so frames come whenever the mod asks for them.
	text_field.queue_redraw()


## Runs a TEST_COMMAND and returns the TEST_STATE that answers it.
func run(command: String) -> PackedByteArray:
	match command:
		"focus_text_field":
			text_field.grab_focus()
		"capture":
			_last_captured_motion = []
			if OS.get_name() == "Windows":
				fakes_capture = true
			else:
				Input.mouse_mode = Input.MOUSE_MODE_CAPTURED
		"release":
			fakes_capture = false
			Input.mouse_mode = Input.MOUSE_MODE_VISIBLE
		"state":
			pass
		"idle":
			# Nothing left to draw, as in an editor nobody touches.
			set_process(false)
			text_field.release_focus()
		"change_text":
			# One change, so one redraw.
			text_field.text += "x"
		_:
			push_warning("GDinMC Bridge: unknown test command %s" % command)
	return BridgeProtocol.encode_test_state(JSON.stringify({
		"text": text_field.text,
		"text_field_focused": text_field.has_focus(),
		"keys": _keys,
		"last_click": _last_click,
		"last_captured_motion": _last_captured_motion,
		"vsync": DisplayServer.window_get_vsync_mode() != DisplayServer.VSYNC_DISABLED,
		"sleep_usec": OS.low_processor_usage_mode_sleep_usec,
		"text_field_centre": [text_field.get_global_rect().get_center().x, text_field.get_global_rect().get_center().y],
		"pending_reads": frame_capture.pending_reads(),
	}))
