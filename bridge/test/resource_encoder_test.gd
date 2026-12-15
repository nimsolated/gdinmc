extends GdUnitTestSuite
## Godot's meshes, textures and materials come out as the wire wants them, under --headless as the Game Process runs.

const ResourceEncoder := preload("res://addons/gdinmc_bridge/game/resource_encoder.gd")


func test_a_box_turns_its_front_faces_counter_clockwise() -> void:
	var surface: Array = ResourceEncoder.mesh_surfaces(BoxMesh.new())[0]
	var vertices: PackedVector3Array = surface[Mesh.ARRAY_VERTEX]
	var indices: PackedInt32Array = surface[Mesh.ARRAY_INDEX]
	assert_int(indices.size()).is_equal(36)
	var a := vertices[indices[0]]
	var normal: Vector3 = surface[Mesh.ARRAY_NORMAL][indices[0]]
	assert_float((vertices[indices[1]] - a).cross(vertices[indices[2]] - a).dot(normal)).is_greater(0.0)


func test_missing_arrays_are_filled() -> void:
	var arrays := []
	arrays.resize(Mesh.ARRAY_MAX)
	arrays[Mesh.ARRAY_VERTEX] = PackedVector3Array([Vector3.ZERO, Vector3.RIGHT, Vector3.UP])
	var mesh := ArrayMesh.new()
	mesh.add_surface_from_arrays(Mesh.PRIMITIVE_TRIANGLES, arrays)
	var surface: Array = ResourceEncoder.mesh_surfaces(mesh)[0]
	assert_array(surface[Mesh.ARRAY_NORMAL]).is_equal(PackedVector3Array([Vector3.UP, Vector3.UP, Vector3.UP]))
	assert_array(surface[Mesh.ARRAY_TEX_UV]).is_equal(PackedVector2Array([Vector2.ZERO, Vector2.ZERO, Vector2.ZERO]))
	assert_array(surface[Mesh.ARRAY_INDEX]).is_equal(PackedInt32Array([0, 2, 1]))


func test_a_surface_that_is_not_triangles_is_empty() -> void:
	assert_array(ResourceEncoder.mesh_surfaces(PointMesh.new())[0]).is_empty()


func test_a_material_gives_its_colour_and_transparency() -> void:
	var material := StandardMaterial3D.new()
	material.albedo_color = Color(0.15, 0.35, 0.95, 0.5)
	var bytes := PackedByteArray()
	var wire_modes := {
		BaseMaterial3D.TRANSPARENCY_DISABLED: 0,
		BaseMaterial3D.TRANSPARENCY_ALPHA_SCISSOR: 1,
		BaseMaterial3D.TRANSPARENCY_ALPHA_HASH: 1,
		BaseMaterial3D.TRANSPARENCY_ALPHA: 2,
		BaseMaterial3D.TRANSPARENCY_ALPHA_DEPTH_PRE_PASS: 2,
	}
	for mode: BaseMaterial3D.Transparency in wire_modes:
		material.transparency = mode
		ResourceEncoder.write_material(bytes, 4, material, -1)
		assert_int(bytes[29]).is_equal(wire_modes[mode])
	assert_float(bytes.decode_float(9)).is_equal_approx(0.15, 0.000001)
	assert_float(bytes.decode_float(13)).is_equal_approx(0.35, 0.000001)
	assert_float(bytes.decode_float(17)).is_equal_approx(0.95, 0.000001)
	assert_float(bytes.decode_float(21)).is_equal(0.5)
	assert_int(bytes.decode_s32(25)).is_equal(-1)


func test_a_gradient_gives_rgba8_of_its_size() -> void:
	var texture := GradientTexture2D.new()
	texture.gradient = Gradient.new()
	texture.width = 64
	texture.height = 32
	var image := ResourceEncoder.texture_image(texture)
	assert_int(image.get_format()).is_equal(Image.FORMAT_RGBA8)
	assert_int(image.get_width()).is_equal(64)
	assert_int(image.get_height()).is_equal(32)
	assert_int(image.get_data().size()).is_equal(64 * 32 * 4)


func test_a_gradient_whose_rid_came_first_still_gives_its_image() -> void:
	var texture := GradientTexture2D.new()
	# A material loading from a scene takes the RID first; under --headless that leaves an empty placeholder.
	texture.get_rid()
	texture.gradient = Gradient.new()
	var image := ResourceEncoder.texture_image(texture)
	assert_object(image).is_not_null()
	assert_int(image.get_width()).is_equal(texture.width)


func test_a_texture_too_big_shrinks_and_keeps_its_aspect() -> void:
	var texture := ImageTexture.create_from_image(Image.create(4096, 8, false, Image.FORMAT_RGBA8))
	var image := ResourceEncoder.texture_image(texture)
	assert_int(image.get_width()).is_equal(2048)
	assert_int(image.get_height()).is_equal(4)
