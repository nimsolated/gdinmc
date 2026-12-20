extends StaticBody3D

## Minecraft's blocks in the game, and the Owner's body (ADR 0006). This sends the regions round the
## game's moving bodies and soft bodies and along its rays, shape casts, spring arms and the paths scripts ask for,
## Minecraft sends the blocks in them as cells, and each cell becomes a static body
## made through the PhysicsServer3D on layer 32. The cells count from the block corner that PLACEMENT, which comes
## before any block, puts in the game's space, so they line up with Minecraft's blocks wherever the game's origin is.
## A ray or a slide that hits a block reports this node,
## and one that hits the Owner reports its child, so get_collider() is never null. The child is the Owner's
## handle's body, and Minecraft.get_entity_from leads from it to the handle. Owns every RID it
## makes and frees them all when it leaves the tree. Starts after WELCOME.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const BlockRegions := preload("block_regions.gd")
const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const SceneTracker := preload("scene_tracker.gd")

## Layer 32. Blocks and the Owner are on it, and every non-empty collision mask but an Area3D's gets it.
const BLOCK_LAYER := 1 << 31
## A longer jump of the Owner, as a teleport, snaps rather than sweeps through the game's bodies.
const TELEPORT_BLOCKS := 8.0
## Minecraft's client tick, which OWNER comes at.
const TICK_SECONDS := 0.05
## How long a path a script asks for keeps its blocks after the last call.
const PATH_KEPT_USEC := 1000000
## [P] How long the game's first physics frame waits for the blocks round its bodies, in milliseconds.
const FIRST_BLOCKS_WAIT_MSEC := 5000
## [P] The longest lead a region keeps, however slowly Minecraft answers.
const MAX_LEAD_SECONDS := 2.0
## How much longer than the last answer took the lead allows, and how fast it shrinks back, answer by answer.
const LEAD_MARGIN := 1.25
const LEAD_DECAY := 0.98

var _connection: GameConnection
var _space: RID
## Where the cells' corner sits in the game's space: cell (0, 0, 0) spans from it to it plus one.
var _cell_origin := Vector3.ZERO
## Per shape id from Minecraft, its boxes: a box shape shared by size, then the box's place in the cell.
var _shapes: Dictionary[int, Array] = {}
var _box_shapes: Dictionary[Vector3, RID] = {}
var _cells: Dictionary[Vector3i, RID] = {}
## Bodies of cells that went, out of the space and without shapes, for the next cells to take.
var _pool: Array[RID] = []
var _owner := AnimatableBody3D.new()
var _owner_body: RID
var _owner_shape: RID
var _owner_present := false
var _owner_size := Vector3.ZERO
## The Owner's body moves from _owner_from to _owner_to across one tick.
var _owner_from := Vector3.ZERO
var _owner_to := Vector3.ZERO
var _owner_seconds := TICK_SECONDS
## Every node the mask rule could apply to, by instance id, in any World3D: a SubViewport can take or drop a world of
## its own at any time, so each poll checks that the node is in the root's.
var _masked := PackedInt64Array()
## Whether a soft body in the root's world was seen, which warns once on an engine it falls through blocks on.
var _saw_a_soft_body := false
## Each soft body's centre at the last poll, by instance id, for its speed, which the physics server does not give.
var _soft_centres: Dictionary[int, Vector3] = {}
## The paths scripts asked for: from and to of each, its radius, the number its keys come from, and when it ends in
## Time.get_ticks_usec().
var _paths := PackedVector3Array()
var _path_radii := PackedFloat32Array()
var _path_numbers := PackedInt64Array()
var _path_ends := PackedInt64Array()
var _next_path_number := 0
## The BLOCK_REGIONS being written and the one last sent, with the node each region is for. They swap when they differ.
var _regions := PackedByteArray()
var _region_bodies := PackedInt64Array()
var _sent_regions := PackedByteArray()
var _sent_region_bodies := PackedInt64Array()
var _sent_region_count := 0
var _next_poll_usec := 0
## How long Minecraft is expected to take to answer regions, measured on its answers. It answers each regions it takes,
## even when they hold no block.
var _lead_seconds := BlockRegions.BLOCK_LOOKAHEAD_SECONDS
## When the oldest regions Minecraft has not answered yet left, in Time.get_ticks_usec(), or -1.
var _unanswered_since_usec := -1
## The project's gravity, which a body's region reaches along by how far it falls in the lead.
var _gravity := Vector3.ZERO


