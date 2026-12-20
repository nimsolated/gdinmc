extends CompositorEffect

## [P] A game's own effect that changes nothing, at the point after the transparent surfaces where the Bridge's depth pass runs, so
## the client run draws a game whose camera has a Compositor of its own.


func _init() -> void:
	effect_callback_type = EFFECT_CALLBACK_TYPE_POST_TRANSPARENT


func _render_callback(_callback_type: int, _render_data: RenderData) -> void:
	pass
