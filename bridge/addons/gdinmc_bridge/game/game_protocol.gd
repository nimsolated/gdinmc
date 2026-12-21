extends RefCounted

## The game link's wire format, shared with the mod's GameMessages.java. Framed as the Bridge's
## messages are: [u32 length][u8 type][payload], little-endian, strings as a u16 byte count and UTF-8.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GAME_PROTOCOL_VERSION := 12
const HEADER_BYTES := 5

const TRANSFORM_ENTRY_BYTES := 4 + 12 * 4
## A region is min x, y, z then max x, y, z in whole cells, as i32.
const REGION_BYTES := 7 * 4
## A box of a block shape is min x, y, z then max x, y, z, as f32.
const BOX_BYTES := 6 * 4
## A cell is x, y, z then its shape id, as i32.
const CELL_BYTES := 4 * 4
## A cube of CASTER_CUBES is a MultiMesh's 3D transform, 12 f32.
const CASTER_CUBE_BYTES := 12 * 4
## Whether the Owner is in the game, its box, then where its body goes.
const OWNER_MESSAGE_BYTES := HEADER_BYTES + 1 + 9 * 4
## BODY's flag for a RigidBody3D that is not frozen: the Owner's body leads into it, so the Owner pushes it.
const MOVING_RIGID_BODY := 1
## Every QUERY about a point has this size: its request, its kind, then x, y, z as f32.
const QUERY_MESSAGE_BYTES := HEADER_BYTES + 4 + 1 + 3 * 4
## Every QUERY for saved data has this size: its request, its kind, then the entity's network id.
const SAVED_DATA_QUERY_MESSAGE_BYTES := HEADER_BYTES + 4 + 1 + 4
## The deepest value tree, counting the root and every array and dictionary in it as a level, as the mod's ValueTree.
const MAX_TREE_DEPTH := 64
## Every WORLD has this size.
const WORLD_MESSAGE_BYTES := HEADER_BYTES + 33
## Every PLACEMENT has this size: the block corner the cells count from as i32, that corner in the game's space as
## f32, and the quarter turns.
const PLACEMENT_MESSAGE_BYTES := HEADER_BYTES + 3 * 4 + 3 * 4 + 1
## ENTITIES' SPAWN: uuid, kind, body class and type.
const SPAWN_BYTES := 16 + 1 + 1 + 4
## ENTITIES' MOVE: position, velocity, yaw, pitch and head yaw.
const MOVE_BYTES := 9 * 4
## ENTITIES' STATE: flags, pose, hitbox width and height, and air.
const STATE_BYTES := 2 + 4 + 4 + 4 + 4
## ENTITIES' LIVING: health, max health, absorption, armor and arrows.
const LIVING_BYTES := 4 + 4 + 4 + 4 + 1
## ENTITIES' PLAYER after the player's name: game mode, known, hunger, saturation, XP level and progress, and slot.
const PLAYER_BYTES := 4 + 1 + 4 + 4 + 4 + 4 + 1
## ENTITIES' EQUIPMENT slots, each by its bit: main hand, off hand, head, chest, legs and feet.
const EQUIPMENT_SLOTS := 6
## ENTITIES' INVENTORY slots, the hotbar's nine first.
const INVENTORY_SLOTS := 36
## An attribute in ATTRIBUTES: its id and its value.
const ATTRIBUTE_BYTES := 4 + 8
## An item's enchantment: its id and level.
const ENCHANTMENT_BYTES := 4 + 4
## An item's attribute modifier: its attribute, amount, operation and slot group.
const MODIFIER_BYTES := 4 + 8 + 4 + 4
## An effect in EFFECTS: its id, its amplifier, and the tick it ends at, -1 for never.
const EFFECT_BYTES := 4 + 1 + 4
## ENTITIES' TARGET: the target's entity id, -1 for none.
const TARGET_BYTES := 4
## An action's request, op and payload's byte count, and a result's request, code and detail's byte count.
const ACTION_HEADER_BYTES := 4 + 1 + 2
const RESULT_HEADER_BYTES := 4 + 1 + 4
## [P] Past this many actions in one frame, the world sends them at once, so a count always fits ACTIONS' u16.
const MAX_ACTIONS := 4096
## A command result's success byte and result, before its output.
const COMMAND_RESULT_BYTES := 5
## [P] Minecraft's reasons for a change it did not make, by result code. Code 0 is success.
const FAILURES: Array[StringName] = [&"", &"off", &"permission", &"other_player", &"rate", &"not_found", &"invalid",
		&"no_server", &"timeout"]

## 2 to 7 and 12 stay reserved: they carried the scene Minecraft drew before Godot drew it itself.
enum MessageType {
	HELLO = 1,
	FREE = 8,
	TRANSFORMS = 9,
	BLOCK_REGIONS = 10,
	BODY = 11,
	QUERY = 13,
	## The first message of the game's second connection, its view link, which carries its pictures.
	VIEW_HELLO = 14,
	## [P] The game's changes to Minecraft (ADR 0010).
	ACTIONS = 15,
	## [P] Whether the game asks for CASTER_CUBES.
	CASTERS = 16,
	WELCOME = 101,
	BLOCK_SHAPES = 102,
	BLOCK_CELLS = 103,
	OWNER = 104,
	STRINGS = 105,
	WORLD = 106,
	ENTITIES = 107,
	ANSWER = 108,
	PLACEMENT = 109,
	## [P] Minecraft's results of the game's ACTIONS.
	ACTION_RESULTS = 110,
	## [P] Minecraft's cubes round the camera that the game's lights' shadows meet.
	CASTER_CUBES = 111,
}