func _init(connection: GameConnection) -> void:
	_connection = connection
	# [P] Both node names are placeholders the owner has not given.
	name = "MinecraftBlocks"
	_owner.name = "MinecraftOwner"
	# Moved by setting its place, which a synced AnimatableBody3D would take back until the next physics step.
	_owner.sync_to_physics = false
	for body: CollisionObject3D in [self, _owner]:
		body.collision_layer = BLOCK_LAYER
		body.collision_mask = 0
	add_child(_owner)


func _enter_tree() -> void:
	_space = get_world_3d().space
	# shortcut: an Area3D's gravity is left out, so a body it pulls harder reaches only the project's fall; add it if a game needs it.
	var strength: float = ProjectSettings.get_setting("physics/3d/default_gravity")
	var direction: Vector3 = ProjectSettings.get_setting("physics/3d/default_gravity_vector")
	_gravity = direction * strength
	_owner_shape = PhysicsServer3D.box_shape_create()
	_owner_body = _new_body(PhysicsServer3D.BODY_MODE_KINEMATIC, _owner)
	PhysicsServer3D.body_add_shape(_owner_body, _owner_shape)


## After the children entered the tree, so the first pass meets none outside it.
func _ready() -> void:
	get_tree().node_added.connect(_on_node_added)
	for node in get_tree().root.find_children("*", "Node3D", true, false):
		_on_node_added(node)
	# physics_frame comes before any node's _physics_process and the first physics step.
	get_tree().physics_frame.connect(_wait_for_the_first_blocks, CONNECT_ONE_SHOT)


func _exit_tree() -> void:
	get_tree().node_added.disconnect(_on_node_added)
	for body: RID in _cells.values():
		PhysicsServer3D.free_rid(body)
	for body in _pool:
		PhysicsServer3D.free_rid(body)
	PhysicsServer3D.free_rid(_owner_body)
	for shape: RID in _box_shapes.values():
		PhysicsServer3D.free_rid(shape)
	PhysicsServer3D.free_rid(_owner_shape)
	_cells.clear()
	_pool.clear()
	_box_shapes.clear()
	_shapes.clear()
	_owner_present = false


## Takes a message Minecraft sent about the placement, blocks or the Owner.
func take(message: Dictionary) -> void:
	match message[&"type"]:
		GameProtocol.MessageType.PLACEMENT:
			_cell_origin = message[&"cell_origin"]
		GameProtocol.MessageType.BLOCK_SHAPES:
			var shapes: Dictionary[int, PackedFloat32Array] = message[&"shapes"]
			for id in shapes:
				_add_shape(id, shapes[id])
		GameProtocol.MessageType.BLOCK_CELLS:
			_time_the_answer()
			_set_cells(message[&"cells"])
		GameProtocol.MessageType.OWNER:
			_move_owner(message[&"present"], message[&"box"], message[&"lead"])


## Ties the Owner's node and the Owner's [param handle] both ways: the handle's body is the node, and a hit on the node
## leads to the handle.
func tie_owner(handle: MinecraftEntity) -> void:
	handle._body = _owner
	_owner.set_meta(MinecraftEntity._BODY_META, handle)


