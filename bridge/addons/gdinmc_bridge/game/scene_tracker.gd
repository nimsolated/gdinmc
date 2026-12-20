extends RefCounted

## Sends the game's solid nodes to the mod as bodies, whose shapes the Owner collides with, and keeps them in step: every
## CollisionObject3D but an Area3D, every root CSGShape3D and every GridMap, one id each. Once per frame, after the
## link's poll: the rare messages (bodies and frees) first, then one TRANSFORMS with only the bodies that moved. Starts
## after WELCOME. Only nodes in the root's World3D, in whichever viewport: a SubViewport with a world of its own has its
## own physics space, not the one Minecraft's blocks are in. A node whose viewport takes or drops one while the game runs
## is freed or sent then. GDinMC's own nodes are left out.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const ObjectTracker := preload("object_tracker.gd")
const ResourceEncoder := preload("resource_encoder.gd")
## CSG rebuilds, GridMap cells and bodies' shape sets change with no signal, so they are polled this often.
const STATE_POLLS_PER_SECOND := 20

var _tree: SceneTree
var _connection: GameConnection
## GDinMC's own node, whose bodies are Minecraft's blocks and the Owner, or null.
var _own: Node
## Instance ids, not nodes: a node added this frame may be freed before the next.
var _added := PackedInt64Array()
## Per body id, the node it is for.
var _objects := Pool.new()
## Per node that could be sent, by instance id, its watcher, which tells of its moves and world changes.
var _watchers: Dictionary[int, ObjectTracker] = {}
var _moved := PackedByteArray()
## The bodies moved since the last TRANSFORMS are its first _moved_count entries. It only grows, with the body count,
## so marking a move never allocates.
var _moved_ids := PackedInt32Array()
var _moved_count := 0
var _gone := PackedInt32Array()
var _transform_buffers: Array[PackedByteArray] = []
var _next_poll_usec := 0
# Indexed by body id: what the BODY last sent was made from, the same written by this poll, and that BODY. The two keys
# swap when they differ, so a poll that finds no change allocates nothing.
var _body_keys: Array[PackedByteArray] = []
var _next_body_keys: Array[PackedByteArray] = []
var _body_bytes: Array[PackedByteArray] = []
## Per shape a body has had, by instance id: how often it changed, so a key holds a shape's change and not its values.
var _shape_versions: Dictionary[int, int] = {}


func _init(tree: SceneTree, connection: GameConnection, own: Node = null) -> void:
	_tree = tree
	_connection = connection
	_own = own
	for node in tree.root.find_children("*", "Node3D", true, false):
		_on_node_added(node)
	tree.node_added.connect(_on_node_added)
	tree.process_frame.connect(flush)


## Sends what changed since the last call. Runs once per frame.
func flush() -> void:
	for id in _gone:
		_free_object(id)
	_gone.clear()
	for instance_id in _added:
		var node := instance_from_id(instance_id) as Node3D
		# A CSG shape inside another collides as part of its root.
		if node == null or not node.is_inside_tree() or _objects.find(node) >= 0 \
				or (node is CSGShape3D and not (node as CSGShape3D).is_root_shape()) \
				or (_own != null and _own.is_ancestor_of(node)):
			continue
		# Watched in any world, so a viewport that drops a world of its own later brings it in.
		var watcher: ObjectTracker = _watchers.get(instance_id)
		if watcher == null:
			watcher = _watch(node)
		# A node under a SubViewport starts a new transform chain, so its global transform is the one Godot places it with.
		if node.get_world_3d() == _tree.root.find_world_3d():
			_attach_body(node, watcher)
	_added.clear()
	var now := Time.get_ticks_usec()
	if now >= _next_poll_usec:
		_next_poll_usec = now + 1000000 / STATE_POLLS_PER_SECOND
		_poll_state()
	_send_transforms()


func mark_moved(id: int) -> void:
	if _moved[id] == 0:
		_moved[id] = 1
		_moved_ids[_moved_count] = id
		_moved_count += 1


## Called while the node leaves the tree or its world, when its transform can no longer be read: its id is free from
## here, and the next flush sends the FREE before any new body can take it.
func mark_gone(id: int) -> void:
	_objects.remove(id)
	_gone.push_back(id)


## Has the next flush check [param node] again, whose viewport changed its world.
func check_again(node: Node) -> void:
	_added.push_back(node.get_instance_id())


## Forgets [param node]'s watcher, which leaves the tree with it.
func unwatch(node: Node) -> void:
	_watchers.erase(node.get_instance_id())


func _on_node_added(node: Node) -> void:
	if node is CSGShape3D or node is GridMap or node is CollisionObject3D and node is not Area3D:
		_added.push_back(node.get_instance_id())


## Gives [param node] its body id, with its state cleared, and sends its BODY and its first transform.
func _attach_body(node: Node3D, watcher: ObjectTracker) -> void:
	var id := _objects.add(node)
	if id == _moved.size():
		_moved.push_back(0)
		_moved_ids.push_back(0)
		_body_keys.push_back(PackedByteArray())
		_next_body_keys.push_back(PackedByteArray())
		_body_bytes.push_back(PackedByteArray())
	else:
		_body_keys[id] = PackedByteArray()
		_body_bytes[id] = PackedByteArray()
	watcher.id = id
	_poll_body(id, node)
	mark_moved(id)


func _watch(node: Node3D) -> ObjectTracker:
	var watcher := ObjectTracker.new()
	watcher.tracker = self
	node.add_child(watcher, false, Node.INTERNAL_MODE_BACK)
	_watchers[node.get_instance_id()] = watcher
	return watcher


## Sends the FREE now. Its id must already be out of the pool.
func _free_object(id: int) -> void:
	_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, id))


