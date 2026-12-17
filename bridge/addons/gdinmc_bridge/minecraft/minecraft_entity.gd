class_name MinecraftEntity
extends RefCounted

## A Minecraft Entity, an entity of the Minecraft world that the Owner's client tracks, as the game reads it (ADR 0007).
## [Minecraft] gives one handle per entity for the whole Play, also after the entity leaves and comes back, so a handle
## can be kept and compared. The game only reads. Every property is read-only, and a write changes nothing.
## [br][br]
## Positions, velocities and directions are in the game's space, one unit per block, and move smoothly across each
## tick. The game sees each value one tick late. Other values keep Minecraft's units.

## Emitted when a living entity's health and absorption drop between two ticks, with the drop.
signal hurt(amount: float)
## Emitted once, when a living entity dies.
signal died

const _GameProtocol := preload("../game/game_protocol.gd")
## Minecraft's client tick, across which the values glide.
const _TICK_SECONDS := 0.05
## A longer jump, as a teleport, snaps rather than glides.
const _TELEPORT_BLOCKS := 8.0
## The meta that leads a body in the game back to its entity's handle.
const _BODY_META := &"_minecraft_entity"
## By the placement's quarter turns, the cos and sin of the game's turn from Minecraft's axes, as in Placement.java.
const _COS := [-1, 0, 1, 0]
const _SIN := [0, 1, 0, -1]

## The entity's uuid, as its 36-character text.
var uuid: String:
	get: return _uuid
## The entity's type, such as [code]&"minecraft:pig"[/code].
var type_id: StringName:
	get: return _type_id
## The name Minecraft shows for the entity, which is its custom name or else its type's name.
var name: String:
	get: return _name
## The name a name tag or a command gave the entity, or null when it has none.
var custom_name: Variant:
	get: return _custom_name
## Where the entity stands, at the bottom centre of its hitbox.
var position: Vector3:
	get: return _position_from.lerp(_position_to, _progress())
## How fast the entity moves, in units a second.
var velocity: Vector3:
	get: return _velocity_from.lerp(_velocity_to, _progress())
## Where the entity looks, as a unit vector.
var look_direction: Vector3:
	get:
		var angles := _angles(_progress())
		return _direction(angles.x, angles.y)
## Where the entity's head faces, as a unit vector.
var head_direction: Vector3:
	get:
		var angles := _angles(_progress())
		return _direction(angles.z, angles.y)
## The hitbox's width, height and width.
var hitbox_size: Vector3:
	get: return _hitbox_size
## Whether the entity stands on something.
var on_ground: bool:
	get: return (_flags & _GameProtocol.EntityFlag.ON_GROUND) != 0
## The entity's pose, such as [code]&"standing"[/code], [code]&"crouching"[/code] or [code]&"sleeping"[/code].
var pose: StringName:
	get: return _pose
## Whether the entity sprints.
var sprinting: bool:
	get: return (_flags & _GameProtocol.EntityFlag.SPRINTING) != 0
## Whether the entity is invisible.
var invisible: bool:
	get: return (_flags & _GameProtocol.EntityFlag.INVISIBLE) != 0
## Whether the entity glows.
var glowing: bool:
	get: return (_flags & _GameProtocol.EntityFlag.GLOWING) != 0
## Whether the entity burns.
var burning: bool:
	get: return (_flags & _GameProtocol.EntityFlag.BURNING) != 0
## Whether the entity freezes in powder snow.
var freezing: bool:
	get: return (_flags & _GameProtocol.EntityFlag.FREEZING) != 0
## Whether the entity is in water.
var in_water: bool:
	get: return (_flags & _GameProtocol.EntityFlag.IN_WATER) != 0
## Whether the entity is in lava.
var in_lava: bool:
	get: return (_flags & _GameProtocol.EntityFlag.IN_LAVA) != 0
## The entity's air in ticks, which drops while it is under water.
var air: int:
	get: return _air
## What the entity rides, or null.
var vehicle: MinecraftEntity:
	get: return _tracked(_vehicle)