## Wakes the rigid bodies and soft bodies asleep in a region that touches [param box], round a Minecraft Entity's body
## that came, moved, changed size or goes.
func wake_round(box: AABB) -> void:
	var in_cells := _in_cells(box)
	for r in _sent_region_count:
		var sleeper := _sleeper(r)
		if sleeper != null and _sent_region(r).intersects(in_cells):
			_wake_up(sleeper)


## Keeps the blocks within [param radius] of the path from [param from] to [param to] for PATH_KEPT_USEC from now. A
## path within PATH_MARGIN of an earlier one at both ends takes its place and radius, so a caller that moves keeps one
## path, not one per call, and Minecraft reads only what its boxes add.
func need_path(from: Vector3, to: Vector3, radius: float = 0.0) -> void:
	var end := Time.get_ticks_usec() + PATH_KEPT_USEC
	for p in _path_ends.size():
		if _paths[p * 2].distance_to(from) <= BlockRegions.PATH_MARGIN \
				and _paths[p * 2 + 1].distance_to(to) <= BlockRegions.PATH_MARGIN:
			_paths[p * 2] = from
			_paths[p * 2 + 1] = to
			_path_radii[p] = radius
			_path_ends[p] = end
			return
	_paths.push_back(from)
	_paths.push_back(to)
	_path_radii.push_back(radius)
	_path_numbers.push_back(_next_path_number)
	_next_path_number += 1
	_path_ends.push_back(end)


## Sends the regions round the game's bodies and waits for their blocks before anything moves, so no body falls through
## a floor that has not come yet. On a slow Minecraft the first blocks can come over a second after Play. That first
## answer times Minecraft, so the regions go again with that lead, which can reach a floor far under a body, and the
## game waits for those blocks too.
func _wait_for_the_first_blocks() -> void:
	_poll()
	if _sent_region_count == 0:
		return
	var give_up_at := Time.get_ticks_msec() + FIRST_BLOCKS_WAIT_MSEC
	_wait_for_the_answer(give_up_at)
	_poll()
	_wait_for_the_answer(give_up_at)
	if _unanswered_since_usec >= 0 and not _connection.is_lost():
		push_warning("GDinMC: Minecraft's first blocks did not come in %d ms, so the game's bodies may fall through them"
				% FIRST_BLOCKS_WAIT_MSEC)


func _wait_for_the_answer(give_up_at: int) -> void:
	while _unanswered_since_usec >= 0 and not _connection.is_lost() and Time.get_ticks_msec() < give_up_at:
		_connection.poll()
		OS.delay_msec(1)


## Times the regions a BLOCK_CELLS answers from the oldest of them, and leads by that with room to spare. A slower answer
## raises the lead at once, and faster ones lower it slowly, so one quick answer does not drop the floor from a region.
func _time_the_answer() -> void:
	if _unanswered_since_usec < 0:
		return
	var seconds := (Time.get_ticks_usec() - _unanswered_since_usec) / 1000000.0
	_unanswered_since_usec = -1
	var poll_seconds := 1.0 / SceneTracker.STATE_POLLS_PER_SECOND
	_lead_seconds = clampf(maxf(seconds * LEAD_MARGIN + poll_seconds, _lead_seconds * LEAD_DECAY),
			BlockRegions.BLOCK_LOOKAHEAD_SECONDS, MAX_LEAD_SECONDS)


func _process(_delta: float) -> void:
	var now := Time.get_ticks_usec()
	if now >= _next_poll_usec:
		_next_poll_usec = now + 1000000 / SceneTracker.STATE_POLLS_PER_SECOND
		_poll()


func _physics_process(delta: float) -> void:
	if not _owner_present or _owner_seconds >= TICK_SECONDS:
		return
	_owner_seconds = minf(_owner_seconds + delta, TICK_SECONDS)
	_place_owner(_owner_from.lerp(_owner_to, _owner_seconds / TICK_SECONDS))