## ENTITIES' groups, by their bit in an entry's mask. An entry's groups follow its mask in bit order, and GONE comes alone.
enum EntityGroup {
	SPAWN = 1,
	GONE = 2,
	MOVE = 4,
	STATE = 8,
	LINKS = 16,
	NAME = 32,
	LIVING = 64,
	EQUIPMENT = 128,
	ATTRIBUTES = 256,
	PLAYER = 512,
	INVENTORY = 1024,
	STACK = 2048,
	EFFECTS = 4096,
	TARGET = 8192,
}

## WORLD's flags.
enum WorldFlag {
	## The server has GDinMC and sends its values: effects, every attribute and targets.
	SERVER_VALUES = 2,
	## [P] The server lets the game make typed changes: the time, the weather and more.
	WRITES = 4,
	## [P] The server lets the game run commands.
	COMMANDS = 8,
	## [P] The server lets the game use object paths on the server, each step a member on the server's list.
	SERVER_PATHS = 16,
	## [P] The game may read values of its own Minecraft through object paths.
	CLIENT_PATHS = 32,
	## [P] The game may also change values of its own Minecraft through object paths.
	CLIENT_PATH_WRITES = 64,
}

## [P] ACTIONS' ops.
enum ActionOp {
	## The day time on every level: an s64 of days times 24000 plus the time of day.
	SET_TIME = 1,
	## The weather: a u8 index in WEATHERS, then an s32 of ticks, -1 for Minecraft's default.
	SET_WEATHER = 2,
	## A block in the Owner's level: an s32 each of x, y and z, then the block's text as /setblock takes it.
	SET_BLOCK = 3,
	## The entity ops start with the entity's s32 network id. TELEPORT: then a double each of x, y and z in Minecraft's
	## coordinates.
	TELEPORT = 10,
	## Then a float of yaw and one of pitch, in degrees.
	LOOK = 11,
	## Then a double each of x, y and z, in blocks a tick along Minecraft's axes.
	VELOCITY = 12,
	## Then a u8, 1 for a name and 0 for none, then the name's text.
	CUSTOM_NAME = 13,
	## Then a u8 of EntitySwitch, then a u8, 1 for on.
	FLAG = 14,
	## Then a u8 of EntityTicks, then an s32 of ticks.
	TICKS = 15,
	## Then the s32 network id of the vehicle, or -1 to get off.
	VEHICLE = 16,
	## Then the s32 network id of the lead's holder, or -1 to drop the lead.
	LEASH = 17,
	## Then SNBT text merged into the entity's saved data, as /data merge entity does.
	MERGE_DATA = 18,
	## The living entity ops, after the entity's id. HEALTH, ABSORPTION, DAMAGE: then a float.
	HEALTH = 20,
	ABSORPTION = 21,
	DAMAGE = 22,
	## Then a double of the base value, then the attribute's id.
	ATTRIBUTE_BASE = 23,
	## Then an s32 of ticks, -1 for endless, a u8 of the level less 1, then the effect's id.
	ADD_EFFECT = 24,
	## Then the effect's id.
	REMOVE_EFFECT = 25,
	## Then the s32 network id of the target, or -1 for none.
	TARGET = 26,
	## Then a u8 of EquipmentSlot, an s32 count, then the item's text as /give takes it.
	EQUIPMENT = 27,
	## Then a u8, 1 for a baby.
	BABY = 28,
	## Then an s32 of arrows.
	ARROWS = 29,
	## The player ops, after the player's id. GAME_MODE: then a u8 index in GAME_MODES.
	GAME_MODE = 30,
	## Then a u8 of PlayerValue's HUNGER or SATURATION, then a float.
	FOOD = 31,
	## Then a u8 of PlayerValue's XP_LEVEL or XP_PROGRESS, then a float.
	XP = 32,
	## Then a u8 of the hotbar slot.
	SELECTED_SLOT = 33,
	## Then a u8 of the inventory slot, an s32 count, then the item's text.
	INVENTORY_SLOT = 34,
	## An item entity's: then an s32 count, then the item's text.
	ITEM = 35,
	## A command's text, as a player types it. An ok result's detail is a u8 of 1 when it succeeded, an s32 of its result,
	## then its output.
	COMMAND = 40,
	## An object path's value: a u8 of the side, 0 the client and 1 the server, then the path. An ok result's detail is
	## the value's tree.
	PATH_GET = 50,
	## A field set through an object path: a u8 of the side, then the path, "=" and the value.
	PATH_SET = 51,
}

## EQUIPMENT's slots, in Minecraft's order.
enum EquipmentSlot {
	MAINHAND = 0,
	OFFHAND = 1,
	FEET = 2,
	LEGS = 3,
	CHEST = 4,
	HEAD = 5,
	BODY = 6,
}

## FOOD's and XP's values.
enum PlayerValue {
	HUNGER = 0,
	SATURATION = 1,
	XP_LEVEL = 0,
	XP_PROGRESS = 1,
}

## GAME_MODE's modes by Minecraft's id.
const GAME_MODES: Array[StringName] = [&"survival", &"creative", &"adventure", &"spectator"]

## FLAG's switches.
enum EntitySwitch {
	GLOWING = 0,
	INVISIBLE = 1,
}

## TICKS' counts.
enum EntityTicks {
	FIRE = 0,
	FROZEN = 1,
	AIR = 2,
}

## SET_WEATHER's kinds, by their index.
const WEATHERS: Array[StringName] = [&"clear", &"rain", &"thunder"]

## SPAWN's kinds: the nearest of the handle classes that the entity's class matches.
enum EntityKind {
	ENTITY = 0,
	LIVING = 1,
	PLAYER = 2,
	ITEM = 3,
}

