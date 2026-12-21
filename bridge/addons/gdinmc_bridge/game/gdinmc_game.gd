extends Node

## GDinMC's game side. The Bridge adds it as an autoload while GDinMC's editor runs a game in
## Minecraft, and removes it when the game stops. It does nothing unless that editor started this
## game: then it connects to Minecraft, shows the game's world there, and the game quits when the
## link fails. Not @tool: the editor must never run it.

const BlockCasters := preload("block_casters.gd")
const EntityBodies := preload("entity_bodies.gd")
const GameBlocks := preload("game_blocks.gd")
const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const GameView := preload("game_view.gd")
const GameVolume := preload("game_volume.gd")
const MinecraftWorld := preload("minecraft_world.gd")
const SceneTracker := preload("scene_tracker.gd")
## [P] How long the game's start waits for Minecraft's first values, in milliseconds.
const FIRST_VALUES_WAIT_MSEC := 2000

var _connection: GameConnection
## Signals hold no reference to it, so this does.
var _tracker: SceneTracker
var _blocks: GameBlocks
var _casters: BlockCasters
var _volume: GameVolume
## Whether Minecraft's first WORLD came, with the first values the Minecraft classes read.
var _has_values := false


func _ready() -> void:
	var port := OS.get_environment("GDINMC_GAME_PORT").to_int()
	# Only GDinMC's editor has the port, and it adds this autoload only for scenes it plays in Minecraft.
	if port <= 0:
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
	# The scene's nodes get their _ready after this one, so each of them reads Minecraft's values, not the empty ones.
	var give_up_at := Time.get_ticks_msec() + FIRST_VALUES_WAIT_MSEC
	while not _has_values and not _connection.is_lost() and Time.get_ticks_msec() < give_up_at:
		_connection.poll()
		OS.delay_msec(1)


func _exit_tree() -> void:
	if _connection:
		_connection.close()
		_connection = null
	_tracker = null
	_blocks = null
	_casters = null
	if _volume:
		_volume.end()
		_volume = null
	var world := Minecraft._world
	# Out first, so a script whose wait ends here meets a game outside Minecraft and asks nothing more.
	Minecraft._world = null
	if world != null:
		world.end()


## The mod reads game messages only once it has accepted the HELLO, which WELCOME says.
func _on_message(message: Dictionary) -> void:
	match message[&"type"]:
		GameProtocol.MessageType.WELCOME:
			if _tracker == null:
				_tracker = SceneTracker.new(get_tree(), _connection, self)
				_blocks = GameBlocks.new(_connection)
				_volume = GameVolume.new()
				add_child(_blocks)
				_casters = BlockCasters.new(_connection)
				add_child(_casters)
				var bodies := EntityBodies.new(_blocks)
				add_child(bodies)
				var world := MinecraftWorld.new(_connection, _blocks, bodies)
				Minecraft._world = world
				# After the link's poll, so a frame's clock and signals come once its messages are in. Signals, not this
				# node's _process, so they run on while the game pauses its own tree.
				get_tree().process_frame.connect(world.step)
				get_tree().physics_frame.connect(world.step_physics)
				var view := GameView.new()
				add_child(view)
				world.light_environment(view.plain_environment, true)
				var error := view.start(OS.get_environment("GDINMC_GAME_PORT").to_int(), OS.get_environment("GDINMC_TOKEN"),
						message[&"game"])
				if error != OK:
					_quit("could not open the view link to Minecraft (error %d)" % error)
					return
				view.connection_lost.connect(_quit.bind("the view link to Minecraft ended"))
		GameProtocol.MessageType.PLACEMENT:
			# Both read where the game sits: the blocks for their cells, the world for Minecraft's coordinates.
			if Minecraft._world != null:
				Minecraft._world.take(message)
				_blocks.take(message)
		GameProtocol.MessageType.STRINGS, GameProtocol.MessageType.WORLD, GameProtocol.MessageType.ENTITIES, \
				GameProtocol.MessageType.ANSWER, GameProtocol.MessageType.ACTION_RESULTS:
			if Minecraft._world != null:
				Minecraft._world.take(message)
				if message[&"type"] == GameProtocol.MessageType.WORLD:
					_has_values = true
					_volume.follow(message[&"volume"])
		GameProtocol.MessageType.CASTER_CUBES:
			if _casters != null:
				_casters.take(message)
		_:
			if _blocks != null:
				_blocks.take(message)


## Nobody sees the game but through Minecraft, as its window stays behind Minecraft's, so without the link it must not run on.
func _quit(reason: String) -> void:
	push_error("GDinMC: " + reason)
	get_tree().quit()
