extends GdUnitTestSuite
## Minecraft's blocks and the Owner as bodies in the game's physics, the mask rule, the regions sent, and every RID freed
## at the end.
## The Bridge project sets no physics engine, so these run on Godot's default, GodotPhysics3D.

const BlockRegions := preload("res://addons/gdinmc_bridge/game/block_regions.gd")
const GameBlocks := preload("res://addons/gdinmc_bridge/game/game_blocks.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const BLOCK_LAYER := 1 << 31
## BLOCK_CELLS's shape id for a cell that holds no block any more.
const NO_BLOCK := -1
const RADIUS := 0.4
## Godot's physics lets a resting body sink this far into what holds it.
const REST_TOLERANCE := 0.03
const MAX_FRAMES := 600

var _connection: FakeConnection
var _blocks: GameBlocks


func after_test() -> void:
	if is_instance_valid(_blocks):
		_blocks.free()
	_blocks = null
	_connection = null


func test_a_ball_lands_on_a_block_and_falls_when_the_block_goes() -> void:
	_start()
	_cells([0, -1, 0, 0, 0, -3, 0, 0])
	var ball := _ball(Vector3(0.5, 2, 0.5))
	assert_bool(await _until(func() -> bool: return ball.sleeping)).is_true()
	assert_float(ball.position.y).is_equal_approx(RADIUS, REST_TOLERANCE)
	# Asleep, so only the wake makes it fall.
	_cells([0, -1, 0, NO_BLOCK])
	assert_bool(await _until(func() -> bool: return ball.position.y < -1 and ball.sleeping)).is_true()
	assert_float(ball.position.y).is_equal_approx(-2 + RADIUS, REST_TOLERANCE)


func test_a_ball_lands_on_a_block_where_the_cell_origin_puts_its_cell() -> void:
	_start()
	_placement(Vector3(-0.25, -0.625, -0.5))
	# Cell (0, -1, 0) spans the game's (-0.25, -1.625, -0.5) to (0.75, -0.625, 0.5).
	_cells([0, -1, 0, 0])
	var ball := _ball(Vector3(0.25, 2, 0))
	assert_bool(await _until(func() -> bool: return ball.sleeping)).is_true()
	assert_float(ball.position.y).is_equal_approx(-0.625 + RADIUS, REST_TOLERANCE)


func test_regions_and_paths_count_from_the_cell_origin() -> void:
	var cell_origin := Vector3(0.5, -0.5, 0.25)
	# Each where the body and ray of the tests without a cell origin are, moved by it, so their regions are those tests'.
	var ball := _ball(Vector3(0.5, 0.5, 0.5) + cell_origin)
	ball.freeze = true
	var ray: RayCast3D = _add(RayCast3D.new())
	ray.position = Vector3(20.5, 10, 0.5) + cell_origin
	ray.target_position = Vector3(0, -12, 0)
	_start()
	_placement(cell_origin)
	await _polls()
	var expected := PackedByteArray()
	GameProtocol.write_block_region(expected, 0, AABB(Vector3(-2, -2, -2), Vector3(5, 5, 5)), 0)
	var count := 1
	for piece in BlockRegions.pieces(Vector3(20.5, 10, 0.5), Vector3(20.5, -2, 0.5), 0.0):
		GameProtocol.write_block_region(expected, count,
				BlockRegions.along(Vector3(20.5, 10, 0.5), Vector3(20.5, -2, 0.5), 0.0, piece), 0)
		count += 1
	GameProtocol.finish_block_regions(expected, count)
	assert_array(_last_regions()).is_equal(expected)


func test_the_mask_rule_adds_layer_32_to_every_non_empty_mask_but_an_area3d_s() -> void:
	var body: RigidBody3D = _add(RigidBody3D.new())
	body.collision_mask = 5
	var none: StaticBody3D = _add(StaticBody3D.new())
	none.collision_mask = 0
	var area: Area3D = _add(Area3D.new())
	area.collision_mask = 3
	var ray: RayCast3D = _add(RayCast3D.new())
	_start()
	var late: CharacterBody3D = _add(CharacterBody3D.new())
	assert_int(body.collision_mask).is_equal(5 | BLOCK_LAYER)
	assert_int(none.collision_mask).is_zero()
	assert_int(area.collision_mask).is_equal(3)
	assert_int(ray.collision_mask).is_equal(1 | BLOCK_LAYER)
	assert_int(late.collision_mask).is_equal(1 | BLOCK_LAYER)
	# A mask set after the node came gets the layer at the next state poll.
	none.collision_mask = 2
	await _polls()
	assert_int(none.collision_mask).is_equal(2 | BLOCK_LAYER)
	assert_int(area.collision_mask).is_equal(3)


func test_soft_bodies_and_spring_arms_get_layer_32_unless_their_mask_is_0() -> void:
	var soft: SoftBody3D = _add(SoftBody3D.new())
	var still: SoftBody3D = _add(SoftBody3D.new())
	still.collision_mask = 0
	var arm: SpringArm3D = _add(SpringArm3D.new())
	var loose: SpringArm3D = _add(SpringArm3D.new())
	loose.collision_mask = 0
	_start()
	assert_int(soft.collision_mask).is_equal(1 | BLOCK_LAYER)
	assert_int(still.collision_mask).is_zero()
	assert_int(arm.collision_mask).is_equal(1 | BLOCK_LAYER)
	assert_int(loose.collision_mask).is_zero()


func test_rays_that_hit_a_block_or_the_owner_report_a_node() -> void:
	_start()
	_cells([0, -1, 0, 0])
	_owner(true, Vector3(3, 0.9, 0))
	var down: RayCast3D = _add(RayCast3D.new())
	down.position = Vector3(0.5, 2, 0.5)
	down.target_position = Vector3(0, -5, 0)
	var across: RayCast3D = _add(RayCast3D.new())
	across.position = Vector3(0, 1, 0)
	across.target_position = Vector3(6, 0, 0)
	await _frames(2)
	down.force_raycast_update()
	across.force_raycast_update()
	assert_object(down.get_collider()).is_same(_blocks)
	assert_str((across.get_collider() as Node).name).is_equal("MinecraftOwner")
	# A dead or spectating Owner leaves the game's space.
	_owner(false, Vector3(3, 0.9, 0))
	await _frames(2)
	across.force_raycast_update()
	assert_object(across.get_collider()).is_null()


func test_the_owner_moves_across_a_tick_and_snaps_past_the_teleport_distance() -> void:
	_start()
	_owner(true, Vector3(0, 0.9, 0))
	var owner: Node3D = _blocks.get_node(^"MinecraftOwner")
	assert_vector(owner.position).is_equal(Vector3(0, 0.9, 0))
	_owner(true, Vector3(1, 0.9, 0))
	# physics_frame comes before the frame's _physics_process, so the second one follows one step.
	await _frames(2)
	assert_float(owner.position.x).is_between(0.01, 0.99)
	await _frames(6)
	assert_vector(owner.position).is_equal(Vector3(1, 0.9, 0))
	_owner(true, Vector3(20, 0.9, 0))
	assert_vector(owner.position).is_equal(Vector3(20, 0.9, 0))


func test_the_owner_s_body_goes_to_its_lead() -> void:
	_start()
	_owner(true, Vector3(0, 0.9, 0), Vector3(0.25, 0.9, 0))
	assert_vector((_blocks.get_node(^"MinecraftOwner") as Node3D).position).is_equal(Vector3(0.25, 0.9, 0))


func test_moving_bodies_with_a_mask_send_their_regions() -> void:
	var ball := _ball(Vector3(0.5, 0.5, 0.5))
	ball.freeze = true
	var unmasked := _ball(Vector3(10, 10, 10))
	unmasked.collision_mask = 0
	var wall: StaticBody3D = _add(StaticBody3D.new())
	wall.add_child(_sphere())
	_start()
	await _polls()
	var regions := _connection.sent.filter(func(m: PackedByteArray) -> bool: return m[4] == GameProtocol.MessageType.BLOCK_REGIONS)
	assert_int(regions.size()).is_greater(0)
	var expected := PackedByteArray()
	GameProtocol.write_block_region(expected, 0, AABB(Vector3(-2, -2, -2), Vector3(5, 5, 5)), 0)
	GameProtocol.finish_block_regions(expected, 1)
	assert_array(_without_keys(regions[-1])).is_equal(expected)


func test_a_character_s_region_reaches_ahead_by_how_far_it_moves_not_by_its_velocity() -> void:
	# Stuck in blocks, a character whose script adds gravity every frame gains velocity but does not move.
	var stuck: CharacterBody3D = _add(CharacterBody3D.new())
	stuck.add_child(_sphere())
	stuck.position = Vector3(0.5, 0.5, 0.5)
	stuck.velocity = Vector3(0, -100, 0)
	var falling: CharacterBody3D = _add(CharacterBody3D.new())
	falling.add_child(_sphere())
	falling.position = Vector3(20.5, 50.5, 0.5)
	falling.velocity = Vector3(0, -40, 0)
	_start()
	for frame in 5:
		await get_tree().physics_frame
		falling.move_and_slide()
	await _polls()
	var regions := _last_regions()
	var at := GameProtocol.HEADER_BYTES + 4
	assert_int(regions.decode_s32(at + 16) - regions.decode_s32(at + 4)).is_equal(5)
	# At 40 units a second it looks 10 units further ahead on each side.
	at += GameProtocol.REGION_BYTES
	assert_int(regions.decode_s32(at + 16) - regions.decode_s32(at + 4)).is_greater_equal(25)


func test_an_answer_that_comes_late_makes_the_regions_reach_further_along_gravity() -> void:
	var body: CharacterBody3D = _add(CharacterBody3D.new())
	body.add_child(_sphere())
	body.position = Vector3(0.5, 0.5, 0.5)
	_start()
	await _polls()
	var at := GameProtocol.HEADER_BYTES + 4
	var low_before := _last_regions().decode_s32(at + 4)
	# Minecraft answers at least 0.4 seconds after the regions left, timed on Time.get_ticks_usec().
	OS.delay_msec(400)
	_cells([])
	var poll_seconds := 1.0 / GameBlocks.SceneTracker.STATE_POLLS_PER_SECOND
	assert_float(_blocks._lead_seconds).is_between(0.4 * GameBlocks.LEAD_MARGIN + poll_seconds, GameBlocks.MAX_LEAD_SECONDS)
	await _polls()
	# 9.8 / 2 * (0.55 ^ 2 - 0.25 ^ 2) is about 1.2 blocks further down, at the least.
	assert_int(_last_regions().decode_s32(at + 4)).is_less(low_before)
	# A quick answer next lowers the lead only a little.
	var lead := _blocks._lead_seconds
	_blocks._unanswered_since_usec = Time.get_ticks_usec()
	_cells([])
	assert_float(_blocks._lead_seconds).is_equal_approx(lead * GameBlocks.LEAD_DECAY, 0.001)


func test_enabled_rays_and_shape_casts_with_the_block_layer_send_their_paths() -> void:
	var ray: RayCast3D = _add(RayCast3D.new())
	ray.position = Vector3(20.5, 10, 0.5)
	ray.target_position = Vector3(0, -12, 0)
	var off: RayCast3D = _add(RayCast3D.new())
	off.position = Vector3(-20.5, 10, 0.5)
	off.enabled = false
	var unmasked: RayCast3D = _add(RayCast3D.new())
	unmasked.position = Vector3(0.5, 10, 20.5)
	unmasked.collision_mask = 0
	var cast: ShapeCast3D = _add(ShapeCast3D.new())
	cast.position = Vector3(0.5, 10, -20.5)
	cast.target_position = Vector3(0, -12, 0)
	cast.shape = BoxShape3D.new()
	_start()
	await _polls()
	# The cast's radius reaches the corners of its unit box.
	assert_array(_last_regions()).is_equal(_path_regions([[Vector3(20.5, 10, 0.5), Vector3(20.5, -2, 0.5), 0.0],
			[Vector3(0.5, 10, -20.5), Vector3(0.5, -2, -20.5), sqrt(0.75)]]))
	ray.enabled = false
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([[Vector3(0.5, 10, -20.5), Vector3(0.5, -2, -20.5), sqrt(0.75)]]))


