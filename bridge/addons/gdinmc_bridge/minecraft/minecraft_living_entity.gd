class_name MinecraftLivingEntity
extends MinecraftEntity

## A living Minecraft Entity, such as a mob or a player (ADR 0007). Its effects, its attributes beyond those its client
## knows, and its target come from the server, and are null without GDinMC there.

## The entity's health, in half hearts.
var health: float:
	get: return 0.0
## The most health the entity can have.
var max_health: float:
	get: return 0.0
## The entity's extra health above its health, as golden apples give.
var absorption: float:
	get: return 0.0
## The entity's armour points, from 0 to 30.
var armor: int:
	get: return 0
## The item in the entity's main hand, or null.
var held_item: MinecraftItem:
	get: return null
## The item in the entity's off hand, or null.
var offhand_item: MinecraftItem:
	get: return null
## The entity's armour on its head, chest, legs and feet, each null when empty.
var armor_items: Array[MinecraftItem]:
	get: return []
## Whether the entity is a baby.
var baby: bool:
	get: return false
## How many arrows stick in the entity.
var arrows_stuck: int:
	get: return 0
## The entity's attributes, by id to current value, such as [code]&"minecraft:generic.movement_speed"[/code].
var attributes: Dictionary[StringName, float]:
	get: return {}
## The entity's effects, by id to [code]{level, ticks_left}[/code]. [code]ticks_left[/code] is -1 for an endless
## effect. Null without GDinMC on the server.
var effects: Variant:
	get: return null
## What the mob attacks, or null. Always null without GDinMC on the server.
var target: MinecraftEntity:
	get: return null
