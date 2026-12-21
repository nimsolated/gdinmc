extends MultiMeshInstance3D

## Minecraft's full cubes round the camera as boxes that only cast shadows, so the game's lights throw the blocks' shadows on the
## game. The mod sends them as CASTER_CUBES while this asks for them, which it does while the game's world holds a visible light
## with shadows: each change costs Minecraft a scan, and each cube costs every shadow pass.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
## [P] How often it looks for a visible light with shadows, in seconds. Godot signals no change of a light's shadow setting.
const LIGHT_CHECK_SECONDS := 0.25

var _connection: GameConnection
## Every light in the tree, which may cast shadows now or later.
var _lights: Dictionary[Light3D, bool] = {}
var _asking := false
var _light_check := Timer.new()


func _init(connection: GameConnection) -> void:
	_connection = connection
	# [P] The node name is a placeholder the owner has not given.
	name = "MinecraftCasters"
	cast_shadow = GeometryInstance3D.SHADOW_CASTING_SETTING_SHADOWS_ONLY
	multimesh = MultiMesh.new()
	multimesh.transform_format = MultiMesh.TRANSFORM_3D
	multimesh.mesh = BoxMesh.new()
	_light_check.wait_time = LIGHT_CHECK_SECONDS
	# A paused game's lights still show.
	_light_check.process_mode = Node.PROCESS_MODE_ALWAYS
	_light_check.timeout.connect(_check_lights)
	add_child(_light_check)


func _ready() -> void:
	var tree := get_tree()
	for node in tree.root.find_children("*", "Light3D", true, false):
		_on_node_added(node)
	tree.node_added.connect(_on_node_added)
	tree.node_removed.connect(_on_node_removed)
	_light_check.start()
	_check_lights()


## Takes a CASTER_CUBES.
func take(message: Dictionary) -> void:
	# Cubes sent before the mod read a stop.
	if not _asking:
		return
	multimesh.instance_count = message[&"count"]
	if multimesh.instance_count > 0:
		multimesh.buffer = message[&"transforms"]


func _check_lights() -> void:
	var wanted := false
	var world := get_world_3d()
	for light: Light3D in _lights:
		if light.shadow_enabled and light.is_visible_in_tree() and light.get_world_3d() == world:
			wanted = true
			break
	if wanted == _asking:
		return
	_asking = wanted
	_connection.send(GameProtocol.encode_casters(wanted))
	if not wanted:
		# The mod sends them all again once asked again.
		multimesh.instance_count = 0


func _on_node_added(node: Node) -> void:
	if node is Light3D:
		_lights[node as Light3D] = true


func _on_node_removed(node: Node) -> void:
	if node is Light3D:
		_lights.erase(node as Light3D)
