class_name MinecraftItem
extends RefCounted

## A stack of items in the Minecraft world, as the game reads it (ADR 0007). Every property is read-only, and a write
## changes nothing.

## The item's id, such as [code]&"minecraft:diamond_sword"[/code].
var id: StringName:
	get: return &""
## How many items the stack holds.
var count: int:
	get: return 0
## The name Minecraft shows for the stack.
var name: String:
	get: return ""
## How much the item is worn, 0 for a new one.
var damage: int:
	get: return 0
## The damage at which the item breaks, or 0 for an item that does not wear.
var max_damage: int:
	get: return 0
## The item's enchantments, by id to level, such as [code]{&"minecraft:sharpness": 3}[/code].
var enchantments: Dictionary[StringName, int]:
	get: return {}
## The item's attribute modifiers, its defaults included. Each is
## [code]{attribute, amount, operation, slot}[/code].
var attributes: Array[Dictionary]:
	get: return []
