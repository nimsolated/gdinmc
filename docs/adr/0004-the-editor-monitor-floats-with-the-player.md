# The Editor Monitor floats with the player instead of being a block

The in-world view of the editor is a panel that floats in front of the player and moves with them. It is not a block placed in the world. A floating panel registers no block, so the mod stays client-only and joins any server until Watching adds a server part. Once Watching exists, Viewers see the panel in front of the player it belongs to.

## Considered options

- A block that shows the editor on its face, placed and saved in the world like any block. Not chosen: it ties the editor to one place, and registering a block would make GDinMC required on the server from the second milestone on.
