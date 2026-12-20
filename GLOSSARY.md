# GDinMC

A Minecraft mod that shows a real Godot editor inside Minecraft and lets the player use it there.

## Language

### The editor

**Editor Process**:
The real Godot editor, version 4.8 or newer, running as its own program beside Minecraft.
_Avoid_: Godot instance, embedded editor, Godot window

**Bridge**:
The Godot editor addon inside the Editor Process that sends the editor's picture to Minecraft and takes Minecraft's input.
_Avoid_: plugin, connector, agent

### The game

**Game Process**:
The Owner's Godot game, started with one of Godot's Play buttons in the Editor Process and run by Godot as its own program, with its window behind Minecraft's. While it runs, its Game View appears in the Minecraft world and its sound plays. It ends with Stop, or when the Editor Process closes or the Owner leaves the world.
_Avoid_: running game, game window, F5 game, play mode

**Game Object**:
One visible node of the Game Process, seen in the Minecraft world where the Game Process puts it.
_Avoid_: entity, game entity, model, prop

**Game View**:
The Game Process's picture of its world, drawn from Minecraft's camera and placed into the Minecraft world with its depth, so that blocks and Game Objects hide each other.
_Avoid_: overlay, game screen, render

**Minecraft Entity**:
Any entity of the Minecraft world, such as a player, a mob or a dropped item, as opposed to a Game Object. The Game Process reads it, and changes it within the rules the server sets (ADR 0010).
_Avoid_: entity on its own, mob, actor

### Views in Minecraft

**Editor Monitor**:
A view of the Editor Process that floats in the world in front of the player and moves with them.
_Avoid_: floating screen, screen block, display, TV, hologram

**Focus**:
The state in which the Editor Monitor gets the mouse pointer and every key while the camera stays still.
_Avoid_: active, grabbed, selected

**Release Key**:
The one key that Godot never receives while the player uses the editor. Pressing it ends Focus.
_Avoid_: host key, exit key, escape key

### Players

**Owner**:
The player an Editor Monitor floats in front of. The monitor shows the Owner's own Editor Process.
_Avoid_: host, streamer

**Viewer**:
A player who watches an Owner's Editor Monitor and cannot control it.
_Avoid_: spectator, watcher, guest

**Watching**:
The state an Owner turns on, until they turn it off or leave the server, in which the players near them see their Editor Monitor as Viewers.
_Avoid_: streaming, sharing, broadcast
