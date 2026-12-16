extends GdUnitTestSuite
## A body's region: its bounds grown by the margin and by the distance it covers in the lookahead, out to whole cells.
## A path's regions: a box round each piece of at most 8 blocks, grown by the radius and the path's margin.

const BlockRegions := preload("res://addons/gdinmc_bridge/game/block_regions.gd")


func test_a_body_at_rest_gets_its_bounds_and_the_margin_in_whole_cells() -> void:
	# A ball of radius 0.4 resting at (1.5, 0.4, -2.5).
	var region := BlockRegions.region(AABB(Vector3(1.1, 0, -2.9), Vector3(0.8, 0.8, 0.8)), 0.0)
	assert_that(region).is_equal(AABB(Vector3(-1, -2, -5), Vector3(5, 5, 5)))


func test_bounds_on_whole_cells_stay_on_them() -> void:
	var region := BlockRegions.region(AABB(Vector3.ZERO, Vector3.ONE), 0.0)
	assert_that(region).is_equal(AABB(Vector3(-2, -2, -2), Vector3(5, 5, 5)))


func test_speed_grows_the_region_by_the_distance_covered_in_the_lookahead() -> void:
	# 8 units a second covers 2 in a quarter second, on every side.
	var region := BlockRegions.region(AABB(Vector3.ZERO, Vector3.ONE), 8.0)
	assert_that(region).is_equal(AABB(Vector3(-4, -4, -4), Vector3(9, 9, 9)))


func test_a_path_s_boxes_hold_every_point_of_it_and_the_margin_round_it() -> void:
	var from := Vector3(0.3, 40.7, -2.2)
	var to := Vector3(150.1, -20.4, 77.9)
	var radius := 0.5
	var reach := Vector3.ONE * (radius + BlockRegions.PATH_MARGIN)
	var missed: Array[Vector3] = []
	for step in 1001:
		var point := from.lerp(to, step / 1000.0)
		var held := false
		for piece in BlockRegions.pieces(from, to):
			held = held or BlockRegions.along(from, to, radius, piece).encloses(AABB(point - reach, reach * 2))
		if not held:
			missed.append(point)
	assert_array(missed).is_empty()


func test_a_long_ray_is_cut_into_pieces_of_at_most_8_blocks() -> void:
	# The sample scene's ray: 40 blocks straight down, so 5 pieces of 8, and half a block more makes 6.
	var from := Vector3(8.5, 38, -4.5)
	var to := Vector3(8.5, -2, -4.5)
	assert_int(BlockRegions.pieces(from, to)).is_equal(5)
	assert_int(BlockRegions.pieces(from, to + Vector3.DOWN * 0.5)).is_equal(6)
	var cells := 0
	for piece in 5:
		var box := BlockRegions.along(from, to, 0.0, piece)
		assert_that(box).is_equal(AABB(Vector3(7, 29 - 8 * piece, -6), Vector3(3, 10, 3)))
		cells += int(box.get_volume())
	assert_int(cells).is_equal(450)


func test_a_long_diagonal_ray_asks_for_a_small_part_of_the_box_round_it() -> void:
	var from := Vector3(0.5, 0.5, 0.5)
	var to := from + Vector3.ONE.normalized() * 200
	var cells := 0
	for piece in BlockRegions.pieces(from, to):
		cells += int(BlockRegions.along(from, to, 0.0, piece).get_volume())
	# Under 1% of one box round the whole ray, some 1.5 million cells.
	assert_int(cells).is_less(int(AABB(from, Vector3.ZERO).expand(to).get_volume() / 100))


func test_a_path_of_no_length_is_one_box_round_its_point() -> void:
	var point := Vector3(0.5, 0.5, 0.5)
	assert_int(BlockRegions.pieces(point, point)).is_equal(1)
	assert_that(BlockRegions.along(point, point, 0.0, 0)).is_equal(AABB(Vector3(-1, -1, -1), Vector3(3, 3, 3)))