func test_a_soft_body_sends_the_region_round_its_points() -> void:
	var soft := _cloth(Vector3(20.5, 5, 0.5))
	var still := _cloth(Vector3(-20.5, 5, 0.5))
	still.collision_mask = 0
	var off := _cloth(Vector3(0.5, 5, 20.5))
	off.process_mode = Node.PROCESS_MODE_DISABLED
	_add(SoftBody3D.new())
	# Pinned, so its points stay where the 1 by 1 plane starts.
	for point in 4:
		soft.set_point_pinned(point, true)
	_start()
	await _polls()
	var expected := PackedByteArray()
	GameProtocol.write_block_region(expected, 0, BlockRegions.region(AABB(Vector3(20, 5, 0), Vector3(1, 0, 1)), Vector3.ZERO,
			BlockRegions.BLOCK_LOOKAHEAD_SECONDS, Vector3.ZERO), 0)
	GameProtocol.finish_block_regions(expected, 1)
	assert_array(_last_regions()).is_equal(expected)


func test_a_falling_soft_body_s_region_reaches_ahead_by_its_speed() -> void:
	_cloth(Vector3(0.5, 50, 0.5))
	_start()
	await _seconds(1.0)
	var regions := _last_regions()
	var at := GameProtocol.HEADER_BYTES + 4
	# A flat cloth at rest asks for 5 cells or fewer from bottom to top. After a second's fall, at some 9 units a second,
	# it looks 2 units further ahead on each side.
	assert_int(regions.decode_s32(at + 16) - regions.decode_s32(at + 4)).is_greater_equal(8)


