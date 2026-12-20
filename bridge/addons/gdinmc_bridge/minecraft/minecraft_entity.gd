class_name MinecraftEntity
extends RefCounted

## A player, mob, dropped item, boat or any other entity in the Minecraft world, as your game reads it.
##
## Get one from [Minecraft], for example with [method Minecraft.get_entities_near] or the
## [member Minecraft.entity_entered] signal. Don't make one with [code]new()[/code], since it would read nothing.
##
## There is one [MinecraftEntity] object for each Minecraft entity during a Play, so you can keep it in a variable and
## compare it with [code]==[/code]. When the entity leaves, the object stays and [member is_present] turns false. When
## the entity comes back, the same object reads it again.
##
## Living entities are [MinecraftLivingEntity], players are [MinecraftPlayer] and dropped items are
## [MinecraftItemEntity]. Use [code]is[/code] or [code]as[/code] to read their extra values. Other entities, such as
## boats, minecarts, arrows and experience orbs, are plain [MinecraftEntity] objects.
##
## Every property is read-only, and setting one changes nothing. Positions, velocities and directions are in the game's
## space, as [Minecraft] explains, and glide smoothly between Minecraft's ticks, so you can read them every frame. Your
## game sees each value about one tick, 0.05 seconds, after Minecraft does.
## [codeblock]
## # Connected to a Timer's timeout signal, so the search does not run every frame.
## func _on_search_timer_timeout() -> void:
## 	var zombies := Minecraft.get_entities_near(global_position, 8.0, &"minecraft:zombie")
## 	if not zombies.is_empty():
## 		look_at(zombies[0].position)
## [/codeblock]

## Emitted when a living entity loses health or absorption between two ticks, with how much it lost, in half hearts.
## Only a [MinecraftLivingEntity] emits it.
##
## Connect a method of a node, such as [code]zombie.hurt.connect(_on_zombie_hurt)[/code]. Don't connect a lambda or a
## [method Callable.bind] that holds the entity itself: the entity would then hold itself and never be freed. To know
## which entity it was, bind its [member uuid] and find it with [method Minecraft.get_entity].
signal hurt(amount: float)
## Emitted once, when a living entity dies. Only a [MinecraftLivingEntity] emits it. Connect it as [signal hurt] says.
signal died

const _GameProtocol := preload("../game/game_protocol.gd")
# Minecraft's client tick, across which the values glide.
const _TICK_SECONDS := 0.05
# A longer jump, as a teleport, snaps rather than glides.
const _TELEPORT_BLOCKS := 8.0
# The meta that leads a body in the game back to its entity's handle.
const _BODY_META := &"_minecraft_entity"
# By the placement's quarter turns, the cos and sin of the game's turn from Minecraft's axes, as in Placement.java.
const _COS := [-1, 0, 1, 0]
const _SIN := [0, 1, 0, -1]

## The entity's UUID as 36 characters, such as [code]"3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b"[/code]. It stays the same
## for as long as the entity exists in the world, also from one Play to the next, so you can keep it to find the entity
## again with [method Minecraft.get_entity].
var uuid: String:
	get: return _uuid
## The entity's type, such as [code]&"minecraft:pig"[/code], [code]&"minecraft:player"[/code] or
## [code]&"minecraft:item"[/code].
var type_id: StringName:
	get: return _type_id
## The name Minecraft shows for the entity: its custom name if it has one, otherwise its type's name, such as
## [code]"Pig"[/code]. A player's is their player name.
var name: String:
	get: return _name
## The name a name tag or a command gave the entity, as a [String], or null when it has none.
var custom_name: Variant:
	get: return _custom_name
## Where the entity stands, in the game's space: the centre of the bottom of its hitbox.
var position: Vector3:
	get: return _position_from.lerp(_position_to, _progress())
## How fast and which way the entity moves, in blocks per second, in the game's space.
var velocity: Vector3:
	get: return _velocity_from.lerp(_velocity_to, _progress())
## Where the entity faces, as a unit vector in the game's space, tilted up or down by its pitch.
var look_direction: Vector3:
	get:
		var angles := _angles(_progress())
		return _direction(angles.x, angles.y)
## Where the entity's head faces, as a unit vector in the game's space. It can point another way than
## [member look_direction] while a mob turns its head.
var head_direction: Vector3:
	get:
		var angles := _angles(_progress())
		return _direction(angles.z, angles.y)
