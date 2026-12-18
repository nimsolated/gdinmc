# Godot runs the game, and Minecraft draws its Game Objects

When the Owner presses Play, the game has to come alive in the Minecraft world and behave exactly as it does in Godot. So the real Godot engine runs the game as the Game Process, a program of its own with no window. Minecraft draws each Game Object from the game's own meshes, material colours and textures. These are sent once, and after that only each object's movement is sent. Godot's physics also gets the blocks near the game's moving objects and the Owner's body, so a cube lands on grass and bounces off the Owner.

## Considered options

- Rebuild the game in Java inside Minecraft. Rejected: Minecraft would need its own copy of GDScript, C# and Godot's physics engines, Jolt being the default since 4.6. Every difference from Godot would show up as the game behaving differently.
- Stream the game's picture onto a panel, as the Editor Monitor does with the editor. Rejected for 3D games: the game would stay a flat picture, and its objects could never touch a Minecraft block. Picture streaming stays the plan for scenes with a 2D or Control root and for a game's UI.
- Run the game inside Minecraft's process through LibGodot. Rejected for the reasons in ADR 0001.

## Consequences

- Godot's shaders, lights, shadows, particles, sky and screen effects do not carry over. Minecraft's light levels light the Game Objects, and an object with a ShaderMaterial shows plain white.
- The Game Process runs headless, so it makes no sound and its viewport textures stay empty.
- The game behaves as Godot's physics makes it behave. Godot does not promise identical results between runs, so two Plays of the same scene can end differently.
- GDinMC's game-side script joins the project only while the game plays, so an exported game never carries it.

## Amended on 2026-12-18, by ADR 0008

The Game Process now runs with a window and draws the game itself, and Minecraft composites its picture into the world, so the first two consequences no longer hold. The physics with blocks and the Owner's body stays as this record says.
