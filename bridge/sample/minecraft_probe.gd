extends Node3D

## Moves small marker boxes by what the game reads from Minecraft, so GDinMC's client test run checks each value by where
## its marker is. Each marker has its own scale, which the run finds it by.

## The centre of the game's cell (-1, 0, -6), where the run sets stairs, under the markers.
const BLOCK_SPOT := Vector3(-0.5, 0.5, -5.5)
## Open sky, the cell above it.
const LIGHT_SPOT := Vector3(-0.5, 1.5, -5.5)

## Rises by 1 once Minecraft.is_in_minecraft() is true, which also shows that the Minecraft classes resolve.
@onready var _in_minecraft: Node3D = $InMinecraft
## Rises by 1 when this node's _ready already saw the overworld, so Minecraft's values came before the scene started.
@onready var _ready_dimension: Node3D = $ReadyDimension
## Rises by the time of day over 6000: 1 at noon.
@onready var _time: Node3D = $Time
## Rises by the rain, from 0 to 1.
@onready var _rain: Node3D = $Rain
## Rises by 1 for oak stairs at BLOCK_SPOT, and by 2 when they face east.
@onready var _block: Node3D = $Block
## Rises by 1 when the biome at BLOCK_SPOT is plains.
@onready var _biome: Node3D = $Biome
## Rises by the sky light at LIGHT_SPOT over 15: 1 in open sky.
@onready var _light: Node3D = $Light


func _ready() -> void:
	_rise(_ready_dimension, 1.0 if Minecraft.get_dimension() == &"minecraft:overworld" else 0.0)
	_read_points()


func _process(_delta: float) -> void:
	_rise(_in_minecraft, 1.0 if Minecraft.is_in_minecraft() else 0.0)
	_rise(_time, Minecraft.get_time_of_day() / 6000.0)
	_rise(_rain, Minecraft.get_rain())


## Asks for the block, the biome and the light again as each answer comes, while the game runs in Minecraft.
func _read_points() -> void:
	while Minecraft.is_in_minecraft():
		var block: Variant = await Minecraft.get_block(BLOCK_SPOT)
		var stairs: bool = block != null and block[&"id"] == &"minecraft:oak_stairs"
		var east: bool = stairs and block[&"state"].get(&"facing") == &"east"
		_rise(_block, (1.0 if stairs else 0.0) + (1.0 if east else 0.0))
		var biome: Variant = await Minecraft.get_biome(BLOCK_SPOT)
		_rise(_biome, 1.0 if biome == &"minecraft:plains" else 0.0)
		var light: Variant = await Minecraft.get_light(LIGHT_SPOT)
		_rise(_light, light[&"sky"] / 15.0 if light != null else 0.0)


## Only on a change, since each set sends the marker's transform to Minecraft again. Approximately, since a height such
## as 13000 / 6000.0 does not fit the position's 32-bit float.
func _rise(marker: Node3D, height: float) -> void:
	if not is_equal_approx(marker.position.y, height):
		marker.position.y = height
