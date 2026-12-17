extends RefCounted

## What the Minecraft classes read in one game (ADR 0007). GDinMC's game autoload makes it once Minecraft welcomed the
## game and puts it in Minecraft._world, and takes it out when the game ends. Handles reach it only through there, so
## no reference cycle is left at exit.
## No class_name: only the Minecraft classes add global names to players' projects.

const GameBlocks := preload("game_blocks.gd")
const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")

## The game's link to Minecraft.
var connection: GameConnection
## Minecraft's blocks in the game, which Minecraft.need_blocks_along asks for paths.
var blocks: GameBlocks
## The world's values from the last WORLD, the end of Minecraft's last tick. Until the first, those outside Minecraft.
var time_of_day := 0
var day := 0
var rain := 0.0
var thunder := 0.0
var dimension := &""

## Every text Minecraft sent, by index. Index 0 is the empty text, which Minecraft never sends.
var _strings: Array[StringName] = [&""]
## The queries Minecraft has yet to answer, by request.
var _waiters: Dictionary[int, _Waiter] = {}
var _next_request := 0
## Reused by every query, which the link copies only when the socket does not take it at once.
var _query := PackedByteArray()


## One query's wait for its answer.
class _Waiter:
	signal answered(value: Variant)


func _init(game_connection: GameConnection, game_blocks: GameBlocks) -> void:
	connection = game_connection
	blocks = game_blocks
	if connection != null:
		connection.connection_lost.connect(end)


## Takes a message Minecraft sent about the world: STRINGS, WORLD or ANSWER.
func take(message: Dictionary) -> void:
	match message[&"type"]:
		GameProtocol.MessageType.STRINGS:
			# Minecraft sends each text once, in index order, so new texts start where the table ends.
			if message[&"first"] == _strings.size():
				for text in message[&"texts"]:
					_strings.append(StringName(text))
		GameProtocol.MessageType.WORLD:
			time_of_day = message[&"time_of_day"]
			day = message[&"day"]
			rain = message[&"rain"]
			thunder = message[&"thunder"]
			dimension = _text(message[&"dimension"])
		GameProtocol.MessageType.ANSWER:
			var waiter: _Waiter = _waiters.get(message[&"request"])
			if waiter != null:
				_waiters.erase(message[&"request"])
				waiter.answered.emit(_answer_value(message))


## Asks Minecraft about [param point] in the game's space and returns the answer once it comes, a tick later: what
## Minecraft.get_block, get_biome or get_light give for [param kind]. Null when the link ends first.
func ask(kind: GameProtocol.QueryKind, point: Vector3) -> Variant:
	var waiter := _Waiter.new()
	_waiters[_next_request] = waiter
	GameProtocol.write_query(_query, _next_request, kind, point)
	_next_request = (_next_request + 1) & 0xFFFFFFFF
	connection.send(_query)
	return await waiter.answered


## Ends every query still waiting with null, as when the link ends or the game stops.
func end() -> void:
	var waiting := _waiters.values()
	# Cleared first, since an ended wait runs its caller on, which may ask again.
	_waiters.clear()
	for waiter: _Waiter in waiting:
		waiter.answered.emit(null)


func _answer_value(message: Dictionary) -> Variant:
	if not message[&"found"]:
		return null
	match message[&"kind"]:
		GameProtocol.QueryKind.BLOCK:
			var state: Dictionary[StringName, StringName] = {}
			var pairs: PackedInt32Array = message[&"state"]
			for i in range(0, pairs.size(), 2):
				state[_text(pairs[i])] = _text(pairs[i + 1])
			return {&"id": _text(message[&"id"]), &"state": state}
		GameProtocol.QueryKind.BIOME:
			return _text(message[&"id"])
	return {&"block": message[&"block"], &"sky": message[&"sky"]}


func _text(index: int) -> StringName:
	return _strings[index] if index >= 0 and index < _strings.size() else &""
