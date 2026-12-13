# GDinMC

A NeoForge 1.21.1 mod that shows a real Godot editor, version 4.8 or newer, inside Minecraft. You use it with
Minecraft's mouse and keyboard. The editor runs as its own program next to Minecraft, the Editor Process. An addon inside
it, the Bridge, sends the editor's picture to the mod and passes your input to the editor.

Requires Minecraft 1.21.1, NeoForge 21.1.267 or newer, Java 21 and Windows. Godot is not included: you point the mod at
your own Godot 4.8 or newer.

The terms the project uses are in [GLOSSARY.md](GLOSSARY.md), and the design decisions are in [docs/adr](docs/adr).

## Setup

1. Copy `bridge/addons/gdinmc_bridge/` into your Godot project's `addons/` folder and enable "GDinMC Bridge" in Project
   Settings, Plugins. It does nothing when you open the project normally. Copy it again after you update GDinMC: the mod
   refuses an older Bridge and names both protocol versions.
2. In Minecraft, open Mods, GDinMC, Config and set the Godot executable and the project folder.
3. In a world, press `G` to open the editor. Every key and mouse button goes to Godot, `Esc` and the F keys included, except the
   Release Key, Right Ctrl by default, which leaves the Editor Screen. Godot keeps running. Both keys can be changed in Controls,
   GDinMC.

Godot's window sits behind Minecraft's, at the same place and size, and follows it. When Godot captures the mouse, as its 3D
freelook does while you hold the right button, Minecraft hides its pointer and passes the movement on. When Minecraft closes,
Godot's window comes to the front with its border back, so no unsaved work is lost.

Godot's shortcuts follow a key's position on a US keyboard, so on other layouts a shortcut may sit on a different letter.

## Layout

- `src/main/`: the mod.
- `src/test/`: unit tests that run without the game.
- `bridge/`: the Bridge addon in `addons/gdinmc_bridge/`, its gdUnit4 tests in `test/`, and a sample scene the client test run
  opens. It is a Godot 4.8 project of its own.

## Build

```
./gradlew build
```

The jar is written to `build/libs/gdinmc-<version>.jar`.

## Test

```
./gradlew test
godot --headless --path bridge --import
godot --headless --path bridge -s -d --remote-debug tcp://127.0.0.1:0 res://addons/gdUnit4/bin/GdUnitCmdTool.gd --ignoreHeadlessMode -a res://test -c
```

The first command runs the mod's unit tests. The other two run the Bridge's gdUnit4 tests with a Godot 4.8 editor binary. Both
sides read the example messages in `bridge/test/protocol_examples.txt`.

### Client test run (development)

```
./gradlew runClientShots
```

Downloads Godot 4.8 into `runs/godot/` once, set up to keep its settings there, and copies the Bridge's sample project to
`runs/shots/project/`. It then starts the client in its own game folder (`runs/shots`), opens a flat test world, presses `G`
and runs the checks in `ScreenshotDirector`: the picture's size, the editor window behind the game's, the frame rate after the
editor loses focus, typing, clicks, Godot's mouse capture, a resize of the game window and the Release Key. The Bridge's test
probe, loaded only in this run, reports what reached the editor. On Windows the probe only tells the Bridge that Godot captures
the mouse, because a real capture would take your pointer; CI captures for real. It saves the pictures to `runs/shots/screenshots/` and closes the
game and the editor. Godot's output goes to `runs/shots/gdinmc/godot.log`. The run opens a game window and a Godot window for
about a minute, and it is silent. Nothing in it happens unless the game is started with `-Dgdinmc.screenshots=true`, which only
this task sets. CI runs it in the `client` job on a virtual display.

## Run

```
./gradlew runClient
```
