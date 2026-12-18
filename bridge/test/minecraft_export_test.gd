extends GdUnitTestSuite
## The scripts an export of selected scenes or resources gets so that the Minecraft classes parse in the game.

const MinecraftExport := preload("res://addons/gdinmc_bridge/minecraft_export.gd")
const BRIDGE := "res://addons/gdinmc_bridge/"


func test_the_minecraft_scripts_come_with_every_script_they_preload_and_nothing_else() -> void:
	var scripts := MinecraftExport.minecraft_scripts()
	assert_array(scripts).contains([BRIDGE + "minecraft/minecraft.gd", BRIDGE + "minecraft/minecraft_entity.gd",
			BRIDGE + "minecraft/minecraft_living_entity.gd", BRIDGE + "minecraft/minecraft_player.gd",
			BRIDGE + "minecraft/minecraft_item_entity.gd", BRIDGE + "minecraft/minecraft_item.gd"])
	# minecraft.gd preloads minecraft_world.gd, which preloads game_connection.gd, which preloads this one.
	assert_array(scripts).contains([BRIDGE + "bridge_protocol.gd"])
	assert_array(scripts).not_contains([BRIDGE + "game/gdinmc_game.gd", BRIDGE + "gdinmc_bridge_plugin.gd"])
	for script in scripts:
		assert_bool(FileAccess.file_exists(script)).override_failure_message(script).is_true()
		assert_int(scripts.count(script)).is_equal(1)
