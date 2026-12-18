@tool
extends EditorExportPlugin

## Keeps the Minecraft classes in exports of selected scenes or resources. Such an export takes the selected files and
## every autoload, but not a script that a game names only by its class_name, and Godot writes only the exported scripts
## into the game's class list. A script that uses a Minecraft class then fails to parse in the game. Adding the files
## with add_file is no way out, because the class list stays without them. So the Minecraft scripts, and the scripts
## they preload, are autoloads while Godot picks the files, and Godot exports them as it does the game's own scripts.
## Nothing is saved, and the autoloads are gone before Godot writes the game's project settings.

const MINECRAFT_FOLDER := "res://addons/gdinmc_bridge/minecraft/"
const AUTOLOAD_PREFIX := "autoload/GDinMCExport"

var _autoloads := PackedStringArray()


func _get_name() -> String:
	return "GDinMC Bridge"


func _export_begin(_features: PackedStringArray, _is_debug: bool, _path: String, _flags: int) -> void:
	for script in minecraft_scripts():
		var setting := AUTOLOAD_PREFIX + str(_autoloads.size())
		ProjectSettings.set_setting(setting, script)
		_autoloads.append(setting)


## Godot calls this right after it picked the files to export, before it writes any.
func _begin_customize_resources(_platform: EditorExportPlatform, _features: PackedStringArray) -> bool:
	_remove_autoloads()
	return false


## For an export that ended before it picked its files.
func _export_end() -> void:
	_remove_autoloads()


func _remove_autoloads() -> void:
	for setting in _autoloads:
		ProjectSettings.set_setting(setting, null)
	_autoloads.clear()


## The Minecraft classes' scripts and every script they preload, directly or through others.
static func minecraft_scripts() -> PackedStringArray:
	var scripts := PackedStringArray()
	for file in DirAccess.get_files_at(MINECRAFT_FOLDER):
		if file.get_extension() == "gd":
			scripts.append(MINECRAFT_FOLDER + file)
	# Godot 4.8's GDScript reports no dependencies, so an export follows no preload by itself.
	var preload_call := RegEx.create_from_string("preload\\(\"([^\"]+)\"\\)")
	var i := 0
	while i < scripts.size():
		for found: RegExMatch in preload_call.search_all(FileAccess.get_file_as_string(scripts[i])):
			var preloaded := found.get_string(1)
			if preloaded.is_relative_path():
				preloaded = scripts[i].get_base_dir().path_join(preloaded).simplify_path()
			# The existence check skips a preload in a doc comment's example.
			if preloaded not in scripts and FileAccess.file_exists(preloaded):
				scripts.append(preloaded)
		i += 1
	return scripts
