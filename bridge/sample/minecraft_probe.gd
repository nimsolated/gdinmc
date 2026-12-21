extends Node3D

## Moves small marker boxes by what the game reads from Minecraft, so GDinMC's client test run checks each value by where
## its marker is. Each marker has its own scale, which the run finds it by.

## A point under the markers, in the block where the run sets stairs.
const BLOCK_SPOT := Vector3(-0.5, 0.5, -5.5)
## Open sky, the block above it.
const LIGHT_SPOT := Vector3(-0.5, 1.5, -5.5)
## The pig the run summons, by the uuid its summon command gives as [I;1,2,3,4].
const PIG_UUID := "00000001-0000-0002-0000-000300000004"
## The dropped item the run summons, by the uuid its summon command gives as [I;5,6,7,8].
const ITEM_UUID := "00000005-0000-0006-0000-000700000008"
## The pig the run summons with 5 health, by [I;1,2,3,5].
const HURT_PIG_UUID := "00000001-0000-0002-0000-000300000005"
## The apples the run drops, by [I;1,2,3,6].
const APPLES_UUID := "00000001-0000-0002-0000-000300000006"
## How far above an entity its marker floats.
const ABOVE := Vector3(0, 3, 0)
## Where a ball is held over an entity until the entity's body is there: near enough that the ball's blocks reach it.
const DROP_FROM := Vector3(0, 2, 0)
## How many requests for the hurt pig's saved data the probe sends in one frame, past the Owner's limit of 8 at once.
const SAVED_DATA_BURST := 50
## The run's world starts on day 0 at noon, and the probe sets midnight. In any other world it changes nothing.
const RUN_NOON := 6000
const MIDNIGHT := 18000
## Where the probe sets a gold block in the run's world, beside the panel and level with the Owner's feet: x and z in the
## game's space. Each game sets its own, through its own placement.
const GOLD_SPOT := Vector2(-3.5, -2.5)
## Where the probe moves the run's pig in the run's world: this far from the Owner's feet along Minecraft's axes, east and
## north. Both games move it to the same place.
const PIG_FROM_OWNER := Vector3(3, 0, -4)
const PIG_NAME := "Named by the game"
## The pig's health and the Owner's hotbar slot 8 and effect, as the probe sets them in the run's world.
const PIG_HEALTH := 3.0
const APPLES := 5
## The command that sets an emerald block 3 blocks west, 1 up and 4 north of the Owner's feet, run as the Owner. In the
## test world that is on top of the first game's gold block, opposite the pig.
const EMERALD_COMMAND := "setblock ~-3 ~1 ~-4 minecraft:emerald_block"
## The field of view the game sets through a path. The run checks it and puts the run's own back.
const VALUES_FOV := 42
## The server's keepInventory game rule as a path, which the game turns on through the server and reads back.
const KEEP_INVENTORY := "level.getGameRules().getRule(static(\"net.minecraft.world.level.GameRules\").RULE_KEEPINVENTORY)"
## How long the probe waits before it asks again. The run's two games share the Owner's limit, so the one that asks
## second may get only nulls. The limit is whole again after 2 seconds.
const SAVED_DATA_RETRY_SECONDS := 2.0
## The size and field of view of the two views that look for occlusion culling: small, and narrow enough that the run's roof
## covers them.
const CULL_VIEW_SIZE := Vector2i(64, 64)
const CULL_VIEW_FOV := 20.0

## [P] Where the views that look for occlusion culling look from and at, with the run's roof between them.
@export var cull_view_from: Node3D
@export var cull_view_to: Node3D

