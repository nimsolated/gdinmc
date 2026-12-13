extends GdUnitTestSuite
## The editor layout keeps the window placement Godot saved before it followed Minecraft's (#5).

const WindowPlacement := preload("res://addons/gdinmc_bridge/window_placement.gd")
const SECTION := "EditorWindow"


func test_the_saved_keys_replace_minecrafts_placement() -> void:
	var before := ConfigFile.new()
	before.set_value(SECTION, "screen", 1)
	before.set_value(SECTION, "mode", "maximized")
	before.set_value(SECTION, "size", Vector2i(1600, 900))
	var placement := WindowPlacement.new(auto_free(Window.new()), before)

	var layout := _minecrafts_placement()
	layout.set_value("docks", "dock_split_1", 0)
	placement.write_saved(layout)

	assert_array(layout.get_section_keys(SECTION)).contains_exactly(["screen", "mode", "size"])
	assert_int(layout.get_value(SECTION, "screen")).is_equal(1)
	assert_str(layout.get_value(SECTION, "mode")).is_equal("maximized")
	assert_that(layout.get_value(SECTION, "size")).is_equal(Vector2i(1600, 900))
	assert_int(layout.get_value("docks", "dock_split_1")).is_equal(0)


func test_no_saved_placement_leaves_none() -> void:
	var placement := WindowPlacement.new(auto_free(Window.new()), ConfigFile.new())
	var layout := _minecrafts_placement()
	placement.write_saved(layout)
	assert_bool(layout.has_section(SECTION)).is_false()


## What Godot writes while its window follows a 1280x720 Minecraft window.
func _minecrafts_placement() -> ConfigFile:
	var layout := ConfigFile.new()
	layout.set_value(SECTION, "screen", 0)
	layout.set_value(SECTION, "mode", "windowed")
	layout.set_value(SECTION, "size", Vector2i(1280, 720))
	layout.set_value(SECTION, "position", Vector2i(320, 180))
	return layout
