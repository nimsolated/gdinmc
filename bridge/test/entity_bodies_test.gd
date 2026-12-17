extends GdUnitTestSuite
## The Minecraft Entities' bodies in the game: which entities get one and of which kind, how one follows its entity,
## the pool, what sleeps on one that goes, and the way from a body back to its handle.

const EntityBodies := preload("res://addons/gdinmc_bridge/game/entity_bodies.gd")
const GameBlocks := preload("res://addons/gdinmc_bridge/game/game_blocks.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const MinecraftWorld := preload("res://addons/gdinmc_bridge/game/minecraft_world.gd")
const Group := GameProtocol.EntityGroup
const Kind := GameProtocol.EntityKind
const Flag := GameProtocol.EntityFlag
const Body := EntityBodies.BodyClass
const PIG_SIZE := Vector3(0.9, 0.9, 0.9)
const ITEM_SIZE := Vector3(0.25, 0.25, 0.25)
const MAX_FRAMES := 600

var _blocks: GameBlocks
var _bodies: EntityBodies
var _world: MinecraftWorld


func before_test() -> void:
	_blocks = GameBlocks.new(FakeConnection.new())
	get_tree().root.add_child(_blocks)
	_bodies = EntityBodies.new(_blocks)
	get_tree().root.add_child(_bodies)
	_world = MinecraftWorld.new(null, _blocks, _bodies)
	Minecraft._world = _world


func after_test() -> void:
	Minecraft._world = null
	# One at a time, as a test may have freed the bodies' node, and a typed array takes no freed object.
	if is_instance_valid(_bodies):
		_bodies.free()
	_blocks.free()


func test_a_near_living_entity_is_solid_a_near_item_is_detected_and_one_not_near_or_with_no_class_has_none() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3(1, 0, 2), Flag.NEAR, PIG_SIZE),
			_entry(2, Kind.ITEM, Body.DETECTED, Vector3(3, 0, 2), Flag.NEAR, ITEM_SIZE),
			_entry(3, Kind.LIVING, Body.SOLID, Vector3(5, 0, 2), 0, PIG_SIZE),
			_entry(4, Kind.PLAYER, Body.NONE, Vector3(7, 0, 2), Flag.NEAR, PIG_SIZE)])
	var pig := _entity(1).body
	assert_object(pig).is_instanceof(AnimatableBody3D)
	assert_vector(pig.position).is_equal(Vector3(1, 0, 2))
	_assert_box(pig, PIG_SIZE)
	var item := _entity(2).body
	assert_object(item).is_instanceof(Area3D)
	assert_bool((item as Area3D).monitoring).is_false()
	_assert_box(item, ITEM_SIZE)
	assert_object(_entity(3).body).is_null()
	assert_object(_entity(4).body).is_null()
	# Turning near gives the body, as a STATE says.
	_take([_state_entry(3, Flag.NEAR, PIG_SIZE)])
	assert_object(_entity(3).body).is_instanceof(AnimatableBody3D)


func test_a_body_follows_its_handle_in_a_physics_frame() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3.ZERO, Flag.NEAR, PIG_SIZE)])
	var pig := _entity(1)
	_take([_move_entry(1, Vector3(2, 0, 0))])
	_world.physics_clock += 0.025
	# physics_frame comes before the frame's _physics_process, so the second one follows one step.
	await _frames(2)
	assert_vector(pig.body.position).is_equal_approx(Vector3(1, 0, 0), Vector3.ONE * 1e-4)
	_world.physics_clock += 0.05
	await _frames(2)
	assert_vector(pig.body.position).is_equal(Vector3(2, 0, 0))


