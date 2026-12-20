# @tool, because the editor runs no other script's static initializers, and the signals would be null Signals there.
@tool
@abstract
class_name Minecraft
extends Object

## Reads the Minecraft world your game runs in: its players, mobs and other entities, the time, the weather and the
## blocks. It also changes the time, the weather and the blocks, and the entities change through their handles.
##
## [Minecraft] works while GDinMC runs your game inside Minecraft, after you press Play in the Godot editor that GDinMC
## shows there. Check with [method is_in_minecraft]. Anywhere else, such as in plain Godot, in the editor or in an
## exported game, the functions give false, null, 0 or an empty value, and the signals never fire. Nothing logs an
## error, so the same script runs in both places.
##
## [b]Changes.[/b] Your game can also change the time, the weather, blocks and entities, where the server lets it: see
## [method can_write]. Each change answers a tick or more later, so call it with [code]await[/code] when you need to know
## whether Minecraft made it. A change Minecraft did not make gives false and fires [member write_failed]. Where the
## server lets it, see [method can_run_commands], [method run_command] runs any command as you, for what the typed
## changes do not reach, such as scoreboards, game rules or another mod's commands. [method get_value] reads any value of
## your own Minecraft or of the server by its path in Minecraft's code, and [method set_value] changes one where you may:
## see [method can_use_values].
##
## Every member is static, so you never make a [Minecraft] object. Call the functions on the class, as in
## [code]Minecraft.get_owner()[/code].
##
## [b]Entities.[/b] Each player, mob, dropped item, boat or other entity that your Minecraft client knows about is a
## [MinecraftEntity]. Those are the entities near enough for Minecraft to show them to you. Living entities are
## [MinecraftLivingEntity], players are [MinecraftPlayer] and dropped items are [MinecraftItemEntity]. Find them with
## [method get_entities], [method get_entities_near], [method get_entity] and [method get_entity_from], or hear of
## them through [member entity_entered].
##
## [b]The Owner[/b] is the player whose Minecraft runs your game, which is usually you. [method get_owner] gives the
## Owner as a [MinecraftPlayer].
##
## [b]The game's space.[/b] Every position and direction is in your game's space. One unit is one block. (0, 0, 0) is
## the centre of the Editor Monitor's panel where it floated when you pressed Play, at your eye height. +Y is up, and -Z
## points from you toward the panel, rounded to the nearest quarter turn.
## [member MinecraftEntity.minecraft_position] gives Minecraft's own coordinates.
## [codeblock]
## func _ready() -> void:
## 	Minecraft.entity_entered.connect(_on_entity_entered)
##
##
## func _on_entity_entered(entity: MinecraftEntity) -> void:
## 	var player := entity as MinecraftPlayer
## 	if player != null and not player.is_owner:
## 		print(player.player_name, " came near.")
##
##
## # Shows this node only while the Owner stands within 4 blocks of it.
## func _physics_process(_delta: float) -> void:
## 	var me := Minecraft.get_owner()
## 	visible = me != null and me.position.distance_to(global_position) < 4.0
## [/codeblock]

const _GameProtocol := preload("../game/game_protocol.gd")
const _MinecraftWorld := preload("../game/minecraft_world.gd")
## The types set_value sends, each as JSON writes it, which the mod's path parser reads.
const _SETTABLE_TYPES: Array[int] = [TYPE_NIL, TYPE_BOOL, TYPE_INT, TYPE_FLOAT, TYPE_STRING, TYPE_STRING_NAME]


# Where the signals live. A Signal holds its object weakly, so a static var holds this one.
class _Signals:
	signal entity_entered(entity: MinecraftEntity)
	signal entity_exited(entity: MinecraftEntity)
	signal write_failed(reason: StringName, detail: String)


# Set by GDinMC's game autoload once Minecraft welcomed the game, and null everywhere else.
static var _world: _MinecraftWorld
static var _signals := _Signals.new()

