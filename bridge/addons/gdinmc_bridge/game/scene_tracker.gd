extends RefCounted

## Sends the game's drawn nodes to the mod as Game Objects and keeps them in step: MeshInstance3D, the root shape of
## a CSG tree, MultiMeshInstance3D, GridMap (an object per cell), Sprite3D and AnimatedSprite3D. Sends its solid
## nodes as bodies, whose shapes the Owner collides with: every CollisionObject3D but an Area3D, every root
## CSGShape3D and every GridMap, the last two with a body id beside the ids they draw with. Once per frame, after the
## link's poll: the rare messages (meshes, textures, materials, objects, bodies, sprites, instances, frees) first,
## then one TRANSFORMS with only the objects that moved. Starts after WELCOME. Only nodes in the root's World3D, in
## whichever viewport: a SubViewport with a world of its own has its own physics space, not the one Minecraft's
## blocks are in. GDinMC's own nodes are left out. A SoftBody3D sends its mesh as a MeshInstance3D does, then a
## POINTS with where each vertex of it is whenever a physics step moved it.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const ObjectTracker := preload("object_tracker.gd")
const ResourceEncoder := preload("resource_encoder.gd")
## Mesh and material identity, material values, CSG rebuilds, GridMap cells, MultiMesh buffers, a sprite's look and
## bodies' shape sets change with no signal, so they are polled this often.
const STATE_POLLS_PER_SECOND := 20

var _tree: SceneTree
var _connection: GameConnection
## GDinMC's own node, whose bodies are Minecraft's blocks and the Owner, or null.
var _own: Node
## Instance ids, not nodes: a node added this frame may be freed before the next.
var _added := PackedInt64Array()
## Per object id, the node it draws for. A GridMap's cells share their GridMap, which finds the first.
var _objects := Pool.new()
var _meshes := Pool.new()
var _textures := Pool.new()
## Holds BaseMaterial3D resources, and a placeholder for the material Godot builds from each sprite's flags.
var _materials := Pool.new()
# Indexed by object id.
var _object_meshes := PackedInt32Array()
var _object_materials: Array[PackedInt32Array] = []
var _object_visible := PackedByteArray()
## The next object of the same node, -1 after the last: a GridMap has one per cell, every other node just one.
var _object_next := PackedInt32Array()
## Where a GridMap cell sits in its GridMap. The identity for every other object.
var _object_offsets: Array[Transform3D] = []
## The textures a sprite has shown, held until it goes, so an animation's frames are sent once.
var _object_textures: Array[PackedInt32Array] = []
## What the state poll compares a node with: a sprite's last SPRITE, a MultiMesh's last instance floats, a GridMap's
## last cells. Null for the rest.
var _object_state: Array = []
## 1 for a body's id, which draws nothing and goes to the mod as a BODY.
var _object_is_body := PackedByteArray()
var _moved := PackedByteArray()
## The objects moved since the last TRANSFORMS are its first _moved_count entries. It only grows, with the object
## count, so marking a move never allocates.
var _moved_ids := PackedInt32Array()
var _moved_count := 0
var _visibility_changed := PackedInt32Array()
var _gone := PackedInt32Array()
# Indexed by material id: the MATERIAL last sent, the texture it names and that texture's id.
var _material_bytes: Array[PackedByteArray] = []
var _material_textures: Array[Texture2D] = []
var _material_texture_ids := PackedInt32Array()
var _material_scratch := PackedByteArray()
## Swapped with a sprite's last SPRITE when it is sent, so a frame change allocates nothing.
var _sprite_scratch := PackedByteArray()
var _changed_meshes := PackedInt32Array()
var _changed_textures := PackedInt32Array()
var _transform_buffers: Array[PackedByteArray] = []
var _next_poll_usec := 0
# Indexed by object id, for bodies: what the BODY last sent was made from, the same written by this poll, and that BODY.
# The two keys swap when they differ, so a poll that finds no change allocates nothing.
var _body_keys: Array[PackedByteArray] = []
var _next_body_keys: Array[PackedByteArray] = []
var _body_bytes: Array[PackedByteArray] = []
## Per shape a body has had, by instance id: how often it changed, so a key holds a shape's change and not its values.
var _shape_versions: Dictionary[int, int] = {}
## The object ids of the soft bodies. Each one's _object_state holds the POINTS sent last, then the one to read next.
var _soft_bodies := PackedInt32Array()
var _points_reader := PointsReader.new()
## The physics frame whose points were read last: a frame with no physics step reads none.
var _points_frame := -1


