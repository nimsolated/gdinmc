extends GdUnitTestSuite
## Godot's meshes, textures, materials, sprites, MultiMeshes and collision shapes come out as the wire wants them, under
## --headless as the Game Process runs.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const ResourceEncoder := preload("res://addons/gdinmc_bridge/game/resource_encoder.gd")
const ShapeType := GameProtocol.ShapeType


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


func test_a_sprite_frame_gives_its_quad_and_its_place_in_the_texture() -> void:
	var sprite: Sprite3D = auto_free(Sprite3D.new())
	sprite.texture = _gradient(64, 32)
	sprite.hframes = 2
	sprite.frame = 1
	sprite.offset = Vector2(4, 2)
	sprite.pixel_size = 0.5
	sprite.flip_h = true
	var bytes := PackedByteArray()
	ResourceEncoder.write_sprite(bytes, 3, sprite, 7)
	assert_int(bytes.size()).is_equal(47)
	assert_int(bytes.decode_s32(9)).is_equal(7)
	assert_int(bytes[13]).is_equal(Vector3.AXIS_Z)
	# Frame 1 of 2 across is the texture's right 32 by 32 half, centred on the offset: from (4 - 16, 2 - 16) in pixels of 0.5.
	assert_array(_floats(bytes, 14, 4)).is_equal([-6.0, -7.0, 16.0, 16.0])
	# Flipped, the quad's left edge takes the frame's right edge: u from 1 back to 0.5.
	assert_array(_floats(bytes, 30, 4)).is_equal([-0.5, 1.0, 1.0, 0.0])
	assert_int(bytes[46]).is_equal(BaseMaterial3D.BILLBOARD_DISABLED)
	sprite.centered = false
	sprite.billboard = BaseMaterial3D.BILLBOARD_FIXED_Y
	ResourceEncoder.write_sprite(bytes, 3, sprite, 7)
	assert_array(_floats(bytes, 14, 2)).is_equal([2.0, 1.0])
	assert_int(bytes[46]).is_equal(BaseMaterial3D.BILLBOARD_FIXED_Y)


func test_an_atlas_frame_shows_its_region_and_keeps_a_top_margin_at_the_top() -> void:
	var frame := AtlasTexture.new()
	frame.atlas = _gradient(64, 32)
	frame.region = Rect2(16, 0, 16, 16)
	frame.margin = Rect2(0, 4, 0, 4)
	var sprite: Sprite3D = auto_free(Sprite3D.new())
	sprite.texture = frame
	sprite.pixel_size = 1
	var bytes := PackedByteArray()
	ResourceEncoder.write_sprite(bytes, 0, sprite, 0)
	assert_object(ResourceEncoder.sprite_texture(sprite)).is_same(frame.atlas)
	# The frame is 16 by 20 with its 4 empty rows on top, so the region's 16 rows fill the quad's lower part.
	assert_array(_floats(bytes, 14, 4)).is_equal([-8.0, -10.0, 16.0, 16.0])
	assert_array(_floats(bytes, 30, 4)).is_equal([0.25, 0.5, 0.25, 0.0])


func test_a_sprite_takes_its_look_from_its_flags() -> void:
	var sprite: Sprite3D = auto_free(Sprite3D.new())
	sprite.modulate = Color(1, 0.5, 0.25, 0.75)
	sprite.alpha_cut = SpriteBase3D.ALPHA_CUT_DISCARD
	sprite.texture_filter = BaseMaterial3D.TEXTURE_FILTER_NEAREST
	var bytes := PackedByteArray()
	ResourceEncoder.write_sprite_material(bytes, 2, sprite)
	assert_float(bytes.decode_float(21)).is_equal(0.75)
	assert_int(bytes[29]).is_equal(1)
	assert_int(bytes[34]).is_equal(BaseMaterial3D.CULL_DISABLED)
	# Nearest as set, and unshaded as a new Sprite3D is.
	assert_int(bytes[35]).is_equal(1 | 8)
	sprite.transparent = false
	ResourceEncoder.write_sprite_material(bytes, 2, sprite)
	assert_int(bytes[29]).is_equal(0)


func test_instance_floats_hold_twelve_floats_an_instance_and_four_more_with_colours() -> void:
	var multimesh := MultiMesh.new()
	multimesh.transform_format = MultiMesh.TRANSFORM_3D
	multimesh.instance_count = 3
	multimesh.buffer = _counted(3 * 12)
	assert_int(ResourceEncoder.instance_floats(multimesh).size()).is_equal(3 * 12)
	assert_int(ResourceEncoder.instance_flags(multimesh)).is_equal(0)
	multimesh.instance_count = 0
	multimesh.use_colors = true
	multimesh.instance_count = 3
	multimesh.buffer = _counted(3 * 16)
	assert_int(ResourceEncoder.instance_floats(multimesh).size()).is_equal(3 * 16)
	assert_int(ResourceEncoder.instance_flags(multimesh)).is_equal(1)
	multimesh.visible_instance_count = 2
	assert_array(ResourceEncoder.instance_floats(multimesh)).is_equal(_counted(2 * 16))


func _gradient(width: int, height: int) -> GradientTexture2D:
	var texture := GradientTexture2D.new()
	texture.gradient = Gradient.new()
	texture.width = width
	texture.height = height
	return texture


func _floats(bytes: PackedByteArray, at: int, count: int) -> Array[float]:
	var floats: Array[float] = []
	for i in count:
		floats.append(bytes.decode_float(at + i * 4))
	return floats


