extends MeshInstance3D

## Sits where its parent RayCast3D hits, or at the ray's end while it hits nothing, so GDinMC's client run sees a long
## ray far from every body meet Minecraft's blocks.


func _physics_process(_delta: float) -> void:
	var ray := get_parent() as RayCast3D
	global_position = ray.get_collision_point() if ray.is_colliding() else ray.to_global(ray.target_position)
