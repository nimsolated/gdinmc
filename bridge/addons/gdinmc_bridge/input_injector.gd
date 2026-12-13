extends RefCounted

## Turns the mod's KEY, MOUSE_BUTTON and MOUSE_MOTION messages into input events for
## the editor window, as if the player used the editor's own window.

const WHEEL_BUTTONS: Array[MouseButton] = [
	MOUSE_BUTTON_WHEEL_UP, MOUSE_BUTTON_WHEEL_DOWN, MOUSE_BUTTON_WHEEL_LEFT, MOUSE_BUTTON_WHEEL_RIGHT,
]

var _position := Vector2.ZERO
var _button_mask := 0


func key(message: Dictionary) -> void:
	var event := InputEventKey.new()
	event.pressed = message[&"pressed"]
	event.echo = message[&"echo"]
	# The mod knows keys by their position on a US keyboard, so one value serves all three.
	event.keycode = message[&"keycode"]
	event.physical_keycode = message[&"keycode"]
	event.key_label = message[&"keycode"]
	event.unicode = message[&"unicode"]
	event.location = message[&"location"]
	_set_modifiers(event, message[&"modifiers"])
	Input.parse_input_event(event)


func mouse_button(message: Dictionary) -> void:
	var event := InputEventMouseButton.new()
	var button: MouseButton = message[&"button"]
	event.button_index = button
	event.pressed = message[&"pressed"]
	event.double_click = message[&"double_click"]
	event.factor = message[&"factor"]
	_position = Vector2(message[&"position"])
	event.position = _position
	event.global_position = _position
	if button not in WHEEL_BUTTONS:
		var bit := 1 << (button - 1)
		_button_mask = (_button_mask | bit) if event.pressed else (_button_mask & ~bit)
	event.button_mask = _button_mask
	_set_modifiers(event, message[&"modifiers"])
	Input.parse_input_event(event)


func mouse_motion(message: Dictionary) -> void:
	var event := InputEventMouseMotion.new()
	var position := Vector2(message[&"position"])
	event.position = position
	event.global_position = position
	event.relative = position - _position
	event.screen_relative = event.relative
	event.velocity = Input.get_last_mouse_velocity()
	event.screen_velocity = event.velocity
	event.button_mask = _button_mask
	_position = position
	_set_modifiers(event, message[&"modifiers"])
	Input.parse_input_event(event)


static func _set_modifiers(event: InputEventWithModifiers, modifiers: int) -> void:
	event.shift_pressed = (modifiers & 1) != 0
	event.ctrl_pressed = (modifiers & 2) != 0
	event.alt_pressed = (modifiers & 4) != 0
	event.meta_pressed = (modifiers & 8) != 0