## Emitted with a [MinecraftEntity] when your Minecraft client starts to know about it: it spawned near you, or you
## came near it. It is also emitted for each entity already there when the game starts, and again when an entity that
## left comes back. It comes one frame after Minecraft's tick, so a script that connects in [code]_ready()[/code] still
## hears about the entities there at the start.
static var entity_entered: Signal = _signals.entity_entered
## Emitted with a [MinecraftEntity] when your Minecraft client stops knowing about it: it died, despawned or went too
## far away. The object stays the same, and its [member MinecraftEntity.is_present] is false until the entity comes
## back.
static var entity_exited: Signal = _signals.entity_exited
## [P] Emitted when Minecraft did not make a change your game asked for, just before the change's call gives false.
## [param reason] says why: [code]&"off"[/code] when GDinMC's settings on your side or the server's turn changes off,
## [code]&"permission"[/code] when your permission level on the server is too low, [code]&"rate"[/code] when your game
## asked for too many changes in one tick, [code]&"invalid"[/code] for a value Minecraft does not take,
## [code]&"no_server"[/code] when the server does not run GDinMC, and [code]&"timeout"[/code] when the server did not
## answer in 5 seconds. [param detail] says more, or is empty.
static var write_failed: Signal = _signals.write_failed


## Whether GDinMC runs this game inside Minecraft right now. False in plain Godot, in the editor and in an exported
## game.
static func is_in_minecraft() -> bool:
	return _world != null


## Whether the Minecraft server runs GDinMC too, with its [code]serverValues[/code] setting on. Only then does your game
## get the values that only the server knows: the effects and the full attributes of every living entity, and a mob's
## target. Another player's hunger, saturation, XP, selected slot, inventory and effects also need the server's
## [code]readOtherPlayers[/code] setting, which is off by default. In singleplayer your own Minecraft is the server, so
## this is true unless you turn [code]serverValues[/code] off.
static func has_server_values() -> bool:
	return _world != null and (_world.flags & _GameProtocol.WorldFlag.SERVER_VALUES) != 0


## [P] Whether your game may change Minecraft now. In singleplayer, and on a LAN world you host, it may unless you turn
## changes off. On a server, it needs a server that runs GDinMC with its [code]gameWrites[/code] setting on, and your
## permission level at least the server's [code]writePermissionLevel[/code], 2 by default, as for
## [code]/time[/code]. Your own setting [code]allowGameWrites[/code] must be on too. False outside Minecraft.
static func can_write() -> bool:
	return _world != null and (_world.flags & _GameProtocol.WorldFlag.WRITES) != 0


## [P] Sets the time in every dimension, as [code]/time set[/code] does: day [param day] at [param time_of_day] ticks,
## where 0 is sunrise, 6000 noon, 12000 sunset and 18000 midnight. Call it with [code]await[/code] to know whether
## Minecraft did it: it gives true then, and false when it did not or outside Minecraft. The new time shows in
## [method get_time_of_day] and [method get_day] a tick later.
## [codeblock]
## if await Minecraft.set_time(Minecraft.get_day() + 1, 0):
## 	print("A new day starts.")
## [/codeblock]
static func set_time(day: int, time_of_day: int) -> bool:
	if _world == null:
		return false
	return await _world.act(_GameProtocol.ActionOp.SET_TIME, _GameProtocol.time_action(day * 24000 + time_of_day))


## [P] Sets the weather, as [code]/weather[/code] does: [param kind] is [code]&"clear"[/code], [code]&"rain"[/code] or
## [code]&"thunder"[/code], for [param ticks] ticks, or for as long as [code]/weather[/code] would pick when -1. Call
## it with [code]await[/code] to know whether Minecraft did it: it gives true then, and false when it did not or outside
## Minecraft. Rain and thunder grow and fade over a few seconds, as [method get_rain] and [method get_thunder] show.
static func set_weather(kind: StringName, ticks: int = -1) -> bool:
	if _world == null:
		return false
	return await _world.act(_GameProtocol.ActionOp.SET_WEATHER, _GameProtocol.weather_action(kind, ticks))


## [P] Sets the block at [param point], a point in the game's space, to the block [param id], such as
## [code]&"minecraft:gold_block"[/code], with the state [param state], such as [code]{&"facing": &"east"}[/code], as
## [code]/setblock[/code] does in your dimension. Call it with [code]await[/code] to know whether Minecraft did it: it
## gives false where Minecraft has no chunk loaded, above or below the world, for a block or state Minecraft does not
## know, and outside Minecraft. [method get_block] reads the new block a tick later.
static func set_block(point: Vector3, id: StringName, state: Dictionary = {}) -> bool:
	if _world == null:
		return false
	var text := String(id)
	if not state.is_empty():
		var pairs := PackedStringArray()
		for key: Variant in state:
			pairs.append("%s=%s" % [key, state[key]])
		text += "[%s]" % ",".join(pairs)
	var cell := Vector3i(MinecraftEntity._to_minecraft(point).floor())
	return await _world.act(_GameProtocol.ActionOp.SET_BLOCK, _GameProtocol.block_action(cell, text))