## STATE's flags.
enum EntityFlag {
	ON_GROUND = 1,
	SPRINTING = 2,
	INVISIBLE = 4,
	GLOWING = 8,
	BURNING = 16,
	FREEZING = 32,
	IN_WATER = 64,
	IN_LAVA = 128,
	BABY = 256,
	OWNER = 512,
	NEAR = 1024,
	DEAD = 2048,
}

## PLAYER's known: whether hunger, saturation and XP are known, and whether the selected slot is.
enum PlayerKnown {
	STATS = 1,
	SLOT = 2,
}

## What a QUERY asks about a point in the game's space, or an entity's saved data, and what its ANSWER gives.
enum QueryKind {
	BLOCK = 1,
	BIOME = 2,
	LIGHT = 3,
	SAVED_DATA = 4,
}

## A value tree's tags, as the mod's ValueTree writes them. Each value is its tag and then: INT an i64, FLOAT an f64,
## TEXT a u16 byte count and UTF-8, ARRAY a u32 count and that many values, DICTIONARY a u32 count and that many of a
## text key and a value, BYTES, INTS and LONGS a u32 count and that many bytes, i32 or i64, NULL nothing and BOOL a u8,
## 1 for true.
enum ValueTag {
	INT = 1,
	FLOAT = 2,
	TEXT = 3,
	ARRAY = 4,
	DICTIONARY = 5,
	BYTES = 6,
	INTS = 7,
	LONGS = 8,
	NULL = 9,
	BOOL = 10,
}

## BODY's shape types. Each carries Godot's own values: a box's size, a sphere's radius, a capsule's and a
## cylinder's radius then height, a hull's points, triangles as 3 points each, and a plane's normal then distance.
enum ShapeType {
	BOX = 1,
	SPHERE = 2,
	CAPSULE = 3,
	CYLINDER = 4,
	HULL = 5,
	TRIANGLES = 6,
	PLANE = 7,
}

## 1 to 3 stay reserved: they freed the meshes, textures and materials Minecraft drew with.
enum FreeKind {
	OBJECT = 4,
}


## [param window] is the game window's native handle, which the mod keeps behind Minecraft's, and [param process] the game's
## process id. [param game] is the id the game's WELCOME gave it.
static func encode_view_hello(token: String, game: int, window: int, process: int) -> PackedByteArray:
	var bytes := token.to_utf8_buffer()
	var message := StreamPeerBuffer.new()
	message.put_u32(1 + 2 + bytes.size() + 4 + 8 + 4)
	message.put_u8(MessageType.VIEW_HELLO)
	message.put_u16(bytes.size())
	message.put_data(bytes)
	message.put_u32(game)
	message.put_u64(window)
	message.put_u32(process)
	return message.data_array


static func encode_hello(token: String) -> PackedByteArray:
	var bytes := token.to_utf8_buffer()
	var message := StreamPeerBuffer.new()
	message.put_u32(1 + 4 + 2 + bytes.size())
	message.put_u8(MessageType.HELLO)
	message.put_u32(GAME_PROTOCOL_VERSION)
	message.put_u16(bytes.size())
	message.put_data(bytes)
	return message.data_array


## CASTERS: whether the game wants Minecraft's cubes that cast shadows, as while its world holds a visible light with shadows.
static func encode_casters(asking: bool) -> PackedByteArray:
	var message := _begin(MessageType.CASTERS)
	message.put_u8(1 if asking else 0)
	return _end(message)


static func encode_free(kind: FreeKind, id: int) -> PackedByteArray:
	var message := _begin(MessageType.FREE)
	message.put_u8(kind)
	message.put_u32(id)
	return _end(message)


## A collision object's shapes. [param shapes] holds one [code][ShapeType, Transform3D, PackedFloat32Array][/code] per
## shape: its type, its place in the body and its values.
static func encode_body(id: int, mask: int, flags: int, shapes: Array[Array]) -> PackedByteArray:
	var message := _begin(MessageType.BODY)
	message.put_u32(id)
	message.put_u32(mask)
	message.put_u8(flags)
	message.put_u32(shapes.size())
	for shape in shapes:
		var place: Transform3D = shape[1]
		var values: PackedFloat32Array = shape[2]
		message.put_u8(shape[0])
		for axis: Vector3 in [place.basis.x, place.basis.y, place.basis.z, place.origin]:
			message.put_float(axis.x)
			message.put_float(axis.y)
			message.put_float(axis.z)
		message.put_u32(values.size())
		message.put_data(values.to_byte_array())
	return _end(message)


## A TRANSFORMS message for [param count] entries, header written, for [method write_transform] to fill. The link sends a
## whole array, so it is exactly the message's size. Taken from [param pool], so a warm pool allocates nothing: a
## PackedByteArray grows its buffer to the larger of the new size and 1.5 times the old buffer, and moves to a smaller one
## only below a quarter of it (both measured in Godot 4.8). One array per power-of-two band of counts keeps every resize
## inside those bounds, where one array for every count would move whenever the count dropped to a quarter.
static func transforms_buffer(pool: Array[PackedByteArray], count: int) -> PackedByteArray:
	var band := 0
	while count >> (band + 1) > 0:
		band += 1
	while pool.size() <= band:
		pool.append(PackedByteArray())
	var bytes := pool[band]
	bytes.resize(HEADER_BYTES + 4 + count * TRANSFORM_ENTRY_BYTES)
	bytes.encode_u32(0, bytes.size() - 4)
	bytes[4] = MessageType.TRANSFORMS
	bytes.encode_u32(HEADER_BYTES, count)
	return bytes


