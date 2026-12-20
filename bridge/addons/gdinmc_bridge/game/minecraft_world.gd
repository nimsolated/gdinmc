extends RefCounted

## What the Minecraft classes read in one game (ADR 0007). GDinMC's game autoload makes it once Minecraft welcomed the
## game and puts it in Minecraft._world, and takes it out when the game ends. Handles reach it only through there, so
## no reference cycle is left at exit. It keeps one handle per entity for the whole Play: a known uuid gets its old
## handle back, so a player who respawns and a mob that comes back into range keep theirs.
## No class_name: only the Minecraft classes add global names to players' projects.

const EntityBodies := preload("entity_bodies.gd")
const GameBlocks := preload("game_blocks.gd")
const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")

## The game's link to Minecraft.
var connection: GameConnection
## Minecraft's blocks in the game, which Minecraft.need_blocks_along asks for paths.
var blocks: GameBlocks
## The entities' bodies in the game.
var bodies: EntityBodies
## The world's values from the last WORLD, the end of Minecraft's last tick. Until the first, those outside Minecraft.
var time_of_day := 0
var day := 0
var rain := 0.0
var thunder := 0.0
var dimension := &""
## Minecraft's light at its camera, from 0 to 1. Full light until the first WORLD, as outside Minecraft.
var brightness := 1.0
## The last WORLD's tick, Minecraft's game time.
var tick := 0
## The last WORLD's flags, none yet.
var flags := 0
## From PLACEMENT, which comes before any block: the corner of the block that holds the game's origin, in Minecraft's
## coordinates. The game's cells count from it.
var corner := Vector3i.ZERO
## Where that corner sits in the game's space, each axis between -1 and 1.
var cell_origin := Vector3.ZERO
## The Owner's facing at the start in quarter turns, 0 south, 1 west, 2 north, 3 east, which turns the game's axes.
var turns := 0
## The clock the handles glide on outside physics frames, in seconds, stepped each process frame.
var process_clock := Time.get_ticks_usec() / 1000000.0
## The clock the handles glide on in physics frames, in seconds, stepped by a physics tick each physics frame.
var physics_clock := 0.0
## The Owner's handle, once Minecraft sent it.
var owner: MinecraftPlayer
## The handles of the entities the Owner's client tracks, by network id.
var _by_id: Dictionary[int, MinecraftEntity] = {}
## Every handle of this Play, by uuid, also of the entities that left.
var _by_uuid: Dictionary[String, MinecraftEntity] = {}

## Every text Minecraft sent, by index. Index 0 is the empty text, which Minecraft never sends.
var _strings: Array[StringName] = [&""]
## The queries Minecraft has yet to answer, by request.
var _waiters: Dictionary[int, _Waiter] = {}
var _next_request := 0
## Reused by every query, which the link copies only when the socket does not take it at once.
var _query := PackedByteArray()
## The changes Minecraft has yet to answer, by request.
var _acting: Dictionary[int, _Waiter] = {}
## The changes asked since the last process frame, which step sends as one ACTIONS message. Null when there are none.
var _actions: StreamPeerBuffer
var _action_count := 0
## What get_entities and get_players give, read-only, made again only after an entity came or went.
var _entities: Array[MinecraftEntity] = []
var _players: Array[MinecraftPlayer] = []
var _lists_stale := true
## The Environments that follow the brightness, each with the ambient light energy it had before.
var _lit_environments: Dictionary[Environment, float] = {}
## The signals of the messages that came since the last process frame, each a Signal and its argument, if any. They
## are emitted on the frame, so the first tick's reach the scene's scripts once each _ready has connected them, and a
## handler meets every entity of its tick.
var _events: Array[Array] = []
## Where the item _item read last ends.
var _item_end := 0


## One query's wait for its answer.
class _Waiter:
	## What a change's wait ends with: true or false for a CHANGE, and a result or null for a COMMAND or a VALUE.
	enum Kind { CHANGE, COMMAND, VALUE }
	signal answered(value: Variant)
	var kind := Kind.CHANGE