## [P] Whether your game may run commands now. In singleplayer, and on a LAN world you host, it may unless you turn
## changes off. On a server, it needs a server that runs GDinMC with its [code]gameWrites[/code] setting on, and your
## permission level at least the server's [code]commandPermissionLevel[/code], 2 by default. Your own setting
## [code]allowGameWrites[/code] must be on too. False outside Minecraft.
static func can_run_commands() -> bool:
	return _world != null and (_world.flags & _GameProtocol.WorldFlag.COMMANDS) != 0


## [P] Runs [param command] on the server as the Owner, as if you typed it, such as
## [code]"setblock ~ ~-1 ~ minecraft:emerald_block"[/code], with or without its slash. It runs at your own permission
## level, and in singleplayer and on a LAN world you host at level 4. Call it with [code]await[/code]: once it ran, a tick
## or more later, it gives a [Dictionary] with [code]&"success"[/code], [code]&"result"[/code], the number the command
## gives [code]/execute store[/code], and [code]&"output"[/code], the text it would have shown in chat, a line for each
## message. A command that fails, such as one Minecraft cannot parse, gives [code]&"success"[/code] false and says why in
## [code]&"output"[/code]. It gives null when the server did not run it, which also fires [member write_failed], and
## outside Minecraft. A player's games may run 20 commands at once and 10 a second after that.
## [codeblock]
## var ran: Variant = await Minecraft.run_command("time query daytime")
## if ran != null and ran[&"success"]:
## 	print("It is tick ", ran[&"result"], " of the day.")
## [/codeblock]
static func run_command(command: String) -> Variant:
	if _world == null:
		return null
	return await _world.command(command)


## [P] Which Minecraft a value's path is in: [constant CLIENT] is your own, which runs your game, and [constant SERVER]
## the server's, which is in your own Minecraft too in singleplayer and on a LAN world you host.
enum ValueSide { CLIENT, SERVER }


## [P] Whether your game may read values with [method get_value] on [param side] now. On [constant ValueSide.CLIENT] it may
## unless you turn changes off or the server sets its [code]clientPaths[/code] to [code]NONE[/code]. Calling a method
## with arguments or one that gives nothing, and [method set_value], need more: singleplayer, a LAN world you host, or a
## server whose [code]clientPaths[/code] is [code]READ_WRITE[/code].
## [br][br]
## On [constant ValueSide.SERVER] your game may read and change values in singleplayer and on a LAN world you host. On a
## server, it needs the server's [code]gameWrites[/code] on and your permission level at least its
## [code]serverPathLevel[/code], 4 by default, and then each step must be a member the server's owner put on its
## [code]serverPaths[/code] list, which starts empty. False outside Minecraft.
static func can_use_values(side: ValueSide) -> bool:
	if _world == null:
		return false
	var flag := _GameProtocol.WorldFlag.CLIENT_PATHS if side == ValueSide.CLIENT else _GameProtocol.WorldFlag.SERVER_PATHS
	return (_world.flags & flag) != 0


