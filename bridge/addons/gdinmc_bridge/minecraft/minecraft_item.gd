class_name MinecraftItem
extends RefCounted

## A stack of items in the Minecraft world, as the game reads it (ADR 0007). It holds what the stack held when the game
## read it: a handle gives a new MinecraftItem when its stack changes. Every property is read-only, and a write changes
## nothing.

## The item's id, such as [code]&"minecraft:diamond_sword"[/code].
var id: StringName:
	get: return _id
## How many items the stack holds.
var count: int:
	get: return _count
## The name Minecraft shows for the stack.
var name: String:
	get: return _name
## How much the item is worn, 0 for a new one.
var damage: int:
	get: return _damage
## The damage at which the item breaks, or 0 for an item that does not wear.
var max_damage: int:
	get: return _max_damage
## The item's enchantments, by id to level, such as [code]{&"minecraft:sharpness": 3}[/code]. Read-only.
var enchantments: Dictionary[StringName, int]:
	get: return _enchantments
## The item's attribute modifiers, its defaults included. Each is [code]{attribute, amount, operation, slot}[/code]:
## the attribute's id, such as [code]&"minecraft:generic.attack_damage"[/code], the amount, the operation, such as
## [code]&"add_value"[/code], and the slot group it works in, such as [code]&"mainhand"[/code]. Read-only.
var attributes: Array[Dictionary]:
	get: return _attributes

var _id := &""
var _count := 0
var _name := ""
var _damage := 0
var _max_damage := 0
var _enchantments: Dictionary[StringName, int] = {}
var _attributes: Array[Dictionary] = []
