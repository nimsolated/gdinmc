class_name MinecraftLivingEntity
extends MinecraftEntity

## A living Minecraft Entity, such as a mob or a player (ADR 0007). Its effects, its attributes beyond those its client
## knows, and its target come from the server, and are null without GDinMC there.

## The entity's health, in half hearts.
var health: float:
	get: return _health
## The most health the entity can have.
var max_health: float:
	get: return _max_health
## The entity's extra health above its health, as golden apples give.
var absorption: float:
	get: return _absorption
## The entity's armour points, from 0 to 30.
var armor: int:
	get: return _armor
## The item in the entity's main hand, or null.
var held_item: MinecraftItem:
	get: return _equipment[0]
## The item in the entity's off hand, or null.
var offhand_item: MinecraftItem:
	get: return _equipment[1]
## The entity's armour on its head, chest, legs and feet, each null when empty. A new array each time.
var armor_items: Array[MinecraftItem]:
	get: return _equipment.slice(2)
## Whether the entity is a baby.
var baby: bool:
	get: return (_flags & _GameProtocol.EntityFlag.BABY) != 0
## How many arrows stick in the entity.
var arrows_stuck: int:
	get: return _arrows
## The entity's attributes, by id to current value, such as [code]&"minecraft:generic.movement_speed"[/code]. Without
## GDinMC on the server, only those Minecraft sends its clients. Read-only.
var attributes: Dictionary[StringName, float]:
	get: return _attributes
## The entity's effects, a [code]Dictionary[StringName, Dictionary][/code] by id to [code]{level, ticks_left}[/code],
## such as [code]{&"minecraft:slowness": {&"level": 3, &"ticks_left": 580}}[/code]. [code]ticks_left[/code] counts down
## with Minecraft's ticks and is -1 for an endless effect. Null without GDinMC on the server, until the server sent the
## entity's effects, and for another player unless the server lets players read each other. A new Dictionary each time.
var effects: Variant:
	get: return _effects_now()
## What the mob attacks, or null. Always null without GDinMC on the server, and null while the target is an entity the
## Owner's client does not track.
var target: MinecraftEntity:
	get: return _tracked(_target) if Minecraft.has_server_values() else null

var _health := 0.0
var _max_health := 0.0
var _absorption := 0.0
var _armor := 0
var _arrows := 0
## The main hand, off hand, head, chest, legs and feet, as EQUIPMENT orders them.
var _equipment: Array[MinecraftItem] = [null, null, null, null, null, null]
var _attributes: Dictionary[StringName, float] = {}
## Whether LIVING came since the entity last entered, so a drop is measured within its stay.
var _has_health := false
## Each effect's id to its amplifier and the tick it ends at, -1 for never, as EFFECTS last sent them. A
## [code]Dictionary[StringName, Vector2i][/code], or null before the first EFFECTS of the entity's stay.
var _effects: Variant = null
## The target's network id from TARGET, -1 for none.
var _target := -1


func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	super(id, entity_uuid, entity_type)
	_has_health = false
	# The server sends them anew for each stay, and only once it knows them.
	_effects = null
	_target = -1


## Takes LIVING's values, and gives how far health and absorption dropped since the last, or 0.
func _set_living(entity_health: float, entity_max_health: float, entity_absorption: float, entity_armor: int,
		arrows: int) -> float:
	var drop := _health + _absorption - entity_health - entity_absorption if _has_health else 0.0
	_has_health = true
	_health = entity_health
	_max_health = entity_max_health
	_absorption = entity_absorption
	_armor = entity_armor
	_arrows = arrows
	return maxf(drop, 0.0)


## Whether the game may know the entity's effects. A player overrides it.
func _effects_known() -> bool:
	return true


## The effects as [member effects] gives them, the ticks left counted from the last WORLD's tick.
func _effects_now() -> Variant:
	if _effects == null or not Minecraft.has_server_values() or not _effects_known():
		return null
	var now := Minecraft._world.tick
	var sent: Dictionary[StringName, Vector2i] = _effects
	var effects_now: Dictionary[StringName, Dictionary] = {}
	for id: StringName in sent:
		var effect: Vector2i = sent[id]
		# The server sends the amplifier, so level 256 fits in its byte.
		effects_now[id] = {&"level": effect.x + 1, &"ticks_left": -1 if effect.y == -1 else maxi(effect.y - now, 0)}
	return effects_now
