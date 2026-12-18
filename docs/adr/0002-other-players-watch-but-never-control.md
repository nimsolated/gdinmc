# Other players can watch an editor but never control it

Version 1 is client-side only. A later milestone lets other players watch an editor on its Editor Monitor as Viewers. Viewers never click or type into someone else's editor. The Godot editor can run any code on the computer it runs on, for example through tool scripts or `OS.execute`, so input from another player would let that player run programs on the Owner's PC.

## Considered options

- Shared control, where other players can also use the editor. Rejected because of the risk above.
- Every player runs their own editor on one shared project. Rejected: syncing a project between players is a different product.

## Consequences

- Watching is off by default. The Owner turns on "Let others watch" for each session, because the editor shows file paths and code.
- Watching works only on servers that run GDinMC. Everything else works on any server.

## Amended on 2026-12-13, when Watching was built

- The mod is no longer client-side only. It also loads on a NeoForge server, where it adds no blocks, items or required payloads and only relays Watching. A client with GDinMC still joins any server, and a server with GDinMC still takes clients without it.
- "Let others watch" became `J`, Watch Other Player's Editor Monitor. It is off each time the Owner joins a world or a server.
- Players with GDinMC within 16 blocks of the Owner, in the same dimension, see the Owner's Editor Monitor while it floats in the world. Nobody sees it while the Owner hides it, covers it with the Editor Screen, or is a spectator or invisible.
- Viewers get the editor's picture as a JPEG of at most 640x360 and 32 KB, up to five times a second, and only while someone is near.
- Viewers still never control the editor. No payload carries a Viewer's input. The only payload about the Owner's own editor that reaches the Owner's client is the server's request for the next picture.

## Amended on 2026-12-18, when the Editor Screen was removed

- The editor shows only on the Editor Monitor, so the Owner can no longer cover the monitor with a full-screen view. Viewers see it in Focus too, with the blue frame.
