extends RefCounted

## Puts the editor window exactly where Minecraft's window is (ADR 0005), so the
## editor's pixels match Minecraft's 1:1 and its mouse capture lands inside Minecraft.
## The editor ignores --position and --resolution and restores its saved window,
## so the Bridge places it itself.


static func apply(window: Window, rect: Rect2i) -> void:
	window.mode = Window.MODE_WINDOWED
	window.borderless = true
	# Godot keeps the editor at least 1024x600 times its scale, more than Minecraft's window may be.
	window.min_size = Vector2i.ZERO
	window.size = rect.size
	window.position = rect.position
