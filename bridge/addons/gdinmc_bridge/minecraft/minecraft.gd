# @tool, because the editor runs no other script's static initializers, and the signals would be null Signals there.
@tool
@abstract
class_name Minecraft
extends Object

## The game's way into the Minecraft world it runs in (ADR 0007). It finds the Minecraft Entities the Owner's client
## tracks, each as a handle such as [MinecraftPlayer], and it reads the world's values. The game only reads, and nothing
## here changes Minecraft. Every member is static, as in [code]Minecraft.get_owner()[/code].
## [br][br]
## It reads Minecraft only in a game that GDinMC's editor runs in Minecraft. Anywhere else, such as in the editor, in a
## game run from plain Godot or in an exported game, a function that gives an object gives null, a function that gives
## a list gives a new empty one, the world's values are 0 or empty, and the signals never fire. Nothing logs an error.

const _GameProtocol := preload("../game/game_protocol.gd")
const _MinecraftWorld := preload("../game/minecraft_world.gd")


## Where the two signals live. A Signal holds its object weakly, so a static var holds this one.
class _Signals:
	signal entity_entered(entity: MinecraftEntity)
	signal entity_exited(entity: MinecraftEntity)


## Set by GDinMC's game autoload once Minecraft welcomed the game, and null everywhere else.
static var _world: _MinecraftWorld
static var _signals := _Signals.new()

## Emitted with an entity's handle each time the Owner's client starts tracking it, also for the entities there when
## the game starts and for an entity that comes back. It comes on the frame after the entity's tick, so a script that
## connects in [code]_ready[/code] also hears of the entities there at the start.
static var entity_entered: Signal = _signals.entity_entered
## Emitted with an entity's handle when the Owner's client stops tracking it. The handle keeps
## [member MinecraftEntity.is_present] false until the entity comes back.
static var entity_exited: Signal = _signals.entity_exited


## Whether GDinMC's editor runs this game in Minecraft and Minecraft has welcomed it.
static func is_in_minecraft() -> bool:
	return _world != null


## Whether GDinMC runs on the server too, with its [code]serverValues[/code] config on, so the server sends the values
## only it knows: effects, every attribute and a mob's target, and other players' hunger, saturation, XP, selected slot,
## inventory and effects when its [code]readOtherPlayers[/code] config is on too. Without it those are null.
static func has_server_values() -> bool:
	return _world != null and (_world.flags & _GameProtocol.WorldFlag.SERVER_VALUES) != 0


## The Owner, the player whose Minecraft runs this game.
static func get_owner() -> MinecraftPlayer:
	return _world.owner if _world != null else null


## Every player the Owner's client tracks, the Owner included. The array is read-only, and the same one until a player
## comes or goes.
static func get_players() -> Array[MinecraftPlayer]:
	if _world == null:
		return []
	return _world.players()


## Every entity the Owner's client tracks, players included. The array is read-only, and the same one until an entity
## comes or goes.
static func get_entities() -> Array[MinecraftEntity]:
	if _world == null:
		return []
	return _world.entities()


## The tracked entities within [param radius] of [param point] in the game's world. With a [param type_id] such as
## [code]&"minecraft:pig"[/code], only entities of that type.
static func get_entities_near(point: Vector3, radius: float, type_id: StringName = &"") -> Array[MinecraftEntity]:
	var near: Array[MinecraftEntity] = []
	if _world == null:
		return near
	# shortcut: a look at every entity, which is fine for thousands; a grid if a profile asks for one.
	for entity in _world.entities():
		if (type_id.is_empty() or entity.type_id == type_id) and entity.position.distance_squared_to(point) <= radius * radius:
			near.append(entity)
	return near


## The handle of the entity with this [param uuid], in its 36-character text, also while the entity is gone. Null for an
## entity this game never saw.
static func get_entity(uuid: String) -> MinecraftEntity:
	return _world._by_uuid.get(uuid.to_lower()) if _world != null else null


## The handle of the entity whose body is [param collider], such as what a ray hit, and the Owner's for the Owner's
## body. Null for anything else, such as a block or the game's own nodes.
static func get_entity_from(collider: Object) -> MinecraftEntity:
	# has_meta first, since get_meta logs an error for a missing key when its default is null.
	if _world == null or not is_instance_valid(collider) or not collider.has_meta(MinecraftEntity._BODY_META):
		return null
	return collider.get_meta(MinecraftEntity._BODY_META) as MinecraftEntity


## The time of day in ticks, from 0 to 23999. 0 is sunrise and 6000 noon.
static func get_time_of_day() -> int:
	return _world.time_of_day if _world != null else 0


## The day, counted from 0.
static func get_day() -> int:
	return _world.day if _world != null else 0


## How hard it rains, from 0 to 1.
static func get_rain() -> float:
	return _world.rain if _world != null else 0.0


## How hard it thunders, from 0 to 1.
static func get_thunder() -> float:
	return _world.thunder if _world != null else 0.0


## The Owner's dimension, such as [code]&"minecraft:overworld"[/code].
static func get_dimension() -> StringName:
	return _world.dimension if _world != null else &""


## The block at [param point] in the game's world, one tick later, so call it with [code]await[/code]. Gives
## [code]{id, state}[/code]: the block's id, such as [code]&"minecraft:oak_stairs"[/code], and a Dictionary of its state's
## properties, such as [code]{&"facing": &"east"}[/code]. Null where no chunk is loaded, above and below the world, and
## when the game stops first.
static func get_block(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.BLOCK, point)


## The id of the biome at [param point] in the game's world, such as [code]&"minecraft:plains"[/code], one tick later,
## so call it with [code]await[/code]. Null where no chunk is loaded, above and below the world, and when the game
## stops first.
static func get_biome(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.BIOME, point)


## The light at [param point] in the game's world, one tick later, so call it with [code]await[/code]. Gives
## [code]{block, sky}[/code], block light and sky light from 0 to 15. Null where no chunk is loaded, above and below
## the world, and when the game stops first.
static func get_light(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.LIGHT, point)


## Makes Minecraft's blocks solid along the path from [param from] to [param to] in the game's world, for a second after
## the last call. They come a poll and a client tick after the first call, so a script calls this ahead of the
## intersect_ray that needs them, and again while it does. Rays and shape casts get theirs without it.
static func need_blocks_along(from: Vector3, to: Vector3) -> void:
	if _world != null:
		_world.blocks.need_path(from, to)
