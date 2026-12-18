extends RefCounted

## The game link's wire format, shared with the mod's GameMessages.java. Framed as the Bridge's
## messages are: [u32 length][u8 type][payload], little-endian, strings as a u16 byte count and UTF-8.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GAME_PROTOCOL_VERSION := 6
const HEADER_BYTES := 5

## Every MATERIAL message has this size, so a material is checked for changes in a reused array.
const MATERIAL_MESSAGE_BYTES := HEADER_BYTES + 47
## Every SPRITE message has this size, so a sprite is checked for changes in a reused array.
const SPRITE_MESSAGE_BYTES := HEADER_BYTES + 42
const TRANSFORM_ENTRY_BYTES := 4 + 12 * 4
## A POINTS message's first point starts here, after its object id and its count. Each point is x, y, z as f32.
const POINTS_FIRST_BYTE := HEADER_BYTES + 8
## A region is min x, y, z then max x, y, z in whole cells, as i32.
const REGION_BYTES := 6 * 4
## A box of a block shape is min x, y, z then max x, y, z, as f32.
const BOX_BYTES := 6 * 4
## A cell is x, y, z then its shape id, as i32.
const CELL_BYTES := 4 * 4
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
const WORLD_MESSAGE_BYTES := HEADER_BYTES + 25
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