## Entry [param index] of a [method transforms_buffer] message: [param transform]'s columns, then its origin.
static func write_transform(bytes: PackedByteArray, index: int, id: int, transform: Transform3D) -> void:
	var at := HEADER_BYTES + 4 + index * TRANSFORM_ENTRY_BYTES
	bytes.encode_u32(at, id)
	bytes.encode_float(at + 4, transform.basis.x.x)
	bytes.encode_float(at + 8, transform.basis.x.y)
	bytes.encode_float(at + 12, transform.basis.x.z)
	bytes.encode_float(at + 16, transform.basis.y.x)
	bytes.encode_float(at + 20, transform.basis.y.y)
	bytes.encode_float(at + 24, transform.basis.y.z)
	bytes.encode_float(at + 28, transform.basis.z.x)
	bytes.encode_float(at + 32, transform.basis.z.y)
	bytes.encode_float(at + 36, transform.basis.z.z)
	bytes.encode_float(at + 40, transform.origin.x)
	bytes.encode_float(at + 44, transform.origin.y)
	bytes.encode_float(at + 48, transform.origin.z)


## Region [param index] of a BLOCK_REGIONS message in [param bytes], which grows to hold it. [param region] holds whole cells.
## [param key], a u32, is the same for the same body or piece of a path each time, so Minecraft reads only what its box adds.
static func write_block_region(bytes: PackedByteArray, index: int, region: AABB, key: int) -> void:
	var at := HEADER_BYTES + 4 + index * REGION_BYTES
	if bytes.size() < at + REGION_BYTES:
		bytes.resize(at + REGION_BYTES)
	bytes.encode_s32(at, int(region.position.x))
	bytes.encode_s32(at + 4, int(region.position.y))
	bytes.encode_s32(at + 8, int(region.position.z))
	bytes.encode_s32(at + 12, int(region.end.x))
	bytes.encode_s32(at + 16, int(region.end.y))
	bytes.encode_s32(at + 20, int(region.end.z))
	bytes.encode_u32(at + 24, key)


## Makes [param bytes] a whole BLOCK_REGIONS message of its first [param count] regions.
static func finish_block_regions(bytes: PackedByteArray, count: int) -> void:
	bytes.resize(HEADER_BYTES + 4 + count * REGION_BYTES)
	bytes.encode_u32(0, bytes.size() - 4)
	bytes[4] = MessageType.BLOCK_REGIONS
	bytes.encode_u32(HEADER_BYTES, count)


## Writes a whole QUERY message into [param bytes] in place: request [param request] asks [param kind] about
## [param point] in the game's space. Allocates nothing once [param bytes] has had this size.
static func write_query(bytes: PackedByteArray, request: int, kind: QueryKind, point: Vector3) -> void:
	bytes.resize(QUERY_MESSAGE_BYTES)
	bytes.encode_u32(0, QUERY_MESSAGE_BYTES - 4)
	bytes[4] = MessageType.QUERY
	bytes.encode_u32(5, request)
	bytes[9] = kind
	bytes.encode_float(10, point.x)
	bytes.encode_float(14, point.y)
	bytes.encode_float(18, point.z)


## Writes a whole QUERY message into [param bytes] in place: request [param request] asks for the saved data of the
## entity with network id [param id]. Allocates nothing once [param bytes] has had this size.
static func write_saved_data_query(bytes: PackedByteArray, request: int, id: int) -> void:
	bytes.resize(SAVED_DATA_QUERY_MESSAGE_BYTES)
	bytes.encode_u32(0, SAVED_DATA_QUERY_MESSAGE_BYTES - 4)
	bytes[4] = MessageType.QUERY
	bytes.encode_u32(5, request)
	bytes[9] = QueryKind.SAVED_DATA
	bytes.encode_s32(10, id)


## A new ACTIONS message, for [method put_action] to add to and [method end_actions] to finish.
static func begin_actions() -> StreamPeerBuffer:
	var message := _begin(MessageType.ACTIONS)
	message.put_u16(0)
	return message


## Adds an action to [param message]: request [param request] asks for [param op] with [param payload].
static func put_action(message: StreamPeerBuffer, request: int, op: ActionOp, payload: PackedByteArray) -> void:
	message.put_u32(request)
	message.put_u8(op)
	message.put_u16(payload.size())
	message.put_data(payload)


## The whole ACTIONS message of the [param count] actions in [param message].
static func end_actions(message: StreamPeerBuffer, count: int) -> PackedByteArray:
	message.seek(HEADER_BYTES)
	message.put_u16(count)
	return _end(message)


## SET_TIME's payload: [param day_time] is days times 24000 plus the time of day.
static func time_action(day_time: int) -> PackedByteArray:
	var payload := PackedByteArray()
	payload.resize(8)
	payload.encode_s64(0, day_time)
	return payload


## SET_WEATHER's payload: [param kind] is one of WEATHERS, and any other gives an index Minecraft refuses as invalid.
static func weather_action(kind: StringName, ticks: int) -> PackedByteArray:
	var payload := PackedByteArray()
	payload.resize(5)
	var index := WEATHERS.find(kind)
	payload[0] = index if index >= 0 else 255
	# Kept inside an s32, and any count below -1 stays below it, for Minecraft to refuse.
	payload.encode_s32(1, clampi(ticks, -2, 0x7FFFFFFF))
	return payload


## SET_BLOCK's payload: the block at [param cell] in Minecraft's coordinates becomes [param text], such as
## [code]minecraft:oak_stairs[facing=east][/code].
static func block_action(cell: Vector3i, text: String) -> PackedByteArray:
	var payload := PackedByteArray()
	payload.resize(12)
	payload.encode_s32(0, cell.x)
	payload.encode_s32(4, cell.y)
	payload.encode_s32(8, cell.z)
	payload.append_array(text.to_utf8_buffer())
	return payload