## Rises by 1 once Minecraft.is_in_minecraft() is true, which also shows that the Minecraft classes resolve.
@onready var _in_minecraft: Node3D = $InMinecraft
## Rises by 1 when this node's _ready already saw the overworld, so Minecraft's values came before the scene started.
@onready var _ready_dimension: Node3D = $ReadyDimension
## Rises by the time of day over 6000: 1 at noon.
@onready var _time: Node3D = $Time
## Rises by the rain, from 0 to 1.
@onready var _rain: Node3D = $Rain
## Rises by 1 for oak stairs at BLOCK_SPOT, and by 2 when they face east.
@onready var _block: Node3D = $Block
## Rises by 1 when the biome at BLOCK_SPOT is plains.
@onready var _biome: Node3D = $Biome
## Rises by the sky light at LIGHT_SPOT over 15: 1 in open sky.
@onready var _light: Node3D = $Light
## Floats ABOVE the Owner.
@onready var _owner: Node3D = $Owner
## Floats ABOVE the run's pig while it is present.
@onready var _pig: Node3D = $Pig
## Rise by 1 each time the pig enters, dies and exits.
@onready var _entered: Node3D = $Entered
@onready var _died: Node3D = $Died
@onready var _exited: Node3D = $Exited
## Rises by 1 while the pig is present again and came back with the handle it had first.
@onready var _same_handle: Node3D = $SameHandle
## Rises by 1 while the Owner holds a diamond sword with sharpness 3 and the sword's attack damage modifier.
@onready var _held: Node3D = $Held
## Rises by the count in the Owner's inventory slot 4, the hotbar's fifth, over 7.
@onready var _slot: Node3D = $Slot
## Rises by the count of the run's dropped apples over 3.
@onready var _dropped: Node3D = $Dropped
## Rises by the hurt pig's health over 5.
@onready var _health: Node3D = $Health
## Rises by 1 while the Owner plays in creative mode.
@onready var _mode: Node3D = $Mode
## Held over the pig once the item comes, and dropped once the pig's body is there: it comes to rest on the pig's box.
@onready var _pig_ball: RigidBody3D = $PigBall
## Held over the item and dropped once the item's body is there: it falls through the item's area to the floor.
@onready var _item_ball: RigidBody3D = $ItemBall
## Casts down onto the item, through the item's ball, and meets areas.
@onready var _item_ray: RayCast3D = $ItemRay
## Casts down onto the Owner's head. On layer 32 only, so OverheadBall, which lands on the head in game 0, is not in the way.
@onready var _owner_ray: RayCast3D = $OwnerRay
## Rise by 1 while the item ray's hit leads to a MinecraftItemEntity, and the Owner ray's to Minecraft.get_owner().
@onready var _ray_item: Node3D = $RayItem
@onready var _ray_owner: Node3D = $RayOwner
## Rises by 1 once Minecraft.has_server_values() is true: the server, here the integrated one, sends its values.
@onready var _server_values: Node3D = $ServerValues
## Rises by 1 while the hurt pig has slowness at level 3 with 500 to 600 ticks left, which only the server knows.
@onready var _effect: Node3D = $Effect
## Rises by 1 while the hurt pig's follow range is known, which Minecraft sends no client.
@onready var _attribute: Node3D = $Attribute
## Rises by 1 once the hurt pig's saved data has its health as a float and its uuid as 4 ints.
@onready var _saved: Node3D = $Saved
## Rises by 1 once every await of a burst of SAVED_DATA_BURST requests for the hurt pig's saved data ended, some with
## data and some with null.
@onready var _saved_burst: Node3D = $SavedBurst
## Rises by 1 once the game set the time to midnight and reads it back. A body with no shape, so the game sends its
## transform for the run to read.
@onready var _wrote_time: Node3D = $WroteTime
## Rises by 1 once the game set a gold block at GOLD_SPOT and reads it back.
@onready var _wrote_block: Node3D = $WroteBlock
## Rises by 1 once the game's commands ran: the time read back as a result, the emerald block set, and a command
## Minecraft cannot parse failed with text.
@onready var _commanded: Node3D = $Commanded
## Rises by 1 once the game read the Owner's health through a path, set the client's field of view to VALUES_FOV through
## a method and read it back, and turned the client's advanced tooltips on through a field.
@onready var _valued: Node3D = $Valued
## Rises by 1 once the game turned the server's keepInventory on through a path and read it back.
@onready var _server_valued: Node3D = $ServerValue
## Rises by 1 while the Environment the probe lights with Minecraft's light has under half its energy, as at night in the open.
@onready var _dimmed: Node3D = $Dimmed
var _lit_environment := Environment.new()
## Rises by 1 while Godot's occlusion culling hides objects behind Minecraft's blocks: the view that culls draws fewer objects than
## the same view that does not.
@onready var _culled: Node3D = $Culled
var _culling_view := SubViewport.new()
var _whole_view := SubViewport.new()

## The pig's handle from its first entry.
var _pig_handle: MinecraftEntity
var _item_handle: MinecraftEntity
## Whether each ball is held over its entity and waits for the entity's body.
var _pig_ball_held := false
var _item_ball_held := false
var _came_back_the_same := false
var _entries := 0
var _deaths := 0
var _exits := 0
## How many of the burst's awaits ended, and how many of them with data.
var _burst_ended := 0
var _burst_data := 0
var _time_set := false
## Whether the probe runs in the run's world, the only one it changes.
var _in_the_run := false
var _gold_started := false
var _pig_started := false
var _owner_started := false


