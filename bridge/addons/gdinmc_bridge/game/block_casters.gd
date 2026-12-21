extends MultiMeshInstance3D

## Minecraft's full cubes round the camera as boxes that only cast shadows, so the game's lights throw the blocks' shadows on the
## game. With occlusion culling on, the same cubes are an occluder too, so Godot skips drawing what Minecraft's blocks hide. The mod
## sends them as CASTER_CUBES while this asks for them, which it does while the game culls or its world holds a visible light with
## shadows: each change costs Minecraft a scan, and each cube costs every shadow pass.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const GameConnection := preload("game_connection.gd")
const GameProtocol := preload("game_protocol.gd")
## [P] How often it looks for a visible light with shadows, in seconds. Godot signals no change of a light's shadow setting.
const LIGHT_CHECK_SECONDS := 0.25
## [P] The least time between two builds of the occluder, in milliseconds. 20,000 cubes take about 4 ms to build in GDScript.
const OCCLUDER_BUILD_MSEC := 500
## A cube's corners round its centre, and its 12 triangles over them.
const CUBE_CORNERS: Array[Vector3] = [Vector3(-0.5, -0.5, -0.5), Vector3(0.5, -0.5, -0.5), Vector3(0.5, 0.5, -0.5),
		Vector3(-0.5, 0.5, -0.5), Vector3(-0.5, -0.5, 0.5), Vector3(0.5, -0.5, 0.5), Vector3(0.5, 0.5, 0.5), Vector3(-0.5, 0.5, 0.5)]
const CUBE_TRIANGLES: Array[int] = [0, 1, 2, 0, 2, 3, 5, 4, 7, 5, 7, 6, 4, 0, 3, 4, 3, 7, 1, 5, 6, 1, 6, 2, 3, 2, 6, 3, 6, 7, 4, 5, 1,
		4, 1, 0]

var _connection: GameConnection
## Every light in the tree, which may cast shadows now or later.
var _lights: Dictionary[Light3D, bool] = {}
var _asking := false
var _light_check := Timer.new()
## The cubes as Godot's occlusion culling sees them, or null while the game does not cull.
var _occluder: OccluderInstance3D
## The last CASTER_CUBES the occluder has not been built from yet, or empty.
var _cubes_to_occlude: Dictionary = {}
var _occluder_built_msec := -OCCLUDER_BUILD_MSEC
## The triangles of as many cubes as one build has had. They depend only on the count, so the first 20,000 cubes cost 26 ms
## and later builds 4.
var _cube_indices := PackedInt32Array()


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
	# game_view.gd draws the picture with the root's setting too.
	if tree.root.use_occlusion_culling:
		_occluder = OccluderInstance3D.new()
		# [P] The node name is a placeholder the owner has not given.
		_occluder.name = "MinecraftOccluders"
		_occluder.occluder = ArrayOccluder3D.new()
		add_child(_occluder)
		_light_check.timeout.connect(_build_due_occluder)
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
	if _occluder:
		_cubes_to_occlude = message
		_build_due_occluder()


func _check_lights() -> void:
	# The occluder wants the cubes whatever the lights.
	var wanted := _occluder != null
	if not wanted:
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


## Builds the occluder from the last cubes, unless it was built less than OCCLUDER_BUILD_MSEC ago. Then the light check's timer
## builds it later.
func _build_due_occluder() -> void:
	if _cubes_to_occlude.is_empty() or Time.get_ticks_msec() - _occluder_built_msec < OCCLUDER_BUILD_MSEC:
		return
	var transforms: PackedFloat32Array = _cubes_to_occlude[&"transforms"]
	var count: int = _cubes_to_occlude[&"count"]
	_cubes_to_occlude = {}
	_occluder_built_msec = Time.get_ticks_msec()
	var vertices := PackedVector3Array()
	vertices.resize(count * 8)
	# Locals and one line a corner: this loop runs 20,000 times.
	var c0 := CUBE_CORNERS[0]
	var c1 := CUBE_CORNERS[1]
	var c2 := CUBE_CORNERS[2]
	var c3 := CUBE_CORNERS[3]
	var c4 := CUBE_CORNERS[4]
	var c5 := CUBE_CORNERS[5]
	var c6 := CUBE_CORNERS[6]
	var c7 := CUBE_CORNERS[7]
	var corner := 0
	for cube in count:
		# A cube's transform is 12 floats, its centre the 4th, 8th and 12th.
		var at := Vector3(transforms[cube * 12 + 3], transforms[cube * 12 + 7], transforms[cube * 12 + 11])
		vertices[corner] = at + c0
		vertices[corner + 1] = at + c1
		vertices[corner + 2] = at + c2
		vertices[corner + 3] = at + c3
		vertices[corner + 4] = at + c4
		vertices[corner + 5] = at + c5
		vertices[corner + 6] = at + c6
		vertices[corner + 7] = at + c7
		corner += 8
	var built := _cube_indices.size() / CUBE_TRIANGLES.size()
	if built < count:
		_cube_indices.resize(count * CUBE_TRIANGLES.size())
		for cube in range(built, count):
			var first := cube * CUBE_TRIANGLES.size()
			for index in CUBE_TRIANGLES.size():
				_cube_indices[first + index] = CUBE_TRIANGLES[index] + cube * 8
	var indices := _cube_indices
	if indices.size() > count * CUBE_TRIANGLES.size():
		indices = _cube_indices.slice(0, count * CUBE_TRIANGLES.size())
	(_occluder.occluder as ArrayOccluder3D).set_arrays(vertices, indices)


func _on_node_added(node: Node) -> void:
	if node is Light3D:
		_lights[node as Light3D] = true


func _on_node_removed(node: Node) -> void:
	if node is Light3D:
		_lights.erase(node as Light3D)