func _init(tree: SceneTree, connection: GameConnection, own: Node = null) -> void:
	_tree = tree
	_connection = connection
	_own = own
	for node in tree.root.find_children("*", "Node3D", true, false):
		_on_node_added(node)
	tree.node_added.connect(_on_node_added)
	tree.process_frame.connect(flush)


func _notification(what: int) -> void:
	if what == NOTIFICATION_PREDELETE:
		_points_reader.free()


## Sends what changed since the last call. Runs once per frame.
func flush() -> void:
	for id in _gone:
		_free_object(id)
	_gone.clear()
	for id in _changed_textures:
		var texture := _textures.items[id] as Texture2D
		var image: Image = ResourceEncoder.texture_image(texture) if texture != null else null
		if image != null:
			_send_texture(id, image)
	_changed_textures.clear()
	for id in _changed_meshes:
		if _meshes.items[id] != null:
			_connection.send(GameProtocol.encode_mesh(id, ResourceEncoder.mesh_surfaces(_meshes.items[id])))
	_changed_meshes.clear()
	for instance_id in _added:
		var node := instance_from_id(instance_id) as Node3D
		# A CSG shape inside another draws and collides as part of its root. A node under a SubViewport starts a new
		# transform chain, so its global transform is the one Godot draws it with.
		# shortcut: a node is checked once, so one whose SubViewport takes or drops a world of its own later keeps its first
		# answer, upgrade by watching NOTIFICATION_ENTER_WORLD if a game switches a viewport's world while it runs.
		if node != null and node.is_inside_tree() and node.get_world_3d() == _tree.root.find_world_3d() \
				and _objects.find(node) < 0 and (node is not CSGShape3D or (node as CSGShape3D).is_root_shape()) \
				and (_own == null or not _own.is_ancestor_of(node)):
			_attach(node)
	_added.clear()
	var now := Time.get_ticks_usec()
	if now >= _next_poll_usec:
		_next_poll_usec = now + 1000000 / STATE_POLLS_PER_SECOND
		_poll_state()
	for first in _visibility_changed:
		var node := _objects.items[first] as Node3D
		var id := first if node != null and _object_is_body[first] == 0 else -1
		while id >= 0:
			if int(node.is_visible_in_tree()) != _object_visible[id]:
				_object_visible[id] = int(node.is_visible_in_tree())
				_send_object(id)
			id = _object_next[id]
	_visibility_changed.clear()
	_send_points()
	_send_transforms()


## Marks every object of the node whose first object is [param id].
func mark_moved(id: int) -> void:
	while id >= 0:
		if _moved[id] == 0:
			_moved[id] = 1
			_moved_ids[_moved_count] = id
			_moved_count += 1
		id = _object_next[id]


## Visibility can flip back, or a hidden ancestor keep the node hidden, so the next flush compares it.
func mark_visibility_changed(id: int) -> void:
	_visibility_changed.push_back(id)


## Called while the node leaves the tree, when its transform can no longer be read: its ids are free from here,
## and the next flush sends the FREEs before any new object can take one.
func mark_gone(id: int) -> void:
	while id >= 0:
		_objects.remove(id)
		_gone.push_back(id)
		id = _object_next[id]


## Sends a sprite's look and frame when the mod's differ. Its frame_changed calls this too, so an animation sends
## each frame as it comes: one SPRITE, and nothing to upload once each frame's texture is out.
func update_sprite(id: int) -> void:
	var sprite := _objects.items[id] as SpriteBase3D
	var material_id := _object_materials[id][0]
	ResourceEncoder.write_sprite_material(_material_scratch, material_id, sprite)
	if _material_scratch != _material_bytes[material_id]:
		_material_bytes[material_id] = _material_scratch.duplicate()
		_connection.send(_material_bytes[material_id])
	ResourceEncoder.write_sprite(_sprite_scratch, id, sprite, _hold_texture(id, ResourceEncoder.sprite_texture(sprite)))
	if _sprite_scratch != _object_state[id]:
		var sent := _sprite_scratch
		_sprite_scratch = _object_state[id]
		_object_state[id] = sent
		_connection.send(sent)