## TELEPORT's or VELOCITY's payload for entity [param id]: three doubles.
static func vector_action(id: int, vector: Vector3) -> PackedByteArray:
	var payload := _entity_payload(id, 24)
	payload.encode_double(4, vector.x)
	payload.encode_double(12, vector.y)
	payload.encode_double(20, vector.z)
	return payload


## LOOK's payload for entity [param id].
static func look_action(id: int, yaw: float, pitch: float) -> PackedByteArray:
	var payload := _entity_payload(id, 8)
	payload.encode_float(4, yaw)
	payload.encode_float(8, pitch)
	return payload


## CUSTOM_NAME's payload for entity [param id]: [param custom_name] is a String, or null for none.
static func name_action(id: int, custom_name: Variant) -> PackedByteArray:
	var payload := _entity_payload(id, 1)
	payload[4] = 0 if custom_name == null else 1
	if custom_name != null:
		payload.append_array(str(custom_name).to_utf8_buffer())
	return payload


## FLAG's payload for entity [param id].
static func switch_action(id: int, which: EntitySwitch, on: bool) -> PackedByteArray:
	var payload := _entity_payload(id, 2)
	payload[4] = which
	payload[5] = 1 if on else 0
	return payload


## TICKS' payload for entity [param id], kept inside an s32. Minecraft refuses a count below 0.
static func ticks_action(id: int, which: EntityTicks, ticks: int) -> PackedByteArray:
	var payload := _entity_payload(id, 5)
	payload[4] = which
	payload.encode_s32(5, clampi(ticks, -1, 0x7FFFFFFF))
	return payload


## The payload of an s32 after entity [param id], for VEHICLE, LEASH, TARGET and ARROWS. For an entity, [param value] is
## its network id, or -1 for none.
static func int_action(id: int, value: int) -> PackedByteArray:
	var payload := _entity_payload(id, 4)
	payload.encode_s32(4, clampi(value, -0x80000000, 0x7FFFFFFF))
	return payload


## The payload of a float after entity [param id], for HEALTH, ABSORPTION and DAMAGE.
static func float_action(id: int, value: float) -> PackedByteArray:
	var payload := _entity_payload(id, 4)
	payload.encode_float(4, value)
	return payload


## The payload of a u8 after entity [param id], for BABY, GAME_MODE and SELECTED_SLOT. Past a u8 it sends 255, which
## Minecraft refuses.
static func byte_action(id: int, value: int) -> PackedByteArray:
	var payload := _entity_payload(id, 1)
	payload[4] = value if value >= 0 and value <= 255 else 255
	return payload


## The payload of [param text] after entity [param id], for MERGE_DATA and REMOVE_EFFECT.
static func text_action(id: int, text: String) -> PackedByteArray:
	var payload := _entity_payload(id, 0)
	payload.append_array(text.to_utf8_buffer())
	return payload


## ATTRIBUTE_BASE's payload for entity [param id].
static func attribute_action(id: int, value: float, attribute: String) -> PackedByteArray:
	var payload := _entity_payload(id, 8)
	payload.encode_double(4, value)
	payload.append_array(attribute.to_utf8_buffer())
	return payload


## ADD_EFFECT's payload for entity [param id]: [param level] is 1 for the effect with no number.
static func effect_action(id: int, ticks: int, level: int, effect: String) -> PackedByteArray:
	var payload := _entity_payload(id, 5)
	payload.encode_s32(4, clampi(ticks, -2, 0x7FFFFFFF))
	payload[8] = clampi(level - 1, 0, 255)
	payload.append_array(effect.to_utf8_buffer())
	return payload


## The payload of a u8 of which value, then a float, after player [param id], for FOOD and XP.
static func player_value_action(id: int, which: PlayerValue, value: float) -> PackedByteArray:
	var payload := _entity_payload(id, 5)
	payload[4] = which
	payload.encode_float(5, value)
	return payload


## EQUIPMENT's or INVENTORY_SLOT's payload for entity [param id]: [param count] of [param item] in [param slot]. Past a
## u8 the slot is 255, which Minecraft refuses.
static func slot_item_action(id: int, slot: int, count: int, item: String) -> PackedByteArray:
	var payload := _entity_payload(id, 5)
	payload[4] = slot if slot >= 0 and slot <= 255 else 255
	payload.encode_s32(5, clampi(count, -1, 0x7FFFFFFF))
	payload.append_array(item.to_utf8_buffer())
	return payload


## ITEM's payload for item entity [param id].
static func item_action(id: int, count: int, item: String) -> PackedByteArray:
	var payload := _entity_payload(id, 4)
	payload.encode_s32(4, clampi(count, -1, 0x7FFFFFFF))
	payload.append_array(item.to_utf8_buffer())
	return payload


static func _entity_payload(id: int, after: int) -> PackedByteArray:
	var payload := PackedByteArray()
	payload.resize(4 + after)
	payload.encode_s32(0, id)
	return payload


