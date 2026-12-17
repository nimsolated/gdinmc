extends Node

## The Minecraft Entities' bodies in the game (ADR 0007), so the game's bodies, rays, shape casts and areas meet them
## where they meet Minecraft's blocks. An entity has one while it is present, its SPAWN gave it a body class and
## Minecraft says its hitbox is near the regions the game asks blocks for: a box of the hitbox on layer 32 with mask 0,
## an AnimatableBody3D for a solid entity and an Area3D for one that is only detected. Each follows its entity's
## smoothed position in physics frames and leads back to the entity's handle through Minecraft.get_entity_from. The
## nodes are pooled and stay this node's children, so they go with it when the game stops. Starts after WELCOME.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameBlocks := preload("game_blocks.gd")
const GameProtocol := preload("game_protocol.gd")

## SPAWN's body classes, as in EntityStates.java.
enum BodyClass {
	NONE = 0,
	SOLID = 1,
	DETECTED = 2,
}

## Wakes what sleeps on a body that comes, moves, changes size or goes.
var _blocks: GameBlocks
## The entities that have a body now. Each one's body is its _body.
var _entities: Array[MinecraftEntity] = []
## Bodies out of use and out of the physics space.
var _solid_pool: Array[CollisionObject3D] = []
var _detected_pool: Array[CollisionObject3D] = []


func _init(blocks: GameBlocks) -> void:
	_blocks = blocks
	# [P] A placeholder name the owner has not given.
	name = "MinecraftEntityBodies"


## Each physics frame, so a body stands where the game reads its entity, as the Owner's body does.
func _physics_process(_delta: float) -> void:
	for entity in _entities:
		var at := entity.position
		if entity._body.position != at:
			entity._body.position = at


## Gives [param entity] a body, fits it to the hitbox or takes it back, as the entity's presence, body class, near flag
## and hitbox say, and wakes what sleeps on it. The world calls it after each SPAWN, STATE and GONE, and after each
## MOVE of an entity with a body.
func update(entity: MinecraftEntity) -> void:
	var body := entity._body
	if body != null and body.get_parent() != self:
		# The Owner's, which game_blocks.gd keeps.
		return
	var solid := entity._body_class == BodyClass.SOLID
	var wanted := entity._present and entity._body_class != BodyClass.NONE \
			and (entity._flags & GameProtocol.EntityFlag.NEAR) != 0
	if body != null and (not wanted or (body is AnimatableBody3D) != solid):
		_put_back(entity)
		body = null
	if not wanted:
		return
	if body == null:
		body = _take(entity, solid)
	var shape := body.get_child(0) as CollisionShape3D
	var box := shape.shape as BoxShape3D
	if box.size != entity._hitbox_size:
		box.size = entity._hitbox_size
		# Its entity's position is the bottom centre of the hitbox.
		shape.position.y = entity._hitbox_size.y / 2
	_wake(body)


## A body from the pool or a new one, at [param entity]'s position in the physics space and tied to its handle.
func _take(entity: MinecraftEntity, solid: bool) -> CollisionObject3D:
	var pool := _solid_pool if solid else _detected_pool
	var body: CollisionObject3D = pool.pop_back() if not pool.is_empty() else _new_body(solid)
	body.position = entity.position
	body.set_meta(MinecraftEntity._BODY_META, entity)
	body.process_mode = PROCESS_MODE_INHERIT
	entity._body = body
	_entities.append(entity)
	return body


## Takes [param entity]'s body out of the physics space and back to the pool.
func _put_back(entity: MinecraftEntity) -> void:
	var body := entity._body
	_wake(body)
	# Disabled, so it leaves the space and an area meeting it hears it go.
	body.process_mode = PROCESS_MODE_DISABLED
	body.remove_meta(MinecraftEntity._BODY_META)
	entity._body = null
	var at := _entities.find(entity)
	_entities[at] = _entities.back()
	_entities.pop_back()
	(_solid_pool if body is AnimatableBody3D else _detected_pool).append(body)


func _new_body(solid: bool) -> CollisionObject3D:
	var body: CollisionObject3D
	if solid:
		var animatable := AnimatableBody3D.new()
		# Moved by setting its place, which a synced AnimatableBody3D would take back until the next physics step.
		animatable.sync_to_physics = false
		body = animatable
	else:
		var area := Area3D.new()
		# Others meet it; it meets nothing.
		area.monitoring = false
		body = area
	body.collision_layer = GameBlocks.BLOCK_LAYER
	body.collision_mask = 0
	var shape := CollisionShape3D.new()
	shape.shape = BoxShape3D.new()
	body.add_child(shape)
	add_child(body)
	return body


## Neither physics engine wakes a rigid body asleep on a body that goes, and GodotPhysics3D none on a body moved by its
## place. Nothing rests on an area.
func _wake(body: CollisionObject3D) -> void:
	if _blocks == null or body is not AnimatableBody3D:
		return
	var size := ((body.get_child(0) as CollisionShape3D).shape as BoxShape3D).size
	_blocks.wake_round(AABB(body.position - Vector3(size.x / 2, 0, size.z / 2), size))
