extends GdUnitTestSuite
## A body's region: its bounds grown by the margin and by the distance it covers in the lookahead, out to whole cells.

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
