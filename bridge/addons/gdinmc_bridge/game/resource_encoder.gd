extends RefCounted

## Turns Godot's meshes, textures, materials, sprites, MultiMesh buffers and collision shapes into the plain data
## game_protocol.gd encodes.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameProtocol := preload("game_protocol.gd")
const MAX_TEXTURE_SIDE := 2048
## The wire's transparency for each BaseMaterial3D.Transparency: opaque, blend, cutout, cutout, blend.
const TRANSPARENCY: Array[int] = [0, 2, 1, 1, 2]
## The wire's transparency for each SpriteBase3D.AlphaCutMode of a transparent sprite, as Godot picks its material: disabled and
## the opaque pre-pass blend, discard and hash cut out.
const SPRITE_TRANSPARENCY: Array[int] = [2, 1, 2, 1]
const NEAREST_FILTERS: Array[int] = [
	BaseMaterial3D.TEXTURE_FILTER_NEAREST,
	BaseMaterial3D.TEXTURE_FILTER_NEAREST_WITH_MIPMAPS,
	BaseMaterial3D.TEXTURE_FILTER_NEAREST_WITH_MIPMAPS_ANISOTROPIC,
]


## Each surface of [param mesh] as [method GameProtocol.encode_mesh] takes it.
static func mesh_surfaces(mesh: Mesh) -> Array[Array]:
	var surfaces: Array[Array] = []
	for s in mesh.get_surface_count():
		surfaces.append(_surface(mesh, s))
	return surfaces


## [param texture]'s pixels as RGBA8 with no mipmaps, at most MAX_TEXTURE_SIDE on a side, or null when it has none.
static func texture_image(texture: Texture2D) -> Image:
	var image := texture.get_image()
	if image == null:
		# Under --headless a generated texture whose RID was taken before its image was made (as a material loading
		# from a scene takes it) keeps the dummy renderer's empty placeholder; a fresh copy makes its image again.
		image = (texture.duplicate() as Texture2D).get_image()
	if image == null or image.is_empty():
		return null
	# get_image can hand back the texture's own Image (it does under --headless), which must not change.
	image = image.duplicate()
	if image.is_compressed() and image.decompress() != OK:
		return null
	image.clear_mipmaps()
	image.convert(Image.FORMAT_RGBA8)
	var side := maxi(image.get_width(), image.get_height())
	if side > MAX_TEXTURE_SIDE:
		image.resize(maxi(1, image.get_width() * MAX_TEXTURE_SIDE / side),
				maxi(1, image.get_height() * MAX_TEXTURE_SIDE / side), Image.INTERPOLATE_BILINEAR)
	return image


## Writes [param material]'s MATERIAL message into [param bytes], allocating nothing once [param bytes] has its size.
static func write_material(bytes: PackedByteArray, id: int, material: BaseMaterial3D, texture_id: int) -> void:
	var flags := 0
	if material.texture_filter in NEAREST_FILTERS:
		flags |= 1
	if material.texture_repeat:
		flags |= 2
	if material.vertex_color_use_as_albedo:
		flags |= 4
	if material.shading_mode == BaseMaterial3D.SHADING_MODE_UNSHADED:
		flags |= 8
	GameProtocol.write_material(bytes, id, material.albedo_color, texture_id, TRANSPARENCY[material.transparency],
			material.alpha_scissor_threshold, material.cull_mode, flags,
			Vector2(material.uv1_scale.x, material.uv1_scale.y), Vector2(material.uv1_offset.x, material.uv1_offset.y))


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


static func _surface(mesh: Mesh, s: int) -> Array:
	# Only ArrayMesh binds surface_get_primitive_type; the RenderingServer knows it for every mesh, headless too.
	if RenderingServer.mesh_get_surface(mesh.get_rid(), s).get("primitive") != RenderingServer.PRIMITIVE_TRIANGLES:
		return []
	var arrays := mesh.surface_get_arrays(s)
	var vertices: PackedVector3Array = arrays[Mesh.ARRAY_VERTEX]
	if arrays[Mesh.ARRAY_NORMAL] == null:
		var normals := PackedVector3Array()
		normals.resize(vertices.size())
		normals.fill(Vector3.UP)
		arrays[Mesh.ARRAY_NORMAL] = normals
	if arrays[Mesh.ARRAY_TEX_UV] == null:
		var uvs := PackedVector2Array()
		uvs.resize(vertices.size())
		arrays[Mesh.ARRAY_TEX_UV] = uvs
	var indices := PackedInt32Array()
	if arrays[Mesh.ARRAY_INDEX] == null:
		indices.resize(vertices.size())
		for i in indices.size():
			indices[i] = i
	else:
		indices = arrays[Mesh.ARRAY_INDEX]
	# Godot's front faces are clockwise and OpenGL's counter-clockwise: swapping each triangle's last two indices here
	# lets the mod draw them as they come.
	for i in range(0, indices.size() - 2, 3):
		var second := indices[i + 1]
		indices[i + 1] = indices[i + 2]
		indices[i + 2] = second
	arrays[Mesh.ARRAY_INDEX] = indices
	return arrays