enum MessageType {
	HELLO = 1,
	MESH = 2,
	TEXTURE = 3,
	MATERIAL = 4,
	OBJECT = 5,
	SPRITE = 6,
	INSTANCES = 7,
	FREE = 8,
	TRANSFORMS = 9,
	BLOCK_REGIONS = 10,
	BODY = 11,
	POINTS = 12,
	QUERY = 13,
	## The first message of the game's second connection, its view link, which carries its pictures.
	VIEW_HELLO = 14,
	WELCOME = 101,
	BLOCK_SHAPES = 102,
	BLOCK_CELLS = 103,
	OWNER = 104,
	STRINGS = 105,
	WORLD = 106,
	ENTITIES = 107,
	ANSWER = 108,
	PLACEMENT = 109,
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
}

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
## text key and a value, and BYTES, INTS and LONGS a u32 count and that many bytes, i32 or i64.
enum ValueTag {
	INT = 1,
	FLOAT = 2,
	TEXT = 3,
	ARRAY = 4,
	DICTIONARY = 5,
	BYTES = 6,
	INTS = 7,
	LONGS = 8,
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

enum FreeKind {
	MESH = 1,
	TEXTURE = 2,
	MATERIAL = 3,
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


## [param surfaces] holds one array per surface in [method Mesh.surface_get_arrays]'s layout, with the vertex, normal, UV
## and index arrays filled and the colour array null when the surface has none; an empty array is a surface sent empty.
static func encode_mesh(id: int, surfaces: Array[Array]) -> PackedByteArray:
	var message := _begin(MessageType.MESH)
	message.put_u32(id)
	message.put_u32(surfaces.size())
	for surface in surfaces:
		if surface.is_empty():
			message.put_u32(0)
			message.put_u32(0)
			message.put_u8(0)
			continue
		var vertices: PackedVector3Array = surface[Mesh.ARRAY_VERTEX]
		var normals: PackedVector3Array = surface[Mesh.ARRAY_NORMAL]
		var uvs: PackedVector2Array = surface[Mesh.ARRAY_TEX_UV]
		var indices: PackedInt32Array = surface[Mesh.ARRAY_INDEX]
		var colors: Variant = surface[Mesh.ARRAY_COLOR]
		message.put_u32(vertices.size())
		message.put_u32(indices.size())
		message.put_u8(0 if colors == null else 1)
		message.put_data(vertices.to_byte_array())
		message.put_data(normals.to_byte_array())
		message.put_data(uvs.to_byte_array())
		if colors != null:
			for color: Color in colors:
				message.put_u8(color.r8)
				message.put_u8(color.g8)
				message.put_u8(color.b8)
				message.put_u8(color.a8)
		message.put_data(indices.to_byte_array())
	return _end(message)


## [param rgba] is [code]width * height * 4[/code] bytes, row 0 at the top.
static func encode_texture(id: int, width: int, height: int, rgba: PackedByteArray) -> PackedByteArray:
	var message := _begin(MessageType.TEXTURE)
	message.put_u32(id)
	message.put_u16(width)
	message.put_u16(height)
	message.put_data(rgba)
	return _end(message)


## Writes a whole MATERIAL message into [param bytes] in place, so polling a material allocates nothing.
static func write_material(bytes: PackedByteArray, id: int, albedo: Color, texture_id: int, transparency: int,
		alpha_threshold: float, cull: int, flags: int, uv_scale: Vector2, uv_offset: Vector2) -> void:
	bytes.resize(MATERIAL_MESSAGE_BYTES)
	bytes.encode_u32(0, MATERIAL_MESSAGE_BYTES - 4)
	bytes[4] = MessageType.MATERIAL
	bytes.encode_u32(5, id)
	bytes.encode_float(9, albedo.r)
	bytes.encode_float(13, albedo.g)
	bytes.encode_float(17, albedo.b)
	bytes.encode_float(21, albedo.a)
	bytes.encode_s32(25, texture_id)
	bytes[29] = transparency
	bytes.encode_float(30, alpha_threshold)
	bytes[34] = cull
	bytes[35] = flags
	bytes.encode_float(36, uv_scale.x)
	bytes.encode_float(40, uv_scale.y)
	bytes.encode_float(44, uv_offset.x)
	bytes.encode_float(48, uv_offset.y)


static func encode_object(id: int, mesh_id: int, visible: bool, material_ids: PackedInt32Array) -> PackedByteArray:
	var message := _begin(MessageType.OBJECT)
	message.put_u32(id)
	message.put_32(mesh_id)
	message.put_u8(1 if visible else 0)
	message.put_u16(material_ids.size())
	message.put_data(material_ids.to_byte_array())
	return _end(message)


## Writes a whole SPRITE message into [param bytes] in place, so a frame change allocates nothing. [param rect] is the quad on
## the plane of [param axis] in the sprite's own space; [param uv_scale] and [param uv_offset] put the frame on the quad.
## [param billboard] is the sprite's BaseMaterial3D.BillboardMode: disabled, enabled or Y-billboard.
static func write_sprite(bytes: PackedByteArray, id: int, texture_id: int, axis: Vector3.Axis, rect: Rect2, uv_scale: Vector2,
		uv_offset: Vector2, billboard: BaseMaterial3D.BillboardMode) -> void:
	bytes.resize(SPRITE_MESSAGE_BYTES)
	bytes.encode_u32(0, SPRITE_MESSAGE_BYTES - 4)
	bytes[4] = MessageType.SPRITE
	bytes.encode_u32(5, id)
	bytes.encode_s32(9, texture_id)
	bytes[13] = axis
	bytes.encode_float(14, rect.position.x)
	bytes.encode_float(18, rect.position.y)
	bytes.encode_float(22, rect.size.x)
	bytes.encode_float(26, rect.size.y)
	bytes.encode_float(30, uv_scale.x)
	bytes.encode_float(34, uv_scale.y)
	bytes.encode_float(38, uv_offset.x)
	bytes.encode_float(42, uv_offset.y)
	bytes[46] = billboard


## [param floats] is a MultiMesh buffer's floats for each instance: its transform a row at a time, then its colour and its custom
## data when [param flags] says (1 colours, 2 custom data).
static func encode_instances(id: int, floats: PackedFloat32Array, flags: int) -> PackedByteArray:
	var message := _begin(MessageType.INSTANCES)
	message.put_u32(id)
	message.put_u32(floats.size() / (12 + (4 if flags & 1 else 0) + (4 if flags & 2 else 0)))
	message.put_u8(flags)
	message.put_data(floats.to_byte_array())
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


## Makes [param bytes] a whole POINTS message for object [param id] with room for [param count] points, x, y, z each from
## [constant POINTS_FIRST_BYTE] on, in the game's space. Allocates nothing once [param bytes] has had this size.
static func begin_points(bytes: PackedByteArray, id: int, count: int) -> void:
	bytes.resize(POINTS_FIRST_BYTE + count * 12)
	bytes.encode_u32(0, bytes.size() - 4)
	bytes[4] = MessageType.POINTS
	bytes.encode_u32(HEADER_BYTES, id)
	bytes.encode_u32(HEADER_BYTES + 4, count)


## Region [param index] of a BLOCK_REGIONS message in [param bytes], which grows to hold it. [param region] holds whole cells.
static func write_block_region(bytes: PackedByteArray, index: int, region: AABB) -> void:
	var at := HEADER_BYTES + 4 + index * REGION_BYTES
	if bytes.size() < at + REGION_BYTES:
		bytes.resize(at + REGION_BYTES)
	bytes.encode_s32(at, int(region.position.x))
	bytes.encode_s32(at + 4, int(region.position.y))
	bytes.encode_s32(at + 8, int(region.position.z))
	bytes.encode_s32(at + 12, int(region.end.x))
	bytes.encode_s32(at + 16, int(region.end.y))
	bytes.encode_s32(at + 20, int(region.end.z))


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


## A message from the mod as a Dictionary with a [code]&"type"[/code] key, or an empty Dictionary when
## it is malformed or of a type this game does not read. WELCOME has [code]&"game"[/code], the id the game's view
## link gives. BLOCK_SHAPES has [code]&"shapes"[/code], its box
## lists by shape id; BLOCK_CELLS has [code]&"cells"[/code], 4 ints per cell; OWNER has [code]&"present"[/code],
## [code]&"box"[/code] and [code]&"lead"[/code], where its body goes. STRINGS has [code]&"first"[/code], the index of
## the first of its [code]&"texts"[/code]. WORLD has the world's values, the dimension as a string index. PLACEMENT has
## [code]&"corner"[/code], the block corner the cells count from in Minecraft's coordinates, [code]&"cell_origin"[/code],
## where that corner sits in the game's space, and [code]&"turns"[/code], the Owner's facing. ENTITIES has
## [code]&"bytes"[/code], the whole message, checked here and read in place by the Minecraft world. ANSWER has
## [code]&"request"[/code], [code]&"kind"[/code] and [code]&"found"[/code], and when found a block's [code]&"id"[/code]
## and [code]&"state"[/code], key and value indices in turn, a biome's [code]&"id"[/code], [code]&"block"[/code]
## and [code]&"sky"[/code] light, or saved data's [code]&"value"[/code], its value tree read into Godot's types.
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
	return {}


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
			if tree == null or reader.get_available_bytes() != 0:
				return {}
			answer[&"value"] = tree
		_:
			if message.size() != AT + 2:
				return {}
			answer[&"block"] = message[AT]
			answer[&"sky"] = message[AT + 1]
	return answer


## The value tree's value at [param reader]'s position, an array or dictionary there [param depth] levels deep, or
## null when it breaks the format or is deeper than MAX_TREE_DEPTH. Each count is checked against the bytes left
## before anything is read, so a count larger than the message allocates nothing.
static func _tree(reader: StreamPeerBuffer, depth: int) -> Variant:
	if reader.get_available_bytes() < 1:
		return null
	var tag := reader.get_u8()
	match tag:
		ValueTag.INT, ValueTag.FLOAT:
			if reader.get_available_bytes() < 8:
				return null
			return reader.get_64() if tag == ValueTag.INT else reader.get_double()
		ValueTag.TEXT:
			return _tree_text(reader)
	if reader.get_available_bytes() < 4:
		return null
	var count := reader.get_u32()
	match tag:
		ValueTag.ARRAY:
			# Each value takes at least its tag.
			if depth > MAX_TREE_DEPTH or count > reader.get_available_bytes():
				return null
			var array := []
			for _i in count:
				var value: Variant = _tree(reader, depth + 1)
				if value == null:
					return null
				array.append(value)
			return array
		ValueTag.DICTIONARY:
			# Each entry takes at least its key's count and its value's tag.
			if depth > MAX_TREE_DEPTH or count * 3 > reader.get_available_bytes():
				return null
			var dictionary := {}
			for _i in count:
				var key: Variant = _tree_text(reader)
				var value: Variant = _tree(reader, depth + 1) if key != null else null
				if value == null:
					return null
				dictionary[key] = value
			return dictionary
		ValueTag.BYTES, ValueTag.INTS, ValueTag.LONGS:
			var size := 1 if tag == ValueTag.BYTES else 4 if tag == ValueTag.INTS else 8
			if count * size > reader.get_available_bytes():
				return null
			var bytes: PackedByteArray = reader.get_data(count * size)[1]
			if tag == ValueTag.INTS:
				return bytes.to_int32_array()
			return bytes.to_int64_array() if tag == ValueTag.LONGS else bytes
	return null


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
