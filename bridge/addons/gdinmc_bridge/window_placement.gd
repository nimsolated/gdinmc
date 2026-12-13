extends RefCounted

## The editor window's own placement, from before the Bridge put it behind Minecraft's.
## Godot saves its window's placement into the project's editor layout, so an editor
## opened later without Minecraft would start where Minecraft's window was. The Bridge
## writes back what Godot last saved instead, and puts the window back when Minecraft
## lets go of it.

const LAYOUT_SECTION := "EditorWindow"

## The keys Godot last saved for its window, empty when it saved none.
var _saved: Dictionary[String, Variant] = {}
var _mode: Window.Mode
var _screen: int
var _position: Vector2i
var _size: Vector2i
var _min_size: Vector2i


func _init(window: Window, layout: ConfigFile) -> void:
	if layout.has_section(LAYOUT_SECTION):
		for key in layout.get_section_keys(LAYOUT_SECTION):
			_saved[key] = layout.get_value(LAYOUT_SECTION, key)
	_mode = window.mode
	_screen = window.current_screen
	_position = window.position
	_size = window.size
	_min_size = window.min_size


## Godot has just written the window's placement, which is Minecraft's, into [param layout].
## This puts back exactly the keys it saved before, or none.
func write_saved(layout: ConfigFile) -> void:
	if layout.has_section(LAYOUT_SECTION):
		layout.erase_section(LAYOUT_SECTION)
	for key in _saved:
		layout.set_value(LAYOUT_SECTION, key, _saved[key])


func put_back(window: Window) -> void:
	window.mode = Window.MODE_WINDOWED
	window.min_size = _min_size
	window.current_screen = _screen
	window.size = _size
	window.position = _position
	window.mode = _mode
