class_name MinecraftPlayer
extends MinecraftLivingEntity

## A player in the Minecraft world, the Owner or another (ADR 0007). The client knows the Owner's hunger, saturation,
## XP, selected slot and inventory. Another player's come from the server, when its config lets a game read them, and
## are null otherwise.

## The player's name.
var player_name: String:
	get: return _player_name
## The player's game mode, such as [code]&"survival"[/code] or [code]&"creative"[/code].
var game_mode: StringName:
	get: return _game_mode
## Whether this player is the Owner, whose Minecraft runs the game.
var is_owner: bool:
	get: return (_flags & _GameProtocol.EntityFlag.OWNER) != 0
## The player's food level, an int from 0 to 20, or null while the game cannot know it.
var hunger: Variant:
	get: return _hunger if _known & _GameProtocol.PlayerKnown.STATS else null
## The player's saturation, a float, or null while the game cannot know it.
var saturation: Variant:
	get: return _saturation if _known & _GameProtocol.PlayerKnown.STATS else null
## The player's XP level, an int, or null while the game cannot know it.
var xp_level: Variant:
	get: return _xp_level if _known & _GameProtocol.PlayerKnown.STATS else null
## The player's progress to the next XP level, a float from 0 to 1, or null while the game cannot know it.
var xp_progress: Variant:
	get: return _xp_progress if _known & _GameProtocol.PlayerKnown.STATS else null
## The hotbar slot the player holds, an int from 0 to 8, or null while the game cannot know it.
var selected_slot: Variant:
	get: return _selected_slot if _known & _GameProtocol.PlayerKnown.SLOT else null
## The player's inventory, a read-only [code]Array[MinecraftItem][/code] of 36 slots with the hotbar first and null for
## an empty slot, or null while the game cannot know it.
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


## A player's effects are known as their hunger is: always the Owner's, and another's when the server lets players read
## each other.
func _effects_known() -> bool:
	return (_known & _GameProtocol.PlayerKnown.STATS) != 0
