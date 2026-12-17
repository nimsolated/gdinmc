extends RefCounted

## What the Minecraft classes read in one game (ADR 0007). GDinMC's game autoload makes it once Minecraft welcomed the
## game and puts it in Minecraft._world, and takes it out when the game ends. Handles reach it only through there, so
## no reference cycle is left at exit.
## No class_name: only the Minecraft classes add global names to players' projects.

const GameBlocks := preload("game_blocks.gd")
const GameConnection := preload("game_connection.gd")

## The game's link to Minecraft.
var connection: GameConnection
## Minecraft's blocks in the game, which Minecraft.need_blocks_along asks for paths.
var blocks: GameBlocks


func _init(game_connection: GameConnection, game_blocks: GameBlocks) -> void:
	connection = game_connection
	blocks = game_blocks
