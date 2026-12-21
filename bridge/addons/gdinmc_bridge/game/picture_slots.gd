extends RefCounted

## [P] Which slots of the shared pool the game may copy into. A slot is taken for a picture's copy and stays out until Minecraft
## sends it back with a SLOT_RETURN, as it may still be drawing from it.

var _lent := PackedByteArray()


func _init(count: int) -> void:
	_lent.resize(count)


## A free slot, now taken, or -1 when Minecraft holds them all.
func take() -> int:
	var slot := _lent.find(0)
	if slot >= 0:
		_lent[slot] = 1
	return slot


func has_free() -> bool:
	return _lent.has(0)


## Frees [param slot], and whether it was taken: a SLOT_RETURN for a slot the game never lent is a mistake to ignore.
func give_back(slot: int) -> bool:
	if slot < 0 or slot >= _lent.size() or _lent[slot] == 0:
		return false
	_lent[slot] = 0
	return true
