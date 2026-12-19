extends GdUnitTestSuite
## Which scenes a Play runs in Minecraft, and what that does to the game's arguments.

const GameRun := preload("res://addons/gdinmc_bridge/game_run.gd")
const NODE_3D := "res://test/scenes/node_3d.tscn"


func test_a_3d_root_plays_in_minecraft() -> void:
	assert_bool(GameRun.plays_in_minecraft(NODE_3D)).is_true()


func test_2d_and_control_roots_keep_their_window() -> void:
	assert_bool(GameRun.plays_in_minecraft("res://test/scenes/node_2d.tscn")).is_false()
	assert_bool(GameRun.plays_in_minecraft("res://test/scenes/control.tscn")).is_false()


func test_an_inherited_root_follows_its_base() -> void:
	assert_bool(GameRun.plays_in_minecraft("res://test/scenes/inherited_3d.tscn")).is_true()


func test_a_uid_path_resolves() -> void:
	var id := ResourceLoader.get_resource_uid(NODE_3D)
	assert_int(id).is_not_equal(ResourceUID.INVALID_ID)
	assert_bool(GameRun.plays_in_minecraft(ResourceUID.id_to_text(id))).is_true()


func test_the_window_opens_on_minecraft_s_before_the_run_arguments() -> void:
	var args := GameRun.windowed(PackedStringArray(["--", "level=2"]), Rect2i(-8, 23, 1280, 720))
	assert_array(args.slice(0, 4)).is_equal(PackedStringArray(["--position", "-8,23", "--resolution", "1280x720"]))
	assert_array(args.slice(args.size() - 2)).is_equal(PackedStringArray(["--", "level=2"]))
	assert_bool("--headless" in args).is_false()


func test_no_window_rect_yet_leaves_the_place_to_godot() -> void:
	assert_bool("--position" in GameRun.windowed(PackedStringArray(), Rect2i())).is_false()


func test_a_minecraft_class_name_clashes_only_outside_the_bridge_s_folder() -> void:
	var classes: Array[Dictionary] = [
		{&"class": &"Minecraft", &"path": "res://addons/gdinmc_bridge/minecraft/minecraft.gd"},
		{&"class": &"MinecraftItem", &"path": "res://items/minecraft_item.gd"},
		{&"class": &"Zombie", &"path": "res://mobs/zombie.gd"},
	]
	assert_array(GameRun.class_name_clashes(classes)).is_equal(PackedStringArray(["res://items/minecraft_item.gd"]))