func _ready() -> void:
	_rise(_ready_dimension, 1.0 if Minecraft.get_dimension() == &"minecraft:overworld" else 0.0)
	Minecraft.entity_entered.connect(_on_entity_entered)
	Minecraft.entity_exited.connect(_on_entity_exited)
	_item_ray.add_exception(_item_ball)
	_read_points()
	_in_the_run = Minecraft.get_day() == 0 and Minecraft.get_time_of_day() in [RUN_NOON, MIDNIGHT]
	_make_cull_views()
	_set_midnight()
	Minecraft.light_environment(_lit_environment)


func _process(_delta: float) -> void:
	_rise(_in_minecraft, 1.0 if Minecraft.is_in_minecraft() else 0.0)
	_rise(_time, Minecraft.get_time_of_day() / 6000.0)
	_rise(_rain, Minecraft.get_rain())
	_rise(_dimmed, 1.0 if _lit_environment.ambient_light_energy < 0.5 else 0.0)
	var culling_drew := _culling_view.get_render_info(Viewport.RENDER_INFO_TYPE_VISIBLE, Viewport.RENDER_INFO_OBJECTS_IN_FRAME)
	var whole_drew := _whole_view.get_render_info(Viewport.RENDER_INFO_TYPE_VISIBLE, Viewport.RENDER_INFO_OBJECTS_IN_FRAME)
	_rise(_culled, 1.0 if culling_drew < whole_drew else 0.0)
	var owner := Minecraft.get_owner()
	if owner != null:
		_place(_owner, owner.position + ABOVE)
		_rise(_held, 1.0 if _is_the_run_s_sword(owner.held_item) else 0.0)
		var inventory: Variant = owner.inventory
		var slot: MinecraftItem = inventory[4] if inventory != null else null
		_rise(_slot, slot.count / 7.0 if slot != null else 0.0)
		_rise(_mode, 1.0 if owner.game_mode == &"creative" else 0.0)
	var apples := Minecraft.get_entity(APPLES_UUID) as MinecraftItemEntity
	var present_apples := apples != null and apples.is_present and apples.item != null
	_rise(_dropped, apples.item.count / 3.0 if present_apples else 0.0)
	var hurt_pig := Minecraft.get_entity(HURT_PIG_UUID) as MinecraftLivingEntity
	var hurt_pig_here := hurt_pig != null and hurt_pig.is_present
	_rise(_health, hurt_pig.health / 5.0 if hurt_pig_here else 0.0)
	_rise(_server_values, 1.0 if Minecraft.has_server_values() else 0.0)
	_rise(_effect, 1.0 if hurt_pig_here and _is_the_run_s_slowness(hurt_pig.effects) else 0.0)
	var follow_range := hurt_pig_here and hurt_pig.attributes.has(&"minecraft:generic.follow_range")
	_rise(_attribute, 1.0 if follow_range else 0.0)
	if _pig_handle != null and _pig_handle.is_present:
		_place(_pig, _pig_handle.position + ABOVE)
	_rise(_same_handle, 1.0 if _came_back_the_same and _pig_handle.is_present else 0.0)
	_rise(_wrote_time, 1.0 if _time_set and Minecraft.get_time_of_day() == MIDNIGHT else 0.0)
	if _in_the_run and owner != null and not _gold_started:
		_gold_started = true
		_set_gold(owner.position.y)
	if _in_the_run and owner != null and not _owner_started:
		_owner_started = true
		_write_owner(owner)
	if _in_the_run and owner != null and not _pig_started and _pig_handle != null and _pig_handle.is_present:
		_pig_started = true
		_write_pig(owner.minecraft_position)


func _physics_process(_delta: float) -> void:
	if _pig_ball_held and _pig_handle.body != null:
		_pig_ball_held = false
		_pig_ball.freeze = false
	if _item_ball_held and _item_handle.body != null:
		_item_ball_held = false
		_item_ball.freeze = false
	_rise(_ray_item, 1.0 if Minecraft.get_entity_from(_item_ray.get_collider()) is MinecraftItemEntity else 0.0)
	var owner := Minecraft.get_owner()
	if owner != null:
		_owner_ray.global_position = owner.position + ABOVE
	_rise(_ray_owner, 1.0 if owner != null and Minecraft.get_entity_from(_owner_ray.get_collider()) == owner else 0.0)