## What rides the entity. A new array each time.
var passengers: Array[MinecraftEntity]:
	get:
		var riders: Array[MinecraftEntity] = []
		for id in _passengers:
			var rider := _tracked(id)
			if rider != null:
				riders.append(rider)
		return riders
## What holds the entity's lead, or null.
var leash_holder: MinecraftEntity:
	get: return _tracked(_leash_holder)
## Whether the Owner's client tracks the entity now. A handle stays the same object while the entity is away, and
## turns present again when it comes back.
var is_present: bool:
	get: return _present
## Where the entity stands in Minecraft's own coordinates.
var minecraft_position: Vector3:
	get: return _to_minecraft(position)
## Minecraft's own yaw of the entity, in degrees: 0 faces south and 90 west.
var minecraft_yaw: float:
	get: return _angles(_progress()).x
## The entity's body in the game, a box of its hitbox on layer 32, or null. A living entity, a boat or a minecart has
## an [AnimatableBody3D], and any other entity an [Area3D], which a ray or shape cast meets only with
## [code]collide_with_areas[/code] on. It is there while the entity is near the game's moving bodies, rays, shape casts
## and paths, where Minecraft's blocks are solid too. The Owner's is the body the Owner always has in the game. A hit on
## it leads back here through [method Minecraft.get_entity_from].
var body: CollisionObject3D:
	# The game's nodes go when it stops, while a script may still hold the handle.
	get: return _body if is_instance_valid(_body) else null

var _id := -1
var _uuid := ""
var _type_id := &""
var _name := ""
var _custom_name: Variant = null
var _present := false
var _flags := 0
var _pose := &""
var _hitbox_size := Vector3.ZERO
var _air := 0
var _vehicle := -1
var _leash_holder := -1
var _passengers := PackedInt32Array()
var _dead := false
## SPAWN's body class, and the body the game gives the entity now.
var _body_class := 0
var _body: CollisionObject3D
## The place, velocity and angles (yaw, pitch and head yaw in degrees) the entity glides from and to across a tick, and
## when the last MOVE came on each of the world's clocks. Nothing runs per frame: a getter works out where it is.
var _moved := false
var _position_from := Vector3.ZERO
var _position_to := Vector3.ZERO
var _velocity_from := Vector3.ZERO
var _velocity_to := Vector3.ZERO
var _angles_from := Vector3.ZERO
var _angles_to := Vector3.ZERO
var _process_arrival := 0.0
var _physics_arrival := 0.0


## The entity's whole saved data, as the server saves it, a tick or two later, so call it with [code]await[/code]. Gives
## a Dictionary with text keys, such as [code]data["Health"][/code]. Whole numbers come as int and decimals as float,
## texts as String, lists as Array and compounds as Dictionary, and byte, int and long arrays as PackedByteArray,
## PackedInt32Array and PackedInt64Array, such as the 4 ints of [code]data["UUID"][/code].
## [br][br]
## Null without GDinMC on the server or with its [code]serverValues[/code] config off, for another player unless its
## [code]readOtherPlayers[/code] config is on, past 4 requests a second or 8 at once from all of the Owner's games, past
## 512 KiB of saved data or a tree too big or deeper than 64 levels for the game, when the server does not answer within
## 5 seconds, while the entity is not present, and when the game stops first. Outside Minecraft it gives null in the
## same frame.
func get_saved_data() -> Variant:
	if Minecraft._world == null or not _present:
		return null
	return await Minecraft._world.ask_saved_data(_id)


## Comes into the world under [param id], new or back. Its first MOVE snaps, and its first health starts afresh.
func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	_id = id
	_uuid = entity_uuid
	_type_id = entity_type
	_present = true
	_moved = false


