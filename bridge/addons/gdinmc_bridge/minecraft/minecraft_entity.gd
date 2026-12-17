class_name MinecraftEntity
extends RefCounted

## A Minecraft Entity, an entity of the Minecraft world that the Owner's client tracks, as the game reads it (ADR 0007).
## [Minecraft] gives one handle per entity for the whole Play, also after the entity leaves and comes back, so a handle
## can be kept and compared. The game only reads. Every property is read-only, and a write changes nothing.
## [br][br]
## Positions, velocities and directions are in the game's space, one unit per block, and move smoothly across each
## tick. The game sees each value one tick late. Other values keep Minecraft's units.

## Emitted when a living entity's health and absorption drop between two ticks, with the drop.
signal hurt(amount: float)
## Emitted once, when a living entity dies.
signal died

## The entity's uuid, as its 36-character text.
var uuid: String:
	get: return ""
## The entity's type, such as [code]&"minecraft:pig"[/code].
var type_id: StringName:
	get: return &""
## The name Minecraft shows for the entity, which is its custom name or else its type's name.
var name: String:
	get: return ""
## The name a name tag or a command gave the entity, or null when it has none.
var custom_name: Variant:
	get: return null
## Where the entity stands, at the bottom centre of its hitbox.
var position: Vector3:
	get: return Vector3.ZERO
## How fast the entity moves, in units a second.
var velocity: Vector3:
	get: return Vector3.ZERO
## Where the entity looks, as a unit vector.
var look_direction: Vector3:
	get: return Vector3.ZERO
## Where the entity's head faces, as a unit vector.
var head_direction: Vector3:
	get: return Vector3.ZERO
## The hitbox's width, height and width.
var hitbox_size: Vector3:
	get: return Vector3.ZERO
## Whether the entity stands on something.
var on_ground: bool:
	get: return false
## The entity's pose, such as [code]&"standing"[/code], [code]&"crouching"[/code] or [code]&"sleeping"[/code].
var pose: StringName:
	get: return &""
## Whether the entity sprints.
var sprinting: bool:
	get: return false
## Whether the entity is invisible.
var invisible: bool:
	get: return false
## Whether the entity glows.
var glowing: bool:
	get: return false
## Whether the entity burns.
var burning: bool:
	get: return false
## Whether the entity freezes in powder snow.
var freezing: bool:
	get: return false
## Whether the entity is in water.
var in_water: bool:
	get: return false
## Whether the entity is in lava.
var in_lava: bool:
	get: return false
## The entity's air in ticks, which drops while it is under water.
var air: int:
	get: return 0
## What the entity rides, or null.
var vehicle: MinecraftEntity:
	get: return null
## What rides the entity.
var passengers: Array[MinecraftEntity]:
	get: return []
## What holds the entity's lead, or null.
var leash_holder: MinecraftEntity:
	get: return null
## Whether the Owner's client tracks the entity now.
var is_present: bool:
	get: return false
## Where the entity stands in Minecraft's own coordinates.
var minecraft_position: Vector3:
	get: return Vector3.ZERO
## Minecraft's own yaw of the entity, in degrees: 0 faces south and 90 west.
var minecraft_yaw: float:
	get: return 0.0
## The entity's body in the game, near the game's bodies, or null. A hit on it leads back here through
## [method Minecraft.get_entity_from].
var body: CollisionObject3D:
	get: return null


## The entity's whole saved data from the server, as a Dictionary, so call it with [code]await[/code]. Null without
## GDinMC on the server and past the server's limits.
func get_saved_data() -> Variant:
	return null
