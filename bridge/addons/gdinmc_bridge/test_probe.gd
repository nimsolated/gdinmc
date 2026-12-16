@tool
extends Node

## Only in GDinMC's client test run, which sets GDINMC_TEST=1. Gives the editor a text
## field in its toolbar and keeps the editor drawing. F13 edits the game's nodes that the
## sample's remote_target.gd names, through the debugger as the Remote tree's inspector does.

var text_field := LineEdit.new()
var remote_edits := RemoteEdits.new()


func _init() -> void:
	text_field.custom_minimum_size.x = 120
	text_field.placeholder_text = "GDinMC test"


func _process(_delta: float) -> void:
	# Keeps the editor drawing, so frames come whenever the mod asks for them.
	text_field.queue_redraw()


func _input(event: InputEvent) -> void:
	var key := event as InputEventKey
	if key != null and key.pressed and not key.echo and key.keycode == KEY_F13:
		remote_edits.edit()


class RemoteEdits extends EditorDebuggerPlugin:
	## Each named node's id and position at its start, as the game sent them.
	var _targets: Array[Array] = []
	var _session_id := -1
	var _edits := 0

	func _setup_session(session_id: int) -> void:
		# A restart keeps the session, and the ids of the game before are gone.
		get_session(session_id).stopped.connect(_forget)

	func _forget() -> void:
		_targets.clear()
		_edits = 0

	func _has_capture(capture: String) -> bool:
		return capture == "gdinmc_probe"

	func _capture(message: String, data: Array, session_id: int) -> bool:
		if message != "gdinmc_probe:target":
			return false
		_session_id = session_id
		_targets.append(data)
		return true

	## Lifts each named node one unit more at each call, by the message the inspector sends
	## when one field of a property changes.
	func edit() -> void:
		var session := get_session(_session_id) if _session_id >= 0 else null
		if session == null or not session.is_active() or _targets.is_empty():
			push_error("GDinMC test: no game named a node to edit")
			return
		_edits += 1
		for target in _targets:
			session.send_message("scene:set_object_property_field",
					[target[0], "position", (target[1] as Vector3) + Vector3(0, _edits, 0), "y"])