## [P] Reads any value of your own Minecraft or of the server by its path, with the names Minecraft's code gives it
## (Mojang's names). Call it with [code]await[/code]: it gives the value a tick or more later.
## [br][br]
## A path starts at [code]level[/code], [code]player[/code], [code]entity("<uuid>")[/code] for an entity your Minecraft
## knows, or [code]static("<class name>")[/code] for a class's static fields and methods. On
## [constant ValueSide.CLIENT] it may also start at [code]minecraft[/code], and on [constant ValueSide.SERVER] at
## [code]server[/code], where [code]level[/code] and [code]player[/code] are the server's own objects. Each step
## after it is [code].field[/code], [code].method(arguments)[/code], or [code][index][/code] into a list, an array or a
## map. An argument is a number, [code]true[/code], [code]false[/code], [code]null[/code], a text in double quotes, or
## another path. A whole number goes to a parameter that takes any object as an int, as Minecraft's whole-number options
## do. Each step must be a member of Minecraft's, NeoForge's or another mod's own code, never Java's, so no path reaches
## your PC, your account's session or GDinMC itself. Where you may only read, see [method can_use_values], only fields
## and methods with no parameters that give a value run.
## [br][br]
## The value comes as a number, a bool, a [String], null, an [Array] or a [Dictionary]. An enum's constant comes as its
## name, and any other object as a [Dictionary] of its [code]"class"[/code] and its [code]"text"[/code]. It gives null when
## Minecraft did not read it, which also fires [member write_failed] with why, and outside Minecraft. Your games may run
## 40 paths at once on each side and 20 a second after that.
## [codeblock]
## var health: Variant = await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "player.getHealth()")
## await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "minecraft.options.fov().set(90)")
## var keep := "level.getGameRules().getRule(static(\"net.minecraft.world.level.GameRules\").RULE_KEEPINVENTORY)"
## await Minecraft.get_value(Minecraft.ValueSide.SERVER, keep + ".set(true, server)")
## [/codeblock]
static func get_value(side: ValueSide, path: String) -> Variant:
	if _world == null:
		return null
	return await _world.value(side, path)


## [P] Sets the field at the end of [param path] on [param side], a path as [method get_value] takes it, to
## [param value]: a bool, an int, a float, a [String] or null. A whole number fits a whole-number field, any number a
## decimal one, and a text an enum's constant by its name. Call it with [code]await[/code]: it gives true once the field
## is set, a tick or more later. It gives false when Minecraft did not set it, which also fires [member write_failed],
## for a [param value] of another type, and outside Minecraft. It needs what calling a method with arguments needs: see
## [method can_use_values]. A final field is never set.
## [codeblock]
## await Minecraft.set_value(Minecraft.ValueSide.CLIENT, "minecraft.options.hideGui", true)
## [/codeblock]
static func set_value(side: ValueSide, path: String, value: Variant) -> bool:
	if _world == null or typeof(value) not in _SETTABLE_TYPES:
		return false
	var assignment := "%s = %s" % [path, JSON.stringify(value)]
	return await _world.act(_GameProtocol.ActionOp.PATH_SET, _GameProtocol.path_action(side, assignment))


## The Owner: the player whose Minecraft runs this game, usually you. Null outside Minecraft.
static func get_owner() -> MinecraftPlayer:
	return _world.owner if _world != null else null


## Every player your Minecraft client knows about, the Owner included. The array is read-only and stays the same array
## until a player comes or goes, so call [method Array.duplicate] before you change it.
static func get_players() -> Array[MinecraftPlayer]:
	if _world == null:
		return []
	return _world.players()


## Every entity your Minecraft client knows about, players included. The array is read-only and stays the same array
## until an entity comes or goes, so call [method Array.duplicate] before you change it.
static func get_entities() -> Array[MinecraftEntity]:
	if _world == null:
		return []
	return _world.entities()


## The entities within [param radius] blocks of [param point], a point in the game's space. With a [param type_id]
## such as [code]&"minecraft:zombie"[/code], only entities of that type. Gives a new array each call.
static func get_entities_near(point: Vector3, radius: float, type_id: StringName = &"") -> Array[MinecraftEntity]:
	var near: Array[MinecraftEntity] = []
	if _world == null:
		return near
	# shortcut: a look at every entity, which is fine for thousands; a grid if a profile asks for one.
	for entity in _world.entities():
		if (type_id.is_empty() or entity.type_id == type_id) and entity.position.distance_squared_to(point) <= radius * radius:
			near.append(entity)
	return near


## The entity with this [param uuid], written as 36 characters in either letter case. It also finds an entity that has
## left, whose [member MinecraftEntity.is_present] is false. Null for an entity this game has never seen.
static func get_entity(uuid: String) -> MinecraftEntity:
	return _world._by_uuid.get(uuid.to_lower()) if _world != null else null


## The entity whose body is [param collider], such as what a [RayCast3D] or a [ShapeCast3D] hit. For the Owner's body
## it gives the Owner. Null for anything else, such as a block or one of your own nodes. See
## [member MinecraftEntity.body].
static func get_entity_from(collider: Object) -> MinecraftEntity:
	# has_meta first, since get_meta logs an error for a missing key when its default is null.
	if _world == null or not is_instance_valid(collider) or not collider.has_meta(MinecraftEntity._BODY_META):
		return null
	return collider.get_meta(MinecraftEntity._BODY_META) as MinecraftEntity


