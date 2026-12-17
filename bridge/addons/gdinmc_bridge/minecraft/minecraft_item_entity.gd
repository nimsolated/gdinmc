class_name MinecraftItemEntity
extends MinecraftEntity

## An item lying in the Minecraft world, as a dropped stack (ADR 0007).

## The stack that lies there.
var item: MinecraftItem:
	get: return _item

var _item: MinecraftItem