func test_spring_arms_with_the_block_layer_send_their_paths() -> void:
	var arm: SpringArm3D = _add(SpringArm3D.new())
	arm.position = Vector3(20.5, 10, 0.5)
	# A spring arm casts along its own +Z, here straight down.
	arm.rotation.x = PI / 2
	arm.spring_length = 12
	var boxed: SpringArm3D = _add(SpringArm3D.new())
	boxed.position = Vector3(0.5, 10, -20.5)
	boxed.rotation.x = PI / 2
	boxed.spring_length = 12
	boxed.shape = BoxShape3D.new()
	var loose: SpringArm3D = _add(SpringArm3D.new())
	loose.position = Vector3(0.5, 10, 20.5)
	loose.collision_mask = 0
	_start()
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([[Vector3(20.5, 10, 0.5), Vector3(20.5, -2, 0.5), 0.0],
			[Vector3(0.5, 10, -20.5), Vector3(0.5, -2, -20.5), sqrt(0.75)]]))


func test_a_path_a_script_asks_for_lasts_a_second_and_each_call_renews_it() -> void:
	_start()
	var from := Vector3(20.5, 10, 0.5)
	var to := Vector3(20.5, -2, 0.5)
	_blocks.need_path(from, to)
	await _seconds(0.5)
	assert_array(_last_regions()).is_equal(_path_regions([[from, to, 0.0]]))
	_blocks.need_path(from, to)
	# 1.2 seconds after the first call, so only the second keeps it.
	await _seconds(0.7)
	assert_array(_last_regions()).is_equal(_path_regions([[from, to, 0.0]]))
	await _seconds(0.6)
	assert_array(_last_regions()).is_equal(_path_regions([]))


