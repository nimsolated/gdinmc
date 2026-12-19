extends GdUnitTestSuite
## Godot's collision shapes come out as the wire wants them, under --headless as the Game Process runs.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const ResourceEncoder := preload("res://addons/gdinmc_bridge/game/resource_encoder.gd")
const ShapeType := GameProtocol.ShapeType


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