func _counted(count: int) -> PackedFloat32Array:
	var floats := PackedFloat32Array()
	for i in count:
		floats.append(i)
	return floats
func test_each_shape_gives_its_type_and_values() -> void:
	var box := BoxShape3D.new()
	box.size = Vector3(1, 2, 3)
	var sphere := SphereShape3D.new()
	sphere.radius = 0.75
	var capsule := CapsuleShape3D.new()
	capsule.radius = 0.25
	capsule.height = 2
	var cylinder := CylinderShape3D.new()
	cylinder.radius = 0.5
	cylinder.height = 3
	var hull := ConvexPolygonShape3D.new()
	hull.points = PackedVector3Array([Vector3.ZERO, Vector3.RIGHT, Vector3.UP, Vector3.BACK])
	var triangles := ConcavePolygonShape3D.new()
	triangles.set_faces(PackedVector3Array([Vector3.ZERO, Vector3.RIGHT, Vector3.UP]))
	var plane := WorldBoundaryShape3D.new()
	plane.plane = Plane(Vector3.UP, -1)
	assert_array(ResourceEncoder.shape_values(box)).is_equal([ShapeType.BOX, PackedFloat32Array([1, 2, 3])])
	assert_array(ResourceEncoder.shape_values(sphere)).is_equal([ShapeType.SPHERE, PackedFloat32Array([0.75])])
	assert_array(ResourceEncoder.shape_values(capsule)).is_equal([ShapeType.CAPSULE, PackedFloat32Array([0.25, 2])])
	assert_array(ResourceEncoder.shape_values(cylinder)).is_equal([ShapeType.CYLINDER, PackedFloat32Array([0.5, 3])])
	assert_array(ResourceEncoder.shape_values(hull)).is_equal([ShapeType.HULL,
			PackedFloat32Array([0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1])])
	assert_array(ResourceEncoder.shape_values(triangles)).is_equal([ShapeType.TRIANGLES,
			PackedFloat32Array([0, 0, 0, 1, 0, 0, 0, 1, 0])])
	assert_array(ResourceEncoder.shape_values(plane)).is_equal([ShapeType.PLANE, PackedFloat32Array([0, 1, 0, -1])])
	assert_array(ResourceEncoder.shape_values(SeparationRayShape3D.new())).is_empty()
	assert_array(ResourceEncoder.shape_values(ConvexPolygonShape3D.new())).is_empty()


## The layout GodotPhysics3D's rays find: samples one unit apart, centred on the origin, row by row along +Z.
func test_a_height_map_gives_two_triangles_a_square() -> void:
	var map := HeightMapShape3D.new()
	map.map_width = 3
	map.map_depth = 2
	map.map_data = PackedFloat32Array([0, 1, 2, 3, 4, 5])
	var values: Array = ResourceEncoder.shape_values(map)
	assert_int(values[0]).is_equal(ShapeType.TRIANGLES)
	var corners := PackedVector3Array()
	var floats: PackedFloat32Array = values[1]
	for at in range(0, floats.size(), 3):
		corners.append(Vector3(floats[at], floats[at + 1], floats[at + 2]))
	assert_int(corners.size()).is_equal(2 * 2 * 3)
	for corner in [Vector3(-1, 0, -0.5), Vector3(0, 1, -0.5), Vector3(1, 2, -0.5), Vector3(-1, 3, 0.5), Vector3(1, 5, 0.5)]:
		assert_bool(corners.has(corner)).is_true()


func test_a_body_gives_its_enabled_shapes_placed_in_it() -> void:
	var body: StaticBody3D = auto_free(StaticBody3D.new())
	var box := CollisionShape3D.new()
	box.shape = BoxShape3D.new()
	box.position = Vector3(0, 1, 0)
	body.add_child(box)
	var off := CollisionShape3D.new()
	off.shape = SphereShape3D.new()
	off.disabled = true
	body.add_child(off)
	assert_array(ResourceEncoder.body_shapes(body)).is_equal([
		[ShapeType.BOX, Transform3D(Basis.IDENTITY, Vector3(0, 1, 0)), PackedFloat32Array([1, 1, 1])],
	])


func test_a_csg_root_gives_its_mesh_as_triangles_while_it_collides() -> void:
	var csg: CSGBox3D = auto_free(CSGBox3D.new())
	csg.use_collision = true
	get_tree().root.add_child(csg)
	await get_tree().process_frame
	var shapes := ResourceEncoder.body_shapes(csg)
	assert_int(shapes.size()).is_equal(1)
	assert_int(shapes[0][0]).is_equal(ShapeType.TRIANGLES)
	assert_int((shapes[0][2] as PackedFloat32Array).size()).is_equal(12 * 9)
	csg.use_collision = false
	assert_array(ResourceEncoder.body_shapes(csg)).is_empty()


func test_a_grid_map_gives_each_cell_s_item_shapes_at_the_cell() -> void:
	var library := MeshLibrary.new()
	library.create_item(0)
	library.set_item_shapes(0, [BoxShape3D.new(), Transform3D(Basis.IDENTITY, Vector3(0, 0.5, 0))])
	var grid: GridMap = auto_free(GridMap.new())
	grid.mesh_library = library
	grid.cell_size = Vector3(2, 2, 2)
	grid.set_cell_item(Vector3i(1, 0, 0), 0)
	assert_array(ResourceEncoder.body_shapes(grid)).is_equal([
		[ShapeType.BOX, Transform3D(Basis.IDENTITY, Vector3(3, 1.5, 1)), PackedFloat32Array([1, 1, 1])],
	])