func test_a_path_s_radius_holds_the_blocks_that_far_off_its_line() -> void:
	_start()
	var from := Vector3(20.5, 10, 0.5)
	var to := Vector3(20.5, -2, 0.5)
	_blocks.need_path(from, to, 2.0)
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([[from, to, 2.0]]))
	# The cell 2 blocks east of the line's middle.
	var off_the_line := AABB(Vector3(22, 4, 0), Vector3.ONE)
	var regions := _last_regions()
	var held := false
	for r in regions.decode_u32(GameProtocol.HEADER_BYTES):
		held = held or _region(regions, r).encloses(off_the_line)
	assert_bool(held).is_true()
	# A call near it takes its place and radius.
	_blocks.need_path(from, to)
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([[from, to, 0.0]]))


func test_a_ray_keeps_its_keys_when_a_body_before_it_goes() -> void:
	var ball := _ball(Vector3(0.5, 0.5, 0.5))
	ball.freeze = true
	var ray: RayCast3D = _add(RayCast3D.new())
	# Diagonal, so the ray is cut into several pieces.
	ray.position = Vector3(20.5, 30, 0.5)
	ray.target_position = Vector3(24, -24, 24)
	_start()
	await _polls()
	var keys := _keys(_connection.sent[-1])
	assert_int(keys.size()).is_greater(2)
	var distinct: Dictionary[int, bool] = {}
	for key in keys:
		distinct[key] = true
	assert_int(distinct.size()).is_equal(keys.size())
	get_tree().root.remove_child(ball)
	await _polls()
	assert_array(_keys(_connection.sent[-1])).is_equal(keys.slice(1))


