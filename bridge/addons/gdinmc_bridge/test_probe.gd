@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the editor a text
## field in its toolbar, keeps the editor drawing and prints its frames a second. F9 stops
## and starts that drawing and F10 adds an x to the text field, so the run can check the
## picture of a change on an idle editor. The probe keeps both keys.

var text_field := LineEdit.new()
var _seconds_since_print := 0.0
var _frames_at_print := 0
var _drawing := true


func _init() -> void:
	text_field.custom_minimum_size.x = 120
	text_field.placeholder_text = "GDinMC test"


func _input(event: InputEvent) -> void:
	var key := event as InputEventKey
	if key == null or not key.pressed or key.echo:
		return
	if key.keycode == KEY_F9:
		_drawing = not _drawing
		# The next line counts only the frames since then.
		_seconds_since_print = 0.0
		_frames_at_print = Engine.get_frames_drawn()
	elif key.keycode == KEY_F10:
		text_field.text += "x"
	else:
		return
	get_viewport().set_input_as_handled()


func _process(delta: float) -> void:
	if not _drawing:
		# The printed line would show in the Output panel, which redraws.
		return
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
