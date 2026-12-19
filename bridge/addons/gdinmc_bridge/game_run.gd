extends RefCounted

## How a Play runs while GDinMC holds the editor. A scene with a 2D or Control root runs in its
## own desktop window, as in plain Godot. Any other scene runs in the Minecraft world, with the
## game-side script added as an autoload: its window opens behind Minecraft's, and Minecraft shows
## what the game draws.

## [P] The game-side script's name in the project's Autoload list.
const AUTOLOAD_SETTING := &"autoload/GDinMCGame"
## The leading * makes it a singleton, which Godot adds to the tree before the main scene.
const AUTOLOAD_VALUE := "*res://addons/gdinmc_bridge/game/gdinmc_game.gd"
## The global classes the Bridge adds (ADR 0007).
const MINECRAFT_CLASSES: Array[StringName] = [&"Minecraft", &"MinecraftEntity", &"MinecraftLivingEntity",
		&"MinecraftPlayer", &"MinecraftItemEntity", &"MinecraftItem"]
const BRIDGE_FOLDER := "res://addons/gdinmc_bridge/"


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


## Godot puts these after "--scene <path>" and its own --position, and the project's run arguments
## may hold a "--" that ends the engine's options, so these go first. A later --position wins.
## [param minecraft_window] is where the window opens, over Minecraft's until the mod puts it
## behind. Godot passes a game none of the editor's display, audio or renderer options, so the
## game gets X11 on Linux as the editor does (ADR 0005). In the client test run it gets no sound
## and the editor's renderer, which the run picks over the project's.
static func windowed(args: PackedStringArray, minecraft_window: Rect2i) -> PackedStringArray:
	var result := PackedStringArray()
	if minecraft_window.has_area():
		result.append_array(["--position", "%d,%d" % [minecraft_window.position.x, minecraft_window.position.y],
				"--resolution", "%dx%d" % [minecraft_window.size.x, minecraft_window.size.y]])
	if OS.get_name() == "Linux":
		result.append_array(["--display-driver", "x11"])
	if OS.get_environment("GDINMC_TEST") == "1":
		# The engine keeps --rendering-method out of OS.get_cmdline_args(), so the editor asks its renderer.
		result.append_array(["--audio-driver", "Dummy", "--rendering-method", RenderingServer.get_current_rendering_method()])
	result.append_array(args)
	return result


## A game reads project.godot as it starts, so a change is saved at once. Nothing is written
## when the setting is already as asked, which leaves project.godot as the player saved it.
static func set_autoload(added: bool) -> void:
	if ProjectSettings.has_setting(AUTOLOAD_SETTING) == added:
		return
	ProjectSettings.set_setting(AUTOLOAD_SETTING, AUTOLOAD_VALUE if added else null)
	ProjectSettings.save()


## The paths of the project's own scripts that take one of the Minecraft classes' names, in [param classes] as
## ProjectSettings.get_global_class_list() gives them. Godot keeps one script per name, so such a project fails to parse.
static func class_name_clashes(classes: Array[Dictionary]) -> PackedStringArray:
	var paths := PackedStringArray()
	for entry in classes:
		var path: String = entry[&"path"]
		if entry[&"class"] in MINECRAFT_CLASSES and not path.begins_with(BRIDGE_FOLDER):
			paths.append(path)
	return paths
