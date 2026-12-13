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

### Views in Minecraft

**Editor Screen**:
The full-screen Minecraft view of the Editor Process, opened with a key.
_Avoid_: GUI, overlay, editor window

**Release Key**:
The one key that Godot never receives while the Editor Screen is open. Pressing it leaves the Editor Screen.
_Avoid_: host key, exit key, escape key

**Editor Monitor**:
A view of the Editor Process that floats in the world in front of the player and moves with them.
_Avoid_: screen block, display, TV, hologram

### Players

**Viewer**:
A player who watches someone else's Editor Monitor and cannot control it.
_Avoid_: spectator, watcher, guest
