extends GdUnitTestSuite
## The Bridge sets a key's three codes as Godot's own Windows build would on the player's layout.

const InputInjector := preload("res://addons/gdinmc_bridge/input_injector.gd")


func test_a_latin_layout_moves_the_keycode_to_the_label() -> void:
	# AZERTY: the key at US W reads Z, so Ctrl+Z undoes.
	_assert_codes(InputInjector.key_event(_press(KEY_W, KEY_Z)), KEY_Z, KEY_W, KEY_Z)
	# AZERTY: the key at US M reads a comma.
	_assert_codes(InputInjector.key_event(_press(KEY_M, KEY_COMMA)), KEY_COMMA, KEY_M, KEY_COMMA)


func test_the_digit_row_keeps_its_digits() -> void:
	# AZERTY: the key at US 1 reads &.
	_assert_codes(InputInjector.key_event(_press(KEY_1, KEY_AMPERSAND)), KEY_1, KEY_1, KEY_AMPERSAND)


func test_another_script_keeps_the_us_position() -> void:
	# Russian: the key at US Z reads Я, and Godot's shortcuts stay on it.
	_assert_codes(InputInjector.key_event(_press(KEY_Z, 0x42F)), KEY_Z, KEY_Z, 0x42F)


func test_a_key_without_a_character_is_its_own_label() -> void:
	_assert_codes(InputInjector.key_event(_press(KEY_ESCAPE, KEY_NONE)), KEY_ESCAPE, KEY_ESCAPE, KEY_ESCAPE)
	# The numpad reads a digit but stays a numpad key.
	_assert_codes(InputInjector.key_event(_press(KEY_KP_0, KEY_0)), KEY_KP_0, KEY_KP_0, KEY_0)


func _press(keycode: Key, label: int) -> Dictionary:
	return {
		&"keycode": keycode, &"label": label, &"unicode": 0, &"location": KEY_LOCATION_UNSPECIFIED,
		&"pressed": true, &"echo": false, &"modifiers": 0,
	}


func _assert_codes(event: InputEventKey, keycode: Key, physical_keycode: Key, key_label: int) -> void:
	assert_int(event.keycode).is_equal(keycode)
	assert_int(event.physical_keycode).is_equal(physical_keycode)
	assert_int(event.key_label).is_equal(key_label)