func _on_node_added(node: Node) -> void:
	# A SoftBody3D is no PhysicsBody3D, and a SpringArm3D casts like a RayCast3D.
	if (node is PhysicsBody3D or node is SoftBody3D or node is CSGShape3D or node is GridMap or node is RayCast3D \
			or node is ShapeCast3D or node is SpringArm3D) and not _masked.has(node.get_instance_id()):
		_masked.push_back(node.get_instance_id())
		if (node as Node3D).get_world_3d() == get_world_3d():
			_apply_mask(node as Node3D)


## The mask rule: blocks are solid to whatever collides with anything. Masks of 0 and Area3D are left alone.
func _apply_mask(node: Node3D) -> void:
	if node is CSGShape3D and not (node as CSGShape3D).use_collision:
		return
	var mask: int = node.get(&"collision_mask")
	if mask != 0 and (mask & BLOCK_LAYER) == 0:
		node.set(&"collision_mask", mask | BLOCK_LAYER)


## The mask rule again, for masks set after a node came, and the regions of the bodies and soft bodies that blocks move,
## then along the rays, shape casts, spring arms and paths that blocks stop.
func _poll() -> void:
	var world := get_world_3d()
	var count := 0
	var i := 0
	while i < _masked.size():
		var node := instance_from_id(_masked[i]) as Node3D
		if node == null or not node.is_inside_tree():
			_soft_centres.erase(_masked[i])
			_masked.remove_at(i)
			continue
		i += 1
		if node.get_world_3d() != world:
			continue
		_apply_mask(node)
		if (node is RigidBody3D or node is CharacterBody3D) and (node as CollisionObject3D).collision_mask != 0:
			# A character's real velocity: stuck in blocks, one whose script adds gravity every frame gains velocity without
			# moving, and its region would grow until it took every cell Minecraft sends.
			var velocity: Vector3 = (node as RigidBody3D).linear_velocity if node is RigidBody3D \
					else (node as CharacterBody3D).get_real_velocity()
			# A frozen rigid body does not fall, and a character's script usually pulls it by the project's gravity.
			var fall := _gravity
			if node is RigidBody3D:
				fall = Vector3.ZERO if (node as RigidBody3D).freeze else _gravity * (node as RigidBody3D).gravity_scale
			var region := BlockRegions.region(_in_cells(_bounds(node as CollisionObject3D)), velocity, _lead_seconds, fall)
			_write_region(count, region, node.get_instance_id(), _region_key(node.get_instance_id(), 0))
			count += 1
		elif node is SoftBody3D and (node as SoftBody3D).collision_mask != 0 and _simulates(node as SoftBody3D):
			if not _saw_a_soft_body:
				_saw_a_soft_body = true
				if soft_bodies_fall_through(ProjectSettings.get_setting(&"physics/3d/physics_engine")):
					push_warning(("GDinMC: %s, a SoftBody3D, falls through Minecraft's blocks on GodotPhysics3D, the 3D physics "
							+ "engine of this project (godotengine/godot#112027). Set physics/3d/physics_engine to Jolt Physics "
							+ "for soft bodies to rest on blocks.") % node.name)
			# The points' bounds: a simulating soft body's node stays at the origin and its mesh at rest.
			var bounds := PhysicsServer3D.soft_body_get_bounds((node as SoftBody3D).get_physics_rid())
			var id := node.get_instance_id()
			var centre := bounds.get_center()
			var last: Vector3 = _soft_centres.get(id, centre)
			_soft_centres[id] = centre
			var velocity := (centre - last) * SceneTracker.STATE_POLLS_PER_SECOND
			_write_region(count, BlockRegions.region(_in_cells(bounds), velocity, _lead_seconds, _gravity), id,
					_region_key(id, 0))
			count += 1
	# After every body's, so past the cell cap a ray loses its blocks before a body does.
	for id in _masked:
		var node := instance_from_id(id) as Node3D
		if node.get_world_3d() != world:
			continue
		if node is RayCast3D:
			var ray := node as RayCast3D
			if ray.enabled and ray.collide_with_bodies and (ray.collision_mask & BLOCK_LAYER) != 0:
				count = _write_path(count, ray.global_position, ray.to_global(ray.target_position), 0.0, id, id)
		elif node is ShapeCast3D:
			var cast := node as ShapeCast3D
			if cast.enabled and cast.collide_with_bodies and (cast.collision_mask & BLOCK_LAYER) != 0 and cast.shape != null:
				count = _write_path(count, cast.global_position, cast.to_global(cast.target_position),
						_reach(cast, cast.shape), id, id)
		elif node is SpringArm3D:
			var arm := node as SpringArm3D
			if (arm.collision_mask & BLOCK_LAYER) != 0:
				# It casts along its own +Z. With no shape it casts a ray, or its Camera3D child's near-plane pyramid.
				# shortcut: that pyramid counts as a ray, which PATH_MARGIN covers for a near plane under about half a block; reach
				# its corners if a game needs a camera with a larger near.
				count = _write_path(count, arm.global_position, arm.to_global(Vector3(0, 0, arm.spring_length)),
						_reach(arm, arm.shape) if arm.shape != null else 0.0, id, id)
	var now := Time.get_ticks_usec()
	# Backwards, so a path that ended is removed without skipping the next.
	for p in range(_path_ends.size() - 1, -1, -1):
		if _path_ends[p] <= now:
			_path_ends.remove_at(p)
			_path_numbers.remove_at(p)
			_path_radii.remove_at(p)
			_paths.remove_at(p * 2 + 1)
			_paths.remove_at(p * 2)
		else:
			count = _write_path(count, _paths[p * 2], _paths[p * 2 + 1], _path_radii[p], 0, _path_numbers[p])
	GameProtocol.finish_block_regions(_regions, count)
	# While Minecraft reads too slowly, the next poll compares with what was last sent and sends the newest regions.
	if _regions == _sent_regions or _connection.backlogged():
		return
	var regions := _sent_regions
	_sent_regions = _regions
	_regions = regions
	var bodies := _sent_region_bodies
	_sent_region_bodies = _region_bodies
	_region_bodies = bodies
	_sent_region_count = count
	if _unanswered_since_usec < 0:
		_unanswered_since_usec = Time.get_ticks_usec()
	_connection.send(_sent_regions)


