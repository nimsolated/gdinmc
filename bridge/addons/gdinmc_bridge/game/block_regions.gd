extends RefCounted

## The cells Minecraft sends as blocks: round one moving body, its collision bounds grown by a margin and by the
## distance it moves and falls before its region's blocks can come; along a ray's path, a box round each short piece of it.
## Static, no state.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const BLOCK_MARGIN := 2.0
## The shortest lead: how long a region's blocks are expected to take at the least.
const BLOCK_LOOKAHEAD_SECONDS := 0.25
## The longest piece a path is cut into, so a long diagonal path asks for thin boxes along it, not one huge box.
const PIECE_BLOCKS := 8.0
## How far a path's boxes reach past its radius, so a ray that moved a little since the last poll meets its blocks.
const PATH_MARGIN := 1.0


## Every whole cell the grown [param bounds] touch, for a body moving at [param velocity] and pulled by [param fall],
## its gravity, whose blocks come [param lead_seconds] after it asks. Over the shortest lead the bounds grow by the margin
## and the distance the body covers, on every side, since a body can turn; the rest of the lead sweeps that box along the
## body's path, so a long lead does not grow it on every side.
static func region(bounds: AABB, velocity: Vector3, lead_seconds: float, fall: Vector3) -> AABB:
	var grown := bounds.grow(BLOCK_MARGIN + velocity.length() * BLOCK_LOOKAHEAD_SECONDS)
	var past := maxf(0.0, lead_seconds - BLOCK_LOOKAHEAD_SECONDS)
	# Where the path ends, and where it would end without gravity: gravity against the velocity turns the path round
	# between them, and the margin holds what the body falls in the shortest lead.
	var moved := velocity * past
	var fell := fall * 0.5 * past * (lead_seconds + BLOCK_LOOKAHEAD_SECONDS)
	var region := grown.merge(AABB(grown.position + moved, grown.size)).merge(AABB(grown.position + moved + fell, grown.size))
	return _whole_cells(region)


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
