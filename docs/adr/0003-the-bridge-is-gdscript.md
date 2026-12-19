# The Bridge is a GDScript addon, not a C++ GDExtension

C++ is the preferred language here, so a C++ GDExtension looks like the obvious choice for the Bridge. The Bridge is GDScript because Godot's own code does the heavy work either way. Reading the frame back from the GPU, copying it into a byte array and writing it to the socket are all engine calls, and the GPU readback costs the same in both languages. A GDScript addon also needs no native build for each platform.

## Consequences

- A C++ GDExtension would add shared memory instead of a local socket, and it would enable itself without a project setting. Switch to it only if a measurement shows the frame transfer itself is the bottleneck.
- ADR 0009 amends this: one optional native library shares the game's pictures on the GPU, which GDScript cannot do. The rest of the Bridge stays GDScript.
