class_name MinecraftPlayer
extends MinecraftLivingEntity

## A player in the Minecraft world: the Owner, whose Minecraft runs your game, or another player.
##
## It adds the player's name, game mode, hunger, XP, selected slot and inventory to [MinecraftLivingEntity]. Your game
## always knows these for the Owner. For another player they come only from a server that runs GDinMC with its
## [code]readOtherPlayers[/code] setting on, and they are null otherwise. Another player's
## [member MinecraftLivingEntity.effects] follow the same rule.
## [codeblock]
## var me := Minecraft.get_owner()
## if me != null and me.hunger != null and me.hunger < 6:
## 	print("The Owner is hungry.")
## [/codeblock]

## The player's account name, the one they log in with.
var player_name: String:
	get: return _player_name
## The player's game mode: [code]&"survival"[/code], [code]&"creative"[/code], [code]&"adventure"[/code] or
## [code]&"spectator"[/code].
var game_mode: StringName:
	get: return _game_mode
## Whether this player is the Owner, the player whose Minecraft runs your game.
var is_owner: bool:
	get: return (_flags & _GameProtocol.EntityFlag.OWNER) != 0
## The player's food level, an [int] from 0 to 20 as the hunger bar shows it, where 20 is full. Null while your game
## may not know it.
var hunger: Variant:
	get: return _hunger if _known & _GameProtocol.PlayerKnown.STATS else null
## The player's saturation, a [float] from 0 to 20: hidden food that runs out before the hunger bar starts to drop.
## Null while your game may not know it.
var saturation: Variant:
	get: return _saturation if _known & _GameProtocol.PlayerKnown.STATS else null
## The player's experience level, an [int]. Null while your game may not know it.
var xp_level: Variant:
	get: return _xp_level if _known & _GameProtocol.PlayerKnown.STATS else null
## How far the player is toward the next experience level, a [float] from 0 to 1. Null while your game may not know
## it.
var xp_progress: Variant:
	get: return _xp_progress if _known & _GameProtocol.PlayerKnown.STATS else null
## The hotbar slot the player holds, an [int] from 0 to 8 counted from the left. Null while your game may not know it.
var selected_slot: Variant:
	get: return _selected_slot if _known & _GameProtocol.PlayerKnown.SLOT else null
## The player's 36 inventory slots, as a read-only [code]Array[MinecraftItem][/code]. Slots 0 to 8 are the hotbar from
## the left, and slots 9 to 35 are the three rows above it, from the top left. An empty slot is null. The whole
## property is null while your game may not know it. Armour and the off hand are in
## [member MinecraftLivingEntity.armor_items] and [member MinecraftLivingEntity.offhand_item].
var inventory: Variant:
	get: return _inventory if _known & _GameProtocol.PlayerKnown.STATS else null

var _player_name := ""
var _game_mode := &""
var _known := 0
var _hunger := 0
var _saturation := 0.0
var _xp_level := 0
var _xp_progress := 0.0
var _selected_slot := 0
var _inventory: Variant = null


## [P] Sets the player's game mode: [code]&"survival"[/code], [code]&"creative"[/code], [code]&"adventure"[/code] or
## [code]&"spectator"[/code].
func set_game_mode(mode: StringName) -> bool:
	return await _act(_GameProtocol.ActionOp.GAME_MODE, _GameProtocol.byte_action(_id, _GameProtocol.GAME_MODES.find(mode)))


## [P] Sets the player's hunger, from 0 to 20.
func set_hunger(to_hunger: int) -> bool:
	return await _act(_GameProtocol.ActionOp.FOOD,
			_GameProtocol.player_value_action(_id, _GameProtocol.PlayerValue.HUNGER, to_hunger))


## [P] Sets the player's saturation, from 0 to 20.
func set_saturation(to_saturation: float) -> bool:
	return await _act(_GameProtocol.ActionOp.FOOD,
			_GameProtocol.player_value_action(_id, _GameProtocol.PlayerValue.SATURATION, to_saturation))


## [P] Sets the player's XP level, keeping how far the bar is.
func set_xp_level(level: int) -> bool:
	return await _act(_GameProtocol.ActionOp.XP,
			_GameProtocol.player_value_action(_id, _GameProtocol.PlayerValue.XP_LEVEL, level))


## [P] Sets how far the player's XP bar is towards the next level, from 0 up to but not 1.
func set_xp_progress(progress: float) -> bool:
	return await _act(_GameProtocol.ActionOp.XP,
			_GameProtocol.player_value_action(_id, _GameProtocol.PlayerValue.XP_PROGRESS, progress))


## [P] Selects the hotbar slot [param slot], from 0 to 8 counted from the left.
func set_selected_slot(slot: int) -> bool:
	return await _act(_GameProtocol.ActionOp.SELECTED_SLOT, _GameProtocol.byte_action(_id, slot))


## [P] Puts [param count] of [param item] in the inventory slot [param slot], numbered as [member inventory] numbers
## them, or 36 to 39 for the armour from the feet up and 40 for the off hand. [param item] is Minecraft's item text, as
## [method MinecraftLivingEntity.set_held_item] takes it, and a count of 0 empties the slot.
func set_inventory_slot(slot: int, item: String, count := 1) -> bool:
	return await _act(_GameProtocol.ActionOp.INVENTORY_SLOT, _GameProtocol.slot_item_action(_id, slot, count, item))


func _set_player(entity_name: String, mode: StringName, known: int, food: int, food_saturation: float, level: int,
		progress: float, slot: int) -> void:
	_player_name = entity_name
	_game_mode = mode
	_known = known
	_hunger = food
	_saturation = food_saturation
	_xp_level = level
	_xp_progress = progress
	_selected_slot = slot


# A player's effects are known as their hunger is: always the Owner's, and another's when the server lets players read
# each other.
func _effects_known() -> bool:
	return (_known & _GameProtocol.PlayerKnown.STATS) != 0
