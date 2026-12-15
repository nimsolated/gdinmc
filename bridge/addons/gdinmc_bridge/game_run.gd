extends RefCounted

## How a Play runs while GDinMC holds the editor. A scene with a 2D or Control root runs in its
## own desktop window, as in plain Godot. Any other scene runs headless in the Minecraft world,
## with the game-side script added as an autoload.

## [P] The game-side script's name in the project's Autoload list.
const AUTOLOAD_SETTING := &"autoload/GDinMCGame"
## The leading * makes it a singleton, which Godot adds to the tree before the main scene.
const AUTOLOAD_VALUE := "*res://addons/gdinmc_bridge/game/gdinmc_game.gd"


## Whether the scene's root is anything but a CanvasItem. scene_path may be a uid:// path,
## which is what Run Project hands over when the main scene is set by uid.
static func plays_in_minecraft(scene_path: String) -> bool:
	var scene := load(scene_path) as PackedScene
	while scene:
		var state := scene.get_state()
		var type := state.get_node_type(0)
		if type != &"":
			return not ClassDB.is_parent_class(type, &"CanvasItem")
		# The root is an instance of another scene, as in an inherited scene: its type is in that one.
		scene = state.get_node_instance(0)
	return true


## Godot puts these after "--scene <path>", and the project's own run arguments may hold a "--"
## that ends the engine's options, so --headless goes first. It also gives a silent audio driver.
static func headless(args: PackedStringArray) -> PackedStringArray:
	var result := PackedStringArray(["--headless"])
	result.append_array(args)
	return result


## A game reads project.godot as it starts, so a change is saved at once. Nothing is written
## when the setting is already as asked, which leaves project.godot as the player saved it.
static func set_autoload(added: bool) -> void:
	if ProjectSettings.has_setting(AUTOLOAD_SETTING) == added:
		return
	ProjectSettings.set_setting(AUTOLOAD_SETTING, AUTOLOAD_VALUE if added else null)
	ProjectSettings.save()