func test_a_body_that_goes_returns_to_the_pool_and_the_next_entity_gets_its_node() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3.ZERO, Flag.NEAR, PIG_SIZE)])
	var pig := _entity(1)
	var node := pig.body
	_take([_state_entry(1, 0, PIG_SIZE)])
	assert_object(pig.body).is_null()
	assert_int(node.process_mode).is_equal(Node.PROCESS_MODE_DISABLED)
	assert_object(Minecraft.get_entity_from(node)).is_null()
	# An item takes no solid body from the pool.
	_take([_entry(2, Kind.ITEM, Body.DETECTED, Vector3.ZERO, Flag.NEAR, ITEM_SIZE)])
	assert_object(_entity(2).body).is_not_same(node)
	_take([_entry(3, Kind.LIVING, Body.SOLID, Vector3(4, 0, 0), Flag.NEAR, Vector3(1.4, 1.4, 1.4))])
	var cow := _entity(3)
	assert_object(cow.body).is_same(node)
	assert_int(node.process_mode).is_equal(Node.PROCESS_MODE_INHERIT)
	assert_vector(node.position).is_equal(Vector3(4, 0, 0))
	_assert_box(node, Vector3(1.4, 1.4, 1.4))
	assert_object(Minecraft.get_entity_from(node)).is_same(cow)
	# GONE gives it back too.
	_take([_gone_entry(3)])
	assert_object(cow.body).is_null()
	assert_int(node.process_mode).is_equal(Node.PROCESS_MODE_DISABLED)


func test_a_hit_leads_to_the_entity_the_owner_s_node_to_the_owner_and_a_block_to_null() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3.ZERO, Flag.NEAR, PIG_SIZE),
			_entry(2, Kind.ITEM, Body.DETECTED, Vector3(3, 0, 0), Flag.NEAR, ITEM_SIZE),
			_entry(3, Kind.PLAYER, Body.NONE, Vector3(6, 0, 0), Flag.NEAR | Flag.OWNER, Vector3(0.6, 1.8, 0.6))])
	var owner := Minecraft.get_owner()
	var owner_node := _blocks.get_node(^"MinecraftOwner") as CollisionObject3D
	assert_object(owner).is_same(_entity(3))
	assert_object(owner.body).is_same(owner_node)
	assert_object(Minecraft.get_entity_from(owner_node)).is_same(owner)
	assert_object(Minecraft.get_entity_from(_blocks)).is_null()
	assert_object(Minecraft.get_entity_from(null)).is_null()
	await _frames(2)
	assert_object(Minecraft.get_entity_from(_ray(Vector3(0, 3, 0), false).get_collider())).is_same(_entity(1))
	assert_object(Minecraft.get_entity_from(_ray(Vector3(3, 3, 0), true).get_collider())).is_instanceof(MinecraftItemEntity)
	# An area is met only by a ray that collides with areas.
	assert_object(_ray(Vector3(3, 3, 0), false).get_collider()).is_null()
	# A later STATE leaves the Owner's node to game_blocks.gd.
	_take([_state_entry(3, Flag.NEAR | Flag.OWNER, Vector3(0.6, 1.8, 0.6))])
	assert_object(owner.body).is_same(owner_node)
	assert_object(owner_node.get_parent()).is_same(_blocks)


func test_a_ball_asleep_on_a_body_falls_when_the_body_goes() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3(0.5, 0, 0.5), Flag.NEAR, PIG_SIZE)])
	var ball: RigidBody3D = auto_free(RigidBody3D.new())
	var shape := CollisionShape3D.new()
	var sphere := SphereShape3D.new()
	sphere.radius = 0.4
	shape.shape = sphere
	ball.add_child(shape)
	ball.position = Vector3(0.5, 2, 0.5)
	get_tree().root.add_child(ball)
	assert_bool(await _until(func() -> bool: return ball.sleeping)).is_true()
	assert_float(ball.position.y).is_equal_approx(PIG_SIZE.y + 0.4, 0.03)
	_take([_gone_entry(1)])
	assert_bool(await _until(func() -> bool: return ball.position.y < 0)).is_true()


func test_every_body_goes_with_the_node() -> void:
	_take([_entry(1, Kind.LIVING, Body.SOLID, Vector3.ZERO, Flag.NEAR, PIG_SIZE),
			_entry(2, Kind.ITEM, Body.DETECTED, Vector3(3, 0, 0), Flag.NEAR, ITEM_SIZE)])
	var pig := _entity(1)
	var nodes: Array[Node] = [pig.body, _entity(2).body]
	_take([_gone_entry(2)])
	_bodies.free()
	for node in nodes:
		assert_bool(is_instance_valid(node)).is_false()
	assert_object(pig.body).is_null()


