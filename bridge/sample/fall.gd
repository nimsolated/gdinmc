extends CharacterBody3D

## Falls with move_and_slide until it stands, so GDinMC's client run sees a CharacterBody3D land on Minecraft's blocks.


func _physics_process(delta: float) -> void:
	velocity += get_gravity() * delta
	move_and_slide()
