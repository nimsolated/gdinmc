extends Node3D

## An internal child of one tracked node. Node3D sends its children the parent's transform and tree
## changes as notifications, so the tracker learns of them with no polling and no change to the
## player's node. No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const SceneTracker := preload("scene_tracker.gd")

var tracker: SceneTracker
var id := -1


func _init() -> void:
	set_notify_transform(true)


func _notification(what: int) -> void:
	if tracker == null:
		return
	match what:
		NOTIFICATION_TRANSFORM_CHANGED:
			tracker.mark_moved(id)
		NOTIFICATION_EXIT_TREE:
			tracker.mark_gone(id)
			# A node that comes back is tracked again through node_added, with a new child.
			tracker = null
			queue_free()