func _init(game_connection: GameConnection, game_blocks: GameBlocks, entity_bodies: EntityBodies = null) -> void:
	connection = game_connection
	blocks = game_blocks
	bodies = entity_bodies
	if connection != null:
		connection.connection_lost.connect(end)


## Takes a message Minecraft sent about the world: PLACEMENT, STRINGS, WORLD, ENTITIES, ANSWER or ACTION_RESULTS.
func take(message: Dictionary) -> void:
	match message[&"type"]:
		GameProtocol.MessageType.PLACEMENT:
			corner = message[&"corner"]
			cell_origin = message[&"cell_origin"]
			turns = message[&"turns"]
		GameProtocol.MessageType.STRINGS:
			# Minecraft sends each text once, in index order, so new texts start where the table ends.
			if message[&"first"] == _strings.size():
				for text in message[&"texts"]:
					_strings.append(StringName(text))
		GameProtocol.MessageType.WORLD:
			tick = message[&"tick"]
			flags = message[&"flags"]
			time_of_day = message[&"time_of_day"]
			day = message[&"day"]
			rain = message[&"rain"]
			thunder = message[&"thunder"]
			dimension = _text(message[&"dimension"])
			_set_brightness(message[&"brightness"])
		GameProtocol.MessageType.ENTITIES:
			_take_entities(message[&"bytes"])
		GameProtocol.MessageType.ANSWER:
			var waiter: _Waiter = _waiters.get(message[&"request"])
			if waiter != null:
				_waiters.erase(message[&"request"])
				waiter.answered.emit(_answer_value(message))
		GameProtocol.MessageType.ACTION_RESULTS:
			var requests: PackedInt64Array = message[&"requests"]
			for i in requests.size():
				var waiter: _Waiter = _acting.get(requests[i])
				if waiter == null:
					continue
				_acting.erase(requests[i])
				var code: int = message[&"codes"][i]
				var detail: PackedByteArray = message[&"details"][i]
				if code != 0:
					var reason := GameProtocol.FAILURES[code] if code < GameProtocol.FAILURES.size() else &"invalid"
					Minecraft.write_failed.emit(reason, detail.get_string_from_utf8())
				match waiter.kind:
					_Waiter.Kind.COMMAND:
						waiter.answered.emit(GameProtocol.command_result(detail) if code == 0 else null)
					_Waiter.Kind.VALUE:
						waiter.answered.emit(GameProtocol.path_value(detail) if code == 0 else null)
					_:
						waiter.answered.emit(code == 0)


## Asks Minecraft about [param point] in the game's space and returns the answer once it comes, a tick later: what
## Minecraft.get_block, get_biome or get_light give for [param kind]. Null when the link ends first.
func ask(kind: GameProtocol.QueryKind, point: Vector3) -> Variant:
	GameProtocol.write_query(_query, _next_request, kind, point)
	return await _send_query()


## Asks the server for the saved data of the entity with network id [param id] and returns it once it comes, as
## MinecraftEntity.get_saved_data gives it. Null when the link ends first.
func ask_saved_data(id: int) -> Variant:
	GameProtocol.write_saved_data_query(_query, _next_request, id)
	return await _send_query()


## Asks Minecraft for the change [param op] with [param payload] and returns whether it made it, once Minecraft
## answers, a tick or more later. False when the link ends first.
func act(op: GameProtocol.ActionOp, payload: PackedByteArray) -> bool:
	return await _queue_action(op, payload, _Waiter.Kind.CHANGE).answered


## Asks Minecraft to run [param command] as the Owner and returns [code]{success, result, output}[/code] once it ran, a
## tick or more later, as Minecraft.run_command gives it. Null when Minecraft did not run it or the link ends first.
func command(text: String) -> Variant:
	return await _queue_action(GameProtocol.ActionOp.COMMAND, text.to_utf8_buffer(), _Waiter.Kind.COMMAND).answered


