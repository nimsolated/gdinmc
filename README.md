# GDinMC

A NeoForge 1.21.1 mod that shows a real Godot editor, version 4.8 or newer, inside Minecraft. You use it with
Minecraft's mouse and keyboard. The editor runs as its own program next to Minecraft, the Editor Process. An addon inside
it, the Bridge, sends the editor's picture to the mod and passes your input to the editor.

Requires Minecraft 1.21.1, NeoForge 21.1.267 or newer, Java 21, and Windows or Linux. Godot is not included: you point the mod at
your own Godot 4.8 or newer. On Linux the mod starts Godot on X11, through XWayland on a Wayland desktop, and Minecraft must run on
X11 or XWayland too: Wayland lets no program keep its window behind another's. The macOS code is written but has not run on a Mac.

GDinMC also loads on a NeoForge server. It adds no blocks or items, so a client with GDinMC joins a server without it, and a client
without it joins a server with it.

The terms the project uses are in [GLOSSARY.md](GLOSSARY.md), and the design decisions are in [docs/adr](docs/adr).

## Setup

1. In Minecraft, open Mods, GDinMC, Config and set the Godot executable. If it is missing or older than 4.8, `G` says so and
   offers to open the config.
2. In a world, press `G`. GDinMC lists the projects in Godot's own project list, the one its Project Manager shows. Add a
   project there first if it is missing.
