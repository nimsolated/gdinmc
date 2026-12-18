class_name MinecraftLivingEntity
extends MinecraftEntity

## A living entity in the Minecraft world, such as a player, a mob or an animal.
##
## It adds health, armour, the items it holds and wears, its attributes, its effects and its target to
## [MinecraftEntity]. Only a living entity emits [signal MinecraftEntity.hurt] and [signal MinecraftEntity.died]. Check
## an entity with [code]as[/code] to read these values:
## [codeblock]
## var living := entity as MinecraftLivingEntity
## if living != null and living.health < living.max_health / 2.0:
## 	print(living.name, " is badly hurt.")
## [/codeblock]
## Your game always knows health, armour, held and worn items and the attributes Minecraft sends to every client.
## [member effects], the other attributes and [member target] come only from a server that runs GDinMC, as
## [method Minecraft.has_server_values] explains.

## The entity's health in half hearts, so 20 is ten full hearts.
var health: float:
	get: return _health
## The most health the entity can have, in half hearts. A player has 20.
var max_health: float:
	get: return _max_health
## The golden hearts above [member health], such as a golden apple gives, in half hearts.
var absorption: float:
	get: return _absorption
## The entity's armour points, from 0 to 30. Each point is half an icon on the armour bar, which shows up to 20.
var armor: int:
	get: return _armor
## The item in the entity's main hand, or null when the hand is empty.
var held_item: MinecraftItem:
	get: return _equipment[0]
## The item in the entity's off hand, or null when it is empty.
var offhand_item: MinecraftItem:
	get: return _equipment[1]
## The armour the entity wears, as 4 items for its head, chest, legs and feet in that order, each null when that slot
## is empty. Gives a new array each time you read it.
var armor_items: Array[MinecraftItem]:
	get: return _equipment.slice(2)
## Whether the entity is a baby, such as a piglet or a baby zombie.
var baby: bool:
	get: return (_flags & _GameProtocol.EntityFlag.BABY) != 0
## How many arrows stick out of the entity.
var arrows_stuck: int:
	get: return _arrows
## The entity's attributes, by id to their current value, such as [code]&"minecraft:generic.movement_speed"[/code] or
## [code]&"minecraft:generic.max_health"[/code]. Without GDinMC on the server, it holds only the attributes Minecraft
## sends to every client. The Dictionary is read-only.
var attributes: Dictionary[StringName, float]:
	get: return _attributes
## The entity's effects, by id to a Dictionary with [code]&"level"[/code] and [code]&"ticks_left"[/code], such as
## [code]{&"minecraft:slowness": {&"level": 3, &"ticks_left": 580}}[/code]. Level 1 is the effect with no number, such
## as Slowness I. [code]ticks_left[/code] counts down with Minecraft's ticks, 20 a second, and is -1 for an endless
## effect. Gives a new Dictionary each time you read it.
##
## Null when the server does not run GDinMC, until the server has sent this entity's effects, and for another player
## unless the server's [code]readOtherPlayers[/code] setting is on.
var effects: Variant:
	get: return _effects_now()
## The entity this mob attacks, or null. Always null when the server does not run GDinMC, and while the target is an
## entity your Minecraft client does not know about.
var target: MinecraftEntity:
	get: return _tracked(_target) if Minecraft.has_server_values() else null

var _health := 0.0
var _max_health := 0.0
var _absorption := 0.0
var _armor := 0
var _arrows := 0
# The main hand, off hand, head, chest, legs and feet, as EQUIPMENT orders them.
var _equipment: Array[MinecraftItem] = [null, null, null, null, null, null]
var _attributes: Dictionary[StringName, float] = {}
# Whether LIVING came since the entity last entered, so a drop is measured within its stay.
var _has_health := false
# Each effect's id to its amplifier and the tick it ends at, -1 for never, as EFFECTS last sent them. A
# [code]Dictionary[StringName, Vector2i][/code], or null before the first EFFECTS of the entity's stay.
var _effects: Variant = null
# The target's network id from TARGET, -1 for none.
var _target := -1


func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	super(id, entity_uuid, entity_type)
	_has_health = false
	# The server sends them anew for each stay, and only once it knows them.
	_effects = null
	_target = -1


# Takes LIVING's values, and gives how far health and absorption dropped since the last, or 0.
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


# Whether the game may know the entity's effects. A player overrides it.
func _effects_known() -> bool:
	return true


# The effects as [member effects] gives them, the ticks left counted from the last WORLD's tick.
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
