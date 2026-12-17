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
## The entity's effects, by id to [code]{level, ticks_left}[/code]. [code]ticks_left[/code] is -1 for an endless
## effect. Null without GDinMC on the server.
var effects: Variant:
	get: return null
## What the mob attacks, or null. Always null without GDinMC on the server.
var target: MinecraftEntity:
	get: return null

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


func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	super(id, entity_uuid, entity_type)
	_has_health = false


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
