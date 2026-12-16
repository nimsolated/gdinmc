extends Node

## GDinMC's game side. The Bridge adds it as an autoload while GDinMC's editor runs a game in
## Minecraft, and removes it when the game stops. It does nothing unless that editor started this
## game headless: then it connects to Minecraft, and the game quits when the link fails.
## Not @tool: the editor must never run it.

const GameConnection := preload("game_connection.gd")

var _connection: GameConnection


func _ready() -> void:
	var port := OS.get_environment("GDINMC_GAME_PORT").to_int()
	# A game run from a plain Godot, an export or a 2D scene's window stays a normal game.
	if port <= 0 or DisplayServer.get_name() != "headless":
		return
	_connection = GameConnection.new()
	var error := _connection.connect_to_mod(port, OS.get_environment("GDINMC_TOKEN"))
	if error != OK:
		_quit("could not connect to Minecraft on port %d (error %d)" % [port, error])
		return
	_connection.connection_lost.connect(_quit.bind("the link to Minecraft ended"))
	# process_frame comes while Minecraft's pause suspends the tree, so a lost link still ends the game.
	get_tree().process_frame.connect(_connection.poll)


func _exit_tree() -> void:
	if _connection:
		_connection.close()
		_connection = null


## Nobody can see or stop a headless game but through Minecraft, so without the link it must not run on.
func _quit(reason: String) -> void:
	push_error("GDinMC: " + reason)
	get_tree().quit()