func _on_node_added(node: Node) -> void:
	if node is MeshInstance3D or node is CSGShape3D or node is MultiMeshInstance3D or node is GridMap or node is SpriteBase3D \
			or node is CollisionObject3D and node is not Area3D:
		_added.push_back(node.get_instance_id())


func _attach(node: Node3D) -> void:
	if node is CollisionObject3D:
		_attach_body(node, true)
		return
	var id := _add_object(node, true)
	var watcher := _watch(node, id)
	if node is GridMap:
		_refresh_grid(id, node as GridMap, (node as GridMap).get_meshes())
	elif node is SpriteBase3D:
		# Godot builds a sprite's material from its flags, so a placeholder holds the id: the pool reads its item after
		# the sprite may be freed.
		_object_materials[id] = PackedInt32Array([_add_material(RefCounted.new(), false)])
		_object_state[id] = PackedByteArray()
		_send_object(id)
		update_sprite(id)
		# The watcher goes with the node, and its connections with it.
		if node is Sprite3D:
			(node as Sprite3D).frame_changed.connect(watcher.update_sprite)
			(node as Sprite3D).texture_changed.connect(watcher.update_sprite)
		else:
			(node as AnimatedSprite3D).frame_changed.connect(watcher.update_sprite)
	else:
		if node is SoftBody3D:
			# Before the draw state, whose OBJECT empties the POINTS sent last.
			_object_state[id] = [PackedByteArray(), PackedByteArray()]
			_soft_bodies.push_back(id)
		_set_draw_state(id, node, _mesh_of(node))
		if node is MultiMeshInstance3D:
			_update_instances(id, node as MultiMeshInstance3D)
	mark_moved(id)
	if node is CSGShape3D or node is GridMap:
		_attach_body(node, false)


## Gives [param node] a body id with a watcher of its own, so a node that also draws keeps its drawn ids apart.
func _attach_body(node: Node3D, keyed: bool) -> void:
	var id := _add_object(node, keyed)
	_object_is_body[id] = 1
	_watch(node, id)
	_poll_body(id, node)
	mark_moved(id)


func _watch(node: Node3D, id: int) -> ObjectTracker:
	var watcher := ObjectTracker.new()
	watcher.tracker = self
	watcher.id = id
	node.add_child(watcher, false, Node.INTERNAL_MODE_BACK)
	return watcher


## A new object id for [param node], its state cleared. Only a node's first object is [param keyed], so the node finds it.
func _add_object(node: Node3D, keyed: bool) -> int:
	var id := _objects.add(node, keyed)
	if id == _object_meshes.size():
		_object_meshes.push_back(-1)
		_object_materials.push_back(PackedInt32Array())
		_object_visible.push_back(0)
		_object_next.push_back(-1)
		_object_offsets.push_back(Transform3D.IDENTITY)
		_object_textures.push_back(PackedInt32Array())
		_object_state.push_back(null)
		_object_is_body.push_back(0)
		_moved.push_back(0)
		_moved_ids.push_back(0)
		_body_keys.push_back(PackedByteArray())
		_next_body_keys.push_back(PackedByteArray())
		_body_bytes.push_back(PackedByteArray())
	else:
		_object_meshes[id] = -1
		_object_materials[id] = PackedInt32Array()
		_object_next[id] = -1
		_object_offsets[id] = Transform3D.IDENTITY
		_object_textures[id] = PackedInt32Array()
		_object_state[id] = null
		_object_is_body[id] = 0
		_body_keys[id] = PackedByteArray()
		_body_bytes[id] = PackedByteArray()
	_object_visible[id] = 1 if node.is_visible_in_tree() else 0
	return id


