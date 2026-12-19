extends GdUnitTestSuite

const PictureSlots := preload("res://addons/gdinmc_bridge/game/picture_slots.gd")


func test_take_gives_each_slot_once_until_it_comes_back() -> void:
	var slots := PictureSlots.new(2)
	assert_int(slots.take()).is_equal(0)
	assert_int(slots.take()).is_equal(1)
	assert_int(slots.take()).is_equal(-1)
	assert_bool(slots.give_back(1)).is_true()
	assert_int(slots.take()).is_equal(1)


func test_give_back_ignores_a_slot_that_was_not_lent() -> void:
	var slots := PictureSlots.new(2)
	assert_bool(slots.give_back(0)).is_false()
	assert_bool(slots.give_back(2)).is_false()
	assert_bool(slots.give_back(-1)).is_false()
	slots.take()
	assert_bool(slots.give_back(0)).is_true()
	assert_bool(slots.give_back(0)).is_false()
