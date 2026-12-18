@tool
extends EditorDebuggerPlugin

## Godot's debugger sessions with the games the editor runs. A session stops on Stop, a crash or the
## game quitting, which tells the Bridge a game ended. It also pauses and resumes the running game.

signal session_stopped


func _setup_session(session_id: int) -> void:
	get_session(session_id).stopped.connect(session_stopped.emit)


## The messages Godot's own Game view sends. They stop the game's processing and physics, and mute
## it, and leave SceneTree.paused and Engine.time_scale to the game.
func suspend(suspended: bool) -> void:
	for session: EditorDebuggerSession in get_sessions():
		if session.is_active():
			session.send_message("scene:suspend_changed", [suspended])
			session.send_message("scene:debug_mute_audio", [suspended])
