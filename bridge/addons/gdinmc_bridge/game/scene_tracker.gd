extends RefCounted

## Sends the game's MeshInstance3D nodes to the mod as Game Objects and keeps them in step. Once per frame,
## after the link's poll: the rare messages (meshes, textures, materials, objects, frees) first, then one
## TRANSFORMS with only the objects that moved. Starts after WELCOME. Only nodes drawn by the root viewport:
## a SubViewport's world is not Minecraft's.
## No class_name: this is copied into players' projects and must not add global names there.

const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
const ObjectTracker := preload("object_tracker.gd")
const ResourceEncoder := preload("resource_encoder.gd")
## Mesh and material identity and material values change with no signal, so they are polled this often.
const STATE_POLLS_PER_SECOND := 20

var _tree: SceneTree
var _connection: GameConnection
## Instance ids, not nodes: a node added this frame may be freed before the next.
var _added := PackedInt64Array()
var _objects := Pool.new()
var _meshes := Pool.new()
var _textures := Pool.new()
var _materials := Pool.new()
# Indexed by object id.
var _object_meshes := PackedInt32Array()
var _object_materials: Array[PackedInt32Array] = []
var _object_visible := PackedByteArray()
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
var _changed_meshes := PackedInt32Array()
var _changed_textures := PackedInt32Array()
var _transform_buffers: Array[PackedByteArray] = []
var _next_poll_usec := 0


func _init(tree: SceneTree, connection: GameConnection) -> void:
	_tree = tree
	_connection = connection
	for node in tree.root.find_children("*", "MeshInstance3D", true, false):
		_added.push_back(node.get_instance_id())
	tree.node_added.connect(_on_node_added)
	tree.process_frame.connect(flush)


## Sends what changed since the last call. Runs once per frame.
func flush() -> void:
	for id in _gone:
		_connection.send(GameProtocol.encode_free(GameProtocol.FreeKind.OBJECT, id))
		_release_mesh(_object_meshes[id])
		for material_id in _object_materials[id]:
			_release_material(material_id)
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
		var node := instance_from_id(instance_id) as MeshInstance3D
		if node != null and node.is_inside_tree() and node.get_viewport() == _tree.root and _objects.find(node) < 0:
			_attach(node)
	_added.clear()
	var now := Time.get_ticks_usec()
	if now >= _next_poll_usec:
		_next_poll_usec = now + 1000000 / STATE_POLLS_PER_SECOND
		_poll_state()
	for id in _visibility_changed:
		var node := _objects.items[id] as MeshInstance3D
		if node != null and int(node.is_visible_in_tree()) != _object_visible[id]:
			_object_visible[id] = int(node.is_visible_in_tree())
			_send_object(id)
	_visibility_changed.clear()
	_send_transforms()


func mark_moved(id: int) -> void:
	if _moved[id] == 0:
		_moved[id] = 1
		_moved_ids[_moved_count] = id
		_moved_count += 1


## Visibility can flip back, or a hidden ancestor keep the node hidden, so the next flush compares it.
func mark_visibility_changed(id: int) -> void:
	_visibility_changed.push_back(id)


## Called while the node leaves the tree, when its transform can no longer be read: its id is free from here,
## and the next flush sends the FREE before any new object can take the id.
func mark_gone(id: int) -> void:
	_objects.remove(id)
	_gone.push_back(id)


func _on_node_added(node: Node) -> void:
	if node is MeshInstance3D:
		_added.push_back(node.get_instance_id())


func _attach(node: MeshInstance3D) -> void:
	var id := _objects.add(node)
	if id == _object_meshes.size():
		_object_meshes.push_back(-1)
		_object_materials.push_back(PackedInt32Array())
		_object_visible.push_back(0)
		_moved.push_back(0)
		_moved_ids.push_back(0)
	else:
		_object_meshes[id] = -1
		_object_materials[id] = PackedInt32Array()
	_object_visible[id] = 1 if node.is_visible_in_tree() else 0
	var watcher := ObjectTracker.new()
	watcher.tracker = self
	watcher.id = id
	node.add_child(watcher, false, Node.INTERNAL_MODE_BACK)
	_refresh(id, node)
	mark_moved(id)


func _poll_state() -> void:
	for id in _objects.items.size():
		var node := _objects.items[id] as MeshInstance3D
		if node != null and _draw_state_changed(id, node):
			_refresh(id, node)
	for id in _materials.items.size():
		var material := _materials.items[id] as BaseMaterial3D
		if material != null:
			_poll_material(id, material)


func _draw_state_changed(id: int, node: MeshInstance3D) -> bool:
	var mesh_id := _object_meshes[id]
	var mesh: Mesh = _meshes.items[mesh_id] if mesh_id >= 0 else null
	if node.mesh != mesh:
		return true
	var materials := _object_materials[id]
	if materials.size() != (mesh.get_surface_count() if mesh != null else 0):
		return true
	for s in materials.size():
		var material_id := materials[s]
		var active := node.get_active_material(s)
		if (active != _materials.items[material_id]) if material_id >= 0 else (active is BaseMaterial3D):
			return true
	return false


## Sends the object's whole draw state, taking the new resources before letting the old go, so one it keeps is
## not freed and sent again.
func _refresh(id: int, node: MeshInstance3D) -> void:
	var old_mesh := _object_meshes[id]
	var old_materials := _object_materials[id]
	_object_meshes[id] = _acquire_mesh(node.mesh)
	var materials := PackedInt32Array()
	materials.resize(node.mesh.get_surface_count() if node.mesh != null else 0)
	for s in materials.size():
		materials[s] = _acquire_material(node.get_active_material(s))
	_object_materials[id] = materials
	_send_object(id)
	_release_mesh(old_mesh)
	for material_id in old_materials:
		_release_material(material_id)


func _send_object(id: int) -> void:
	_connection.send(GameProtocol.encode_object(id, _object_meshes[id], _object_visible[id] == 1, _object_materials[id]))


func _send_transforms() -> void:
	var count := 0
	for i in _moved_count:
		if _objects.items[_moved_ids[i]] != null:
			count += 1
	if count > 0:
		var bytes := GameProtocol.transforms_buffer(_transform_buffers, count)
		var entry := 0
		for i in _moved_count:
			var node := _objects.items[_moved_ids[i]] as MeshInstance3D
			if node != null:
				GameProtocol.write_transform(bytes, entry, _moved_ids[i], node.global_transform)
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
	id = _materials.add(material)
	if id == _material_bytes.size():
		_material_bytes.push_back(PackedByteArray())
		_material_textures.push_back(null)
		_material_texture_ids.push_back(-1)
	var texture := (material as BaseMaterial3D).albedo_texture
	_material_textures[id] = texture
	_material_texture_ids[id] = _acquire_texture(texture)
	_send_material(id, material)
	return id


func _release_material(id: int) -> void:
	var material: BaseMaterial3D = _materials.release(id) if id >= 0 else null
	if material != null:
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

	## A new id, with one user.
	func add(item: Object) -> int:
		var id := items.size()
		if _free.is_empty():
			items.push_back(item)
			uses.push_back(1)
		else:
			id = _free[-1]
			_free.remove_at(_free.size() - 1)
			items[id] = item
			uses[id] = 1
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
		_ids.erase((items[id] as Object).get_instance_id())
		items[id] = null
		_free.push_back(id)
