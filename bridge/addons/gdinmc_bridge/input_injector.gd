extends RefCounted

## Turns the mod's KEY, MOUSE_BUTTON, MOUSE_MOTION and MOUSE_RELATIVE messages into input
## events for the editor window, as if the player used the editor's own window.

const WHEEL_BUTTONS: Array[MouseButton] = [
	MOUSE_BUTTON_WHEEL_UP, MOUSE_BUTTON_WHEEL_DOWN, MOUSE_BUTTON_WHEEL_LEFT, MOUSE_BUTTON_WHEEL_RIGHT,
]

var _position := Vector2.ZERO
var _button_mask := 0


func key(message: Dictionary) -> void:
	Input.parse_input_event(key_event(message))


## Sets the three codes as Godot's own Windows build does. The keycode is the key's character on the player's layout when the key
## and its character are both plain ASCII. The digit row and keys of other scripts, such as Cyrillic, keep their US position.
static func key_event(message: Dictionary) -> InputEventKey:
	var event := InputEventKey.new()
	var position: Key = message[&"keycode"]
	var label: Key = message[&"label"]
	event.pressed = message[&"pressed"]
	event.echo = message[&"echo"]
	event.physical_keycode = position
	event.key_label = label if label != KEY_NONE else position
	var digit := position >= KEY_0 and position <= KEY_9
	event.keycode = label if _is_ascii(position) and _is_ascii(label) and not digit else position
	event.unicode = message[&"unicode"]
	event.location = message[&"location"]
	_set_modifiers(event, message[&"modifiers"])
	return event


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


func mouse_motion(message: Dictionary, captured: bool) -> void:
	var position := Vector2(message[&"position"])
	var relative := position - _position
	_position = position
	# While Godot captures the mouse it takes only MOUSE_RELATIVE. Positions sent before the mod
	# locked its pointer include the jump of Godot's own capture to the window's centre.
	if not captured:
		_parse_motion(relative, message[&"modifiers"])


func mouse_relative(message: Dictionary, captured: bool) -> void:
	# Sent until the mod hears that the capture ended.
	if captured:
		_parse_motion(Vector2(message[&"relative"]), message[&"modifiers"])


## Releases every button the mod pressed, for when the mod can no longer.
func release_buttons() -> void:
	for button in range(MOUSE_BUTTON_LEFT, MOUSE_BUTTON_XBUTTON2 + 1):
		var bit := 1 << (button - 1)
		if _button_mask & bit:
			_button_mask &= ~bit
			var event := InputEventMouseButton.new()
			event.button_index = button as MouseButton
			event.position = _position
			event.global_position = _position
			event.button_mask = _button_mask
			Input.parse_input_event(event)


func _parse_motion(relative: Vector2, modifiers: int) -> void:
	var event := InputEventMouseMotion.new()
	event.position = _position
	event.global_position = _position
	event.relative = relative
	event.screen_relative = relative
	event.velocity = Input.get_last_mouse_velocity()
	event.screen_velocity = event.velocity
	event.button_mask = _button_mask
	_set_modifiers(event, modifiers)
	Input.parse_input_event(event)


static func _is_ascii(key: Key) -> bool:
	return key >= KEY_SPACE and key <= KEY_ASCIITILDE


static func _set_modifiers(event: InputEventWithModifiers, modifiers: int) -> void:
	event.shift_pressed = (modifiers & 1) != 0
	event.ctrl_pressed = (modifiers & 2) != 0
	event.alt_pressed = (modifiers & 4) != 0
	event.meta_pressed = (modifiers & 8) != 0