## Whether a SoftBody3D falls through static bodies, blocks among them, on the 3D physics engine [param engine_setting]
## names, as physics/3d/physics_engine does. In Godot 4.8 it does on GodotPhysics3D, which DEFAULT is, and rests on Jolt
## Physics. Dummy moves nothing.
static func soft_bodies_fall_through(engine_setting: String) -> bool:
	return engine_setting != "Jolt Physics" and engine_setting != "Dummy"


## Region [param index] of the BLOCK_REGIONS being written, its key, and the node it is for.
func _write_region(index: int, region: AABB, node_id: int, key: int) -> void:
	GameProtocol.write_block_region(_regions, index, region, key)
	if index == _region_bodies.size():
		_region_bodies.push_back(0)
	_region_bodies[index] = node_id


## Writes the regions along a path from region [param count] on, keyed by [param source] and the piece, and returns the
## count after them.
func _write_path(count: int, from: Vector3, to: Vector3, radius: float, node_id: int, source: int) -> int:
	from -= _cell_origin
	to -= _cell_origin
	for piece in BlockRegions.pieces(from, to, radius):
		_write_region(count, BlockRegions.along(from, to, radius, piece), node_id, _region_key(source, piece))
		count += 1
	return count


## A region's u32 key, for piece [param piece] of what [param source] names: a node's instance id, or a script path's
## number. Two that meet cost Minecraft extra reads and never wrong blocks.
static func _region_key(source: int, piece: int) -> int:
	return ((source ^ (source >> 32)) + piece * 0x9E3779B1) & 0xFFFFFFFF


