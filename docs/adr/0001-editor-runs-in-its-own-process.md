# The editor runs in its own process and talks to the mod through a Bridge

GDinMC does not load Godot into Minecraft's process. The real Godot editor runs as its own program, the Editor Process. An editor addon inside it, the Bridge, sends the editor's own frames to the mod over a local connection and feeds Minecraft's mouse and keyboard input into Godot's input system. This uses only Godot's public API, works on every platform both games run on, and a Godot crash cannot close Minecraft.

## Considered options

- Capture the Godot window from the operating system and inject input into it. Rejected: it is Windows-only, input sent to a background window is unreliable, and it knows nothing about Godot. WinCraft already does this for any Windows app.
- Load Godot into Minecraft's process with LibGodot, which shipped in Godot 4.6. Rejected for now: a Godot crash would close Minecraft, and nobody has confirmed that LibGodot can host the editor. It stays on the ideas list as a later experiment.
- Run Godot's web editor in a browser mod such as MCEF. Rejected: the web editor only has the Compatibility renderer, has no C#, and has to be built from source.

## Consequences

- The editor window has to keep drawing while the player looks at Minecraft, and Godot stops drawing only while its window is minimized. The window sits behind Minecraft's window instead (ADR 0005).
- The mod starts the editor with `--single-window`, so dialogs and popups are drawn inside the editor's frames instead of in separate windows. The editor setting for single window mode is left alone, so the player's normal Godot is unchanged.
- A game started from the editor opens in its own window, which the Bridge's frames do not include.
