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