## Sends the FREE now and lets the object's resources go. Its id must already be out of the pool.
func _free_object(id: int) -> void:
	_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, id))
	_release_mesh(_object_meshes[id])
	for material_id in _object_materials[id]:
		_release_material(material_id)
	for texture_id in _object_textures[id]:
		_release_texture(texture_id)
	var soft_body := _soft_bodies.find(id)
	if soft_body >= 0:
		_soft_bodies.remove_at(soft_body)


func _poll_state() -> void:
	for id in _objects.items.size():
		var node := _objects.items[id] as Node3D
		if node != null and _object_is_body[id] == 1:
			_poll_body(id, node)
		elif node is GridMap:
			# shortcut: a GridMap tells nobody when its cells change, so each poll lists them all, upgrade to a cheaper check
			# if a large GridMap shows in a profile.
			if _objects.find(node) == id:
				var cells := (node as GridMap).get_meshes()
				if cells != _object_state[id]:
					_refresh_grid(id, node as GridMap, cells)
		elif node is SpriteBase3D:
			update_sprite(id)
		elif node != null and _draw_state_changed(id, node):
			_set_draw_state(id, node, _mesh_of(node))
		if node is MultiMeshInstance3D:
			_update_instances(id, node as MultiMeshInstance3D)
	for id in _materials.items.size():
		var material := _materials.items[id] as BaseMaterial3D
		if material != null:
			_poll_material(id, material)


## The mesh [param node] draws, for every kind but GridMap and the sprites.
func _mesh_of(node: Node3D) -> Mesh:
	if node is MeshInstance3D:
		return (node as MeshInstance3D).mesh
	if node is MultiMeshInstance3D:
		var multimesh := (node as MultiMeshInstance3D).multimesh
		return multimesh.mesh if multimesh != null else null
	# A CSG root's transform in get_meshes() is always the identity.
	var csg := (node as CSGShape3D).get_meshes()
	return csg[1] if not csg.is_empty() else null


## The material surface [param s] of [param mesh] draws with on [param node], as Godot picks it.
func _material_of(node: Node3D, mesh: Mesh, s: int) -> Material:
	if node is MeshInstance3D:
		return (node as MeshInstance3D).get_active_material(s)
	if node is GeometryInstance3D and (node as GeometryInstance3D).material_override != null:
		return (node as GeometryInstance3D).material_override
	return mesh.surface_get_material(s)


func _draw_state_changed(id: int, node: Node3D) -> bool:
	var mesh_id := _object_meshes[id]
	var mesh: Mesh = _meshes.items[mesh_id] if mesh_id >= 0 else null
	if node is CSGShape3D:
		# A CSG rebuild makes a new mesh and draws it as its base, so comparing RIDs finds it without get_meshes().
		if (node as CSGShape3D).get_base() != (mesh.get_rid() if mesh != null else RID()):
			return true
	elif _mesh_of(node) != mesh:
		return true
	var materials := _object_materials[id]
	if materials.size() != (mesh.get_surface_count() if mesh != null else 0):
		return true
	for s in materials.size():
		var material_id := materials[s]
		var active := _material_of(node, mesh, s)
		if (active != _materials.items[material_id]) if material_id >= 0 else (active is BaseMaterial3D):
			return true
	return false


## Sends the object's whole draw state, taking the new resources before letting the old go, so one it keeps is
## not freed and sent again.
func _set_draw_state(id: int, node: Node3D, mesh: Mesh) -> void:
	var old_mesh := _object_meshes[id]
	var old_materials := _object_materials[id]
	_object_meshes[id] = _acquire_mesh(mesh)
	var materials := PackedInt32Array()
	materials.resize(mesh.get_surface_count() if mesh != null else 0)
	for s in materials.size():
		materials[s] = _acquire_material(_material_of(node, mesh, s))
	_object_materials[id] = materials
	_send_object(id)
	_release_mesh(old_mesh)
	for material_id in old_materials:
		_release_material(material_id)


