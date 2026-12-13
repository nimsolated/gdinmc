# Other players can watch an editor but never control it

Version 1 is client-side only. A later milestone lets other players watch an editor on its Editor Monitor as Viewers. Viewers never click or type into someone else's editor. The Godot editor can run any code on the computer it runs on, for example through tool scripts or `OS.execute`, so input from another player would let that player run programs on the Owner's PC.

## Considered options

- Shared control, where other players can also use the editor. Rejected because of the risk above.
- Every player runs their own editor on one shared project. Rejected: syncing a project between players is a different product.

## Consequences

- Watching is off by default. The Owner turns on "Let others watch" for each session, because the editor shows file paths and code.
- Watching works only on servers that run GDinMC. Everything else works on any server.
