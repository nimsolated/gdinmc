class_name MinecraftPlayer
extends MinecraftLivingEntity

## A player in the Minecraft world, the Owner or another (ADR 0007). The client knows the Owner's hunger, saturation,
## XP, selected slot and inventory. Another player's come from the server, when its config lets a game read them, and
## are null otherwise.

## The player's name.
var player_name: String:
	get: return ""
## The player's game mode, such as [code]&"survival"[/code] or [code]&"creative"[/code].
var game_mode: StringName:
	get: return &""
## Whether this player is the Owner, whose Minecraft runs the game.
var is_owner: bool:
	get: return false
## The player's food level, an int from 0 to 20, or null while the game cannot know it.
var hunger: Variant:
	get: return null
## The player's saturation, a float, or null while the game cannot know it.
var saturation: Variant:
	get: return null
## The player's XP level, an int, or null while the game cannot know it.
var xp_level: Variant:
	get: return null
## The player's progress to the next XP level, a float from 0 to 1, or null while the game cannot know it.
var xp_progress: Variant:
	get: return null
## The hotbar slot the player holds, an int from 0 to 8, or null while the game cannot know it.
var selected_slot: Variant:
	get: return null
## The player's inventory, an [code]Array[MinecraftItem][/code] of 36 slots with the hotbar first and null for an empty
## slot, or null while the game cannot know it.
var inventory: Variant:
	get: return null
