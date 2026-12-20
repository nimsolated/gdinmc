# The game changes Minecraft under the server's rules

ADR 0007 let the game read Minecraft and nothing more. Games also need to act on what they read: set the time, place a block, move or hurt a mob, give the player an item. So the game can now change the values it reads, and it can reach any other Minecraft value, on the client and on the server. Only the Owner's own game does this, and ADR 0002 still holds: no player's input reaches another player's editor or game.

The game changes Minecraft three ways.

- Typed writes, called on the global classes beside the values they change. Each runs on the server through Minecraft's own setter, the one the matching command uses: the time, the weather, a block, an entity's position, velocity, name and other flags, a living entity's health, effects, attributes and items, a player's game mode, hunger, XP and slots, and the saved data of an entity that is not a player. Values that are an entity's identity, or derived from others such as the biome and the light, stay read-only. A write answers true once the server applied it and false with a reason when it was refused. The value the game reads changes when Minecraft's own sync brings it, never before.
- Commands, run on the server as the player. A command reaches everything a datapack reaches, mods' commands included, and the server checks it against the player's own permission level, never a higher one. Only a singleplayer world's or a LAN host's own game runs its commands at level 4, since it may do everything. The game gets the command's success, its result and its text.
- Object paths: a field or method chain by its Mojang name, read or written on the client or on the server. Only paths reach the client's own values, such as its options and its camera, and server values that no command exposes.

The server owner's config decides who may do what. On a dedicated server, by default, operators of level 2, the level `/time`, `/tp` and `/setblock` need, may make typed writes and run commands, and nobody's game writes another player. Server paths are closed until the owner lists the members they may reach, the list starts empty, and only operators of level 4 may use them. Client paths only read. A singleplayer world and a LAN host's own game may do everything, with cheats on or off, and LAN guests follow the world's config as a dedicated server's players do.

## Considered options

- Commands alone. Rejected: no command reaches the client, so values like the field of view and the camera would stay out of reach.
- Object paths alone. Rejected: a dedicated server would offer players it does not fully trust nothing generic, and its owner would have to vet Mojang member names instead of the permission levels Minecraft already has.
- An NBT path API beside commands. Rejected for now: `/data` and the saved data the game already reads cover it.
- Writes on the client. Rejected for the typed writes: the server owns those values, so a client-side change is overwritten on the next sync or is a movement cheat.
- Singleplayer and the LAN host bound by their permission level, so nothing with cheats off. Rejected: the integrated server runs in the host's own process, and the host's game already reaches it through client paths, so a limit there protects nothing.
- Assignable properties such as `health = 5.0`. Rejected for now: an assignment cannot report a refusal, and it reads back the old value for a tick or two.

## Consequences

- A write needs GDinMC on the server, which is always so in singleplayer and on LAN. Without it a typed write, a command and a server path fail with a reason.
- A path never reaches a member declared outside Minecraft's, Mojang's, NeoForge's or a mod's own packages, and never the player's session, whatever the config says. So no path reaches the JVM, files, class loaders or the session token.
- On a multiplayer server the client-side guard only holds for an honest client. A modified client needs no GDinMC to cheat, and the guard keeps GDinMC from being a ready-made cheat tool.
- A method called through a server path runs on the server thread with the server's rights. The allow list is the owner's only control over it, and an exception it throws comes back to the game as a refusal.
- Object paths name Mojang members, which change between Minecraft versions, so a game's paths can break when GDinMC moves to a newer Minecraft.
- Every write and command is rate-limited per player, and every command a game runs on a dedicated server goes to the log with the player's name.
