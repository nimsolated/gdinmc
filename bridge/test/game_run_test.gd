extends GdUnitTestSuite
## What a Play in Minecraft does to the game's arguments, and which class names clash with the Bridge's.

const GameRun := preload("res://addons/gdinmc_bridge/game_run.gd")


func test_the_window_opens_on_minecraft_s_before_the_run_arguments() -> void:
	var args := GameRun.windowed(PackedStringArray(["--", "level=2"]), Rect2i(-8, 23, 1280, 720))
	assert_array(args.slice(0, 4)).is_equal(PackedStringArray(["--position", "-8,23", "--resolution", "1280x720"]))
	assert_array(args.slice(args.size() - 2)).is_equal(PackedStringArray(["--", "level=2"]))
	assert_bool("--headless" in args).is_false()


func test_no_window_rect_yet_leaves_the_place_to_godot() -> void:
	assert_bool("--position" in GameRun.windowed(PackedStringArray(), Rect2i())).is_false()


func test_a_game_draws_with_d3d12_when_the_mod_asks_and_it_has_a_rendering_device() -> void:
	assert_array(GameRun.driver_args("d3d12", "forward_plus")).is_equal(PackedStringArray(["--rendering-driver", "d3d12"]))
	assert_array(GameRun.driver_args("d3d12", "mobile")).is_equal(PackedStringArray(["--rendering-driver", "d3d12"]))
	assert_array(GameRun.driver_args("d3d12", "gl_compatibility")).is_empty()
	assert_array(GameRun.driver_args("", "forward_plus")).is_empty()


func test_the_test_run_gets_no_sound_and_the_editor_s_renderer() -> void:
	assert_array(GameRun.test_run_args("forward_plus")).is_equal(PackedStringArray(["--audio-driver", "Dummy",
			"--rendering-method", "forward_plus"]))


func test_a_minecraft_class_name_clashes_only_outside_the_bridge_s_folder() -> void:
	var classes: Array[Dictionary] = [
		{&"class": &"Minecraft", &"path": "res://addons/gdinmc_bridge/minecraft/minecraft.gd"},
		{&"class": &"MinecraftItem", &"path": "res://items/minecraft_item.gd"},
		{&"class": &"Zombie", &"path": "res://mobs/zombie.gd"},
	]
	assert_array(GameRun.class_name_clashes(classes)).is_equal(PackedStringArray(["res://items/minecraft_item.gd"]))