## Asks Minecraft for the value at [param path] on [param side] and returns it once it comes, as Minecraft.get_value
## gives it. Null when Minecraft refused it or the link ends first.
func value(side: int, path: String) -> Variant:
	var payload := GameProtocol.path_action(side, path)
	return await _queue_action(GameProtocol.ActionOp.PATH_GET, payload, _Waiter.Kind.VALUE).answered


func _queue_action(op: GameProtocol.ActionOp, payload: PackedByteArray, kind: _Waiter.Kind) -> _Waiter:
	if _actions == null:
		_actions = GameProtocol.begin_actions()
	GameProtocol.put_action(_actions, _next_request, op, payload)
	_action_count += 1
	var waiter := _Waiter.new()
	waiter.kind = kind
	_acting[_next_request] = waiter
	_next_request = (_next_request + 1) & 0xFFFFFFFF
	if _action_count == GameProtocol.MAX_ACTIONS:
		_send_actions()
	return waiter


## Every tracked entity's handle. The array is read-only.
func entities() -> Array[MinecraftEntity]:
	_refresh_lists()
	return _entities


## Every tracked player's handle. The array is read-only.
func players() -> Array[MinecraftPlayer]:
	_refresh_lists()
	return _players


## Steps the clock the handles read outside physics frames, sends the changes asked since the last frame, and emits the
## signals of what came since then. GDinMC's game autoload calls it on each process frame, after the link's poll. Real
## time, as Minecraft's ticks are, whatever the game's Engine.time_scale.
func step() -> void:
	process_clock = Time.get_ticks_usec() / 1000000.0
	if _actions != null:
		_send_actions()
	if _events.is_empty():
		return
	var events := _events
	# Taken first, since a handler may read on and take more.
	_events = []
	for event in events:
		var emitted: Signal = event[0]
		if event.size() > 1:
			emitted.emit(event[1])
		else:
			emitted.emit()


## Steps the clock the handles read in physics frames by one physics tick. GDinMC's game autoload calls it on each.
func step_physics() -> void:
	physics_clock += 1.0 / Engine.physics_ticks_per_second


## Sends the query in _query, which names the next request, and returns its answer once it comes.
func _send_query() -> Variant:
	var waiter := _Waiter.new()
	_waiters[_next_request] = waiter
	_next_request = (_next_request + 1) & 0xFFFFFFFF
	connection.send(_query)
	return await waiter.answered


func _send_actions() -> void:
	connection.send(GameProtocol.end_actions(_actions, _action_count))
	_actions = null
	_action_count = 0


## Makes [param environment]'s ambient light follow [member brightness] while [param on]: its ambient light energy becomes the
## energy it has now times the brightness. With [param on] false, or at [method end], it gets that energy back.
func light_environment(environment: Environment, on: bool) -> void:
	if on and not _lit_environments.has(environment):
		_lit_environments[environment] = environment.ambient_light_energy
		environment.ambient_light_energy *= brightness
	elif not on and _lit_environments.has(environment):
		environment.ambient_light_energy = _lit_environments[environment]
		_lit_environments.erase(environment)


## Ends every query and command still waiting with null and every change with false, as when the link ends or the game
## stops, and drops the signals not yet emitted and the changes not yet sent. The lit Environments get their energy back.
func end() -> void:
	for environment: Environment in _lit_environments:
		environment.ambient_light_energy = _lit_environments[environment]
	_lit_environments.clear()
	_events.clear()
	_actions = null
	_action_count = 0
	var waiting := _waiters.values()
	var acting := _acting.values()
	# Cleared first, since an ended wait runs its caller on, which may ask again.
	_waiters.clear()
	_acting.clear()
	for waiter: _Waiter in waiting:
		waiter.answered.emit(null)
	for waiter: _Waiter in acting:
		waiter.answered.emit(false if waiter.kind == _Waiter.Kind.CHANGE else null)


