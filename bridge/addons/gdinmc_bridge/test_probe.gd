@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the mod's checks a
## text field to type into and reports, in answer to a TEST_COMMAND, the input that
## reached the editor.

const BridgeProtocol := preload("bridge_protocol.gd")
const FOCUSED_SLEEP_SETTING := &"interface/editor/timers/low_processor_mode_sleep_usec"

var text_field := LineEdit.new()
var _keys := PackedStringArray()
var _last_click := []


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
		"window_size": [window_size.x, window_size.y],
		"ui_size": [ui_size.x, ui_size.y],
		"sleep_usec": OS.low_processor_usage_mode_sleep_usec,
		"focused_sleep_usec": EditorInterface.get_editor_settings().get_setting(FOCUSED_SLEEP_SETTING),
	}))