## The size of the entity's hitbox in blocks: [code]x[/code] and [code]z[/code] are its width, and [code]y[/code] is
## its height.
var hitbox_size: Vector3:
	get: return _hitbox_size
## Whether the entity stands on something solid.
var on_ground: bool:
	get: return (_flags & _GameProtocol.EntityFlag.ON_GROUND) != 0
## The entity's pose, such as [code]&"standing"[/code], [code]&"crouching"[/code], [code]&"swimming"[/code],
## [code]&"sleeping"[/code] or [code]&"dying"[/code].
var pose: StringName:
	get: return _pose
## Whether the entity sprints.
var sprinting: bool:
	get: return (_flags & _GameProtocol.EntityFlag.SPRINTING) != 0
## Whether the entity is invisible.
var invisible: bool:
	get: return (_flags & _GameProtocol.EntityFlag.INVISIBLE) != 0
## Whether the entity glows through walls, as with the Glowing effect or a spectral arrow.
var glowing: bool:
	get: return (_flags & _GameProtocol.EntityFlag.GLOWING) != 0
## Whether the entity is on fire.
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
## The entity's air in ticks. Most entities have 300 when full, and it drops while their head is under water.
var air: int:
	get: return _air
## The entity this one rides, such as a boat, a minecart or a horse, or null.
var vehicle: MinecraftEntity:
	get: return _tracked(_vehicle)
## The entities that ride this one. Gives a new array each time you read it.
var passengers: Array[MinecraftEntity]:
	get:
		var riders: Array[MinecraftEntity] = []
		for id in _passengers:
			var rider := _tracked(id)
			if rider != null:
				riders.append(rider)
		return riders
## The entity that holds this one's lead, or null. A lead tied to a fence gives the knot, which is an entity too.
var leash_holder: MinecraftEntity:
	get: return _tracked(_leash_holder)
## Whether your Minecraft client knows about this entity now. It turns false when the entity dies, despawns or goes too
## far away, and true again when it comes back. The object stays the same all along.
var is_present: bool:
	get: return _present
## Where the entity stands in Minecraft's own coordinates, the ones the F3 screen shows.
var minecraft_position: Vector3:
	get: return _to_minecraft(position)
## Which way the entity faces, as Minecraft's own yaw in degrees: 0 faces south, 90 west, 180 or -180 north, and -90
## east.
var minecraft_yaw: float:
	get: return _angles(_progress()).x
## The entity's body in your game's physics, or null. It is a box the size of the entity's hitbox, on collision layer
## 32 with Minecraft's blocks.
##
## A living entity, a boat or a minecart has a solid [AnimatableBody3D], so your bodies rest on it and bump into it as
## they do on blocks. Any other entity, such as a dropped item or an arrow, has an [Area3D] that nothing collides with.
## A ray or shape cast meets that area only with [code]collide_with_areas[/code] on, and an [Area3D] of yours notices
## it only with layer 32 in its collision mask.
##
## The body exists only while the entity is near your game's physics bodies, rays, shape casts and
## [method Minecraft.need_blocks_along] paths, where Minecraft's blocks are solid too. A player in spectator mode and an
## entity with no size never get one. For the Owner, it is the Owner's own body in your game.
## [method Minecraft.get_entity_from] leads from a body back to its entity.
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
# SPAWN's body class, and the body the game gives the entity now.
var _body_class := 0
var _body: CollisionObject3D
# The place, velocity and angles (yaw, pitch and head yaw in degrees) the entity glides from and to across a tick, and
# when the last MOVE came on each of the world's clocks. Nothing runs per frame: a getter works out where it is.
var _moved := false
var _position_from := Vector3.ZERO
var _position_to := Vector3.ZERO
var _velocity_from := Vector3.ZERO
var _velocity_to := Vector3.ZERO
var _angles_from := Vector3.ZERO
var _angles_to := Vector3.ZERO
var _process_arrival := 0.0
var _physics_arrival := 0.0


