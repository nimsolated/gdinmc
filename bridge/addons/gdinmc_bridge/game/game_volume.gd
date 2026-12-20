extends RefCounted

## [P] Plays the game at Minecraft's master volume with one AudioEffectAmplify kept last on the Master bus, so the game's own
## bus volumes and effects stay as its project sets them.

## The amplifier's level at Minecraft's volume 0, as AudioEffectAmplify goes no lower.
const SILENT_DB := -80.0
const MASTER_BUS := 0

var _amplifier := AudioEffectAmplify.new()


## Sets the amplifier for Minecraft's [param volume], from 0 to 1, and puts it back last on the Master bus where the game
## added an effect after it or loaded a bus layout without it.
func follow(volume: float) -> void:
	var level := SILENT_DB if volume <= 0.0 else maxf(linear_to_db(volume), SILENT_DB)
	if _amplifier.volume_db != level:
		_amplifier.volume_db = level
	var last := AudioServer.get_bus_effect_count(MASTER_BUS) - 1
	if last >= 0 and AudioServer.get_bus_effect(MASTER_BUS, last) == _amplifier:
		return
	var at := _index()
	if at >= 0:
		AudioServer.remove_bus_effect(MASTER_BUS, at)
	AudioServer.add_bus_effect(MASTER_BUS, _amplifier)


## Takes the amplifier off the Master bus, as the game leaves Minecraft.
func end() -> void:
	var at := _index()
	if at >= 0:
		AudioServer.remove_bus_effect(MASTER_BUS, at)


func _index() -> int:
	for at in AudioServer.get_bus_effect_count(MASTER_BUS):
		if AudioServer.get_bus_effect(MASTER_BUS, at) == _amplifier:
			return at
	return -1
