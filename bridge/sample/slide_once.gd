extends Node3D

## Slides to REST and stays, so GDinMC's client run can check the last transform it got.

const REST := Vector3(1.5, 0.5, -5.0)
const SPEED := 1.0


func _physics_process(delta: float) -> void:
	position = position.move_toward(REST, SPEED * delta)
	# Setting the same position still notifies a move, which would send this node every frame.
	if position == REST:
		set_physics_process(false)