3. Pick a project and press Open. The first time, GDinMC asks to add its Bridge: it copies `addons/gdinmc_bridge/` into the
   project and enables it in `project.godot`. That is the only lasting change GDinMC makes to a project, and the Bridge does
   nothing when you open the project in Godot yourself. A Play adds an autoload only while its game runs, as
   [Play in Minecraft](#play-in-minecraft) says. Later opens make the Bridge's files match this GDinMC's. A Bridge from a
   newer GDinMC keeps its files, and the chat says so.
4. The editor opens on the [Editor Monitor](#editor-monitor) in Focus. Every key and mouse button goes to Godot, `Esc` and the
   F keys included, except the Release Key, Right Ctrl by default, which ends Focus. The world keeps running meanwhile. Godot keeps
   running after Focus ends, and `G` goes back into Focus. `Shift+G` opens the project list again: picking another project quits
   the editor first, with Godot's own prompt about unsaved work on the monitor. The keys can be changed in Controls, GDinMC.

## Editor Monitor

`H` shows or hides the Editor Monitor: the editor's picture on a panel that floats in front of you at eye height, about half
the view wide, while you play. It moves with you, stays put while you look around it, and swings back in front once you turn
more than 60 degrees away. Blocks never hide it, but your own character in third person, and anything else that
stands in front of it, draws over it. Pressed with no editor running, `H` opens the project list, and the monitor
comes out once the editor starts. A hidden monitor, or one you look away from, asks the editor for nothing.

The monitor is 2.5 blocks wide and floats 2 blocks from your eyes. Mods, GDinMC, Config sets both: Editor Monitor width, from
0.5 to 8 blocks, and Editor Monitor distance, from 1 to 8 blocks. Its height follows the editor's picture.

`G` gives the monitor Focus, and puts it out first if it is hidden: the panel moves in front of the camera, follows where you
look, and fills nine tenths of the view. The hand and the HUD hide. Every key and the pointer go to Godot, and the world keeps
running. The Release Key ends Focus, and the panel floats back in front of you. `Shift+G` opens a switched project in Focus, so
Godot's prompt about unsaved work shows on the panel.

Godot's window sits behind Minecraft's, at the same place and size, and follows it. It follows a window smaller than Godot's own
smallest editor, 1024x600, too, though the editor's panels get cramped there. When Godot captures the mouse, as its 3D
freelook does while you hold the right button, Minecraft hides its pointer and passes the movement on. While Minecraft shows
the editor, Godot draws up to 240 frames a second, without vsync. Minecraft's own Max Framerate, in Video Settings, is 120 by
default, so raise it to see more. When Minecraft closes, Godot's window comes to the front at its own place and size, with its
border, vsync and frame rate back, so no unsaved work is lost. The project's editor layout keeps the window's own place and size
too, so opening the project in Godot without Minecraft does not start the editor where Minecraft's window was.

Over the editor's picture, Minecraft's pointer takes the shape Godot gives its own: a text beam over text, a hand over links and
resize arrows over splitters. Godot's wait and help pointers show as the arrow.

Godot's shortcuts follow your keyboard layout, as in Godot's own window: on AZERTY, `Ctrl+Z` is the key labelled Z.

## Play in Minecraft

With the editor open in GDinMC, Godot's Play buttons run the game in the Minecraft world instead of in a window: Run Project
(`F5`), Run Current Scene (`F6`) and Run Specific Scene. Godot runs the game as the Game Process, and
the Game Process connects to Minecraft ([ADR 0006](docs/adr/0006-godot-runs-the-game-and-minecraft-draws-it.md)). Play ends
Focus and hides the Editor Monitor, so you see the world. `G` goes back into the editor, and `H` shows the monitor again. A
monitor the game hid comes back when the game ends.

The game pauses while Minecraft is paused. It ends on Godot's Stop (`F8`), when it crashes or quits, when the editor closes, and
when you leave the world or change dimension. A Play during a game restarts it. While the game is stopped at a breakpoint
in the editor, Minecraft keeps its frame rate. When the game continues, it gets the blocks and your body as they are then.
A game that reads nothing while more than 64 MiB wait for it ends, with a warning in Minecraft's log.

The game's scene starts where the Editor Monitor floats when you press Play. Godot's origin is the centre of the panel at rest, at
your eye height, and the scene turns so that Godot's -Z points from you toward the panel, to the nearest quarter turn. With the
monitor hidden, the scene starts where the panel would float if you showed it, straight ahead of you. A scene's y = 0 is at your
eye level, so a scene built when the origin was the block under the panel at your feet starts about 1.6 blocks higher than before.
One unit in Godot is one block. Godot draws the game itself, with every node, material, shader, light and environment it draws in
a window of its own ([ADR 0008](docs/adr/0008-godot-draws-the-game-and-minecraft-composites-it.md)). Each frame, Minecraft sends
the game its camera. The game draws its world from that camera with the project's renderer, reaching a tenth further past each
edge of Minecraft's window at the same pixel size, and sends back the picture with each pixel's distance. Minecraft lays the picture over its world. The game's opaque pixels sit at
their distance, so blocks and entities in front of them hide them and they hide what is behind them, and Minecraft's fog covers
them as it covers blocks. Transparent pixels blend over the world after Minecraft's water and glass. A transparent pixel with no
opaque pixel of the game behind it, such as a particle against the sky, draws over everything. The game is lit only by its own
lights and environment, not by Minecraft's daylight or block light. On Forward+ and Mobile the game reads each pixel's distance
from the depth it drew the picture with, once its own Compositor effects have run, and on Compatibility a second camera draws the
world again for it.

The game draws only the part of the picture where its objects can show. Twenty times a second it sends Minecraft the boxes round
the meshes, particle systems and fog volumes the picture's camera can draw, one box per 16-block cell of the game's space. Minecraft
asks for the pixels those boxes cover on screen, 32 pixels wider on each side and rounded out to steps of 64 pixels. While every
box is behind you or off screen, the game draws nothing and only moves its camera, so its sound still follows you. An environment
that draws a background, such as a sky or a colour, or that has volumetric fog, makes the game draw the whole picture. A game
whose objects fill more than 64 cells sends one box round them all, and then draws the space between them too.

When the game draws on Minecraft's GPU with D3D12 on Windows or Vulkan on Linux, the picture does not leave the GPU
([ADR 0009](docs/adr/0009-a-native-library-shares-the-game-view.md)). The game copies it into images Minecraft's OpenGL reads where
they are, instead of reading it back and sending it over its connection. On Windows GDinMC starts a Forward+ or Mobile game with
D3D12 when Minecraft's OpenGL takes D3D12 images, whatever driver the project sets. The client config `drawGamesWithD3D12` `[P]`,
on by default, turns that off for a game that looks wrong on D3D12 or a GPU without it. On Linux Godot's default
Vulkan shares, and Minecraft pulls the game's images with `pidfd_getfd`, which needs Linux 5.6 or newer and
`kernel.yama.ptrace_scope` at 0 or 1, as most distributions set it. It works on Forward+ and Mobile. On Compatibility, Vulkan on
Windows, which only `drawGamesWithD3D12` off leaves, and macOS, and when Minecraft and the game draw on different GPUs or drivers, the picture comes over the connection as
before. When you resize Minecraft's window, the game makes new images for the new size once the size has
held for a moment, and the pictures come over the connection until then. Minecraft's log says which way each game's pictures come,
and why. Turn off Share game pictures on
the GPU in Mods, GDinMC, Config if a driver shows them wrong.

The editor's picture stays on the GPU the same way. Under `drawGamesWithD3D12` GDinMC starts the editor with D3D12 too, unless the
project draws on Compatibility. The Bridge loads the native library into the editor only once Minecraft offers to share, and the
Editor Monitor copies each shared picture into its own texture, which needs OpenGL 4.3 or `ARB_copy_image`. When every image is
still in Minecraft's hands, the editor's next picture waits for one rather than coming over the connection. While the editor
shares, Watching asks it for one picture at a time over the connection, for the JPEGs your Viewers see.

The picture arrives a few frames after the camera moved. Minecraft moves each of its pixels, by its distance, to where the camera
sees it now, so the game stays in place as you turn and walk. A moving game object still trails by those frames. A fast turn can
show a strip with no picture at the screen's edge until the next picture comes. Where you step aside and see what an object hid,
the picture has nothing, and the object's edge stretches across that gap until the next picture.

The game's window sits behind Minecraft's, at its place and size, and Minecraft keeps the focus. Nobody sees that window, so
the game draws without vsync, up to 240 frames a second unless the project sets its own Max FPS, and each camera Minecraft
sends is drawn without waiting for the screen's refresh. The game plays its sound as it
would in its own window, heard from your camera, at Minecraft's master volume. The Bridge keeps an amplifier as the last
effect on the game's Master bus and sets it from that slider, so the game's own bus volumes and effects stay as its project
sets them. A change in the pause menu reaches the game once the world runs again. The game goes quiet while Minecraft is
paused.

Press `K` while a game plays to control it (`[P]` key and name, "Control the game" in Controls). Every key, click, pointer move
and wheel turn then goes to the game, as Focus gives them to the editor, while the world keeps running. The pointer falls on the
game's window where its 2D shows: anywhere on the screen for a 3D scene, on the Editor Monitor's panel for a 2D one. When the game
captures the mouse, as a first-person game does, Minecraft hides its pointer and sends how far the mouse moves. With more than one
run instance, every game takes the same input. The Release Key, Right Ctrl by default, gives the keys back to Minecraft.

The game's 2D nodes and UI show too, as its own window would draw them. While the scene's root is 3D, they lie over your screen,
over Minecraft's HUD, clear where the world shows through, and `F1` hides them with the HUD. While the root is a Node2D or a
Control, the game shows on the Editor Monitor's panel, which comes out for it, in place of the editor's picture. Minecraft takes up
to 30 pictures a second of them, and none while they would not show: while no CanvasItem of the game's window is visible, while
the HUD is hidden, or while the panel is put away. Over your screen the game reads and sends only the box round its visible
Controls, 16 pixels wider on each side for shadows and outlines, so a Control that draws further out than that is cut at the box.
It sends the whole window instead while any visible CanvasItem of its window is not a Control, has a material, has a script with
its own `_draw`, or has a `draw` connection, and while an embedded window is open. A picture whose box and pixels are as in the
last one goes out as a short answer with no pixels, and after three of those in a row Minecraft asks for 10 pictures a second
until one changes. A game that shares its pictures on the GPU shares its 2D over your screen the same way, in images of its own, so
none of its pixels cross the connection. On the panel the 2D still comes over the connection.

You collide with each of the game's bodies at its newest transform.

Minecraft's blocks are solid in the game. Around each RigidBody3D and CharacterBody3D whose collision mask is not 0, Minecraft
sends the blocks within 2 blocks of the body, plus the distance the body covers in a quarter of a second, also while the body
sleeps. That box then follows the body's path for the rest of the lead: its velocity, and its fall along the project's gravity
unless it is a frozen RigidBody3D. The lead is how long Minecraft takes to answer the game's regions with their blocks, plus a
quarter more and a twentieth of a second, from a quarter of a second up to 2 seconds. A slower answer raises it at once, and
quicker ones lower it by 2 percent each. Each block becomes a static body with the block's collision shape, so a slab is half a block high and a
stair is two boxes. At Play the game waits for the first blocks before its first physics step. That first answer times
Minecraft, so the game sends the regions again with that lead and waits for those blocks too, up to 5 seconds in all, so a body
high over a floor that has not come yet does not fall through it.
Blocks in chunks that Minecraft has not loaded are air. A body asleep on a block wakes when the block changes. Minecraft reads a
block again only when it changes, when a body's region moves over it, when its chunk loads or unloads, when the render distance
changes, or when you move more than a chunk at once, as by a teleport. A chunk that loads or unloads far from every region costs nothing, and more than 64 in one tick read every region. Moving pistons and shulker
boxes change shape without a block change, so Minecraft reads those every tick. Up to 32768 blocks around the game's bodies are
solid, counted body by body. Only blocks inside the world's height count, so a body that falls out of the world uses none of them.
The body that passes the limit gets the whole slices along the world's X that fit, and the bodies after
it get none. Past the limit, Minecraft writes one warning to its log and the other blocks are air.

Around each SoftBody3D whose collision mask is not 0, Minecraft sends the blocks within 2 blocks of its points, plus the distance
the points cover in a quarter of a second, along their path for the rest of the lead as a body's region is. The Bridge checks the points 20 times a second and takes their speed from how far they
moved since the last check. A soft body asleep on a block wakes when the block changes. In Godot 4.8 a soft body rests on blocks
only when the project setting Physics, 3D, Physics Engine is Jolt Physics. With GodotPhysics3D, which the setting's DEFAULT
picks, a soft body falls through every static body in the scene, so it falls through blocks too. The game then prints one
warning that names the setting.

Along each RayCast3D and ShapeCast3D that is enabled, collides with bodies and has layer 32 in its collision mask, Minecraft sends
the blocks within 1 block of the path from the node to its target. For a shape cast, the blocks reach further by the size of its
shape. A SpringArm3D with layer 32 in its mask gets the same blocks along its path, from the node along its own +Z axis for its
Spring Length. With a shape, its blocks reach further by the size of the shape. With no shape, it casts a ray, or its Camera3D
child's near plane, and the blocks within 1 block cover that plane while the camera's Near is under half a block. A path along
one axis gets one box. A diagonal path is cut into pieces, each with its own box, so it does not ask for one box around all of
it: the further the path strays from its longest axis, the more pieces. A ray 40 blocks straight down asks for 378 blocks. A ray
200 blocks long, diagonal on all three axes, asks for about 7200 in 77 pieces. These blocks count toward the 32768 after the
bodies' blocks, so past the limit a ray loses its blocks before a body does. When a body comes or goes, Minecraft still knows
each ray's boxes from before, so it reads only the blocks a box adds.

A script's own ray query, such as `intersect_ray`, meets only the blocks that a body, a soft body, a RayCast3D, a ShapeCast3D or a
SpringArm3D asked for. To make the blocks solid along a ray of your own, call `Minecraft.need_blocks_along(from, to)` with the
ray's start and end in the game's world. Minecraft then sends the blocks within 1 block of that path until 1 second after the last
call. For a shape query, such as `cast_motion` or `intersect_shape`, pass the shape's reach from its centre as a third argument,
`radius`, and the blocks reach that much further. The blocks arrive about 0.1 seconds after the first call. In a test run they took 55 to 125 milliseconds, 4 to 8 physics
frames at 60 a second. Call it at least 8 physics frames before the query, and again on every frame that runs the query. A call
whose two ends are each within 1 block of an earlier call's ends moves that path and takes its radius, and does not add a second
one, so a moving body's ground check keeps one path. Outside Minecraft the call does nothing, so the same script runs in plain Godot:

```gdscript
Minecraft.need_blocks_along(from, to)
var hit := get_world_3d().direct_space_state.intersect_ray(PhysicsRayQueryParameters3D.create(from, to))
```

You have a body in the game too, a box of your size that moves with you, 0.6 blocks wide and 1.8 high, or 1.5 while you sneak.
While you are dead or a spectator, you have no body in the game.

The game's bodies are solid to you too. You stand on them, walk up their slopes of up to 45 degrees, ride them while they move or
turn, and they push you when they move into you. Steeper faces stop you. You step up onto the edge of a game body as onto a slab,
up to your step height of 0.6 blocks, and a higher edge stops you like a wall until you jump. While you sneak, you stop at the
edge of a game body as at a block's. A RigidBody3D stops you instead of letting you step onto it, and your body in the game keeps
going where you would have walked, so you push the RigidBody3D away. When a game body pushes you into a block, the block wins.

What is solid to you: every physics body whose collision mask is not 0, the root of a CSG tree with Use Collision on, and the
cells of a GridMap. Every shape type counts except SeparationRayShape3D. What is not solid to you: Area3D nodes, soft bodies,
disabled shapes, bodies whose mask is 0, and bodies in a SubViewport with a World3D of its own, which get no blocks either. A
SubViewport that takes or drops a world of its own while the game runs takes its bodies out or brings them in. Only you meet the
game's bodies. Other players and mobs walk through them.

On a dedicated server, standing on a game body looks like flying to the server, and it kicks a player who flies without
permission. Set `allow-flight=true` in the server's `server.properties`. Singleplayer worlds and worlds open to LAN allow flight
already.

The blocks and your body are on collision layer 32 (`1 << 31` in code). The Bridge adds layer 32 to the collision mask of every
physics body, SoftBody3D, CSG node with collision, GridMap, RayCast3D, ShapeCast3D and SpringArm3D in the game's world, when the
node enters the tree and again while the game runs. A mask of 0 stays 0, and the Bridge leaves Area3D nodes alone, so areas do not
notice blocks or you unless you put layer 32 in their mask yourself. A ray, cast or slide that hits a block reports the
`MinecraftBlocks` node as its collider, and one that hits you reports `MinecraftOwner`. These names may still change.

With Godot's Run Instances above 1 (Debug, Customize Run Instances), up to 4 instances come into Minecraft, for example to test a
multiplayer game. Godot does not number its instances, so they take their places in the order they connect. The first starts where
a single game would, and each next one starts 16 blocks further to your right, facing the same way. Each instance gets its own
blocks and its own body of yours, and you collide with the bodies of every instance. Instances past the fourth quit. When one
instance stops or crashes, its picture and bodies go and the others go on. The Play ends with its last instance, and Stop (`F8`), leaving the
world or changing dimension ends them all.

While a game runs, the Bridge adds an autoload, `GDinMCGame`, to `project.godot`, and it removes the autoload when the game
stops. If Minecraft or the editor is killed during a game, the next time the project opens, in GDinMC or in plain Godot, the
Bridge removes it.

## Reading Minecraft from your game

The Bridge adds six global classes to your project, so the game's scripts can read Minecraft
([ADR 0007](docs/adr/0007-the-game-reads-minecraft-through-global-classes.md)): `Minecraft`, `MinecraftEntity`,
`MinecraftLivingEntity`, `MinecraftPlayer`, `MinecraftItemEntity` and `MinecraftItem`. They are the only global names the
Bridge adds, and Godot's help shows each of them. `Minecraft` has only static members, such as `Minecraft.get_owner()`, and
the other five are the handles it gives out. The game reads Minecraft through them, and `Minecraft` also changes the time and
the weather (see "Changing Minecraft" below).

`Minecraft.is_in_minecraft()` is true in a game that GDinMC's editor runs in Minecraft, from a few frames after the game starts,
when Minecraft has welcomed it. Anywhere else, in the editor, in a game run from plain Godot or in an exported game, the classes
read nothing. A function that gives an object gives null, and one that gives a list gives an empty array. The time of day, the
day, rain and thunder are 0, and the dimension is empty. `Minecraft.has_server_values()` is false, and the signals
`Minecraft.entity_entered` and `Minecraft.entity_exited` never fire. Nothing logs an error, so a script that uses the classes
runs the same everywhere.

In Minecraft, the world's values come every tick: `get_time_of_day()` in ticks from 0 to 23999, `get_day()`, `get_rain()` and
`get_thunder()` from 0 to 1, and `get_dimension()`, such as `&"minecraft:overworld"`. The game waits up to 2 seconds as it
starts for the first of them, so every `_ready` in your scene reads Minecraft's values. The game starts about a tenth of a second
later for it.

`get_brightness()` is Minecraft's light where its camera is, from 0 to 1: the brighter of the block light and the sky light there,
the sky light dimmed by night and weather, on the curve Minecraft lights blocks with. `light_environment(environment)` makes an
Environment's ambient light follow it: the energy the Environment has then, times `get_brightness()`, until
`light_environment(environment, false)` or the end of the game gives the energy back. GDinMC's own Environment, which lights a
world that has none of its own, follows by itself on Forward+ and Mobile. On Compatibility it has no ambient light to dim. The
light is Minecraft's at the camera, so every object takes the light of the camera's block, even one in a dark corner away from it.

`get_block(point)`, `get_biome(point)` and `get_light(point)` ask Minecraft about a point in the game's space, and the answer
comes a tick later, so call them with `await`:

```gdscript
var block = await Minecraft.get_block(Vector3(0.5, 0.5, -3.5))
if block != null and block.id == &"minecraft:oak_stairs" and block.state.get(&"facing") == &"east":
	print("East-facing stairs")
var light = await Minecraft.get_light($Lamp.global_position)
```

A block is `{id, state}`, with the state's properties as names, a biome is its id, and light is `{block, sky}`, each from 0 to
15. Each gives null where Minecraft has no chunk loaded, above and below the world, and when the game stops before the answer
comes. Outside Minecraft each gives null at once, so the `await` ends in the same frame.

In Minecraft, `get_entities()` gives every entity the Owner's client tracks, players included, and `get_players()` only the
players. Both arrays are read-only and stay the same object until an entity comes or goes. `get_owner()` gives your own player.
`get_entities_near(point, radius, type_id)` gives those within a radius of a point in the game's space, of one type if you name
it, and `get_entity(uuid)` finds one by its uuid.

Each entity has one handle for the whole Play. When an entity leaves the client's range, `Minecraft.entity_exited` fires and its
handle stays with `is_present` false. When it comes back, or a player respawns, `Minecraft.entity_entered` fires with the same
handle. `entity_entered` also fires for every entity there when the game starts, a frame after Minecraft sent them, so a script
that connects in `_ready` hears of them too. A living entity's `hurt(amount)` fires when its health and absorption drop, and
`died` fires once when it dies.

```gdscript
func _ready() -> void:
	Minecraft.entity_entered.connect(_on_entity_entered)


func _on_entity_entered(entity: MinecraftEntity) -> void:
	if entity is MinecraftLivingEntity and not entity.died.is_connected(_on_died):
		entity.died.connect(_on_died.bind(entity))


func _on_died(entity: MinecraftEntity) -> void:
	print(entity.name, " died at ", entity.minecraft_position)
```

A handle's properties are read-only. `position`, `velocity`, `look_direction` and `head_direction` are in the game's space, in
blocks and blocks per second, and `minecraft_position` and `minecraft_yaw` are Minecraft's own. The game sees each value one tick
late, as it sees your own player's body. Positions, velocities and angles glide from one tick to the next, so a node that follows
an entity in `_process` or `_physics_process` moves smoothly. A jump of more than 8 blocks, such as a teleport, snaps. The other
values keep Minecraft's units, as health in half hearts. A name, an entity's, a player's or an item's, comes cut to 256 bytes of
UTF-8 at a whole character. A name from an anvil never reaches that.

Your own player's `hunger`, `saturation`, `xp_level`, `xp_progress` and `selected_slot` are known. Another player's are null,
since the client does not know them. A server with GDinMC can send them, as What the server adds says.

A living entity's `held_item` and `offhand_item` each give a `MinecraftItem`, or null for an empty slot. Its `armor_items`
gives four, for the head, chest, legs and feet. A dropped item's `item` gives its stack. Your own player's `inventory` gives 36
slots, the hotbar's nine first, each a `MinecraftItem` or null. Another player's `inventory` is null, since the client does not
know it, unless the server sends it. A `MinecraftItem` has the `id`, `count`, shown `name`, `damage` and `max_damage`, and
its `enchantments` as id to level. Its `attributes` holds one Dictionary per attribute modifier, the item's defaults included,
with the `attribute`, `amount`, `operation` and `slot`. A changed stack gives a new `MinecraftItem`, so one you keep stays as
it was.

```gdscript
var owner := Minecraft.get_owner()
var sword: MinecraftItem = owner.held_item if owner != null else null
if sword != null and sword.enchantments.get(&"minecraft:sharpness", 0) >= 3:
	print(sword.name, " is sharp")
```

A living entity's `attributes` gives each attribute's current value by its id, such as `&"minecraft:generic.movement_speed"`.
Without GDinMC on the server, those are the attributes Minecraft sends its clients, and the game reads a new value at most half a
second late.

### What the server adds

When the server has GDinMC too, it sends your game the values only the server knows, and `Minecraft.has_server_values()` is
true. In singleplayer the world's own server does this. A living entity's `effects` gives each effect by its id as
`{level, ticks_left}`, such as `{&"minecraft:slowness": {&"level": 3, &"ticks_left": 580}}`. `ticks_left` counts down with
Minecraft's ticks and is -1 for an endless effect. Its `attributes` holds every attribute the entity has, such as a mob's
`&"minecraft:generic.follow_range"`, which Minecraft sends no client. A new value reaches the game at most a second late. A
mob's `target` gives the handle of what it attacks, or null.

```gdscript
var pig := Minecraft.get_entity(pig_uuid) as MinecraftLivingEntity
if pig != null and pig.effects != null and pig.effects.has(&"minecraft:slowness"):
	print("Slow for ", pig.effects[&"minecraft:slowness"][&"ticks_left"], " more ticks")
```

`entity.get_saved_data()` asks the server for the entity's whole saved data, as Minecraft writes it to the world's files. The
answer comes a tick or two later, so call it with `await`. It gives a Dictionary with text keys. Whole numbers come as int and
decimals as float, texts as String, lists as Array and compounds as Dictionary, and byte, int and long arrays as
PackedByteArray, PackedInt32Array and PackedInt64Array. A chest minecart's saved data holds its items, for example.

```gdscript
var data = await pig.get_saved_data()
if data != null:
	print("Health ", data["Health"], ", uuid ", data["UUID"])
```

A player's games may ask 4 times a second, and 8 times at once, all of them together. Past that, `get_saved_data()` gives null.
It also gives null for saved data over 512 KiB, for one too large for the game or deeper than 64 levels, when the server does
not answer within 5 seconds, for an entity that is not present, and when the game stops first. So every `await` of it ends.

Without GDinMC on the server, or with the server's `serverValues` off, `has_server_values()` is false, `effects` and `target`
are null, `get_saved_data()` gives null, and `attributes` holds only what Minecraft sends its clients. `effects` is also null
for a tick or two after an entity comes, until the server has sent them. Another player's `hunger`, `saturation`, `xp_level`,
`xp_progress`, `selected_slot`, `inventory`, `effects` and saved data come only when the server's `readOtherPlayers` is on, and
it is off by default. A player's saved data holds their ender chest, where they stand, their spawn point and more, so with
`readOtherPlayers` on, every player's game can read those of the players near them. The server tells your game only about your
own player and the entities your client tracks. Another player's items carry their names in the server's language.

An entity near the game's physics has a body in the game's world, on collision layer 32 with a collision mask of 0. Near means
its hitbox touches the blocks Minecraft sends for the game's bodies, rays, shape casts and paths. Living entities, boats and
minecarts get a solid body, an AnimatableBody3D of their hitbox's size, so the game's bodies rest on them and bump into them as
they do on blocks. Dropped items, experience orbs, projectiles, item frames, paintings and every other entity get an Area3D,
which nothing collides with. A ray or a shape cast meets it only with `collide_with_areas` on, and an Area3D of yours notices it
only with layer 32 in its mask. A player in spectator mode and an entity with no size get no body.

`entity.body` gives an entity's body, or null while it has none. The Owner's is the `MinecraftOwner` node.
`Minecraft.get_entity_from(collider)` leads from what a ray, a cast, a slide or an area met back to the entity's handle, and gives
null for a block or a node of your own:

```gdscript
func _physics_process(_delta: float) -> void:
	var entity := Minecraft.get_entity_from($Ray.get_collider())
	if entity is MinecraftLivingEntity:
		print("The ray meets ", entity.name)
```

A body follows its entity's `position`, moved before your scripts' `_physics_process`. The Bridge reuses body nodes, so one node
may belong to another entity later: keep the handle, not the node.

Every entity that moves costs the game a little each tick, so thousands of moving mobs near you can lower the game's frame rate.

The six scripts are in `addons/gdinmc_bridge/minecraft/`, and an exported game keeps them in every export mode. "Export
selected scenes" and "Export selected resources" leave out a script that your scenes use only by its class name. With those
modes the Bridge adds the six scripts, and the Bridge scripts they preload, to the export itself. It does that only while the
Bridge is enabled in the editor you export from.

A project with its own class named like one of the six gets a parse error from Godot in the scripts that use that name. The
Bridge writes a warning with your script's path to the editor's Output when the project opens and as soon as you save such a
class. Rename your class, since the Bridge has no option to rename its own.

### Changing Minecraft

`Minecraft.set_time(day, time_of_day)` sets the time in every dimension, as `/time set` does. `Minecraft.set_weather(kind,
ticks = -1)` sets the weather to `&"clear"`, `&"rain"` or `&"thunder"`, as `/weather` does. With -1, Minecraft picks how long the
weather lasts. Minecraft answers a tick or more later, so call them with `await`. Each gives true when Minecraft
made the change and false when it did not. A change Minecraft did not make also fires `Minecraft.write_failed(reason, detail)`.
`reason` is `&"off"`, `&"permission"`, `&"other_player"`, `&"rate"`, `&"not_found"`, `&"invalid"`, `&"no_server"` or
`&"timeout"`, and `detail` says more or is empty. Outside Minecraft every change gives false and fires nothing.

`Minecraft.set_block(point, id, state = {})` sets the block at a point in your game's space, as `/setblock` does in your
dimension. `Minecraft.set_block(point, &"minecraft:oak_stairs", {&"facing": &"east"})` sets oak stairs that face east. It gives false with
`&"not_found"` where the server has no chunk loaded, and with `&"invalid"` for a block or state Minecraft does not know.

An entity's handle changes the entity: `set_position(point)` in your game's space or `set_minecraft_position(point)` in
Minecraft's, as `/tp` moves it, `set_look_direction(direction)`, `set_velocity(velocity)` in blocks per second,
`set_custom_name(name)` or null to take the name away, `set_glowing(on)`, `set_invisible(on)`, `set_burning(ticks)`,
`set_freezing(ticks)`, `set_air(ticks)`, `set_vehicle(entity)` or null to get off, and `set_leash_holder(entity)` or null to
drop the lead. They give false at once while the entity is not present. The server changes only an entity it sends your
Minecraft, and gives `&"not_found"` for others. `set_custom_name` gives false for a player. `merge_saved_data(snbt)` merges
Minecraft's saved data text, such as `"{NoAI:1b}"`, into the entity, as `/data merge entity` does, and gives false for a player.

A living entity's handle also has `set_health(health)`, where 0 kills, `set_absorption(absorption)`, `damage(amount)`,
`set_attribute_base(id, value)`, `add_effect(id, ticks, level = 1)` with -1 ticks for endless, `remove_effect(id)`,
`set_target(entity)` for a mob, or null to stop, `set_held_item(item, count = 1)`, `set_offhand_item(item, count = 1)`,
`set_armor_item(slot, item, count = 1)` with `&"head"`, `&"chest"`, `&"legs"`, `&"feet"` or `&"body"`, `set_baby(on)` and
`set_arrows_stuck(count)`. An item is Minecraft's item text, as `/give` takes it, such as `"minecraft:diamond_sword"`, and a
count of 0 empties the slot. A player's handle has `set_game_mode(mode)`, `set_hunger(hunger)`, `set_saturation(saturation)`,
`set_xp_level(level)`, `set_xp_progress(progress)`, `set_selected_slot(slot)` and `set_inventory_slot(slot, item, count = 1)`.
A dropped item's handle has `set_item(item, count = 1)`. They give false with `&"invalid"` for a value Minecraft does not take,
such as an unknown effect, health below 0, or a count past the item's stack.

```gdscript
func _ready() -> void:
	Minecraft.write_failed.connect(func(reason: StringName, detail: String) -> void: print("No change: ", reason, " ", detail))
	if await Minecraft.set_time(Minecraft.get_day() + 1, 0):
		print("A new day starts.")
```

`Minecraft.run_command(command)` runs any command on the server as the Owner, as if you typed it in chat, with or without its
slash. Use it for what the typed changes do not reach, such as scoreboards, game rules or another mod's commands. Once the command
ran, it gives a Dictionary with `&"success"`, `&"result"` and `&"output"`. `&"result"` is the number the command gives `/execute
store result`. `&"output"` is the text the command would have shown you in chat, a line for each message, up to 4096 bytes. A
command that fails, or that Minecraft cannot parse, gives `&"success"` false and says why in `&"output"`. It gives null when the
server did not run the command, which also fires `write_failed`, and outside Minecraft.

```gdscript
var ran: Variant = await Minecraft.run_command("setblock ~ ~-1 ~ minecraft:emerald_block")
if ran != null and not ran[&"success"]:
	print("Minecraft said: ", ran[&"output"])
```

The server makes every change ([ADR 0010](docs/adr/0010-the-game-changes-minecraft-under-the-servers-rules.md)). In singleplayer,
and on a LAN world you host, your game may change Minecraft unless the server's `gameWrites` is off. On a server, a player's game
needs the server's `gameWrites` on and the player's permission level at least the server's `writePermissionLevel`, 2 by default,
the level `/time` needs. Your game changes another player only where the server's `writeOtherPlayers` is on, or as the host,
and gets `&"other_player"` otherwise. `Minecraft.can_write()` says whether the server lets your game change Minecraft now. A player's games
may make 256 changes in one server tick together, and the server refuses the rest as `&"rate"`. A change the server has not
answered after 100 ticks gives false with `&"timeout"`. To keep your own games from changing anything, turn off Let my games
change Minecraft in Mods, GDinMC, Config. That setting also stops their commands.

A command needs the server's `gameWrites` on and the player's permission level at least the server's `commandPermissionLevel`, 2
by default. It runs at the player's own level, so it does only what the player could type. The host of a singleplayer or LAN
world runs commands at level 4, also with cheats off. `Minecraft.can_run_commands()` says whether the server lets your game run
commands now. A player's games may run 20 commands at once and then 10 a second, and the server refuses the rest as `&"rate"`. A
dedicated server logs each command a game runs and tells its operators what the command did, as for a command a player types.

### Any value of Minecraft

`Minecraft.get_value(side, path)` reads any value of Minecraft by its path in Minecraft's code, with Mojang's names, for what the
typed functions do not reach. `side` is `Minecraft.ValueSide.CLIENT`, your own Minecraft, which runs your game, or
`Minecraft.ValueSide.SERVER`, the server's. A path starts at `level`, `player`, `entity("<uuid>")` for an entity your Minecraft
knows, or `static("<class name>")` for a class's static fields and methods. On the client it may also start at `minecraft`, and on
the server at `server`, where `level` and `player` are the server's own objects. Each step after it is `.field`, `.method(arguments)`, or `[index]` into a list, an array or a
map. An argument is a number, `true`, `false`, `null`, a text in double quotes, or another path. The value comes as a number, a
bool, a String, null, an Array or a Dictionary. An enum's constant comes as its name, and any other object as a Dictionary of its
`"class"` and its `"text"`. It gives null when Minecraft did not read the value, which also fires `write_failed`, and outside
Minecraft.

`Minecraft.set_value(side, path, value)` sets the field at the end of the path to a bool, an int, a float, a String or null, and
gives true once it is set. A text sets an enum's constant by its name. A final field is never set.

```gdscript
var health: Variant = await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "player.getHealth()")
await Minecraft.get_value(Minecraft.ValueSide.CLIENT, "minecraft.options.fov().set(90)")
await Minecraft.set_value(Minecraft.ValueSide.CLIENT, "minecraft.options.hideGui", true)
var keep := "level.getGameRules().getRule(static(\"net.minecraft.world.level.GameRules\").RULE_KEEPINVENTORY)"
await Minecraft.get_value(Minecraft.ValueSide.SERVER, keep + ".set(true, server)")
```

Each step must be a member of Minecraft's, NeoForge's or another mod's own code, never Java's or GDinMC's, so no path reaches your
PC, your account's session or GDinMC itself. Such a path gets `&"permission"`. The server's `clientPaths` says what a player's
games may do with the player's own client. With `READ`, the default, a game reads fields and calls methods that take nothing and
give a value. Calling any other method, and `set_value`, need `READ_WRITE`, singleplayer or a LAN world you host. On a server
without GDinMC, games may read. `Minecraft.can_use_values(side)` says whether your game may read values now. Your games may use 40
paths at once on each side and then 20 a second, and the rest get `&"rate"`. Turning off Let my games change Minecraft stops paths
too.

On the server, your game may read and change values in singleplayer and on a LAN world you host. On a server, it needs the
server's `gameWrites` on and your permission level at least its `serverPathLevel`, 4 by default. Then each step must be a member
on the server's `serverPaths` list, which starts empty: the binary name of the class that declares the member, `#` and its name.
The path above needs `net.minecraft.world.level.Level#getGameRules`, `net.minecraft.world.level.GameRules#getRule`,
`net.minecraft.world.level.GameRules#RULE_KEEPINVENTORY` and `net.minecraft.world.level.GameRules$BooleanValue#set`. A method runs
on the server thread with the server's rights, so a path that blocks or breaks the world is the risk of whoever runs it and of
the owner who listed it. A step that is not on the list gets `&"permission"`, and its detail names the member to list.

These names may still change: `get_time_of_day`, `get_day`, `get_rain`, `get_thunder`, `get_dimension`, `get_entity_from`, the
handles' properties, the keys that `get_block` and `get_light` give, the limits of `get_saved_data`, `set_time`, `set_weather`,
`set_block`, the handles' setters, `damage`, `merge_saved_data`, `can_write`, `run_command`, `can_run_commands`, `get_value`,
`set_value`, `can_use_values`, `ValueSide`, `write_failed` and its reasons, the limits of changes, commands and paths, the server
configs `serverValues`, `readOtherPlayers`, `gameWrites`, `writePermissionLevel`, `writeOtherPlayers`, `commandPermissionLevel`,
`serverPathLevel`, `serverPaths` and its entries' format, and `clientPaths` and its values, the client configs `allowGameWrites` and `drawGamesWithD3D12`,
`get_brightness`, `light_environment`, the Bridge's `depth_effect.gd` and `colour_pass.gd`, and the sample's `noop_effect.gd`.

## Watching

`J`, Watch Other Player's Editor Monitor in Controls, lets the players near you see your Editor Monitor. It is off each time you
join a world or a server, and the action bar says when it turns on or off. The server needs GDinMC too. On a server without it,
`J` says so and nothing is sent.

While Watching is on, an Ender Eye in the top-left corner shows it, with the number of players who see your monitor beside it. It
shows in Focus too, where the rest of the HUD is hidden. `F1` hides it with the HUD.

Players with GDinMC within 16 blocks of you (the server's `watchRange`), in the same dimension, see your monitor where it floats in
front of you, also while you are in Focus. They see nothing while `H` hides it, or while you are a
spectator or invisible. Blocks hide other players' monitors. Viewers cannot control your editor. While you are in Focus, Viewers
see a blue frame round your monitor.

To see no other players' monitors, turn off Show other players' Editor Monitors in Mods, GDinMC, Config. The panels you see go at
once, and the server sends you none of them, nor their pictures. Turned on again, the monitors of players near you come back.

To let only some players watch, add their names to Players who may watch in the same Config screen. The list is empty by default,
and an empty list lets everyone near you watch. Names are compared without case. Up to 64 names fit, each a valid Minecraft name of
up to 16 letters, digits or underscores. The server checks each name again. A player you take off the list loses your monitor on
the server's next tick.

To let the players on your scoreboard team watch, turn on Let my team watch in the same Config screen. The server's `/team`
command sets the teams. The option is off by default. On, your team watches beside the players on the list, and with an empty list
only your team can. While you are on no team, only the list counts, so with an empty list nobody can watch. A player who leaves
your team loses your monitor on the server's next tick. A server with an older GDinMC knows no teams, so there only the players on
the list can watch.

Viewers see your editor's picture at up to 640x360, up to five times a second while it changes, also while you look away from your
monitor (the server config below can change these numbers). The picture is on the side of the panel that faces you, so Viewers see
it from behind or beside you. From in front of you they see the panel's dark back. The picture is cut into 12 tiles, 4 across and
3 down, and your client sends only the tiles that changed, each as a JPEG of at most a twelfth of 32 KB. An unchanged editor sends
no tiles. The server sends a Viewer the next update only once that Viewer has shown the last, with every tile that changed since
then, so a slow connection skips pictures instead of falling behind. A Viewer who comes into range gets all tiles. Nothing is
encoded or sent while nobody is near.

### Server config

The server owner sets these values in `config/gdinmc-server.toml`, which the server writes on its first start. A copy in a world's
`serverconfig/` folder wins for that world. The server reads the file again when it changes, so a new value applies at once. In
singleplayer the same keys are in GDinMC's config screen under Mods.

| Key | Default | Range | What it sets |
|---|---|---|---|
| `watchRange` | 16 | 1 to 64 blocks | How near a player must be to see your monitor |
| `maxPictureWidth` | 640 | 64 to 1280 pixels | The widest picture Viewers get |
| `maxPictureHeight` | 360 | 36 to 720 pixels | The tallest picture Viewers get |
| `maxPictureKilobytes` | 32 | 16 to 256 KB | The largest picture Viewers get |
| `ticksBetweenPictures` | 4 | 1 to 100 ticks | The fewest ticks between two pictures of one editor |
| `serverValues` | true | true or false | Whether the server sends players' games the values only it knows: effects, every attribute, targets and saved data |
| `readOtherPlayers` | false | true or false | Whether a player's game may read other players' hunger, saturation, XP, selected slot, inventory, effects and saved data. A player's saved data holds their ender chest, where they stand, their spawn point and more |
| `gameWrites` | true | true or false | Whether a player's game may change Minecraft: the time, the weather, blocks and entities, and run commands. Off, no game changes anything, also the host's in singleplayer and on LAN |
| `writePermissionLevel` | 2 | 0 to 4 | The permission level a player needs before their game may change Minecraft. The host of a singleplayer or LAN world needs none |
| `writeOtherPlayers` | false | true or false | Whether a player's game may change other players: move them, name them, set them on fire and more. The host of a singleplayer or LAN world may always |
| `commandPermissionLevel` | 2 | 0 to 4 | The permission level a player needs before their game may run commands, which run at the player's own level. The host of a singleplayer or LAN world needs none and runs them at level 4 |
| `clientPaths` | `READ` | `NONE`, `READ` or `READ_WRITE` | What a player's games may do with values of the player's own client through paths: nothing, read them, or also change them and call any method. The host of a singleplayer or LAN world may always change them |
| `serverPathLevel` | 4 | 0 to 4 | The permission level a player needs before their game may use values on the server through paths, and then only the members on `serverPaths`. The host of a singleplayer or LAN world needs none and no list |
| `serverPaths` | empty | `class#member` entries | The only fields and methods a player's game may use in a server path, each by the binary name of the class that declares it. A method runs on the server thread with the server's rights |

Your client makes each picture at the server's numbers, and the server drops a tile over a twelfth of `maxPictureKilobytes`. A
change to `maxPictureWidth`, `maxPictureHeight` or `maxPictureKilobytes` reaches each Owner's client at once, and the client makes
its current picture again for it, so the Viewers of an idle editor still get it. A
small byte limit with a large size lowers the picture's quality, and near 16 KB a tile of a 640x360 picture may not fit at all, so
Viewers then see no new picture.

## Layout

- `src/main/`: the mod.
- `src/test/`: unit tests that run without the game.
- `bridge/`: the Bridge addon in `addons/gdinmc_bridge/`, its gdUnit4 tests in `test/`, and a sample scene the client test run
  opens. It is a Godot 4.8 project of its own.
- `native/`: the Bridge's optional native library (ADR 0009), which a game loads to share its pictures with Minecraft on the GPU. CMake
  builds it into `bridge/addons/gdinmc_bridge/native/`.

## Build

```
./gradlew build
```

The build needs CMake and a C++23 compiler on the PATH for the Bridge's native library: on Windows, MinGW-w64 GCC 14 with
`mingw32-make`, and on Linux GCC 12 or newer with the Vulkan headers, `libvulkan-dev` on Debian and Ubuntu. The first build fetches godot-cpp and takes about a minute, and later builds compile only
what changed. Without CMake the build warns and the jar has no native library, so every game sends its pictures over its view link.
With `-Pgdinmc.prebuiltNative` the build uses the libraries already in that folder, as CI does with the ones its `native` job builds.

The jar is written to `build/libs/gdinmc-<version>.jar`. The version inside the jar, and in its Bridge's `plugin.cfg`, ends
in the commit's time in UTC, as in `0.1.0.202612181030`, so NeoForge loads the newest of several GDinMC jars.

## Test

```
./gradlew test
godot --headless --path bridge --import
godot --headless --path bridge -s -d --remote-debug tcp://127.0.0.1:0 res://addons/gdUnit4/bin/GdUnitCmdTool.gd --ignoreHeadlessMode -a res://test -c
```

The first command runs the mod's unit tests. The other two run the Bridge's gdUnit4 tests with a Godot 4.8 editor binary. Both
sides read the example messages in `bridge/test/protocol_examples.txt` and `bridge/test/game_protocol_examples.txt`.

### Client test run (development)

```
./gradlew runClientShots
```

Downloads Godot 4.8 into `runs/godot/` once, set up to keep its settings and project list there. Copies the Bridge's sample
project, without the Bridge, to `runs/shots/project/`. Then it starts the client in its own game folder (`runs/shots`), opens a
flat test world, writes the test Godot's project list and lets `ScreenshotDirector` press `G`, add the Bridge when asked and wait
until the editor's picture arrives in Focus at the window's size, read back from the Editor Monitor's texture. On Forward+ and
Mobile the editor must then share its pictures on the GPU, its first must read back right and the Editor Monitor must show them. The
run grows the window to 1920x1080, logs the editor's pictures a second there over 10 seconds, none of which may come over the
editor's connection while it shares, and shrinks it back. `F9` makes the test probe stop keeping the editor busy, and once the
editor sends nothing for 20 ticks, `F10` adds an x to the probe's text field. That one frame's picture must arrive, shared on a run
that shares. A picture asked for as Watching asks must then come over the connection and become JPEG tiles within the limit. Then
`F5` in the editor starts the game in two instances, as the test project's Run Instances asks. The editor drops an `F5` during its first scan of the fresh project or while
it still shows its loading dialog, so every 100 ticks the run presses `F5` again while no game plays and `project.godot` holds no
game autoload, which the Bridge writes at every Play the editor takes. It waits up to 2400 ticks for the games. Then it waits for the sample's `Origin` marker in each, a body with no
shape, so the game sends its transform. In each game the marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the
Editor Monitor's panel where it floated at rest at Play, game 1's 16 blocks east of it. Each game must answer Minecraft's offer to
share its pictures, and on Compatibility, which has no RenderingDevice, it must say so. Both games' pictures must then show. On
Forward+ and Mobile on Windows and Linux each game must share its pictures on the GPU, and its first shared picture must read back right.
Game 0's `Origin` marker must show its pink in front of a block, and a block in front of it must hide it. Then the sample's
`HudLabel` must show its orange over the screen, on Forward+ and Mobile from a picture of game 0's 2D shared on the GPU. The run then logs the
pictures a second, how many came shared, and the time from a camera to the frame that shows its picture, and how many pictures of
game 0's 2D came shared and the bytes the 2D sent over the connection. On Forward+ and Mobile a shared
picture must show then, or within 90 seconds after, as CI's software rendering can starve the games. A run that picks a renderer
measures again at 1920x1080. On Forward+ and Mobile both games must share again at that size, and again once the window is back at 1280x720.
Then the run kills game 0's process while it shows a shared picture: Minecraft must keep drawing, game 1 must keep sharing, and
only game 1's shared GL objects, of its world and its 2D, and the editor's may be left. Then `G` brings Focus back, which does not pause the games. `F8` stops both games and
leaves no body, picture or shared GL object of theirs behind, and `project.godot` holds no game autoload afterwards. Last,
it asks the editor to quit, checks that the connection reports a normal close, and closes the game.

`ScreenshotDirector` holds only the checks of the work in progress, so a run stays short. The checks of milestones 1 to 8, of milestone 9's merged work and of the work merged between them are in the file's git history and come back when that
work changes. Milestone 1's: the picker, typing and clicks, the window placement and mouse capture,
a game window smaller than Godot's smallest editor, the speed at 1920x1080, and the frames from an idle editor or a closed screen.
Milestone 2's: `H` with no editor,
pictures of the Editor Monitor from four views, its swing, its frames while out of view or hidden, Focus with its clicks, typing
and mouse capture, and Godot's vsync turned off and its pacing at 240 frames a second. After them: the picture of a change on an
idle editor, Godot's pointer shapes on Minecraft's pointer, the editor window put back behind Minecraft's after a raise, the real
pointer, the monitor's size from the config, and the editor's own window placement in the project's layout. Milestone 3's:
Watching's state on the integrated server through `J`, `H`, the swing and Focus, no picture with nobody near, the editor's picture
as a JPEG within 32 KB, a second player's panel dark, behind a block and with the picture, bad pictures refused, and every Watching
payload through its codec. After them: the half-size picture at rest, the Focus frame on a second player's panel, hiding other
players' monitors, the allow list, the Watching sign in the HUD and in Focus, the server's lowered picture limits, and the picture's
tiles on a second player's panel. Milestone 4's, which checked Minecraft's own drawing of the game until milestone 6 removed it: pictures of every kind of Game Object from four views, the window's centre on
a sphere, a hidden box, a half-transparent box, a sprite and a box with a ShaderMaterial, Minecraft's pause holding the game
still, `F5` in Focus restarting the game, and leaving the world stopping it. After them: the Spinner's turns drawn between its
transforms, and each run instance's Spinner where its placement puts it. Milestone 5's and the fixes after it: the Minecraft classes
in a fresh project, the world's time, weather, biome, light and blocks, the entities' handles and bodies, the items, the
server's values and saved data, and the games' objects falling where the client dropped chunks. Milestone 6's: the games' own
pictures in the world, with a ShaderMaterial's green, the light on a face no light reaches, and the game's depth against a block and
a pig; a held picture moved to a new camera within 2 pixels; a tone heard louder on the right, then on the left; the pictures a
second and their delay; from 48 blocks back no picture asked for while looking away and less than a quarter of the screen while
facing the games; the game's 2D over the screen with the sky round it; and keys and a click handed to the games and given back.
Milestone 7's: sharing again at the next Play. Milestone 8's: the games'
changes through the server, which were midnight, a gold block each, the pig moved, lit, named and hurt, and apples and night vision
for the player; three commands' result, emerald block and failure text; the player's health, the field of view and advanced
tooltips through paths on the client; and keepInventory through a path on the server. Milestone 9's: the games' bodies at rest
with every answer to their regions 20 ticks late, and a ball dropped from 5 blocks among them; the Owner stopping at the edge of a
game's step while sneaking and walking off it otherwise; and a game's blocks gone with their chunks 600 blocks away and back with
them, then the server's chunk count held still; the 2D's bytes
a second and the HUD's orange over the screen with the sky round it; both games quiet at Minecraft's master volume 0 and aloud at
1; and the Environment a game lit, full at noon and dimmed at midnight. The stacking and pointer checks need a window manager on Linux, so CI still runs Openbox.

The test project uses the Compatibility renderer. `./gradlew runClientShots -Pgdinmc.renderer=forward_plus` runs the editor on
Forward+ instead, and its games draw with D3D12 on Windows and with Vulkan on Linux, so they share their pictures.
`-Pgdinmc.d3d12=off` `[P]` starts the games on Windows with the test project's own driver, Vulkan, so they must say that
Minecraft's OpenGL cannot take their images.
`-Pgdinmc.renderer=mobile` does the same on Mobile. CI runs all three: the Forward+ and Mobile runs draw the games with Mesa's
software Vulkan, whose images Mesa's software OpenGL imports.
`-Pgdinmc.share=off` holds back Minecraft's offer to share, so the same run measures the pictures over the connection.
`-Pgdinmc.msaa=on` `[P]` draws the games with MSAA 4x at half their 3D resolution.

The Bridge's test probe, loaded only in this run, adds a text field to the editor's toolbar and keeps the editor drawing.

The pictures go to `runs/shots/screenshots/` and Godot's output to `runs/shots/gdinmc/godot.log`. The run opens a game window
and a Godot window for well under a minute, and it is silent. Nothing in it happens unless the game is started with
`-Dgdinmc.screenshots=true`, which only this task sets. CI runs it in the `client` job on a virtual display.

### Server start check (development)

```
./gradlew runServerCheck
```

Starts a dedicated server with the mod in its own folder, `runs/servercheck/`, and stops it once it has started. On the way the
server writes its config to `runs/servercheck/config/gdinmc-server.toml`, and gives a pig that no world holds slowness III. It
reads the pig's values as it would for a player's game, writes them through the payload's codec with the server's registries and
reads them back. The task fails unless the server's log has all four of the check's lines. The first says that the server
started, because a server still exits with code 0 when its mod loading fails, for example when the mod loads a client-only class.
The second says that the pig's effect, its follow range and its target came back as they went. The third says that the pig's
saved data came back whole through its payload's codec, and that the server sends none once the pig carries 512 KiB more. The
fourth says that a body of two changes, day 1 at midnight and thunder for 600 ticks, came through both change payloads' codecs and
the server's own code that makes them with two ok results, and that the overworld then holds that time and that weather. It
also sets a block and the health, absorption, effects, armour, saved data and other values of a pig and a fake player, refuses
the fake player's saved data, and checks that each change landed. Last, it runs `time set 1000` as a host's game does, which must
succeed with the result 1000 and set the time, and a command Minecraft cannot parse, which must fail with text. Then the fake
player, who is not the host, runs the keepInventory path: with the empty `serverPaths` list it must be refused as `permission`,
and with its members listed it must turn keepInventory on and read it back. CI runs it in the `server` job.

## Run

```
./gradlew runClient
```

For two players, start a dedicated server and two clients, then join `localhost` through Multiplayer in each client:

```
./gradlew runServer
./gradlew runClient
./gradlew runClient2
```

The server uses `runs/server/`, with online mode off so the dev clients' names can join. The second client plays as `Viewer`, in
its own game folder, `runs/client2/`.