func _entity(tail: int) -> MinecraftEntity:
	return Minecraft.get_entity("00000000-0000-0000-0000-0000000000%02x" % tail)


func _assert_box(body: CollisionObject3D, size: Vector3) -> void:
	assert_int(body.collision_layer).is_equal(GameBlocks.BLOCK_LAYER)
	assert_int(body.collision_mask).is_zero()
	var shape := body.get_child(0) as CollisionShape3D
	assert_vector((shape.shape as BoxShape3D).size).is_equal_approx(size, Vector3.ONE * 1e-6)
	assert_vector(shape.position).is_equal_approx(Vector3(0, size.y / 2, 0), Vector3.ONE * 1e-6)


## A ray straight down from [param from], updated now.
func _ray(from: Vector3, areas: bool) -> RayCast3D:
	var ray: RayCast3D = auto_free(RayCast3D.new())
	ray.position = from
	ray.target_position = Vector3(0, -5, 0)
	ray.collision_mask = GameBlocks.BLOCK_LAYER
	ray.collide_with_areas = areas
	get_tree().root.add_child(ray)
	ray.force_raycast_update()
	return ray


func _frames(count: int) -> void:
	for i in count:
		await get_tree().physics_frame


## Waits physics frames until [param condition] holds, and tells whether it did before MAX_FRAMES.
func _until(condition: Callable) -> bool:
	for i in MAX_FRAMES:
		if condition.call():
			return true
		await get_tree().physics_frame
	return false


## Hands the world an ENTITIES message of [param entries], checked by the game's decoder first.
func _take(entries: Array[PackedByteArray]) -> void:
	var bytes := PackedByteArray([0, 0, 0, 0, GameProtocol.MessageType.ENTITIES, entries.size(), 0, 0, 0])
	for entry in entries:
		bytes.append_array(entry)
	bytes.encode_u32(0, bytes.size() - 4)
	var message := GameProtocol.decode(bytes)
	assert_dict(message).is_not_empty()
	_world.take(message)


## A new entity's SPAWN, MOVE and STATE. Its uuid ends in [param id].
func _entry(id: int, kind: int, body_class: int, position: Vector3, flags: int, size: Vector3) -> PackedByteArray:
	var spawn := PackedByteArray()
	spawn.resize(GameProtocol.SPAWN_BYTES)
	spawn[15] = id
	spawn[16] = kind
	spawn[17] = body_class
	return _header(id, Group.SPAWN | Group.MOVE | Group.STATE) + spawn + _move(position) + _state(flags, size)


func _state_entry(id: int, flags: int, size: Vector3) -> PackedByteArray:
	return _header(id, Group.STATE) + _state(flags, size)


func _move_entry(id: int, position: Vector3) -> PackedByteArray:
	return _header(id, Group.MOVE) + _move(position)


func _gone_entry(id: int) -> PackedByteArray:
	return _header(id, Group.GONE)


func _header(id: int, mask: int) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(8)
	bytes.encode_s32(0, id)
	bytes.encode_u32(4, mask)
	return bytes


func _move(position: Vector3) -> PackedByteArray:
	return PackedFloat32Array([position.x, position.y, position.z, 0, 0, 0, 0, 0, 0]).to_byte_array()


func _state(flags: int, size: Vector3) -> PackedByteArray:
	var bytes := PackedByteArray()
	bytes.resize(GameProtocol.STATE_BYTES)
	bytes.encode_u16(0, flags)
	bytes.encode_float(6, size.x)
	bytes.encode_float(10, size.y)
	return bytes


class FakeConnection extends "res://addons/gdinmc_bridge/game/game_connection.gd":
	func backlogged() -> bool:
		return false

	func send(_bytes: PackedByteArray) -> void:
		pass
