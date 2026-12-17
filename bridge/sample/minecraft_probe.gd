extends Node3D

## Moves small marker boxes by what the game reads from Minecraft, so GDinMC's client test run checks each value by where
## its marker is. Each marker has its own scale, which the run finds it by.

## Rises by 1 once Minecraft.is_in_minecraft() is true, which also shows that the Minecraft classes resolve.
@onready var _in_minecraft: Node3D = $InMinecraft


func _process(_delta: float) -> void:
	# Only on a change, since each set sends the marker's transform to Minecraft again.
	var y := 1.0 if Minecraft.is_in_minecraft() else 0.0
	if _in_minecraft.position.y != y:
		_in_minecraft.position.y = y