## The time of day in ticks, from 0 to 23999. 0 is sunrise, 6000 noon, 12000 sunset and 18000 midnight. A whole day
## lasts 24000 ticks, which is 20 minutes.
static func get_time_of_day() -> int:
	return _world.time_of_day if _world != null else 0


## How many whole days have passed in the world, counted from 0.
static func get_day() -> int:
	return _world.day if _world != null else 0


## How hard it rains, from 0 for clear weather to 1 for full rain. It changes slowly as the weather turns.
static func get_rain() -> float:
	return _world.rain if _world != null else 0.0


## How strong a thunderstorm is, from 0 to 1.
static func get_thunder() -> float:
	return _world.thunder if _world != null else 0.0


## [P] Minecraft's light where its camera is, from 0 for none to 1 for full light: the brighter of the block light and the
## sky light there, the sky light dimmed by night and weather, on the curve Minecraft lights blocks with. 1 outside Minecraft.
static func get_brightness() -> float:
	return _world.brightness if _world != null else 1.0


## [P] Lights [param environment] with Minecraft's light: its ambient light energy becomes the energy it has now times
## [method get_brightness], and follows it, until this is called with [param on] false or the game leaves Minecraft, which
## gives the energy back. The light is Minecraft's at its camera, not at each object. GDinMC's own Environment, which lights a
## world that has none, follows by itself. Does nothing outside Minecraft.
static func light_environment(environment: Environment, on: bool = true) -> void:
	if _world != null and environment != null:
		_world.light_environment(environment, on)


## The Owner's dimension, such as [code]&"minecraft:overworld"[/code], [code]&"minecraft:the_nether"[/code] or
## [code]&"minecraft:the_end"[/code].
static func get_dimension() -> StringName:
	return _world.dimension if _world != null else &""


## Asks Minecraft for the block at [param point], a point in the game's space. The answer comes one tick later, so call
## it with [code]await[/code]. It gives a Dictionary with [code]&"id"[/code], the block's id such as
## [code]&"minecraft:oak_stairs"[/code], and [code]&"state"[/code], a Dictionary of its state such as
## [code]{&"facing": &"east"}[/code]. It gives null where Minecraft has no chunk loaded, above or below the world, and
## when the game stops before the answer comes.
## [codeblock]
## var block: Variant = await Minecraft.get_block(global_position + Vector3.DOWN)
## if block != null and block[&"id"] == &"minecraft:grass_block":
## 	print("I stand on grass.")
## [/codeblock]
static func get_block(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.BLOCK, point)


## Asks Minecraft for the id of the biome at [param point], a point in the game's space, such as
## [code]&"minecraft:plains"[/code]. The answer comes one tick later, so call it with [code]await[/code]. It gives null
## where Minecraft has no chunk loaded, above or below the world, and when the game stops before the answer comes.
static func get_biome(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.BIOME, point)


## Asks Minecraft for the light at [param point], a point in the game's space. The answer comes one tick later, so
## call it with [code]await[/code]. It gives a Dictionary with [code]&"block"[/code], the light from torches, lava and
## other blocks, and [code]&"sky"[/code], the light from the sky, each from 0 to 15. Sky light does not drop at night,
## so use [method get_time_of_day] for that. It gives null where Minecraft has no chunk loaded, above or below the
## world, and when the game stops before the answer comes.
static func get_light(point: Vector3) -> Variant:
	if _world == null:
		return null
	return await _world.ask(_GameProtocol.QueryKind.LIGHT, point)


## Makes Minecraft's blocks solid in your game along the line from [param from] to [param to], both in the game's
## space, until a second after your last call. Your physics bodies and your [RayCast3D], [ShapeCast3D] and
## [SpringArm3D] nodes get solid blocks around them without this. Call it for a query GDinMC cannot see, such as
## [method PhysicsDirectSpaceState3D.intersect_ray]. For a shape query, such as
## [method PhysicsDirectSpaceState3D.cast_motion] or [method PhysicsDirectSpaceState3D.intersect_shape], pass the
## shape's reach from its centre as [param radius]. The blocks arrive a few frames after the first call, so call it ahead
## of the query, and again each frame while you query.
static func need_blocks_along(from: Vector3, to: Vector3, radius: float = 0.0) -> void:
	if _world != null:
		_world.blocks.need_path(from, to, radius)
