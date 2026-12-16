extends Node

## GDinMC's game side. The Bridge adds it as an autoload while GDinMC's editor runs a game in
## Minecraft, and removes it when the game stops. It does nothing unless that editor started this
## game headless: then it connects to Minecraft, and the game quits when the link fails.
## Not @tool: the editor must never run it.

const GameBlocks := preload("game_blocks.gd")
const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const SceneTracker := preload("scene_tracker.gd")

var _connection: GameConnection
## Signals hold no reference to it, so this does.
var _tracker: SceneTracker
var _blocks: GameBlocks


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
	_connection.message_received.connect(_on_message)
	# process_frame comes while Minecraft's pause suspends the tree, so a lost link still ends the game.
	get_tree().process_frame.connect(_connection.poll)


func _exit_tree() -> void:
	if _connection:
		_connection.close()
		_connection = null
	_tracker = null
	_blocks = null


## Makes Minecraft's blocks solid along the path from [param from] to [param to], in the game's world, for a second
## after the last call. They come a poll and a client tick after the first call, so a script calls this ahead of the
## intersect_ray that needs them, and again while it does. Rays and shape casts get theirs without it.
func need_blocks_along(from: Vector3, to: Vector3) -> void:
	# [P] The name is a placeholder the owner has not given.
	if _blocks != null:
		_blocks.need_path(from, to)


## The mod reads game messages only once it has accepted the HELLO, which WELCOME says.
func _on_message(message: Dictionary) -> void:
	if message[&"type"] != GameProtocol.MessageType.WELCOME:
		if _blocks != null:
			_blocks.take(message)
	elif _tracker == null:
		_tracker = SceneTracker.new(get_tree(), _connection, self)
		_blocks = GameBlocks.new(_connection)
		add_child(_blocks)


## Nobody can see or stop a headless game but through Minecraft, so without the link it must not run on.
func _quit(reason: String) -> void:
	push_error("GDinMC: " + reason)
	get_tree().quit()
