# The game reads Minecraft through global classes, and never changes it

When the game plays in Minecraft, its scripts need to react to Minecraft: the players and mobs near the game, the time, the weather and the blocks. So the Bridge gives every project six global classes. `Minecraft` finds things: the Owner, the players, every entity near a point, the world's values, and the block, biome and light at a point. A handle such as `MinecraftEntity` or `MinecraftPlayer` holds one Minecraft Entity's values for the whole Play, in the game's own space. The values come from what the Owner's client knows, and also from the server when GDinMC runs there, which is always so in singleplayer and on LAN. The game only reads them.

## Considered options

- A node per Minecraft Entity, put in the scene and pointed at an entity in the Inspector. Rejected: a script that wants every zombie near the game would need a node for each one before it knew of them. Handles from a finder let a script find any entity and keep it in a variable.
- Reach Minecraft through the autoload that joins the project on Play. Rejected: the autoload exists only while a game plays in Minecraft, so a script that names it fails to parse in a desktop Play or an exported game.
- Read only what the client knows. Rejected: other entities' effects, most attributes, a mob's target, and other players' hunger, XP and inventory exist only on the server.
- Read only what the server knows. Rejected: it would need GDinMC on every server, and the client already knows most values one tick sooner.
- Let the game change Minecraft too, with damage, teleports, items or commands. Rejected for now: a change needs the server's permission and its checks, so writing back comes in a later milestone of its own.

## Consequences

- The Bridge adds six global class names to every project it is in, where before it added none. A project's own class with one of those names breaks at parse time, and the Bridge warns about it.
- An exported game carries the six classes. Outside Minecraft they return null and empty lists without errors, so the same scripts run in a desktop Play and in an export. ADR 0006's line that an exported game never carries GDinMC's script now holds for the autoload only.
- The game sees each Minecraft Entity one Minecraft tick late, smoothed between ticks, and a block, biome or light query answers one tick later through `await`.
- Values only the server knows are null unless GDinMC runs on the server. A server config keeps other players' server-only values from a player's game unless the server allows it.
- GDinMC sets no limit on how many Minecraft Entities the game gets, so the cost grows with the entities near the Owner.

## Amended

[ADR 0010](0010-the-game-changes-minecraft-under-the-servers-rules.md) lets the game change Minecraft under the server's rules, so the title's "never changes it" and the last considered option no longer hold. The rest of this record stands.