func _poll_state() -> void:
	for id in _objects.items.size():
		var node := _objects.items[id] as Node3D
		if node != null:
			_poll_body(id, node)


## Sends the body's BODY when what it is made from changed, and its bytes did too.
func _poll_body(id: int, node: Node3D) -> void:
	var key := _next_body_keys[id]
	_write_body_key(key, node)
	if key == _body_keys[id]:
		return
	_next_body_keys[id] = _body_keys[id]
	_body_keys[id] = key
	var bytes := GameProtocol.encode_body(id, node.get(&"collision_mask"), _body_flags(node),
			ResourceEncoder.body_shapes(node))
	if bytes != _body_bytes[id]:
		_body_bytes[id] = bytes
		_connection.send(bytes)


## What the body's BODY is made from, written into [param key]: its mask and flags, then each enabled shape of a
## CollisionObject3D with its owner's place and its version, a CSG root's mesh, or a GridMap's cells. A key keeps its
## size from poll to poll, so writing it does not allocate.
## shortcut: get_used_cells() makes an array at every poll, and a GridMap is read whole, since its cells change with no
## signal; keep each GridMap's cells if a profile shows it.
func _write_body_key(key: PackedByteArray, node: Node3D) -> void:
	var at := _put_s64(key, 0, node.get(&"collision_mask"))
	at = _put_s64(key, at, _body_flags(node))
	if node is CollisionObject3D:
		var body := node as CollisionObject3D
		# By the physics server's shape index, since get_shape_owners() makes an array at every poll.
		for index in PhysicsServer3D.body_get_shape_count(body.get_rid()):
			var owner_id := body.shape_find_owner(index)
			if body.is_shape_owner_disabled(owner_id):
				continue
			var place := body.shape_owner_get_transform(owner_id)
			at = _put_vector(key, at, place.basis.x)
			at = _put_vector(key, at, place.basis.y)
			at = _put_vector(key, at, place.basis.z)
			at = _put_vector(key, at, place.origin)
			for s in body.shape_owner_get_shape_count(owner_id):
				if body.shape_owner_get_shape_index(owner_id, s) == index:
					var shape := body.shape_owner_get_shape(owner_id, s)
					at = _put_s64(key, at, shape.get_instance_id())
					at = _put_s64(key, at, _shape_version(shape))
	elif node is CSGShape3D:
		var csg := node as CSGShape3D
		at = _put_s64(key, at, int(csg.use_collision))
		# A rebuild draws a new mesh as the root's base, so its RID tells one without get_meshes(), which allocates.
		at = _put_s64(key, at, csg.get_base().get_id())
	else:
		var grid := node as GridMap
		at = _put_s64(key, at, grid.mesh_library.get_instance_id() if grid.mesh_library != null else 0)
		at = _put_vector(key, at, grid.cell_size)
		at = _put_vector(key, at, Vector3(grid.cell_scale, int(grid.cell_center_x) + 2 * int(grid.cell_center_y)
				+ 4 * int(grid.cell_center_z), 0))
		for cell in grid.get_used_cells():
			at = _put_vector(key, at, Vector3(cell))
			at = _put_s64(key, at, grid.get_cell_item(cell) * 32 + grid.get_cell_item_orientation(cell))
	key.resize(at)


func _put_s64(key: PackedByteArray, at: int, value: int) -> int:
	if key.size() < at + 8:
		key.resize(at + 8)
	key.encode_s64(at, value)
	return at + 8


func _put_vector(key: PackedByteArray, at: int, value: Vector3) -> int:
	if key.size() < at + 12:
		key.resize(at + 12)
	key.encode_float(at, value.x)
	key.encode_float(at + 4, value.y)
	key.encode_float(at + 8, value.z)
	return at + 12


static func _body_flags(node: Node3D) -> int:
	return GameProtocol.MOVING_RIGID_BODY if node is RigidBody3D and not (node as RigidBody3D).freeze else 0


func _shape_version(shape: Shape3D) -> int:
	var key := shape.get_instance_id()
	if not _shape_versions.has(key):
		_shape_versions[key] = 0
		shape.changed.connect(_on_shape_changed.bind(key))
	return _shape_versions[key]


func _on_shape_changed(key: int) -> void:
	_shape_versions[key] += 1


func _send_transforms() -> void:
	# The moved set waits for a Minecraft that reads again, so the next TRANSFORMS carries the newest places.
	if _connection.backlogged():
		return
	var count := 0
	for i in _moved_count:
		if _objects.items[_moved_ids[i]] != null:
			count += 1
	if count > 0:
		var bytes := GameProtocol.transforms_buffer(_transform_buffers, count)
		var entry := 0
		for i in _moved_count:
			var id := _moved_ids[i]
			var node := _objects.items[id] as Node3D
			if node != null:
				GameProtocol.write_transform(bytes, entry, id, node.global_transform)
				entry += 1
		_connection.send(bytes)
	for i in _moved_count:
		_moved[_moved_ids[i]] = 0
	_moved_count = 0


## The small ids the mod indexes its bodies by: handed out from 0, reused after a FREE.
class Pool:
	## Indexed by id, null for a free id.
	var items: Array = []
	var _ids: Dictionary[int, int] = {}
	var _free := PackedInt32Array()

	func find(item: Object) -> int:
		return _ids.get(item.get_instance_id(), -1)

	func add(item: Object) -> int:
		var id := items.size()
		if _free.is_empty():
			items.push_back(item)
		else:
			id = _free[-1]
			_free.remove_at(_free.size() - 1)
			items[id] = item
		_ids[item.get_instance_id()] = id
		return id

	func remove(id: int) -> void:
		_ids.erase((items[id] as Object).get_instance_id())
		items[id] = null
		_free.push_back(id)
