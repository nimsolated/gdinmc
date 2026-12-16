extends Node3D

## Names this node to the editor, so GDinMC's client run can edit it through the debugger as the Remote tree's
## inspector does.


func _ready() -> void:
	if EngineDebugger.is_active():
		EngineDebugger.send_message("gdinmc_probe:target", [get_instance_id(), position])
