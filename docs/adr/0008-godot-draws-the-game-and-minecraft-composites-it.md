# Godot draws the game, and Minecraft composites its picture

When the Owner presses Play, the game should look and sound as it does in plain Godot. Under ADR 0006, Minecraft drew each Game Object again from its meshes, material colours and textures. That covered seven node kinds and none of Godot's shaders, lights, particles, sky or sound. So the Game Process now runs with a window behind Minecraft's, as the Editor Process does, and draws the game from Minecraft's camera. Each Minecraft frame, the mod sends the camera's pose, and the game sends back a picture of its world with the depth of each pixel. Minecraft draws this Game View into the world with a depth test against its own depth, so blocks and Minecraft Entities in front of a Game Object hide it, and a Game Object hides the blocks behind it. The picture is a few frames old when it arrives, so Minecraft uses its depth to move it to the current camera. Godot plays the game's sound, with the listener at Minecraft's camera. Godot's physics still gets the blocks and the Owner's body, and the game still sends its bodies for the Owner's collision, as ADR 0006 says.

## Considered options

- Keep drawing Game Objects in Minecraft and add node kinds one at a time. Rejected: a ShaderMaterial would need Godot's shading language and lighting translated into Minecraft's shaders, so the game would never look as it does in Godot.
- Send Minecraft's depth to the game and let Godot do the depth test. Rejected: the depth would arrive one more frame late, and block edges would slide while the camera moves.
- Share the pictures through shared memory or the GPU. Rejected for now: GDScript has no shared memory, and sharing on the GPU needs native code for each graphics backend and system (ADR 0003). The pictures travel over loopback TCP. ADR 0009 takes up sharing on the GPU.
- Copy the blocks into Godot as occluders and shadow casters. Rejected for now: it is far too many meshes.

## Consequences

- Every node, material, shader, light, particle and sound of the game works as it does in Godot.
- The picture is 30 to 40 ms old at 1920x1080. Camera movement is corrected for, but a moving object trails by that much.
- Minecraft's light no longer lights Game Objects, Godot's lights do not light blocks, and no shadows cross between them.
- A blended surface that writes no depth, such as a default Sprite3D, a Label3D or most particles, draws over blocks in front of it.
- The game's 2D layer and UI show in Minecraft too: a 3D scene's as an overlay on the screen, and a 2D or Control scene's on the Editor Monitor's panel. A key gives the game the keyboard and mouse until the Release Key.
- A second Godot window shows in the taskbar during Play, and shader packs such as Iris are not supported.
- Other players seeing the game would need a picture drawn for each of them.