func _set_brightness(value: float) -> void:
	if value == brightness:
		return
	brightness = value
	for environment: Environment in _lit_environments:
		environment.ambient_light_energy = _lit_environments[environment] * brightness


## Reads an ENTITIES message in place. The game's decoder checked its lengths.
func _take_entities(bytes: PackedByteArray) -> void:
	var at := GameProtocol.HEADER_BYTES + 4
	for _i in bytes.decode_u32(GameProtocol.HEADER_BYTES):
		var id := bytes.decode_s32(at)
		var mask := bytes.decode_u32(at + 4)
		at += 8
		# Most entries of a tick only move, so they skip the other groups' checks.
		if mask == GameProtocol.EntityGroup.MOVE:
			var moved: MinecraftEntity = _by_id.get(id)
			if moved != null:
				moved._move(bytes, at, process_clock, physics_clock)
				if moved._body != null and bodies != null:
					bodies.update(moved)
			at += GameProtocol.MOVE_BYTES
			continue
		if mask == GameProtocol.EntityGroup.GONE:
			_leave(id)
			continue
		var entity: MinecraftEntity
		if mask & GameProtocol.EntityGroup.SPAWN:
			entity = _enter(id, bytes, at)
			at += GameProtocol.SPAWN_BYTES
		else:
			entity = _by_id.get(id)
		var died := false
		if mask & GameProtocol.EntityGroup.MOVE:
			if entity != null:
				entity._move(bytes, at, process_clock, physics_clock)
			at += GameProtocol.MOVE_BYTES
		if mask & GameProtocol.EntityGroup.STATE:
			if entity != null:
				var entity_flags := bytes.decode_u16(at)
				var width := bytes.decode_float(at + 6)
				died = entity._set_state(entity_flags, _text(bytes.decode_u32(at + 2)),
						Vector3(width, bytes.decode_float(at + 10), width), bytes.decode_s32(at + 14))
				if entity_flags & GameProtocol.EntityFlag.OWNER and entity is MinecraftPlayer and entity != owner:
					owner = entity
					if blocks != null:
						blocks.tie_owner(owner)
			at += GameProtocol.STATE_BYTES
		if mask & GameProtocol.EntityGroup.LINKS:
			var links_end := at + 9 + bytes[at + 8] * 4
			if entity != null:
				entity._set_links(bytes.decode_s32(at), bytes.decode_s32(at + 4), bytes.slice(at + 9, links_end).to_int32_array())
			at = links_end
		if mask & GameProtocol.EntityGroup.NAME:
			var shown_end := at + 2 + bytes.decode_u16(at)
			var custom_end := shown_end + 3 + bytes.decode_u16(shown_end + 1)
			if entity != null:
				var custom: Variant = bytes.slice(shown_end + 3, custom_end).get_string_from_utf8() if bytes[shown_end] else null
				entity._set_name(bytes.slice(at + 2, shown_end).get_string_from_utf8(), custom)
			at = custom_end
		if mask & GameProtocol.EntityGroup.LIVING:
			var living := entity as MinecraftLivingEntity
			if living != null:
				var drop := living._set_living(bytes.decode_float(at), bytes.decode_float(at + 4), bytes.decode_float(at + 8),
						bytes.decode_s32(at + 12), bytes[at + 16])
				if drop > 0.0:
					_events.append([living.hurt, drop])
			at += GameProtocol.LIVING_BYTES
		# One check for both, so an entry without items costs no more than before.
		if mask & (GameProtocol.EntityGroup.EQUIPMENT | GameProtocol.EntityGroup.ATTRIBUTES):
			at = _take_equipment(entity as MinecraftLivingEntity, bytes, at, mask)
		if mask & GameProtocol.EntityGroup.PLAYER:
			var name_end := at + 2 + bytes.decode_u16(at)
			var player := entity as MinecraftPlayer
			if player != null:
				player._set_player(bytes.slice(at + 2, name_end).get_string_from_utf8(), _text(bytes.decode_u32(name_end)),
						bytes[name_end + 4], bytes.decode_s32(name_end + 5), bytes.decode_float(name_end + 9),
						bytes.decode_s32(name_end + 13), bytes.decode_float(name_end + 17), bytes[name_end + 21])
			at = name_end + GameProtocol.PLAYER_BYTES
		if mask & (GameProtocol.EntityGroup.INVENTORY | GameProtocol.EntityGroup.STACK):
			at = _take_stacks(entity, bytes, at, mask)
		if mask & (GameProtocol.EntityGroup.EFFECTS | GameProtocol.EntityGroup.TARGET):
			at = _take_server_values(entity as MinecraftLivingEntity, bytes, at, mask)
		# After LIVING, so a killing blow's hurt comes before the death.
		if died:
			_events.append([entity.died])
		if entity != null and bodies != null and (mask & (GameProtocol.EntityGroup.SPAWN | GameProtocol.EntityGroup.STATE) \
				or entity._body != null and mask & GameProtocol.EntityGroup.MOVE):
			bodies.update(entity)