## Gives a GridMap one object per cell in get_meshes() order, its first being the one its watcher names, which stays
## even with no cells. A cell that keeps its mesh sends only its transform.
# shortcut: a cell's mesh is compared, not the materials on it, so a material swapped on a MeshLibrary mesh shows at the next
# cell change, upgrade if a game swaps them while it runs.
func _refresh_grid(first: int, grid: GridMap, cells: Array) -> void:
	_object_state[first] = cells
	var id := first
	var last := -1
	for cell in range(0, maxi(cells.size(), 2), 2):
		if id < 0:
			id = _add_object(grid, false)
			_object_next[last] = id
		var mesh: Mesh = cells[cell + 1] if cell < cells.size() else null
		_object_offsets[id] = cells[cell] if cell < cells.size() else Transform3D.IDENTITY
		if mesh != (_meshes.items[_object_meshes[id]] if _object_meshes[id] >= 0 else null):
			_set_draw_state(id, grid, mesh)
		last = id
		id = _object_next[id]
	_object_next[last] = -1
	while id >= 0:
		var next := _object_next[id]
		_objects.remove(id)
		_free_object(id)
		id = next
	mark_moved(first)


## A MultiMesh tells nobody when its buffer changes, so the state poll compares it with what was sent last.
# shortcut: Godot copies the buffer out of the RenderingServer at each read, so each poll allocates one copy per MultiMesh,
# upgrade to a cheaper check if a large MultiMesh shows in a profile.
func _update_instances(id: int, node: MultiMeshInstance3D) -> void:
	var floats := ResourceEncoder.instance_floats(node.multimesh)
	if floats != _object_state[id]:
		_object_state[id] = floats
		_connection.send(GameProtocol.encode_instances(id, floats, ResourceEncoder.instance_flags(node.multimesh)))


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


## What the body's BODY is made from, written into [param key]: its mask and flags, then a CollisionObject3D's shape
## owners and shapes with their versions, a CSG root's mesh, or a GridMap's cells. A key keeps its size from poll to
## poll, so writing it does not allocate.
## shortcut: get_shape_owners() and get_used_cells() each make an array at every poll, and a GridMap is read whole,
## since its cells change with no signal; keep each body's shapes if a profile shows it.
func _write_body_key(key: PackedByteArray, node: Node3D) -> void:
	var at := _put_s64(key, 0, node.get(&"collision_mask"))
	at = _put_s64(key, at, _body_flags(node))
	if node is CollisionObject3D:
		var body := node as CollisionObject3D
		for owner_id in body.get_shape_owners():
			if body.is_shape_owner_disabled(owner_id):
				continue
			var place := body.shape_owner_get_transform(owner_id)
			at = _put_vector(key, at, place.basis.x)
			at = _put_vector(key, at, place.basis.y)
			at = _put_vector(key, at, place.basis.z)
			at = _put_vector(key, at, place.origin)
			for s in body.shape_owner_get_shape_count(owner_id):
				var shape := body.shape_owner_get_shape(owner_id, s)
				at = _put_s64(key, at, shape.get_instance_id() if shape != null else 0)
				at = _put_s64(key, at, _shape_version(shape) if shape != null else 0)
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


func _send_object(id: int) -> void:
	_connection.send(GameProtocol.encode_object(id, _object_meshes[id], _object_visible[id] == 1, _object_materials[id]))
	if _objects.items[id] is SoftBody3D:
		# The mod drops the POINTS it holds back for an object at its OBJECT, so the next read sends them again.
		_object_state[id][0] = PackedByteArray()


## Sends a POINTS for each soft body whose points moved, read once a physics frame, or at once when none went since its
## last OBJECT.
func _send_points() -> void:
	# The points wait for a Minecraft that reads again, and the frame stays unread, so the next poll reads the newest.
	if _connection.backlogged():
		return
	var frame := Engine.get_physics_frames()
	var stepped := frame != _points_frame
	_points_frame = frame
	# No typed Array or PackedByteArray local here: one is built empty at each call, which allocates.
	for id in _soft_bodies:
		var body := _objects.items[id] as SoftBody3D
		# A soft body moves its points to its place at its first transform change and sits at the identity from then on;
		# read before that, its points would be in its own space.
		if body == null or not (stepped or _object_state[id][0].is_empty()) or body.global_transform != Transform3D.IDENTITY:
			continue
		if _points_reader.read(body, id, _object_state[id][1]) and _object_state[id][1] != _object_state[id][0]:
			# Swaps the two, so the one read becomes the one sent.
			_object_state[id].reverse()
			_connection.send(_object_state[id][0])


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
				GameProtocol.write_transform(bytes, entry, id,
						node.global_transform * _object_offsets[id] if node is GridMap else node.global_transform)
				entry += 1
		_connection.send(bytes)
	for i in _moved_count:
		_moved[_moved_ids[i]] = 0
	_moved_count = 0


