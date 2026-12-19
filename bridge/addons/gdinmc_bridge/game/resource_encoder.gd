extends RefCounted

## Turns Godot's collision shapes into the plain data game_protocol.gd encodes.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameProtocol := preload("game_protocol.gd")


## [param node]'s solid shapes as [method GameProtocol.encode_body] takes them, each placed in [param node]: a
## CollisionObject3D's enabled shapes, a root CSGShape3D's mesh as triangles while it collides, or the shapes of each
## GridMap cell's item.
static func body_shapes(node: Node3D) -> Array[Array]:
	var shapes: Array[Array] = []
	if node is CollisionObject3D:
		var body := node as CollisionObject3D
		for owner_id in body.get_shape_owners():
			if not body.is_shape_owner_disabled(owner_id):
				var place := body.shape_owner_get_transform(owner_id)
				for s in body.shape_owner_get_shape_count(owner_id):
					_add_shape(shapes, body.shape_owner_get_shape(owner_id, s), place)
	elif node is CSGShape3D:
		var csg := node as CSGShape3D
		var meshes := csg.get_meshes()
		if csg.use_collision and meshes.size() == 2:
			shapes.append([GameProtocol.ShapeType.TRIANGLES, meshes[0] as Transform3D,
					_floats((meshes[1] as Mesh).get_faces())])
	elif node is GridMap:
		var grid := node as GridMap
		if grid.mesh_library != null:
			for cell in grid.get_used_cells():
				# As GridMap places an item's shapes: the cell's turn, scaled, at the cell's centre.
				var place := Transform3D(grid.get_cell_item_basis(cell).scaled(Vector3.ONE * grid.cell_scale),
						grid.map_to_local(cell))
				var item_shapes := grid.mesh_library.get_item_shapes(grid.get_cell_item(cell))
				for at in range(0, item_shapes.size(), 2):
					_add_shape(shapes, item_shapes[at] as Shape3D, place * (item_shapes[at + 1] as Transform3D))
	return shapes


## [param shape]'s BODY type and values, or an empty array for a shape nothing stands on, as a
## SeparationRayShape3D or an empty hull.
static func shape_values(shape: Shape3D) -> Array:
	if shape is BoxShape3D:
		var size := (shape as BoxShape3D).size
		return [GameProtocol.ShapeType.BOX, PackedFloat32Array([size.x, size.y, size.z])]
	if shape is SphereShape3D:
		return [GameProtocol.ShapeType.SPHERE, PackedFloat32Array([(shape as SphereShape3D).radius])]
	if shape is CapsuleShape3D:
		var capsule := shape as CapsuleShape3D
		return [GameProtocol.ShapeType.CAPSULE, PackedFloat32Array([capsule.radius, capsule.height])]
	if shape is CylinderShape3D:
		var cylinder := shape as CylinderShape3D
		return [GameProtocol.ShapeType.CYLINDER, PackedFloat32Array([cylinder.radius, cylinder.height])]
	if shape is ConvexPolygonShape3D and not (shape as ConvexPolygonShape3D).points.is_empty():
		return [GameProtocol.ShapeType.HULL, _floats((shape as ConvexPolygonShape3D).points)]
	if shape is ConcavePolygonShape3D:
		return [GameProtocol.ShapeType.TRIANGLES, _floats((shape as ConcavePolygonShape3D).get_faces())]
	if shape is HeightMapShape3D:
		return [GameProtocol.ShapeType.TRIANGLES, _floats(_height_map_faces(shape as HeightMapShape3D))]
	if shape is WorldBoundaryShape3D:
		var plane := (shape as WorldBoundaryShape3D).plane
		return [GameProtocol.ShapeType.PLANE, PackedFloat32Array([plane.normal.x, plane.normal.y, plane.normal.z, plane.d])]
	return []


static func _add_shape(shapes: Array[Array], shape: Shape3D, place: Transform3D) -> void:
	var values := shape_values(shape) if shape != null else []
	if not values.is_empty():
		shapes.append([values[0], place, values[1]])


## Godot centres a height map on its origin, one unit between samples: two triangles a square.
static func _height_map_faces(map: HeightMapShape3D) -> PackedVector3Array:
	var faces := PackedVector3Array()
	var width := map.map_width
	var depth := map.map_depth
	var heights := map.map_data
	var corner := Vector3(-(width - 1) / 2.0, 0, -(depth - 1) / 2.0)
	for z in depth - 1:
		for x in width - 1:
			var a := corner + Vector3(x, heights[z * width + x], z)
			var b := corner + Vector3(x + 1, heights[z * width + x + 1], z)
			var c := corner + Vector3(x, heights[(z + 1) * width + x], z + 1)
			var d := corner + Vector3(x + 1, heights[(z + 1) * width + x + 1], z + 1)
			faces.append_array([a, b, c, b, d, c])
	return faces


static func _floats(points: PackedVector3Array) -> PackedFloat32Array:
	return points.to_byte_array().to_float32_array()