## Glides from where the getters put it now to the MOVE at [param at] across one tick, or snaps to it at first and
## after a jump past _TELEPORT_BLOCKS. The world calls it for every moving entity each tick, at the process frame.
func _move(bytes: PackedByteArray, at: int, process_now: float, physics_now: float) -> void:
	var to_position := Vector3(bytes.decode_float(at), bytes.decode_float(at + 4), bytes.decode_float(at + 8))
	var to_velocity := Vector3(bytes.decode_float(at + 12), bytes.decode_float(at + 16), bytes.decode_float(at + 20))
	var to_angles := Vector3(bytes.decode_float(at + 24), bytes.decode_float(at + 28), bytes.decode_float(at + 32))
	var t := (process_now - _process_arrival) / _TICK_SECONDS
	# Moves come a tick apart, so the last glide has mostly ended, and the next starts from its end with no lerp.
	if t >= 1.0:
		_position_from = _position_to
		_velocity_from = _velocity_to
		_angles_from = _angles_to
	else:
		_position_from = _position_from.lerp(_position_to, t)
		_velocity_from = _velocity_from.lerp(_velocity_to, t)
		_angles_from = _angles(t)
	if not _moved or _position_from.distance_squared_to(to_position) > _TELEPORT_BLOCKS * _TELEPORT_BLOCKS:
		_position_from = to_position
		_velocity_from = to_velocity
		_angles_from = to_angles
	_moved = true
	_position_to = to_position
	_velocity_to = to_velocity
	_angles_to = to_angles
	_process_arrival = process_now
	_physics_arrival = physics_now


## Takes STATE's values, and tells whether the entity has just died.
func _set_state(entity_flags: int, entity_pose: StringName, size: Vector3, entity_air: int) -> bool:
	_flags = entity_flags
	_pose = entity_pose
	_hitbox_size = size
	_air = entity_air
	var dead := (entity_flags & _GameProtocol.EntityFlag.DEAD) != 0
	var just_died := dead and not _dead
	_dead = dead
	return just_died


func _set_links(vehicle_id: int, leash_holder_id: int, passenger_ids: PackedInt32Array) -> void:
	_vehicle = vehicle_id
	_leash_holder = leash_holder_id
	_passengers = passenger_ids


func _set_name(shown: String, custom: Variant) -> void:
	_name = shown
	_custom_name = custom


## How far the values are from their start to their target, from 0 to 1, on the clock of the frame that asks.
func _progress() -> float:
	var world := Minecraft._world
	if world == null:
		return 1.0
	var since := world.physics_clock - _physics_arrival if Engine.is_in_physics_frame() \
			else world.process_clock - _process_arrival
	return clampf(since / _TICK_SECONDS, 0.0, 1.0)


## Yaw, pitch and head yaw at [param t] of the way, each the short way round.
func _angles(t: float) -> Vector3:
	if t >= 1.0:
		return _angles_to
	return Vector3(_angle(_angles_from.x, _angles_to.x, t), _angle(_angles_from.y, _angles_to.y, t),
			_angle(_angles_from.z, _angles_to.z, t))


static func _angle(from: float, to: float, t: float) -> float:
	return rad_to_deg(lerp_angle(deg_to_rad(from), deg_to_rad(to), t))


## Minecraft's look vector for [param yaw] and [param pitch], in degrees, turned into the game's space.
static func _direction(yaw: float, pitch: float) -> Vector3:
	var y := deg_to_rad(yaw)
	var p := deg_to_rad(pitch)
	var x := -sin(y) * cos(p)
	var z := cos(y) * cos(p)
	var world := Minecraft._world
	var turns := world.turns & 3 if world != null else 2
	var c: int = _COS[turns]
	var s: int = _SIN[turns]
	return Vector3(c * x - s * z, -sin(p), s * x + c * z)


## Minecraft's own coordinates of [param point] in the game's space, through the placement Minecraft sent.
static func _to_minecraft(point: Vector3) -> Vector3:
	var world := Minecraft._world
	if world == null:
		return point
	var c: int = _COS[world.turns & 3]
	var s: int = _SIN[world.turns & 3]
	# From the whole block corner, in 64-bit floats until the end, so a point far from the world's centre loses only what a
	# Vector3 cannot hold.
	var from_corner := point - world.cell_origin
	var x: float = world.corner.x + c * from_corner.x + s * from_corner.z
	var z: float = world.corner.z - s * from_corner.x + c * from_corner.z
	return Vector3(x, world.corner.y + from_corner.y, z)


## The tracked entity with network id [param id], or null.
static func _tracked(id: int) -> MinecraftEntity:
	var world := Minecraft._world
	if world == null or id < 0:
		return null
	return world._by_id.get(id)
