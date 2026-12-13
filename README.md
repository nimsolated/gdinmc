# GDinMC

A NeoForge 1.21.1 mod that shows a real Godot editor, version 4.8 or newer, inside Minecraft. You use it with
Minecraft's mouse and keyboard. The editor runs as its own program next to Minecraft, the Editor Process. An addon inside
it, the Bridge, sends the editor's picture to the mod and passes your input to the editor.

Requires Minecraft 1.21.1, NeoForge 21.1.267 or newer, Java 21 and Windows. Godot is not included: you point the mod at
your own Godot 4.8 or newer.

The terms the project uses are in [GLOSSARY.md](GLOSSARY.md), and the design decisions are in [docs/adr](docs/adr).

## Build

```
./gradlew build
```

The jar is written to `build/libs/gdinmc-<version>.jar`.

## Test

```
./gradlew test
```

## Run

```
./gradlew runClient
```