## Asks the server for the entity's saved data: what Minecraft saves for it, such as its health, its position and what
## it carries. The answer takes a tick or two, so call it with [code]await[/code]. It gives a Dictionary with [String]
## keys, such as [code]data["Health"][/code]. Whole numbers come as [int], decimals as [float], text as [String], lists
## as [Array] and compounds as [Dictionary]. Byte, int and long arrays come as [PackedByteArray], [PackedInt32Array] and
## [PackedInt64Array], such as the 4 ints of [code]data["UUID"][/code].
##
## It gives null when the server does not run GDinMC or its [code]serverValues[/code] setting is off, and for another
## player unless the server's [code]readOtherPlayers[/code] setting is on. It also gives null past 4 requests a second
## or 8 at once from all your games, and when the saved data is over 512 KiB, too big for the game or nested more than
## 64 levels deep. It gives null too when the server does not answer within 5 seconds, while the entity is not present,
## and when the game stops first. Outside Minecraft it gives null at once.
## [codeblock]
## var data: Variant = await zombie.get_saved_data()
## if data != null:
## 	print("The zombie has ", data["Health"], " health.")
## [/codeblock]
func get_saved_data() -> Variant:
	if Minecraft._world == null or not _present:
		return null
	return await Minecraft._world.ask_saved_data(_id)


## [P] Moves the entity to [param to], a point in the game's space, as [code]/tp[/code] does. Each change to an entity
## gives true once Minecraft made it, so call it with [code]await[/code]. It gives false when Minecraft did not, and
## [member Minecraft.write_failed] says why. A change gives false at once outside Minecraft and while the entity is not
## present. Your game may change another player only where the server's [code]writeOtherPlayers[/code] is on, or as the
## host of a singleplayer or LAN world. The entity's properties show the change a tick or two later.
## [codeblock]
## if await pig.set_position(Vector3(0, 0, -3)):
## 	print("The pig stands in front of the monitor.")
## [/codeblock]
func set_position(to: Vector3) -> bool:
	return await set_minecraft_position(_to_minecraft(to))


## [P] Moves the entity to [param to] in Minecraft's own coordinates, the ones the F3 screen shows.
func set_minecraft_position(to: Vector3) -> bool:
	return await _act(_GameProtocol.ActionOp.TELEPORT, _GameProtocol.vector_action(_id, to))


## [P] Turns the entity to face [param direction] in the game's space, tilting it up or down.
func set_look_direction(direction: Vector3) -> bool:
	var angles := _yaw_pitch(direction)
	return await _act(_GameProtocol.ActionOp.LOOK, _GameProtocol.look_action(_id, angles.x, angles.y))


## [P] Pushes the entity to move at [param to_velocity], in blocks per second in the game's space, as
## [member velocity] reads it. A player's or a mob's own movement and friction change it again from the next tick.
func set_velocity(to_velocity: Vector3) -> bool:
	var along := _turn_to_minecraft(to_velocity) * _TICK_SECONDS
	return await _act(_GameProtocol.ActionOp.VELOCITY, _GameProtocol.vector_action(_id, along))


## [P] Names the entity [param new_name], as a name tag does, or takes its name away with null. A player keeps their own
## name, so this gives false for a player.
func set_custom_name(new_name: Variant) -> bool:
	return await _act(_GameProtocol.ActionOp.CUSTOM_NAME, _GameProtocol.name_action(_id, new_name))


## [P] Makes the entity glow through walls, as a spectral arrow does, or stop.
func set_glowing(on: bool) -> bool:
	return await _act(_GameProtocol.ActionOp.FLAG,
			_GameProtocol.switch_action(_id, _GameProtocol.EntitySwitch.GLOWING, on))


## [P] Makes the entity invisible, or visible again.
func set_invisible(on: bool) -> bool:
	return await _act(_GameProtocol.ActionOp.FLAG,
			_GameProtocol.switch_action(_id, _GameProtocol.EntitySwitch.INVISIBLE, on))


## [P] Sets the entity on fire for [param ticks] ticks, 20 a second, or puts it out with 0.
func set_burning(ticks: int) -> bool:
	return await _act(_GameProtocol.ActionOp.TICKS, _GameProtocol.ticks_action(_id, _GameProtocol.EntityTicks.FIRE, ticks))


## [P] Sets how many ticks the entity has frozen, as powder snow counts them. From 140 it freezes and takes damage.
func set_freezing(ticks: int) -> bool:
	return await _act(_GameProtocol.ActionOp.TICKS, _GameProtocol.ticks_action(_id, _GameProtocol.EntityTicks.FROZEN, ticks))


## [P] Sets the entity's air in ticks, up to its most, which is 300 for most entities.
func set_air(ticks: int) -> bool:
	return await _act(_GameProtocol.ActionOp.TICKS, _GameProtocol.ticks_action(_id, _GameProtocol.EntityTicks.AIR, ticks))