## Reads EQUIPMENT's and ATTRIBUTES' groups at [param at] into [param living], or past them when it is null, and
## gives where they end.
func _take_equipment(living: MinecraftLivingEntity, bytes: PackedByteArray, at: int, mask: int) -> int:
	if mask & GameProtocol.EntityGroup.EQUIPMENT:
		var slots := bytes[at]
		at += 1
		for slot in GameProtocol.EQUIPMENT_SLOTS:
			if slots & 1 << slot:
				var item := _item(bytes, at)
				at = _item_end
				if living != null:
					living._equipment[slot] = item
	if mask & GameProtocol.EntityGroup.ATTRIBUTES:
		var attributes: Dictionary[StringName, float] = {}
		var count := bytes.decode_u16(at)
		at += 2
		for _i in count:
			attributes[_text(bytes.decode_u32(at))] = bytes.decode_double(at + 4)
			at += GameProtocol.ATTRIBUTE_BYTES
		if living != null:
			attributes.make_read_only()
			living._attributes = attributes
	return at


## Reads INVENTORY's and STACK's groups at [param at] into [param entity], or past them when it is not of their
## class, and gives where they end.
func _take_stacks(entity: MinecraftEntity, bytes: PackedByteArray, at: int, mask: int) -> int:
	if mask & GameProtocol.EntityGroup.INVENTORY:
		var player := entity as MinecraftPlayer
		# A new array, since a script may still hold the old one.
		var inventory: Array[MinecraftItem] = []
		if player != null and player._inventory != null:
			inventory.assign(player._inventory)
		else:
			inventory.resize(GameProtocol.INVENTORY_SLOTS)
		var count := bytes[at]
		at += 1
		for _i in count:
			inventory[bytes[at]] = _item(bytes, at + 1)
			at = _item_end
		if player != null:
			inventory.make_read_only()
			player._inventory = inventory
	if mask & GameProtocol.EntityGroup.STACK:
		var item := _item(bytes, at)
		at = _item_end
		var dropped := entity as MinecraftItemEntity
		if dropped != null:
			dropped._item = item
	return at


## Reads EFFECTS' and TARGET's groups at [param at] into [param living], or past them when it is null, and gives
## where they end.
func _take_server_values(living: MinecraftLivingEntity, bytes: PackedByteArray, at: int, mask: int) -> int:
	if mask & GameProtocol.EntityGroup.EFFECTS:
		var effects: Dictionary[StringName, Vector2i] = {}
		var count := bytes.decode_u16(at)
		at += 2
		for _i in count:
			effects[_text(bytes.decode_u32(at))] = Vector2i(bytes[at + 4], bytes.decode_s32(at + 5))
			at += GameProtocol.EFFECT_BYTES
		if living != null:
			living._effects = effects
	if mask & GameProtocol.EntityGroup.TARGET:
		if living != null:
			living._target = bytes.decode_s32(at)
		at += GameProtocol.TARGET_BYTES
	return at