## Writes the MATERIAL that draws [param sprite]: Godot builds a sprite's material from its own flags, not from a Material.
static func write_sprite_material(bytes: PackedByteArray, id: int, sprite: SpriteBase3D) -> void:
	var flags := 0
	if sprite.texture_filter in NEAREST_FILTERS:
		flags |= 1
	if not sprite.shaded:
		flags |= 8
	GameProtocol.write_material(bytes, id, sprite.modulate, -1, SPRITE_TRANSPARENCY[sprite.alpha_cut] if sprite.transparent else 0,
			sprite.alpha_scissor_threshold, BaseMaterial3D.CULL_DISABLED if sprite.double_sided else BaseMaterial3D.CULL_BACK, flags,
			Vector2.ONE, Vector2.ZERO)


## The texture whose pixels [param sprite] shows now: its frame's, or the atlas of an AtlasTexture frame. Null for none.
static func sprite_texture(sprite: SpriteBase3D) -> Texture2D:
	var texture := _frame_texture(sprite)
	return (texture as AtlasTexture).atlas if texture is AtlasTexture else texture


## Writes [param sprite]'s SPRITE message into [param bytes] in place: its quad and its frame's place in [method sprite_texture],
## laid out as Godot's Sprite3D and AnimatedSprite3D draw them, and its billboard mode.
static func write_sprite(bytes: PackedByteArray, id: int, sprite: SpriteBase3D, texture_id: int) -> void:
	var texture := _frame_texture(sprite)
	if texture == null:
		GameProtocol.write_sprite(bytes, id, -1, sprite.axis, Rect2(), Vector2.ZERO, Vector2.ZERO, sprite.billboard)
		return
	var size := texture.get_size()
	var source := Rect2(Vector2.ZERO, size)
	if sprite is Sprite3D:
		var sheet := sprite as Sprite3D
		if sheet.region_enabled:
			source = sheet.region_rect
		source.size /= Vector2(sheet.hframes, sheet.vframes)
		source.position += Vector2(sheet.frame % sheet.hframes, sheet.frame / sheet.hframes) * source.size
	var quad := Rect2(sprite.offset, source.size)
	if sprite.centered:
		quad.position -= source.size / 2
	if texture is AtlasTexture:
		# AtlasTexture.get_rect_region, which scripts cannot call: the frame moves into the atlas and is cut to the region,
		# and the quad shrinks with it, flipped upright since the quad's y grows up where the texture's rows grow down.
		var atlas := texture as AtlasTexture
		size = atlas.atlas.get_size()
		var region := Rect2(atlas.region.position, Vector2(atlas.region.size.x if atlas.region.size.x > 0 else size.x,
				atlas.region.size.y if atlas.region.size.y > 0 else size.y))
		var scale := quad.size / source.size
		source.position += atlas.region.position - atlas.margin.position
		var cut := region.intersection(source)
		var shrunk := Rect2(quad.position + (cut.position - source.position) * scale, cut.size * scale)
		shrunk.position.y = quad.end.y - (shrunk.end.y - quad.position.y)
		quad = shrunk
		source = cut
	var uv_scale := source.size / size
	var uv_offset := source.position / size
	if sprite.flip_h:
		uv_offset.x += uv_scale.x
		uv_scale.x = -uv_scale.x
	if sprite.flip_v:
		uv_offset.y += uv_scale.y
		uv_scale.y = -uv_scale.y
	GameProtocol.write_sprite(bytes, id, texture_id, sprite.axis,
			Rect2(quad.position * sprite.pixel_size, quad.size * sprite.pixel_size), uv_scale, uv_offset, sprite.billboard)


## [param multimesh]'s visible instances as INSTANCES sends them: the buffer itself when all show, so an unchanged MultiMesh
## is compared without a copy. Empty for none and for a 2D MultiMesh, which a MultiMeshInstance3D does not place in 3D.
static func instance_floats(multimesh: MultiMesh) -> PackedFloat32Array:
	if multimesh == null or multimesh.transform_format != MultiMesh.TRANSFORM_3D:
		return PackedFloat32Array()
	var buffer := multimesh.buffer
	var shown := multimesh.visible_instance_count
	if shown < 0 or shown >= multimesh.instance_count:
		return buffer
	return buffer.slice(0, buffer.size() / multimesh.instance_count * shown)


## What follows each transform in [method instance_floats]: 1 for colours, 2 for custom data.
static func instance_flags(multimesh: MultiMesh) -> int:
	if multimesh == null:
		return 0
	return (1 if multimesh.use_colors else 0) | (2 if multimesh.use_custom_data else 0)


static func _frame_texture(sprite: SpriteBase3D) -> Texture2D:
	var texture: Texture2D = null
	if sprite is Sprite3D:
		texture = (sprite as Sprite3D).texture
	else:
		var animated := sprite as AnimatedSprite3D
		var frames := animated.sprite_frames
		if frames != null and frames.has_animation(animated.animation) \
				and animated.frame < frames.get_frame_count(animated.animation):
			texture = frames.get_frame_texture(animated.animation, animated.frame)
	# An AtlasTexture with no atlas draws nothing in Godot either.
	if texture is AtlasTexture and (texture as AtlasTexture).atlas == null:
		return null
	return texture