func test_a_body_whose_subviewport_takes_a_world_of_its_own_loses_its_region_until_it_drops_it() -> void:
	var viewport: SubViewport = auto_free(SubViewport.new())
	get_tree().root.add_child(viewport)
	var ball := RigidBody3D.new()
	ball.add_child(_sphere())
	ball.position = Vector3(0.5, 0.5, 0.5)
	ball.freeze = true
	viewport.add_child(ball)
	_start()
	await _polls()
	var expected := PackedByteArray()
	GameProtocol.write_block_region(expected, 0, AABB(Vector3(-2, -2, -2), Vector3(5, 5, 5)), 0)
	GameProtocol.finish_block_regions(expected, 1)
	assert_array(_last_regions()).is_equal(expected)
	viewport.own_world_3d = true
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([]))
	viewport.own_world_3d = false
	await _polls()
	assert_array(_last_regions()).is_equal(expected)


func test_soft_bodies_fall_through_blocks_on_every_engine_but_jolt_and_dummy() -> void:
	assert_bool(GameBlocks.soft_bodies_fall_through("DEFAULT")).is_true()
	assert_bool(GameBlocks.soft_bodies_fall_through("GodotPhysics3D")).is_true()
	assert_bool(GameBlocks.soft_bodies_fall_through("Jolt Physics")).is_false()
	assert_bool(GameBlocks.soft_bodies_fall_through("Dummy")).is_false()


func test_a_call_near_a_path_moves_it_and_a_call_far_from_it_adds_another() -> void:
	_start()
	_blocks.need_path(Vector3(20.5, 10, 0.5), Vector3(20.5, -2, 0.5))
	_blocks.need_path(Vector3(21, 10, 0.5), Vector3(21, -2, 0.5))
	_blocks.need_path(Vector3(30.5, 10, 0.5), Vector3(30.5, -2, 0.5))
	await _polls()
	assert_array(_last_regions()).is_equal(_path_regions([[Vector3(30.5, 10, 0.5), Vector3(30.5, -2, 0.5), 0.0],
			[Vector3(21, 10, 0.5), Vector3(21, -2, 0.5), 0.0]]))


