extends RefCounted

## Turns Godot's meshes, textures and materials into the plain data game_protocol.gd encodes.
## No class_name: this is copied into players' projects and must not add global names there.

const GameProtocol := preload("game_protocol.gd")
const MAX_TEXTURE_SIDE := 2048
## The wire's transparency for each BaseMaterial3D.Transparency: opaque, blend, cutout, cutout, blend.
const TRANSPARENCY: Array[int] = [0, 2, 1, 1, 2]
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