func _on_entity_entered(entity: MinecraftEntity) -> void:
	if entity.uuid == ITEM_UUID:
		_item_handle = entity
		_item_ball.global_position = entity.position + DROP_FROM
		_item_ball_held = true
		_item_ray.global_position = entity.position + DROP_FROM
		_item_ray.enabled = true
		if _pig_handle != null and _pig_handle.is_present:
			_pig_ball.global_position = _pig_handle.position + DROP_FROM
			_pig_ball_held = true
		return
	if entity.uuid == HURT_PIG_UUID:
		_read_saved_data(entity)
		return
	if entity.uuid != PIG_UUID:
		return
	_entries += 1
	_rise(_entered, _entries)
	if _pig_handle == null:
		_pig_handle = entity
		entity.died.connect(_on_pig_died)
	else:
		_came_back_the_same = entity == _pig_handle


func _on_entity_exited(entity: MinecraftEntity) -> void:
	if entity.uuid == PIG_UUID:
		_exits += 1
		_rise(_exited, _exits)


func _on_pig_died() -> void:
	_deaths += 1
	_rise(_died, _deaths)


## Whether [param item] is the run's sword: a diamond sword with sharpness 3 and the sword's own attack damage modifier.
func _is_the_run_s_sword(item: MinecraftItem) -> bool:
	if item == null or item.id != &"minecraft:diamond_sword" or item.enchantments.get(&"minecraft:sharpness", 0) != 3:
		return false
	for modifier in item.attributes:
		if modifier[&"attribute"] == &"minecraft:generic.attack_damage":
			return true
	return false


## Whether [param effects] hold slowness at level 3 with 500 to 600 ticks left, as the run gives the hurt pig.
func _is_the_run_s_slowness(effects: Variant) -> bool:
	if effects == null or not (effects as Dictionary).has(&"minecraft:slowness"):
		return false
	var slowness: Dictionary = effects[&"minecraft:slowness"]
	var ticks_left: int = slowness[&"ticks_left"]
	return slowness[&"level"] == 3 and ticks_left >= 500 and ticks_left <= 600


## Asks for the block, the biome and the light again as each answer comes, while the game runs in Minecraft.
func _read_points() -> void:
	while Minecraft.is_in_minecraft():
		var block: Variant = await Minecraft.get_block(BLOCK_SPOT)
		var stairs: bool = block != null and block[&"id"] == &"minecraft:oak_stairs"
		var east: bool = stairs and block[&"state"].get(&"facing") == &"east"
		_rise(_block, (1.0 if stairs else 0.0) + (1.0 if east else 0.0))
		var biome: Variant = await Minecraft.get_biome(BLOCK_SPOT)
		_rise(_biome, 1.0 if biome == &"minecraft:plains" else 0.0)
		var light: Variant = await Minecraft.get_light(LIGHT_SPOT)
		_rise(_light, light[&"sky"] / 15.0 if light != null else 0.0)


## Reads [param pig]'s saved data, then sends SAVED_DATA_BURST requests for it in one frame, and asks again after a
## wait until the data and a burst of both data and nulls came, while the pig is here.
func _read_saved_data(pig: MinecraftEntity) -> void:
	var data: Variant = null
	while data == null and pig.is_present:
		data = await pig.get_saved_data()
		if data == null:
			await get_tree().create_timer(SAVED_DATA_RETRY_SECONDS).timeout
	if data == null:
		return
	# HURT_PIG_UUID as saved data holds it.
	var uuid := PackedInt32Array([1, 2, 3, 5])
	var whole: bool = data.get("Health") is float and data.get("UUID") is PackedInt32Array and data["UUID"] == uuid
	_rise(_saved, 1.0 if whole else 0.0)
	while pig.is_present:
		_burst_ended = 0
		_burst_data = 0
		for _i in SAVED_DATA_BURST:
			_ask_in_burst(pig)
		while _burst_ended < SAVED_DATA_BURST:
			await get_tree().process_frame
		if _burst_data > 0 and _burst_data < SAVED_DATA_BURST:
			_rise(_saved_burst, 1.0)
			return
		await get_tree().create_timer(SAVED_DATA_RETRY_SECONDS).timeout


func _ask_in_burst(pig: MinecraftEntity) -> void:
	var data: Variant = await pig.get_saved_data()
	_burst_ended += 1
	_burst_data += 0 if data == null else 1


## Only on a change, since each set sends the marker's transform to Minecraft again. Approximately, since a height such
## as 13000 / 6000.0 does not fit the position's 32-bit float.
## Sets midnight in the run's world. The run's second game may start after the first set it, so midnight counts too.
func _set_midnight() -> void:
	if _in_the_run:
		_time_set = await Minecraft.set_time(0, MIDNIGHT)
		if _time_set:
			_run_commands()


