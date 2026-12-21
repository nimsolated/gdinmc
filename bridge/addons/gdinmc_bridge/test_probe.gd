@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the editor a text
## field in its toolbar, keeps the editor drawing and prints its frames a second.

var text_field := LineEdit.new()
var _seconds_since_print := 0.0
var _frames_at_print := 0


func _init() -> void:
	text_field.custom_minimum_size.x = 120
	text_field.placeholder_text = "GDinMC test"


func _process(delta: float) -> void:
	# Keeps the editor drawing, so frames come whenever the mod asks for them.
	text_field.queue_redraw()
	_seconds_since_print += delta
	if _seconds_since_print >= 1.0:
		var frames := Engine.get_frames_drawn()
		# stderr, unlike stdout, reaches the log at once, and the time places a line against the count in Minecraft's log.
		printerr("GDinMC test: at %s the editor drew %.1f frames a second at %s" % [Time.get_time_string_from_system(),
				(frames - _frames_at_print) / _seconds_since_print, text_field.get_window().size])
		_frames_at_print = frames
		_seconds_since_print = 0.0
