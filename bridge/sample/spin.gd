extends Node3D

## Turns forever, so GDinMC's client run sees an object that moves every frame.

const RADIANS_PER_SECOND := 1.0


func _physics_process(delta: float) -> void:
	rotate_y(RADIANS_PER_SECOND * delta)