## [P] Puts the entity on [param new_vehicle], such as a boat, a minecart or a pig with no saddle needed, or gets it
## off with null. It gives false at once when [param new_vehicle] is not present.
func set_vehicle(new_vehicle: MinecraftEntity) -> bool:
	if new_vehicle != null and not new_vehicle._present:
		return false
	var other := new_vehicle._id if new_vehicle != null else -1
	return await _act(_GameProtocol.ActionOp.VEHICLE, _GameProtocol.int_action(_id, other))


## [P] Ties the entity's lead to [param holder], or drops the lead with null. Only mobs and boats take a lead. It gives
## false at once when [param holder] is not present.
func set_leash_holder(holder: MinecraftEntity) -> bool:
	if holder != null and not holder._present:
		return false
	var other := holder._id if holder != null else -1
	return await _act(_GameProtocol.ActionOp.LEASH, _GameProtocol.int_action(_id, other))


## [P] Merges [param snbt], Minecraft's text for saved data such as [code]"{NoAI:1b,Silent:1b}"[/code], into the
## entity's saved data, as [code]/data merge entity[/code] does. It gives false for a player, and for text Minecraft
## cannot read or that nests more than 64 levels deep. [method get_saved_data] reads the result.
func merge_saved_data(snbt: String) -> bool:
	return await _act(_GameProtocol.ActionOp.MERGE_DATA, _GameProtocol.text_action(_id, snbt))


func _act(op: _GameProtocol.ActionOp, payload: PackedByteArray) -> bool:
	if Minecraft._world == null or not _present:
		return false
	return await Minecraft._world.act(op, payload)


# Comes into the world under [param id], new or back. Its first MOVE snaps, and its first health starts afresh.
func _enter(id: int, entity_uuid: String, entity_type: StringName) -> void:
	_id = id
	_uuid = entity_uuid
	_type_id = entity_type
	_present = true
	_moved = false


# Glides from where the getters put it now to the MOVE at [param at] across one tick, or snaps to it at first and
# after a jump past _TELEPORT_BLOCKS. The world calls it for every moving entity each tick, at the process frame.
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


# Takes STATE's values, and tells whether the entity has just died.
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


# How far the values are from their start to their target, from 0 to 1, on the clock of the frame that asks.
func _progress() -> float:
	var world := Minecraft._world
	if world == null:
		return 1.0
	var since := world.physics_clock - _physics_arrival if Engine.is_in_physics_frame() \
			else world.process_clock - _process_arrival
	return clampf(since / _TICK_SECONDS, 0.0, 1.0)


# Yaw, pitch and head yaw at [param t] of the way, each the short way round.
func _angles(t: float) -> Vector3:
	if t >= 1.0:
		return _angles_to
	return Vector3(_angle(_angles_from.x, _angles_to.x, t), _angle(_angles_from.y, _angles_to.y, t),
			_angle(_angles_from.z, _angles_to.z, t))


static func _angle(from: float, to: float, t: float) -> float:
	return rad_to_deg(lerp_angle(deg_to_rad(from), deg_to_rad(to), t))


# Minecraft's look vector for [param yaw] and [param pitch], in degrees, turned into the game's space.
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


# Minecraft's yaw and pitch in degrees for [param direction] in the game's space: _direction's inverse.
static func _yaw_pitch(direction: Vector3) -> Vector2:
	var along := _turn_to_minecraft(direction.normalized())
	return Vector2(rad_to_deg(atan2(-along.x, along.z)), rad_to_deg(-asin(clampf(along.y, -1.0, 1.0))))


# [param vector] in the game's space turned onto Minecraft's axes, as _to_minecraft turns a point.
static func _turn_to_minecraft(vector: Vector3) -> Vector3:
	var world := Minecraft._world
	var turns := world.turns & 3 if world != null else 2
	var c: int = _COS[turns]
	var s: int = _SIN[turns]
	return Vector3(c * vector.x + s * vector.z, vector.y, -s * vector.x + c * vector.z)


# Minecraft's own coordinates of [param point] in the game's space, through the placement Minecraft sent.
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


# The tracked entity with network id [param id], or null.
static func _tracked(id: int) -> MinecraftEntity:
	var world := Minecraft._world
	if world == null or id < 0:
		return null
	return world._by_id.get(id)
