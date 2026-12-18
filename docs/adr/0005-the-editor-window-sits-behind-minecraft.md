# The editor window sits exactly behind Minecraft's window

When Godot's 3D editor captures the mouse, it calls `Input.set_mouse_mode(MOUSE_MODE_CAPTURED)`. Right-mouse freelook, dragging the axis gizmo and the on-screen navigation controls all do this. On Windows the call hides the real cursor, confines it to Godot's window and moves it to that window's centre at once, even when Godot does not have focus. Leaving freelook moves the real cursor again. Godot's mouse mode override is C++ only, so an addon cannot use it.

So the Editor Process window sits at the same position and size as Minecraft's window, behind it. Every cursor move Godot makes then lands inside Minecraft's window at the matching spot, because the Editor Screen shows the editor at one Godot pixel per screen pixel. The Bridge reports the capture, and Minecraft locks its own cursor and sends mouse movement to Godot.

## Considered options

- Keep the editor window off-screen. Rejected: a capture would pull the real cursor off-screen, and Minecraft would lose it.
- A C++ GDExtension that blocks Godot's Windows cursor calls. Rejected: it is a Windows-only hack inside Godot's process, and it reverses ADR 0003.
- Undo the capture every frame. Rejected: the cursor still jumps, and freelook stops working, because the editor only routes freelook input while the mouse is captured.
- Do without freelook and gizmo dragging. Rejected: 3D navigation loses too much.

## Consequences

- The editor window follows Minecraft's window when it moves or changes size.
- Minecraft takes focus back after it starts the Editor Process.
- On Linux, Godot runs on X11, through XWayland on a Wayland desktop, because Wayland lets no program place its window behind
  another's. Minecraft must run on X11 or XWayland as well. A window manager keeps each window in a frame of its own, so GDinMC asks
  it through EWMH, as pagers do. Without a window manager nothing is kept.
- On macOS only the active app's windows come in front, so Minecraft taking focus back is enough.
- The editor shows on the desktop while Minecraft is minimized or in the background.
- Not yet verified: whether Windows slows Godot's drawing while its window is fully covered.

## Amended on 2026-12-18, when the Editor Screen was removed

- The editor shows only on the Editor Monitor's panel, never at one Godot pixel per screen pixel. The window still sits behind Minecraft's at the same size, so a capture's cursor moves still land inside Minecraft's window.
- When a capture ends, Focus moves Minecraft's pointer to the place on the panel that shows the editor pixel under the real cursor.