func test_a_backlog_holds_regions_back_and_the_next_poll_sends_the_newest() -> void:
	var ball := _ball(Vector3(0.5, 0.5, 0.5))
	ball.freeze = true
	_start()
	_connection.stuck = true
	await _polls()
	ball.position = Vector3(10.5, 0.5, 0.5)
	await _polls()
	assert_array(_connection.sent).is_empty()
	_connection.stuck = false
	await _polls()
	var expected := PackedByteArray()
	GameProtocol.write_block_region(expected, 0, AABB(Vector3(8, -2, -2), Vector3(5, 5, 5)), 0)
	GameProtocol.finish_block_regions(expected, 1)
	assert_array(_connection.sent.map(_without_keys)).is_equal([expected])


## Freed RIDs answer GodotPhysics3D's queries with its error values, so each one the test reached through a ray is checked.
## The errors they print are expected.
func test_leaving_the_tree_frees_every_physics_rid() -> void:
	_start()
	_cells([0, -1, 0, 0, 2, -1, 0, 1])
	_owner(true, Vector3(5, 0.9, 0))
	await _frames(2)
	var bodies: Array[RID] = [_hit(Vector3(0.5, 2, 0.5), Vector3.DOWN), _hit(Vector3(2.5, 2, 0.5), Vector3.DOWN),
			_hit(Vector3(5, 3, 0), Vector3.DOWN)]
	var shapes: Array[RID] = []
	for body in bodies:
		assert_int(PhysicsServer3D.body_get_shape_count(body)).is_greater(0)
		shapes.append(PhysicsServer3D.body_get_shape(body, 0))
	# One cell's body goes to the pool, which is freed too.
	_cells([2, -1, 0, NO_BLOCK])
	get_tree().root.remove_child(_blocks)
	for body in bodies:
		assert_int(PhysicsServer3D.body_get_shape_count(body)).is_equal(-1)
	for shape in shapes:
		assert_int(PhysicsServer3D.shape_get_type(shape)).is_equal(PhysicsServer3D.SHAPE_CUSTOM)


func _start() -> void:
	_connection = FakeConnection.new()
	_blocks = GameBlocks.new(_connection)
	get_tree().root.add_child(_blocks)
	var shapes: Dictionary[int, PackedFloat32Array] = {
		0: PackedFloat32Array([0, 0, 0, 1, 1, 1]),
		1: PackedFloat32Array([0, 0, 0, 1, 0.5, 1]),
	}
	_blocks.take({&"type": GameProtocol.MessageType.BLOCK_SHAPES, &"shapes": shapes})


## Hands the blocks a PLACEMENT whose cells' corner sits at [param cell_origin] in the game's space.
func _placement(cell_origin: Vector3) -> void:
	_blocks.take({&"type": GameProtocol.MessageType.PLACEMENT, &"corner": Vector3i.ZERO, &"cell_origin": cell_origin,
			&"turns": 2})


func _cells(cells: Array[int]) -> void:
	_blocks.take({&"type": GameProtocol.MessageType.BLOCK_CELLS, &"cells": PackedInt32Array(cells)})


func _owner(present: bool, centre: Vector3, lead: Vector3 = centre) -> void:
	var size := Vector3(0.6, 1.8, 0.6)
	_blocks.take({&"type": GameProtocol.MessageType.OWNER, &"present": present, &"box": AABB(centre - size / 2, size),
			&"lead": lead})


func _ball(at: Vector3) -> RigidBody3D:
	var ball: RigidBody3D = auto_free(RigidBody3D.new())
	ball.add_child(_sphere())
	ball.position = at
	get_tree().root.add_child(ball)
	return ball


