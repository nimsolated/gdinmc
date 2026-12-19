extends Node

## Raises a marker body by a block for each press of R and each click on the RaiseButton, so GDinMC's client test run can tell
## that the player's keys and mouse reached the game. The run finds each marker by its scale.

@export var key_marker: Node3D
@export var click_marker: Node3D
@export var raise_button: Button


func _ready() -> void:
	assert(key_marker and click_marker and raise_button, "InputMarkers needs its two markers and its button")
	raise_button.pressed.connect(_on_raise_button_pressed)


# Unhandled, so a focused Control takes the key first, as in a game.
func _unhandled_input(event: InputEvent) -> void:
	var key := event as InputEventKey
	if key and key.physical_keycode == KEY_R and key.pressed and not key.echo:
		key_marker.position.y += 1


func _on_raise_button_pressed() -> void:
	click_marker.position.y += 1
