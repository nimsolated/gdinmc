extends StaticBody3D

## Minecraft's blocks in the game, and the Owner's body (ADR 0006). This sends the regions round the
## game's moving bodies, Minecraft sends the blocks in them as cells, and each cell becomes a static body
## made through the PhysicsServer3D on layer 32. A ray or a slide that hits a block reports this node,
## and one that hits the Owner reports its child, so get_collider() is never null. Owns every RID it
## makes and frees them all when it leaves the tree. Starts after WELCOME.
## No class_name: this is copied into players' projects and must not add global names there.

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

var _connection: GameConnection
var _space: RID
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
## Every node the mask rule applies to, by instance id.
var _masked := PackedInt64Array()
## The BLOCK_REGIONS being written and the one last sent, with each region's body. They swap when they differ.
var _regions := PackedByteArray()
var _region_bodies := PackedInt64Array()
var _sent_regions := PackedByteArray()
var _sent_region_bodies := PackedInt64Array()
var _sent_region_count := 0
var _next_poll_usec := 0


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
	_owner_shape = PhysicsServer3D.box_shape_create()
	_owner_body = _new_body(PhysicsServer3D.BODY_MODE_KINEMATIC, _owner)
	PhysicsServer3D.body_add_shape(_owner_body, _owner_shape)


## After the children entered the tree, so the first pass meets none outside it.
func _ready() -> void:
	get_tree().node_added.connect(_on_node_added)
	for node in get_tree().root.find_children("*", "Node3D", true, false):
		_on_node_added(node)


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


## Takes a message Minecraft sent about blocks or the Owner.
func take(message: Dictionary) -> void:
	match message[&"type"]:
		GameProtocol.MessageType.BLOCK_SHAPES:
			var shapes: Dictionary[int, PackedFloat32Array] = message[&"shapes"]
			for id in shapes:
				_add_shape(id, shapes[id])
		GameProtocol.MessageType.BLOCK_CELLS:
			_set_cells(message[&"cells"])
		GameProtocol.MessageType.OWNER:
			_move_owner(message[&"present"], message[&"box"], message[&"lead"])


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
	if (node is PhysicsBody3D or node is CSGShape3D or node is GridMap or node is RayCast3D or node is ShapeCast3D) \
			and (node as Node3D).get_world_3d() == get_world_3d() and not _masked.has(node.get_instance_id()):
		_masked.push_back(node.get_instance_id())
		_apply_mask(node as Node3D)


## The mask rule: blocks are solid to whatever collides with anything. Masks of 0 and Area3D are left alone.
func _apply_mask(node: Node3D) -> void:
	if node is CSGShape3D and not (node as CSGShape3D).use_collision:
		return
	var mask: int = node.get(&"collision_mask")
	if mask != 0 and (mask & BLOCK_LAYER) == 0:
		node.set(&"collision_mask", mask | BLOCK_LAYER)


## The mask rule again, for masks set after a node came, and the regions of the bodies that blocks move.
func _poll() -> void:
	var count := 0
	var i := 0
	while i < _masked.size():
		var node := instance_from_id(_masked[i]) as Node3D
		if node == null or not node.is_inside_tree():
			_masked.remove_at(i)
			continue
		i += 1
		_apply_mask(node)
		if (node is RigidBody3D or node is CharacterBody3D) and (node as CollisionObject3D).collision_mask != 0:
			var velocity: Vector3 = (node as RigidBody3D).linear_velocity if node is RigidBody3D \
					else (node as CharacterBody3D).velocity
			var region := BlockRegions.region(_bounds(node as CollisionObject3D), velocity.length())
			GameProtocol.write_block_region(_regions, count, region)
			if count == _region_bodies.size():
				_region_bodies.push_back(0)
			_region_bodies[count] = node.get_instance_id()
			count += 1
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
	_connection.send(_sent_regions)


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
		PhysicsServer3D.body_set_state(body, PhysicsServer3D.BODY_STATE_TRANSFORM, Transform3D(Basis.IDENTITY, Vector3(cell)))
		PhysicsServer3D.body_set_space(body, _space)
	for at in range(0, parts.size(), 2):
		PhysicsServer3D.body_add_shape(body, parts[at], parts[at + 1])


## A rigid body asleep on a block stays asleep when the block goes, in both physics engines, so a changed cell
## wakes the sleeping rigid bodies whose region holds it.
func _wake(cells: PackedInt32Array) -> void:
	for r in _sent_region_count:
		var body := instance_from_id(_sent_region_bodies[r]) as RigidBody3D
		if body == null or not body.sleeping:
			continue
		var at := GameProtocol.HEADER_BYTES + 4 + r * GameProtocol.REGION_BYTES
		var low := Vector3(_sent_regions.decode_s32(at), _sent_regions.decode_s32(at + 4), _sent_regions.decode_s32(at + 8))
		var high := Vector3(_sent_regions.decode_s32(at + 12), _sent_regions.decode_s32(at + 16), _sent_regions.decode_s32(at + 20))
		var region := AABB(low, high - low)
		for c in range(0, cells.size(), 4):
			# The cell's centre, so a cell that only touches the region is not in it.
			if region.has_point(Vector3(cells[c] + 0.5, cells[c + 1] + 0.5, cells[c + 2] + 0.5)):
				body.sleeping = false
				break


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
