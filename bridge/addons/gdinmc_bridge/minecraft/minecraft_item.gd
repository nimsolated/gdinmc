class_name MinecraftItem
extends RefCounted

## A stack of items, such as the sword in a hand, a slot of a player's inventory or a stack lying on the ground.
##
## An empty hand or slot is null, never a [MinecraftItem] with a count of 0. A [MinecraftItem] holds the stack as it was
## when your game read it, and never changes. When the stack changes, the entity gives a new [MinecraftItem]. Every
## property is read-only.
## [codeblock]
## var me := Minecraft.get_owner()
## if me != null and me.held_item != null and me.held_item.enchantments.has(&"minecraft:sharpness"):
## 	print("The Owner holds a sharp ", me.held_item.name, ".")
## [/codeblock]

## The item's id, such as [code]&"minecraft:diamond_sword"[/code] or [code]&"minecraft:stone"[/code].
var id: StringName:
	get: return _id
## How many items the stack holds.
var count: int:
	get: return _count
## The name Minecraft shows for the stack, such as [code]"Diamond Sword"[/code], or the name an anvil gave it. Another
## player's items carry their names in the server's language.
var name: String:
	get: return _name
## How worn the item is, 0 for a new one. The item breaks when this reaches [member max_damage].
var damage: int:
	get: return _damage
## The wear at which the item breaks, or 0 for an item that does not wear out, such as a block.
var max_damage: int:
	get: return _max_damage
## The item's enchantments, by id to level, such as [code]{&"minecraft:sharpness": 3}[/code]. Empty for an item with
## no enchantments. The Dictionary is read-only.
var enchantments: Dictionary[StringName, int]:
	get: return _enchantments
## The attribute modifiers the item gives, its default ones included, such as a sword's attack damage. Each is a
## read-only Dictionary with these keys:
## [br]- [code]&"attribute"[/code]: the attribute's id, such as [code]&"minecraft:generic.attack_damage"[/code].
## [br]- [code]&"amount"[/code]: the amount, a [float].
## [br]- [code]&"operation"[/code]: how the amount applies, one of [code]&"add_value"[/code],
## [code]&"add_multiplied_base"[/code] and [code]&"add_multiplied_total"[/code].
## [br]- [code]&"slot"[/code]: where the item must be for the modifier to count, such as [code]&"mainhand"[/code],
## [code]&"offhand"[/code], [code]&"head"[/code] or [code]&"any"[/code].
## [br]The array is read-only.
var attributes: Array[Dictionary]:
	get: return _attributes

var _id := &""
var _count := 0
var _name := ""
var _damage := 0
var _max_damage := 0
var _enchantments: Dictionary[StringName, int] = {}
var _attributes: Array[Dictionary] = []