## How far [param shape] cast from [param node] reaches from the path: the farthest corner of the shape's box from the
## node's origin, turned and scaled as the node is.
func _reach(node: Node3D, shape: Shape3D) -> float:
	var box := Transform3D(node.global_basis, Vector3.ZERO) * shape.get_debug_mesh().get_aabb()
	return box.position.abs().max(box.end.abs()).length()


## Whether the physics server holds the soft body's points: it has a mesh and is not disabled with DISABLE_MODE_REMOVE.
## Jolt prints an error for the bounds of one without, and GodotPhysics3D gives an empty box at the origin.
func _simulates(soft: SoftBody3D) -> bool:
	if soft.mesh == null:
		return false
	if soft.disable_mode == SoftBody3D.DISABLE_MODE_KEEP_ACTIVE:
		return true
	# Node.is_enabled() is not in the script API: the first process mode up the tree that is not INHERIT decides.
	var node: Node = soft
	while node != null and node.process_mode == PROCESS_MODE_INHERIT:
		node = node.get_parent()
	return node == null or node.process_mode != PROCESS_MODE_DISABLED


## The box round the body's collision shapes. A shape's own box comes from its debug mesh, which Godot keeps
## until the shape changes.
## shortcut: get_shape_owners() makes an array per body at every poll; keep each body's shapes if a profile shows it.
func _bounds(body: CollisionObject3D) -> AABB:
	var bounds := AABB(body.global_position, Vector3.ZERO)
	var first := true
	for owner_id in body.get_shape_owners():
		if body.is_shape_owner_disabled(owner_id):
			continue
		var place := body.global_transform * body.shape_owner_get_transform(owner_id)
		for s in body.shape_owner_get_shape_count(owner_id):
			var box := place * body.shape_owner_get_shape(owner_id, s).get_debug_mesh().get_aabb()
			bounds = box if first else bounds.merge(box)
			first = false
	return bounds


func _add_shape(id: int, boxes: PackedFloat32Array) -> void:
	var parts := []
	for at in range(0, boxes.size(), 6):
		var low := Vector3(boxes[at], boxes[at + 1], boxes[at + 2])
		var size := Vector3(boxes[at + 3], boxes[at + 4], boxes[at + 5]) - low
		parts.append(_box_shape(size))
		parts.append(Transform3D(Basis.IDENTITY, low + size / 2))
	_shapes[id] = parts


func _box_shape(size: Vector3) -> RID:
	var shape: RID = _box_shapes.get(size, RID())
	if not shape.is_valid():
		shape = PhysicsServer3D.box_shape_create()
		PhysicsServer3D.shape_set_data(shape, size / 2)
		_box_shapes[size] = shape
	return shape


func _set_cells(cells: PackedInt32Array) -> void:
	for at in range(0, cells.size(), 4):
		_set_cell(Vector3i(cells[at], cells[at + 1], cells[at + 2]), cells[at + 3])
	_wake(cells)


func _set_cell(cell: Vector3i, shape_id: int) -> void:
	var body: RID = _cells.get(cell, RID())
	var parts: Array = _shapes.get(shape_id, [])
	if body.is_valid():
		PhysicsServer3D.body_clear_shapes(body)
		if parts.is_empty():
			# No block any more, or a shape this game never got.
			_cells.erase(cell)
			PhysicsServer3D.body_set_space(body, RID())
			_pool.push_back(body)
			return
	elif parts.is_empty():
		return
	else:
		body = _pool.pop_back() if not _pool.is_empty() else _new_body(PhysicsServer3D.BODY_MODE_STATIC, self)
		_cells[cell] = body
		PhysicsServer3D.body_set_state(body, PhysicsServer3D.BODY_STATE_TRANSFORM,
				Transform3D(Basis.IDENTITY, Vector3(cell) + _cell_origin))
		PhysicsServer3D.body_set_space(body, _space)
	for at in range(0, parts.size(), 2):
		PhysicsServer3D.body_add_shape(body, parts[at], parts[at + 1])