## A message from the mod as a Dictionary with a [code]&"type"[/code] key, or an empty Dictionary when
## it is malformed or of a type this game does not read. WELCOME has [code]&"game"[/code], the id the game's view
## link gives. BLOCK_SHAPES has [code]&"shapes"[/code], its box
## lists by shape id; BLOCK_CELLS has [code]&"cells"[/code], 4 ints per cell; OWNER has [code]&"present"[/code],
## [code]&"box"[/code] and [code]&"lead"[/code], where its body goes. STRINGS has [code]&"first"[/code], the index of
## the first of its [code]&"texts"[/code]. WORLD has the world's values, the dimension as a string index,
## [code]&"volume"[/code], Minecraft's master volume, and [code]&"brightness"[/code], its light at the camera, both from 0
## to 1. PLACEMENT has
## [code]&"corner"[/code], the block corner the cells count from in Minecraft's coordinates, [code]&"cell_origin"[/code],
## where that corner sits in the game's space, and [code]&"turns"[/code], the Owner's facing. ENTITIES has
## [code]&"bytes"[/code], the whole message, checked here and read in place by the Minecraft world. ANSWER has
## [code]&"request"[/code], [code]&"kind"[/code] and [code]&"found"[/code], and when found a block's [code]&"id"[/code]
## and [code]&"state"[/code], key and value indices in turn, a biome's [code]&"id"[/code], [code]&"block"[/code]
## and [code]&"sky"[/code] light, or saved data's [code]&"value"[/code], its value tree read into Godot's types.
## ACTION_RESULTS has [code]&"requests"[/code], [code]&"codes"[/code] and [code]&"details"[/code], one of each per
## result, each detail as its bytes. CASTER_CUBES has [code]&"count"[/code] and [code]&"transforms"[/code], 12 floats
## a cube, as a MultiMesh's buffer takes them.
static func decode(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES or message.decode_u32(0) + 4 != message.size():
		return {}
	var type := message[4]
	match type:
		MessageType.WELCOME:
			if message.size() != HEADER_BYTES + 4:
				return {}
			return {&"type": type, &"game": message.decode_u32(HEADER_BYTES)}
		MessageType.BLOCK_SHAPES:
			return _decode_block_shapes(message)
		MessageType.BLOCK_CELLS:
			if message.size() < HEADER_BYTES + 4 or message.size() != HEADER_BYTES + 4 + message.decode_u32(HEADER_BYTES) * CELL_BYTES:
				return {}
			return {&"type": type, &"cells": message.slice(HEADER_BYTES + 4).to_int32_array()}
		MessageType.CASTER_CUBES:
			if message.size() < HEADER_BYTES + 4 \
					or message.size() != HEADER_BYTES + 4 + message.decode_u32(HEADER_BYTES) * CASTER_CUBE_BYTES:
				return {}
			return {&"type": type, &"count": message.decode_u32(HEADER_BYTES),
					&"transforms": message.slice(HEADER_BYTES + 4).to_float32_array()}
		MessageType.OWNER:
			if message.size() != OWNER_MESSAGE_BYTES:
				return {}
			var low := Vector3(message.decode_float(6), message.decode_float(10), message.decode_float(14))
			var high := Vector3(message.decode_float(18), message.decode_float(22), message.decode_float(26))
			var lead := Vector3(message.decode_float(30), message.decode_float(34), message.decode_float(38))
			return {&"type": type, &"present": message[5] != 0, &"box": AABB(low, high - low), &"lead": lead}
		MessageType.STRINGS:
			return _decode_strings(message)
		MessageType.WORLD:
			if message.size() != WORLD_MESSAGE_BYTES:
				return {}
			return {
				&"type": type,
				&"tick": message.decode_u32(5),
				&"flags": message[9],
				&"time_of_day": message.decode_s32(10),
				&"day": message.decode_s32(14),
				&"rain": message.decode_float(18),
				&"thunder": message.decode_float(22),
				&"dimension": message.decode_u32(26),
				&"volume": message.decode_float(30),
				&"brightness": message.decode_float(34),
			}
		MessageType.PLACEMENT:
			if message.size() != PLACEMENT_MESSAGE_BYTES:
				return {}
			return {
				&"type": type,
				&"corner": Vector3i(message.decode_s32(5), message.decode_s32(9), message.decode_s32(13)),
				&"cell_origin": Vector3(message.decode_float(17), message.decode_float(21), message.decode_float(25)),
				&"turns": message[29],
			}
		MessageType.ENTITIES:
			return _decode_entities(message)
		MessageType.ANSWER:
			return _decode_answer(message)
		MessageType.ACTION_RESULTS:
			return _decode_action_results(message)
	return {}


## The payload of a path op on [param side] with [param text], a path, or for PATH_SET a path, "=" and a value.
static func path_action(side: int, text: String) -> PackedByteArray:
	var payload := PackedByteArray([side])
	payload.append_array(text.to_utf8_buffer())
	return payload


## A PATH_GET's ok result from its [param detail]: the value, which may be null, or null when the detail breaks the
## value tree's format.
static func path_value(detail: PackedByteArray) -> Variant:
	var reader := StreamPeerBuffer.new()
	reader.data_array = detail
	var value: Variant = _tree(reader, 1)
	return null if is_same(value, _broken_tree) or reader.get_available_bytes() != 0 else value


## A command's ok result from its [param detail]: [code]{success, result, output}[/code], or null when the detail is too
## short to hold one.
static func command_result(detail: PackedByteArray) -> Variant:
	if detail.size() < COMMAND_RESULT_BYTES:
		return null
	return {&"success": detail[0] != 0, &"result": detail.decode_s32(1),
			&"output": detail.slice(COMMAND_RESULT_BYTES).get_string_from_utf8()}


static func _decode_action_results(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES + 2:
		return {}
	var requests := PackedInt64Array()
	var codes := PackedByteArray()
	var details: Array[PackedByteArray] = []
	var at := HEADER_BYTES + 2
	for i in message.decode_u16(HEADER_BYTES):
		# The detail's length is read only once the message is known to hold it.
		if message.size() - at < RESULT_HEADER_BYTES \
				or message.decode_u32(at + 5) > message.size() - at - RESULT_HEADER_BYTES:
			return {}
		var end := at + RESULT_HEADER_BYTES + message.decode_u32(at + 5)
		requests.append(message.decode_u32(at))
		codes.append(message[at + 4])
		details.append(message.slice(at + RESULT_HEADER_BYTES, end))
		at = end
	if at != message.size():
		return {}
	return {&"type": MessageType.ACTION_RESULTS, &"requests": requests, &"codes": codes, &"details": details}


static func _decode_block_shapes(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES + 4:
		return {}
	var shapes: Dictionary[int, PackedFloat32Array] = {}
	var at := HEADER_BYTES + 4
	for _i in message.decode_u32(HEADER_BYTES):
		# Each shape is checked before it is read, so a count larger than the message stops at its end.
		if at + 6 > message.size():
			return {}
		var end := at + 6 + message.decode_u16(at + 4) * BOX_BYTES
		if end > message.size():
			return {}
		shapes[message.decode_u32(at)] = message.slice(at + 6, end).to_float32_array()
		at = end
	if at != message.size():
		return {}
	return {&"type": MessageType.BLOCK_SHAPES, &"shapes": shapes}


static func _decode_strings(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES + 8:
		return {}
	var texts := PackedStringArray()
	var at := HEADER_BYTES + 8
	for _i in message.decode_u32(HEADER_BYTES + 4):
		# Each text is checked before it is read, so a count larger than the message stops at its end.
		if at + 2 > message.size():
			return {}
		var end := at + 2 + message.decode_u16(at)
		if end > message.size():
			return {}
		texts.append(message.slice(at + 2, end).get_string_from_utf8())
		at = end
	if at != message.size():
		return {}
	return {&"type": MessageType.STRINGS, &"first": message.decode_u32(HEADER_BYTES), &"texts": texts}


## Checks every entry's length, so the Minecraft world reads the message in place, with no Dictionary per entity.
static func _decode_entities(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES + 4:
		return {}
	var known_groups := EntityGroup.SPAWN | EntityGroup.GONE | EntityGroup.MOVE | EntityGroup.STATE | EntityGroup.LINKS \
			| EntityGroup.NAME | EntityGroup.LIVING | EntityGroup.EQUIPMENT | EntityGroup.ATTRIBUTES | EntityGroup.PLAYER \
			| EntityGroup.INVENTORY | EntityGroup.STACK | EntityGroup.EFFECTS | EntityGroup.TARGET
	var at := HEADER_BYTES + 4
	for _i in message.decode_u32(HEADER_BYTES):
		# Each entry is checked before it is read, so a count larger than the message stops at its end.
		if at + 8 > message.size():
			return {}
		var mask := message.decode_u32(at + 4)
		# Most entries of a tick only move, so they skip the walk through the groups.
		if mask == EntityGroup.MOVE:
			at += 8 + MOVE_BYTES
			continue
		if mask & ~known_groups or (mask & EntityGroup.GONE and mask != EntityGroup.GONE):
			return {}
		at = _entry_end(message, at + 8, mask)
		if at < 0:
			return {}
	if at != message.size():
		return {}
	return {&"type": MessageType.ENTITIES, &"bytes": message}


## Where the groups in [param mask] that start at [param at] end, or -1 when they run past the message.
static func _entry_end(message: PackedByteArray, at: int, mask: int) -> int:
	if mask & EntityGroup.SPAWN:
		at += SPAWN_BYTES
	if mask & EntityGroup.MOVE:
		at += MOVE_BYTES
	if mask & EntityGroup.STATE:
		at += STATE_BYTES
	if mask & EntityGroup.LINKS:
		if at + 9 > message.size():
			return -1
		at += 9 + message[at + 8] * 4
	if mask & EntityGroup.NAME:
		at = _text_end(message, at)
		if at < 0:
			return -1
		at = _text_end(message, at + 1)
		if at < 0:
			return -1
	if mask & EntityGroup.LIVING:
		at += LIVING_BYTES
	# One check for both, so an entry without items walks no further than before.
	if mask & (EntityGroup.EQUIPMENT | EntityGroup.ATTRIBUTES):
		if mask & EntityGroup.EQUIPMENT:
			if at >= message.size() or message[at] >> EQUIPMENT_SLOTS:
				return -1
			var slots := message[at]
			at += 1
			for slot in EQUIPMENT_SLOTS:
				if slots & 1 << slot:
					at = _item_end(message, at)
					if at < 0:
						return -1
		if mask & EntityGroup.ATTRIBUTES:
			if at + 2 > message.size():
				return -1
			at += 2 + message.decode_u16(at) * ATTRIBUTE_BYTES
	if mask & EntityGroup.PLAYER:
		at = _text_end(message, at)
		if at < 0:
			return -1
		at += PLAYER_BYTES
	if mask & (EntityGroup.INVENTORY | EntityGroup.STACK):
		if mask & EntityGroup.INVENTORY:
			if at >= message.size():
				return -1
			var count := message[at]
			at += 1
			for _i in count:
				# The slot's number, which the world uses as an index.
				if at >= message.size() or message[at] >= INVENTORY_SLOTS:
					return -1
				at = _item_end(message, at + 1)
				if at < 0:
					return -1
		if mask & EntityGroup.STACK:
			at = _item_end(message, at)
			if at < 0:
				return -1
	if mask & EntityGroup.EFFECTS:
		if at + 2 > message.size():
			return -1
		at += 2 + message.decode_u16(at) * EFFECT_BYTES
	if mask & EntityGroup.TARGET:
		at += TARGET_BYTES
	return at if at <= message.size() else -1


## Where the item at [param at] ends, an empty slot's one byte or a whole item, or -1 when it runs past the message.
static func _item_end(message: PackedByteArray, at: int) -> int:
	if at >= message.size():
		return -1
	if message[at] == 0:
		return at + 1
	# Its present byte, id and count, then its name.
	at = _text_end(message, at + 9)
	# Its damage, max damage and enchantment count.
	if at < 0 or at + 9 > message.size():
		return -1
	at += 9 + message[at + 8] * ENCHANTMENT_BYTES
	if at >= message.size():
		return -1
	at += 1 + message[at] * MODIFIER_BYTES
	return at if at <= message.size() else -1


## Where the text at [param at] ends, or -1 when it runs past the message.
static func _text_end(message: PackedByteArray, at: int) -> int:
	if at + 2 > message.size():
		return -1
	var end := at + 2 + message.decode_u16(at)
	return end if end <= message.size() else -1


static func _decode_answer(message: PackedByteArray) -> Dictionary:
	const AT := HEADER_BYTES + 6
	if message.size() < AT or message[9] < QueryKind.BLOCK or message[9] > QueryKind.SAVED_DATA:
		return {}
	var answer := {&"type": MessageType.ANSWER, &"request": message.decode_u32(5), &"kind": message[9], &"found": message[10] != 0}
	if not answer[&"found"]:
		return answer if message.size() == AT else {}
	match message[9]:
		QueryKind.BLOCK:
			# The state's count is read only once the message is known to hold it.
			if message.size() < AT + 5 or message.size() != AT + 5 + message[AT + 4] * 8:
				return {}
			answer[&"id"] = message.decode_u32(AT)
			answer[&"state"] = message.slice(AT + 5).to_int32_array()
		QueryKind.BIOME:
			if message.size() != AT + 4:
				return {}
			answer[&"id"] = message.decode_u32(AT)
		QueryKind.SAVED_DATA:
			var reader := StreamPeerBuffer.new()
			reader.data_array = message
			reader.seek(AT)
			var tree: Variant = _tree(reader, 1)
			if tree is not Dictionary or reader.get_available_bytes() != 0:
				return {}
			answer[&"value"] = tree
		_:
			if message.size() != AT + 2:
				return {}
			answer[&"block"] = message[AT]
			answer[&"sky"] = message[AT + 1]
	return answer


## What _tree gives for a value that breaks the format, since null is a value of its own.
static var _broken_tree := RefCounted.new()


## The value tree's value at [param reader]'s position, an array or dictionary there [param depth] levels deep, or
## _broken_tree when it breaks the format or is deeper than MAX_TREE_DEPTH. Each count is checked against the bytes
## left before anything is read, so a count larger than the message allocates nothing.
static func _tree(reader: StreamPeerBuffer, depth: int) -> Variant:
	if reader.get_available_bytes() < 1:
		return _broken_tree
	var tag := reader.get_u8()
	match tag:
		ValueTag.INT, ValueTag.FLOAT:
			if reader.get_available_bytes() < 8:
				return _broken_tree
			return reader.get_64() if tag == ValueTag.INT else reader.get_double()
		ValueTag.TEXT:
			var text: Variant = _tree_text(reader)
			return _broken_tree if text == null else text
		ValueTag.NULL:
			return null
		ValueTag.BOOL:
			return reader.get_u8() != 0 if reader.get_available_bytes() >= 1 else _broken_tree
	if reader.get_available_bytes() < 4:
		return _broken_tree
	var count := reader.get_u32()
	match tag:
		ValueTag.ARRAY:
			# Each value takes at least its tag.
			if depth > MAX_TREE_DEPTH or count > reader.get_available_bytes():
				return _broken_tree
			var array := []
			for _i in count:
				var value: Variant = _tree(reader, depth + 1)
				if is_same(value, _broken_tree):
					return _broken_tree
				array.append(value)
			return array
		ValueTag.DICTIONARY:
			# Each entry takes at least its key's count and its value's tag.
			if depth > MAX_TREE_DEPTH or count * 3 > reader.get_available_bytes():
				return _broken_tree
			var dictionary := {}
			for _i in count:
				var key: Variant = _tree_text(reader)
				var value: Variant = _tree(reader, depth + 1) if key != null else _broken_tree
				if is_same(value, _broken_tree):
					return _broken_tree
				dictionary[key] = value
			return dictionary
		ValueTag.BYTES, ValueTag.INTS, ValueTag.LONGS:
			var size := 1 if tag == ValueTag.BYTES else 4 if tag == ValueTag.INTS else 8
			if count * size > reader.get_available_bytes():
				return _broken_tree
			var bytes: PackedByteArray = reader.get_data(count * size)[1]
			if tag == ValueTag.INTS:
				return bytes.to_int32_array()
			return bytes.to_int64_array() if tag == ValueTag.LONGS else bytes
	return _broken_tree


## The text at [param reader]'s position, or null when it runs past the message.
static func _tree_text(reader: StreamPeerBuffer) -> Variant:
	if reader.get_available_bytes() < 2:
		return null
	var count := reader.get_u16()
	if count > reader.get_available_bytes():
		return null
	return reader.get_utf8_string(count)


static func _begin(type: MessageType) -> StreamPeerBuffer:
	var message := StreamPeerBuffer.new()
	message.put_u32(0)
	message.put_u8(type)
	return message


## Writes the length once the payload is in, so the payload is never copied into a second array.
static func _end(message: StreamPeerBuffer) -> PackedByteArray:
	message.seek(0)
	message.put_u32(message.get_size() - 4)
	return message.data_array