## A soft 1 by 1 plane centred at [param at], with a point at each corner.
func _cloth(at: Vector3) -> SoftBody3D:
	var plane := PlaneMesh.new()
	plane.size = Vector2.ONE
	var cloth := SoftBody3D.new()
	cloth.mesh = plane
	cloth.position = at
	return _add(cloth)


func _sphere() -> CollisionShape3D:
	var shape := CollisionShape3D.new()
	var sphere := SphereShape3D.new()
	sphere.radius = RADIUS
	shape.shape = sphere
	return shape


func _add(node: Node3D) -> Node3D:
	get_tree().root.add_child(auto_free(node))
	return node


## The body a ray from [param from] along [param direction] hits first, on layer 32.
func _hit(from: Vector3, direction: Vector3) -> RID:
	var query := PhysicsRayQueryParameters3D.create(from, from + direction * 10, BLOCK_LAYER)
	return _blocks.get_world_3d().direct_space_state.intersect_ray(query).get(&"rid", RID())


## The last BLOCK_REGIONS sent, with its keys 0 as the expected regions write them.
func _last_regions() -> PackedByteArray:
	var regions := _connection.sent.filter(func(m: PackedByteArray) -> bool: return m[4] == GameProtocol.MessageType.BLOCK_REGIONS)
	return _without_keys(regions[-1]) if not regions.is_empty() else PackedByteArray()


func _without_keys(regions: PackedByteArray) -> PackedByteArray:
	var copy := regions.duplicate()
	for r in copy.decode_u32(GameProtocol.HEADER_BYTES):
		copy.encode_u32(GameProtocol.HEADER_BYTES + 4 + r * GameProtocol.REGION_BYTES + 24, 0)
	return copy


func _keys(regions: PackedByteArray) -> PackedInt64Array:
	var keys := PackedInt64Array()
	for r in regions.decode_u32(GameProtocol.HEADER_BYTES):
		keys.push_back(regions.decode_u32(GameProtocol.HEADER_BYTES + 4 + r * GameProtocol.REGION_BYTES + 24))
	return keys


func _region(regions: PackedByteArray, r: int) -> AABB:
	var at := GameProtocol.HEADER_BYTES + 4 + r * GameProtocol.REGION_BYTES
	var low := Vector3(regions.decode_s32(at), regions.decode_s32(at + 4), regions.decode_s32(at + 8))
	return AABB(low, Vector3(regions.decode_s32(at + 12), regions.decode_s32(at + 16), regions.decode_s32(at + 20)) - low)


## The BLOCK_REGIONS of [param paths], each a from, a to and a radius.
func _path_regions(paths: Array) -> PackedByteArray:
	var bytes := PackedByteArray()
	var count := 0
	for path: Array in paths:
		for piece in BlockRegions.pieces(path[0], path[1], path[2]):
			GameProtocol.write_block_region(bytes, count, BlockRegions.along(path[0], path[1], path[2], piece), 0)
			count += 1
	GameProtocol.finish_block_regions(bytes, count)
	return bytes


## Waits two polls' time, so at least one poll runs after the call.
func _polls() -> void:
	await _seconds(2.0 / GameBlocks.SceneTracker.STATE_POLLS_PER_SECOND)


## Waits on the clock the polls and paths run on. Neither a timer nor a count of physics frames does: Godot smooths the process
## delta, so game time can run twice as fast as real time, and one slow frame runs several physics steps before any process.
func _seconds(seconds: float) -> void:
	var until := Time.get_ticks_usec() + int(seconds * 1000000)
	while Time.get_ticks_usec() < until:
		await get_tree().process_frame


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


class FakeConnection extends "res://addons/gdinmc_bridge/game/game_connection.gd":
	var sent: Array[PackedByteArray] = []
	## A Minecraft that reads too slowly.
	var stuck := false

	func backlogged() -> bool:
		return stuck

	func send(bytes: PackedByteArray) -> void:
		sent.append(bytes.duplicate())
