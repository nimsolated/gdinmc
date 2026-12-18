class_name MinecraftItemEntity
extends MinecraftEntity

## A stack of items lying on the ground in the Minecraft world, such as a stack a player dropped or a mob left behind.
##
## Its [member item] tells what lies there, and its [member MinecraftEntity.type_id] is [code]&"minecraft:item"[/code].
## [codeblock]
## for entity in Minecraft.get_entities_near(global_position, 8.0, &"minecraft:item"):
## 	var dropped := entity as MinecraftItemEntity
## 	if dropped.item != null and dropped.item.id == &"minecraft:diamond":
## 		print(dropped.item.count, " diamonds lie nearby.")
## [/codeblock]

## The stack that lies there, or null until Minecraft has sent it. You get a new [MinecraftItem] when the stack
## changes, such as when it merges with another stack.
var item: MinecraftItem:
	get: return _item

var _item: MinecraftItem
