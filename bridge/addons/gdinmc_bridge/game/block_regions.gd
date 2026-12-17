extends RefCounted

## The cells Minecraft sends as blocks: round one moving body, its collision bounds grown by a margin and by the
## distance it covers before its region can follow it; along a ray's path, a box round each short piece of it.
## Static, no state.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const BLOCK_MARGIN := 2.0
const BLOCK_LOOKAHEAD_SECONDS := 0.25
## The longest piece a path is cut into, so a long diagonal path asks for thin boxes along it, not one huge box.
const PIECE_BLOCKS := 8.0
## How far a path's boxes reach past its radius, so a ray that moved a little since the last poll meets its blocks.
const PATH_MARGIN := 1.0


## Every whole cell the grown [param bounds] touch, for a body moving at [param speed] units a second.
static func region(bounds: AABB, speed: float) -> AABB:
	return _whole_cells(bounds.grow(BLOCK_MARGIN + speed * BLOCK_LOOKAHEAD_SECONDS))


## How many pieces of at most PIECE_BLOCKS the path from [param from] to [param to] is cut into, 1 at no length.
static func pieces(from: Vector3, to: Vector3) -> int:
	return maxi(1, ceili(from.distance_to(to) / PIECE_BLOCKS))


## Every whole cell within [param radius] and PATH_MARGIN of piece [param piece] of the path from [param from] to
## [param to]. One piece at a time, so a caller writes the boxes out without an array.
static func along(from: Vector3, to: Vector3, radius: float, piece: int) -> AABB:
	var count := pieces(from, to)
	var start := from.lerp(to, float(piece) / count)
	var end := from.lerp(to, float(piece + 1) / count)
	return _whole_cells(AABB(start, Vector3.ZERO).expand(end).grow(radius + PATH_MARGIN))


static func _whole_cells(box: AABB) -> AABB:
	var low := box.position.floor()
	return AABB(low, box.end.ceil() - low)
