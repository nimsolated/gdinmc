extends AnimatableBody3D

## Moves by its offset once, from when a body enters its trigger, so GDinMC's client run can ride it or be pushed
## by it. The trigger masks only layer 32, which in the game holds the Owner's body and Minecraft's blocks.

const SPEED := 1.0

@export var offset := Vector3.ZERO

var _end := Vector3.ZERO


func _ready() -> void:
	_end = position + offset
	set_physics_process(false)


func start(_body: Node3D) -> void:
	set_physics_process(position != _end)


func _physics_process(delta: float) -> void:
	position = position.move_toward(_end, SPEED * delta)
	if position == _end:
		set_physics_process(false)
