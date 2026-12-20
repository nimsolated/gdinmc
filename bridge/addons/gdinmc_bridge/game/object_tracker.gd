extends Node3D

## An internal child of one node the tracker could send. Node3D sends its children the parent's transform, tree and
## world changes as notifications, so the tracker learns of them with no polling and no change to the player's node. A
## viewport that takes or drops a world of its own sends its nodes EXIT_WORLD then ENTER_WORLD.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const SceneTracker := preload("scene_tracker.gd")

var tracker: SceneTracker
## The watched node's body id, or -1 while it has none, as in a World3D other than the root's.
var id := -1


func _init() -> void:
	set_notify_transform(true)


func _notification(what: int) -> void:
	if tracker == null:
		return
	match what:
		NOTIFICATION_TRANSFORM_CHANGED:
			if id >= 0:
				tracker.mark_moved(id)
		NOTIFICATION_EXIT_WORLD:
			_drop_body()
		NOTIFICATION_ENTER_WORLD:
			# Its own arrival comes before it is ready; after that, the node's viewport changed its world.
			if is_node_ready():
				tracker.check_again(get_parent())
		NOTIFICATION_EXIT_TREE:
			# A node leaving the tree sends EXIT_TREE and EXIT_WORLD, in an order this does not rely on.
			_drop_body()
			# A node that comes back is tracked again through node_added, with a new child.
			tracker.unwatch(get_parent())
			tracker = null
			queue_free()


func _drop_body() -> void:
	if id >= 0:
		tracker.mark_gone(id)
		id = -1