func _acquire_mesh(mesh: Mesh) -> int:
	if mesh == null:
		return -1
	var id := _meshes.find(mesh)
	if id >= 0:
		_meshes.uses[id] += 1
		return id
	id = _meshes.add(mesh)
	mesh.changed.connect(_on_mesh_changed.bind(id))
	_connection.send(GameProtocol.encode_mesh(id, ResourceEncoder.mesh_surfaces(mesh)))
	return id


func _release_mesh(id: int) -> void:
	var mesh: Mesh = _meshes.release(id) if id >= 0 else null
	if mesh != null:
		mesh.changed.disconnect(_on_mesh_changed.bind(id))
		_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.MESH, id))


func _on_mesh_changed(id: int) -> void:
	if not _changed_meshes.has(id):
		_changed_meshes.push_back(id)


## A ShaderMaterial, or no material, is -1: the mod's default material.
func _acquire_material(material: Material) -> int:
	if material is not BaseMaterial3D:
		return -1
	var id := _materials.find(material)
	if id >= 0:
		_materials.uses[id] += 1
		return id
	id = _add_material(material)
	var texture := (material as BaseMaterial3D).albedo_texture
	_material_textures[id] = texture
	_material_texture_ids[id] = _acquire_texture(texture)
	_send_material(id, material)
	return id


## A new material id for [param item] with no texture and nothing sent yet.
func _add_material(item: Object, keyed := true) -> int:
	var id := _materials.add(item, keyed)
	if id == _material_bytes.size():
		_material_bytes.push_back(PackedByteArray())
		_material_textures.push_back(null)
		_material_texture_ids.push_back(-1)
	else:
		_material_bytes[id] = PackedByteArray()
		_material_texture_ids[id] = -1
	return id


func _release_material(id: int) -> void:
	if id >= 0 and _materials.release(id) != null:
		_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.MATERIAL, id))
		_release_texture(_material_texture_ids[id])
		_material_textures[id] = null


## Writes into a reused array and sends only when the bytes differ, so an unchanged material allocates nothing.
func _poll_material(id: int, material: BaseMaterial3D) -> void:
	var texture := material.albedo_texture
	if texture != _material_textures[id]:
		var old_texture_id := _material_texture_ids[id]
		_material_textures[id] = texture
		_material_texture_ids[id] = _acquire_texture(texture)
		_send_material(id, material)
		_release_texture(old_texture_id)
		return
	ResourceEncoder.write_material(_material_scratch, id, material, _material_texture_ids[id])
	if _material_scratch != _material_bytes[id]:
		_send_material(id, material)


func _send_material(id: int, material: BaseMaterial3D) -> void:
	var bytes := PackedByteArray()
	ResourceEncoder.write_material(bytes, id, material, _material_texture_ids[id])
	_material_bytes[id] = bytes
	_connection.send(bytes)


## The id of [param texture], held by the sprite [param id] from its first frame on.
# shortcut: a sprite keeps every texture it has shown until it goes, so a script that keeps giving it new textures
# grows the mod's textures, upgrade by letting go of the ones not shown since the last poll if a game does that.
func _hold_texture(id: int, texture: Texture2D) -> int:
	if texture == null:
		return -1
	var texture_id := _textures.find(texture)
	if texture_id < 0 or not _object_textures[id].has(texture_id):
		texture_id = _acquire_texture(texture)
		if texture_id >= 0:
			_object_textures[id].push_back(texture_id)
	return texture_id