## A rigid body asleep on a block stays asleep when the block goes, in both physics engines, and so does a soft body in
## Jolt, so a changed cell wakes the rigid bodies and soft bodies whose region holds it.
func _wake(cells: PackedInt32Array) -> void:
	for r in _sent_region_count:
		var sleeper := _sleeper(r)
		if sleeper == null:
			continue
		var region := _sent_region(r)
		for c in range(0, cells.size(), 4):
			# The cell's centre, so a cell that only touches the region is not in it.
			if region.has_point(Vector3(cells[c] + 0.5, cells[c + 1] + 0.5, cells[c + 2] + 0.5)):
				_wake_up(sleeper)
				break


## The rigid body asleep or the soft body that region [param r] was last sent for, or null.
func _sleeper(r: int) -> Node:
	var node := instance_from_id(_sent_region_bodies[r])
	if node is RigidBody3D and (node as RigidBody3D).sleeping or node is SoftBody3D and _simulates(node as SoftBody3D):
		return node
	return null


## Wakes a node _sleeper gave.
static func _wake_up(sleeper: Node) -> void:
	if sleeper is RigidBody3D:
		(sleeper as RigidBody3D).sleeping = false
	else:
		# Any impulse wakes a Jolt soft body, whose sleep the script API does not reach. GodotPhysics3D's never sleep.
		(sleeper as SoftBody3D).apply_central_impulse(Vector3.ZERO)


## [param box] in the game's space moved into cells, as the regions are.
func _in_cells(box: AABB) -> AABB:
	return AABB(box.position - _cell_origin, box.size)


## Region [param r] of the last BLOCK_REGIONS sent, in cells.
func _sent_region(r: int) -> AABB:
	var at := GameProtocol.HEADER_BYTES + 4 + r * GameProtocol.REGION_BYTES
	var low := Vector3(_sent_regions.decode_s32(at), _sent_regions.decode_s32(at + 4), _sent_regions.decode_s32(at + 8))
	var high := Vector3(_sent_regions.decode_s32(at + 12), _sent_regions.decode_s32(at + 16), _sent_regions.decode_s32(at + 20))
	return AABB(low, high - low)


## The box gives the body's size and [param lead] its place: the box's centre, but ahead of it while the Owner
## pushes a moving rigid body, so the body pushes it out of the Owner's way.
func _move_owner(present: bool, box: AABB, lead: Vector3) -> void:
	if not present:
		if _owner_present:
			_owner_present = false
			PhysicsServer3D.body_set_space(_owner_body, RID())
		return
	if box.size != _owner_size:
		_owner_size = box.size
		PhysicsServer3D.shape_set_data(_owner_shape, box.size / 2)
	var now := _owner_from.lerp(_owner_to, _owner_seconds / TICK_SECONDS)
	if not _owner_present or now.distance_to(lead) > TELEPORT_BLOCKS:
		now = lead
		_place_owner(lead)
	if not _owner_present:
		_owner_present = true
		PhysicsServer3D.body_set_space(_owner_body, _space)
	_owner_from = now
	_owner_to = lead
	_owner_seconds = 0.0


func _place_owner(at: Vector3) -> void:
	PhysicsServer3D.body_set_state(_owner_body, PhysicsServer3D.BODY_STATE_TRANSFORM, Transform3D(Basis.IDENTITY, at))
	# So a game that asks the collider where the Owner is gets the Owner's place.
	_owner.position = at


func _new_body(mode: PhysicsServer3D.BodyMode, node: Node) -> RID:
	var body := PhysicsServer3D.body_create()
	PhysicsServer3D.body_set_mode(body, mode)
	PhysicsServer3D.body_set_collision_layer(body, BLOCK_LAYER)
	PhysicsServer3D.body_set_collision_mask(body, 0)
	PhysicsServer3D.body_attach_object_instance_id(body, node.get_instance_id())
	return body
