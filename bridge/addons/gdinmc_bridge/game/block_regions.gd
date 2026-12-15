extends RefCounted

## The cells around one moving body that Minecraft sends as blocks: its collision bounds grown by a
## margin and by the distance it covers before its region can follow it. Static, no state.
## No class_name: this is copied into players' projects and must not add global names there.

const BLOCK_MARGIN := 2.0
const BLOCK_LOOKAHEAD_SECONDS := 0.25


## Every whole cell the grown [param bounds] touch, for a body moving at [param speed] units a second.
static func region(bounds: AABB, speed: float) -> AABB:
	var grown := bounds.grow(BLOCK_MARGIN + speed * BLOCK_LOOKAHEAD_SECONDS)
	var low := grown.position.floor()
	return AABB(low, grown.end.ceil() - low)