## The item at [param at], or null for an empty slot. Leaves where it ends in _item_end.
func _item(bytes: PackedByteArray, at: int) -> MinecraftItem:
	if bytes[at] == 0:
		_item_end = at + 1
		return null
	var item := MinecraftItem.new()
	var name_end := at + 11 + bytes.decode_u16(at + 9)
	item._id = _text(bytes.decode_u32(at + 1))
	item._count = bytes.decode_s32(at + 5)
	item._name = bytes.slice(at + 11, name_end).get_string_from_utf8()
	item._damage = bytes.decode_s32(name_end)
	item._max_damage = bytes.decode_s32(name_end + 4)
	at = name_end + 9
	for _i in bytes[name_end + 8]:
		item._enchantments[_text(bytes.decode_u32(at))] = bytes.decode_s32(at + 4)
		at += GameProtocol.ENCHANTMENT_BYTES
	var modifiers := bytes[at]
	at += 1
	for _i in modifiers:
		var modifier := {&"attribute": _text(bytes.decode_u32(at)), &"amount": bytes.decode_double(at + 4),
				&"operation": _text(bytes.decode_u32(at + 12)), &"slot": _text(bytes.decode_u32(at + 16))}
		modifier.make_read_only()
		item._attributes.append(modifier)
		at += GameProtocol.MODIFIER_BYTES
	item._enchantments.make_read_only()
	item._attributes.make_read_only()
	_item_end = at
	return item


## The handle of the entity a SPAWN at [param at] brings under [param id]: its old one if its uuid was seen before,
## else a new one of its kind's class.
func _enter(id: int, bytes: PackedByteArray, at: int) -> MinecraftEntity:
	var hex := bytes.slice(at, at + 16).hex_encode()
	var uuid := "%s-%s-%s-%s-%s" % [hex.substr(0, 8), hex.substr(8, 4), hex.substr(12, 4), hex.substr(16, 4), hex.substr(20)]
	var entity: MinecraftEntity = _by_uuid.get(uuid)
	if entity == null:
		match bytes[at + 16]:
			GameProtocol.EntityKind.LIVING:
				entity = MinecraftLivingEntity.new()
			GameProtocol.EntityKind.PLAYER:
				entity = MinecraftPlayer.new()
			GameProtocol.EntityKind.ITEM:
				entity = MinecraftItemEntity.new()
			_:
				entity = MinecraftEntity.new()
		_by_uuid[uuid] = entity
	elif entity.is_present:
		# Still here under its old id, as a player who respawned before the old body went: it leaves, then comes.
		_by_id.erase(entity._id)
		_events.append([Minecraft.entity_exited, entity])
	entity._enter(id, uuid, _text(bytes.decode_u32(at + 18)))
	entity._body_class = bytes[at + 17]
	_by_id[id] = entity
	_lists_stale = true
	_events.append([Minecraft.entity_entered, entity])
	return entity


func _leave(id: int) -> void:
	var entity: MinecraftEntity = _by_id.get(id)
	if entity == null:
		return
	_by_id.erase(id)
	entity._present = false
	_lists_stale = true
	_events.append([Minecraft.entity_exited, entity])
	if bodies != null:
		bodies.update(entity)


func _refresh_lists() -> void:
	if not _lists_stale:
		return
	_lists_stale = false
	# New arrays, since a script may still hold the old ones.
	_entities = []
	_players = []
	for entity: MinecraftEntity in _by_id.values():
		_entities.append(entity)
		if entity is MinecraftPlayer:
			_players.append(entity)
	_entities.make_read_only()
	_players.make_read_only()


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
		GameProtocol.QueryKind.SAVED_DATA:
			return message[&"value"]
	return {&"block": message[&"block"], &"sky": message[&"sky"]}


func _text(index: int) -> StringName:
	return _strings[index] if index >= 0 and index < _strings.size() else &""
