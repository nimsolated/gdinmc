extends GdUnitTestSuite
## The game plays at Minecraft's master volume through one amplifier kept last on the Master bus.

const GameVolume := preload("res://addons/gdinmc_bridge/game/game_volume.gd")

var _layout: AudioBusLayout


func before_test() -> void:
	_layout = AudioServer.generate_bus_layout()


func after_test() -> void:
	AudioServer.set_bus_layout(_layout)


func test_the_amplifier_follows_minecraft_s_volume_and_leaves_the_bus_volume_alone() -> void:
	AudioServer.set_bus_volume_db(0, -3.0)
	var volume := GameVolume.new()
	volume.follow(1.0)
	assert_float(_last_amplifier().volume_db).is_equal_approx(0.0, 0.001)
	volume.follow(0.5)
	assert_float(_last_amplifier().volume_db).is_equal_approx(-6.0206, 0.001)
	volume.follow(0.0)
	assert_float(_last_amplifier().volume_db).is_equal(GameVolume.SILENT_DB)
	volume.follow(0.00001)
	assert_float(_last_amplifier().volume_db).is_equal(GameVolume.SILENT_DB)
	assert_float(AudioServer.get_bus_volume_db(0)).is_equal(-3.0)
	assert_int(_amplifiers()).is_equal(1)


func test_the_amplifier_goes_back_last_after_the_game_adds_an_effect_or_loads_a_layout() -> void:
	var volume := GameVolume.new()
	volume.follow(0.5)
	var reverb := AudioEffectReverb.new()
	AudioServer.add_bus_effect(0, reverb)
	volume.follow(0.5)
	assert_object(_last_amplifier()).is_not_null()
	assert_int(_amplifiers()).is_equal(1)
	assert_object(AudioServer.get_bus_effect(0, AudioServer.get_bus_effect_count(0) - 2)).is_same(reverb)

	AudioServer.set_bus_layout(AudioBusLayout.new())
	assert_int(_amplifiers()).is_equal(0)
	volume.follow(0.5)
	assert_int(_amplifiers()).is_equal(1)


func test_the_amplifier_leaves_with_the_game() -> void:
	var volume := GameVolume.new()
	volume.follow(0.5)
	volume.end()
	assert_int(_amplifiers()).is_equal(0)


## The Master bus's last effect when it is an amplifier, else null.
func _last_amplifier() -> AudioEffectAmplify:
	var count := AudioServer.get_bus_effect_count(0)
	return AudioServer.get_bus_effect(0, count - 1) as AudioEffectAmplify if count > 0 else null


func _amplifiers() -> int:
	var found := 0
	for at in AudioServer.get_bus_effect_count(0):
		found += 1 if AudioServer.get_bus_effect(0, at) is AudioEffectAmplify else 0
	return found
