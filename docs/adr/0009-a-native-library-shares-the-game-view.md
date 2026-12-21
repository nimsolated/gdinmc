# A native library shares the Game View on the GPU

Under ADR 0008 the game's picture is 30 to 40 ms old at 1920x1080. Most of that is moving it: Godot reads each picture back from the GPU, sends it over loopback TCP, and Minecraft uploads it to the GPU again. Both programs already draw on the same GPU, so the Bridge's game side writes each picture into GPU images that Minecraft's OpenGL reads where they are. GDScript cannot reach the renderer's GPU objects, so one optional native library in the Game Process does that and nothing else: it makes the images that another process can open (D3D12 on Windows, Vulkan on Linux), copies each picture into one, and says when the GPU has finished. Minecraft opens them through `GL_EXT_memory_object`, in Java with LWJGL and JNA. All other logic stays in the Bridge's GDScript, so this amends ADR 0003 without replacing it.

The library loads from `share.cfg`, not from a `.gdextension` file, so the editor never loads it or holds the file, and an exported game does not carry it. Minecraft offers to share once a game's view joins, and the game answers whether it can and, if not, why. A game that can makes a pool of image slots, and the slots pass between the two programs by messages on the view link. The pool's first picture also comes over the socket with a SHA-256 of its bytes. Minecraft reads the slot back once and answers whether the two match, so a driver that imports the images wrong falls back to the socket by itself. The pictures keep travelling over the socket whenever sharing cannot work: on Compatibility, on macOS, on Vulkan under Windows, when Minecraft and the game draw on different GPUs, and when anything fails.

## Considered options

- Share GPU semaphores through `GL_EXT_semaphore`. Rejected: Godot's devices enable no external semaphore extension, each signal needs exactly one wait while Minecraft skips pictures, and a game that dies mid-signal would hang Minecraft's GL. Fences each side waits on itself, with a time limit, do the same job.
- Share Vulkan images on Windows. Rejected: Godot's Vulkan device does not enable `VK_KHR_external_memory_win32`, and a Vulkan layer that adds it would be a second fragile piece.
- Go through `WGL_NV_DX_interop2` with a D3D11 texture. Rejected for now: it needs COM calls from Minecraft through JNA and a D3D11On12 hop in Godot. It would cover Intel's GL, which refuses D3D12 resources.
- Open the images by name. Rejected: few drivers use that path.
- Pass Linux file descriptors over a Unix socket. Rejected: Minecraft starts the game, so it may pull the descriptor with `pidfd_getfd`, which needs less code on both sides.
- Pose as an XR interface so Godot draws straight into the shared images. Rejected: XR state is global and would break a game that uses XR.
- Shared memory on the CPU. Rejected: it keeps the readback and the upload.
- Load the library into Minecraft as well. Rejected: LWJGL and JNA already reach everything Minecraft's side needs.

## Consequences

- The Bridge ships a native library for each system: CI builds the Linux and Windows ones. A local build needs CMake and a C++23 compiler, and without CMake the jar has no library and every game uses the socket.
- Sharing needs Minecraft and the game on the same GPU. On a laptop with two GPUs, both programs must run on the same one. On Linux it also needs the same driver, as Vulkan's opaque file descriptors allow.
- On Linux `pidfd_getfd` needs Linux 5.6 or newer, and Yama's `ptrace_scope` at 0 or 1 lets Minecraft pull from the game only because the game is its descendant. At 2 or 3 the pictures use the socket.
- Godot leaves a copied image in Vulkan's transfer layout, and OpenGL reads it without a layout hand-over. Mesa's software drivers do not care. A GPU driver that does fails the first picture's check, and its pictures use the socket.
- The socket path stays whole, so a game that cannot share looks the same as before, only slower.

## Amended

Milestone 9 (#174): Godot draws with Vulkan on Windows unless a project sets its driver, and Godot's Vulkan device cannot share there, so most Forward+ and Mobile projects did not share on Windows. Now, when Minecraft's GL imports D3D12 images, sharing is on and the client config `drawGamesWithD3D12` is on, the mod sets `GDINMC_SHARE_DRIVER=d3d12` in the editor's environment. The Bridge then starts each game that draws with a RenderingDevice with `--rendering-driver d3d12`, whatever the project's driver. A game may look different on D3D12, and a GPU may lack it, so the option turns this off. On a laptop with two GPUs the game may still pick the other GPU, and its pictures then come over the socket.

Milestone 9 (#178): a game's 2D over the screen shares on the GPU too, in a second pool. Every share message now starts with its pool, `POOL_WORLD` `[P]` or `POOL_CANVAS` `[P]`, and SHARE_POOL says how many images a slot holds. The world's pool keeps a colour and a depth image, the 2D's only a colour image. The game copies the box round its 2D into a slot and sends CANVAS_SHARED `[P]` in place of a CANVAS_FRAME, so each FRAME_CREDIT still gets one answer. The 2D's pool's first picture goes only into its slot, as the proof, and never shows. The view link's reader keeps only the newer of a 2D waiting in a slot and one that came over the socket. The 2D is shared only over the screen. On the Editor Monitor's panel it still comes over the socket. Protocol version 14.