## Runs three commands as the Owner once the time is midnight: one reads the time back as its result, one sets the
## emerald block, and one Minecraft cannot parse, which must fail with text. Both games set the same block, so one of
## them finds it set already and fails, and the run checks the block itself.
func _run_commands() -> void:
	var time: Variant = await Minecraft.run_command("time query daytime")
	var emerald: Variant = await Minecraft.run_command(EMERALD_COMMAND)
	var bad: Variant = await Minecraft.run_command("setblock nowhere")
	if time != null and time[&"success"] and time[&"result"] == MIDNIGHT and emerald != null and bad != null \
			and not bad[&"success"] and not String(bad[&"output"]).is_empty():
		_rise(_commanded, 1.0)
	_use_values()


## Reads and changes values of the game's own Minecraft through paths, which the run checks and puts back.
func _use_values() -> void:
	var client := Minecraft.ValueSide.CLIENT
	var health: Variant = await Minecraft.get_value(client, "player.getHealth()")
	await Minecraft.get_value(client, "minecraft.options.fov().set(%d)" % VALUES_FOV)
	var fov: Variant = await Minecraft.get_value(client, "minecraft.options.fov().get()")
	var tooltips := await Minecraft.set_value(client, "minecraft.options.advancedItemTooltips", true)
	var owner := Minecraft.get_owner()
	if health is float and owner != null and is_equal_approx(health, owner.health) and fov == VALUES_FOV and tooltips:
		_rise(_valued, 1.0)
	var server := Minecraft.ValueSide.SERVER
	# A method that gives nothing gives null, so the rule is read back.
	await Minecraft.get_value(server, KEEP_INVENTORY + ".set(true, server)")
	if await Minecraft.get_value(server, KEEP_INVENTORY + ".get()") == true:
		_rise(_server_valued, 1.0)


## Sets a gold block at GOLD_SPOT, level with the Owner's feet at [param feet], and reads it until it shows.
func _set_gold(feet: float) -> void:
	var spot := Vector3(GOLD_SPOT.x, feet + 0.5, GOLD_SPOT.y)
	if not await Minecraft.set_block(spot, &"minecraft:gold_block"):
		return
	# The server sends the block with the tick's other changes, which can reach the client after the answer.
	while Minecraft.is_in_minecraft():
		var block: Variant = await Minecraft.get_block(spot)
		if block != null and block[&"id"] == &"minecraft:gold_block":
			_rise(_wrote_block, 1.0)
			return


## Moves the run's pig PIG_FROM_OWNER from the Owner's feet at [param feet], makes it glow and names it.
func _write_pig(feet: Vector3) -> void:
	await _pig_handle.set_minecraft_position(feet + PIG_FROM_OWNER)
	await _pig_handle.set_glowing(true)
	await _pig_handle.set_custom_name(PIG_NAME)
	await (_pig_handle as MinecraftLivingEntity).set_health(PIG_HEALTH)


## Puts APPLES golden apples in [param owner]'s hotbar slot 8 and gives them endless night vision.
func _write_owner(owner: MinecraftPlayer) -> void:
	await owner.set_inventory_slot(8, "minecraft:golden_apple", APPLES)
	await owner.add_effect(&"minecraft:night_vision", -1)


## Two views that draw the same, one with occlusion culling on, which only the occluder makes them draw differently.
func _make_cull_views() -> void:
	assert(cull_view_from and cull_view_to, "MinecraftProbe needs cull_view_from and cull_view_to")
	for view: SubViewport in [_culling_view, _whole_view]:
		view.size = CULL_VIEW_SIZE
		view.render_target_update_mode = SubViewport.UPDATE_ALWAYS
		# Shadows would cost CI's software rendering for nothing.
		view.positional_shadow_atlas_size = 0
		var camera := Camera3D.new()
		camera.fov = CULL_VIEW_FOV
		view.add_child(camera)
		add_child(view)
		camera.look_at_from_position(cull_view_from.global_position, cull_view_to.global_position)
	_culling_view.use_occlusion_culling = true


func _rise(marker: Node3D, height: float) -> void:
	if not is_equal_approx(marker.position.y, height):
		marker.position.y = height


## Puts [param marker] at [param place] in the game's world, only on a change, as _rise does.
func _place(marker: Node3D, place: Vector3) -> void:
	if not marker.global_position.is_equal_approx(place):
		marker.global_position = place