## A texture with no pixels is -1, as no texture is.
func _acquire_texture(texture: Texture2D) -> int:
	if texture == null:
		return -1
	var id := _textures.find(texture)
	if id >= 0:
		_textures.uses[id] += 1
		return id
	var image := ResourceEncoder.texture_image(texture)
	if image == null:
		return -1
	id = _textures.add(texture)
	texture.changed.connect(_on_texture_changed.bind(id))
	_send_texture(id, image)
	return id


func _release_texture(id: int) -> void:
	var texture: Texture2D = _textures.release(id) if id >= 0 else null
	if texture != null:
		texture.changed.disconnect(_on_texture_changed.bind(id))
		_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.TEXTURE, id))


# shortcut: under --headless Godot's dummy renderer keeps a texture's first image, so a texture changed at run time is
# sent again with its old pixels; read the pixels another way if games need textures that change while they run.
func _on_texture_changed(id: int) -> void:
	if not _changed_textures.has(id):
		_changed_textures.push_back(id)


func _send_texture(id: int, image: Image) -> void:
	_connection.send(GameProtocol.encode_texture(id, image.get_width(), image.get_height(), image.get_data()))


## Reads a soft body's points into a POINTS message through the physics server's own map from mesh vertices to points, so
## each comes at its vertex's place in the mesh. That map is not readable otherwise, and a mesh's vertex order is not the
## points' order (a SphereMesh's is not, on GodotPhysics3D or Jolt).
class PointsReader extends PhysicsServer3DRenderingServerHandler:
	var _bytes: PackedByteArray
	var _count := 0
	var _written := 0

	## Writes [param body]'s points into [param bytes] as object [param id]'s POINTS, and tells whether it has any: a soft
	## body whose physics is off has none.
	func read(body: SoftBody3D, id: int, bytes: PackedByteArray) -> bool:
		if body.mesh == null or body.mesh.get_surface_count() == 0:
			return false
		_count = body.mesh.surface_get_array_len(0)
		GameProtocol.begin_points(bytes, id, _count)
		_bytes = bytes
		_written = 0
		PhysicsServer3D.soft_body_update_rendering_server(body.get_physics_rid(), self)
		return _written > 0

	func _set_vertex(vertex_id: int, vertex: Vector3) -> void:
		if vertex_id < _count:
			# Written here, not through a GameProtocol call: a call per vertex makes a read half as slow again.
			var at := GameProtocol.POINTS_FIRST_BYTE + vertex_id * 12
			_bytes.encode_float(at, vertex.x)
			_bytes.encode_float(at + 4, vertex.y)
			_bytes.encode_float(at + 8, vertex.z)
			_written += 1

	# The server calls these too, and a handler without them logs an error each call.
	func _set_normal(_vertex_id: int, _normal: Vector3) -> void:
		pass

	func _set_aabb(_aabb: AABB) -> void:
		pass


## The small ids the mod indexes its arrays by, one space per kind: handed out from 0, reused after a FREE. Counts
## the users of each resource, so it is freed only when no live object uses it.
class Pool:
	## Indexed by id, null for a free id.
	var items: Array = []
	var uses := PackedInt32Array()
	var _ids: Dictionary[int, int] = {}
	var _free := PackedInt32Array()

	func find(item: Object) -> int:
		return _ids.get(item.get_instance_id(), -1)

	## A new id, with one user. An item that is not [param keyed] is not found by [method find].
	func add(item: Object, keyed := true) -> int:
		var id := items.size()
		if _free.is_empty():
			items.push_back(item)
			uses.push_back(1)
		else:
			id = _free[-1]
			_free.remove_at(_free.size() - 1)
			items[id] = item
			uses[id] = 1
		if keyed:
			_ids[item.get_instance_id()] = id
		return id

	## Drops one user, and returns the item when that was the last, its id already free.
	func release(id: int) -> Object:
		uses[id] -= 1
		if uses[id] > 0:
			return null
		var item: Object = items[id]
		remove(id)
		return item

	func remove(id: int) -> void:
		var key := (items[id] as Object).get_instance_id()
		if _ids.get(key, -1) == id:
			_ids.erase(key)
		items[id] = null
		_free.push_back(id)
