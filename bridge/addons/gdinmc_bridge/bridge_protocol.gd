extends RefCounted

## GDinMC's wire format, shared with the mod's Messages.java. Every message is
## [u32 length][u8 type][payload], little-endian, where the length counts the type
## byte and the payload. Strings are a u16 byte count followed by UTF-8. A modifiers
## byte uses GLFW's bits: Shift 1, Ctrl 2, Alt 4, Meta 8. Positions are window pixels.
## No class_name: only the Minecraft classes add global names to players' projects (ADR 0007).

const PROTOCOL_VERSION := 16
const LENGTH_BYTES := 4
const HEADER_BYTES := 5
const FRAME_HEADER_BYTES := HEADER_BYTES + 8
## A VIEW_FRAME's header: its view id, width and height.
const VIEW_FRAME_HEADER_BYTES := HEADER_BYTES + 12
## A CANVAS_FRAME's header: the rect's x, y, width and height, then the window's width and height.
const CANVAS_FRAME_HEADER_BYTES := HEADER_BYTES + 24
const VIEW_BYTES := HEADER_BYTES + 84

enum MessageType {
	HELLO = 1,
	FRAME = 2,
	# 3 and 106 were the client test run's TEST_STATE and TEST_COMMAND. Never reuse them.
	## Whether Godot captures the mouse, sent when it changes: by the editor, and by a game on its view link.
	MOUSE_MODE = 4,
	## The pointer's shape, a [enum DisplayServer.CursorShape], sent when it changes: by the editor, and by a game on its view link.
	CURSOR_SHAPE = 5,
	## On a view link: the game's picture of its world for a VIEW, its colour then its depth.
	VIEW_FRAME = 6,
	## On a view link: what the game's world draws, so Minecraft asks only for the part of its screen that shows it.
	VIEW_BOUNDS = 7,
	## On a view link: where Minecraft shows the game's 2D, a [enum CanvasPlace], so it asks for pictures of it only while some is seen.
	CANVAS_PLACE = 8,
	## [P] On a view link or the editor's link: the game's or the editor's answer to a SHARE_OFFER, whether it shares the pictures
	## of the offer's pool on the GPU and, if not, why.
	SHARE_STATE = 9,
	## [P] On a view link or the editor's link: the pool of shared images, an image for each of the pool's formats in each slot, sized for the
	## largest picture the SHARE_OFFER asked for, and their handles, which Minecraft pulls from the sender's process and imports.
	## It carries its offer's generation, as do the messages about it, so each side drops one about a pool a newer offer
	## replaced. Every share message names its pool, a [enum PoolId].
	SHARE_POOL = 10,
	## [P] On a view link: a picture for a VIEW that the game copied into a slot of its pool, which Minecraft shows from there
	## until it returns the slot. A pool's first carries the SHA-256 of its colour and depth rows, which Minecraft checks against
	## what its GL reads.
	VIEW_SHARED = 11,
	## [P] On a view link: the game's 2D for a FRAME_CREDIT, only the rect of its window that may hold some. A zero size says the
	## 2D is as in the last one.
	CANVAS_FRAME = 12,
	## [P] On a view link: the game's 2D for a FRAME_CREDIT, copied into a slot of the 2D's pool in its top left, and where it
	## sits in the window. A pool's first carries the SHA-256 of its rows, which Minecraft checks before it shows the slot.
	CANVAS_SHARED = 13,
	## [P] On the editor's link: the editor's picture for a FRAME_CREDIT, copied into a slot of the editor's pool in its top
	## left. A pool's first carries the SHA-256 of its rows, which Minecraft checks before it shows the slot.
	FRAME_SHARED = 14,
	FRAME_CREDIT = 101,
	WINDOW_RECT = 102,
	KEY = 103,
	MOUSE_BUTTON = 104,
	MOUSE_MOTION = 105,
	MOUSE_RELATIVE = 107,
	QUIT_REQUEST = 108,
	## The divisor of each side of the frames that follow: 1 for full size, 2 for half.
	PICTURE_SCALE = 109,
	## Minecraft ends the game the editor is running, as Godot's Stop button does.
	STOP_GAME = 110,
	## Minecraft paused or resumed: the running game pauses with the world.
	GAME_SUSPEND = 111,
	## On a view link: where the game's world camera stands for its next picture, and how it sees.
	VIEW = 112,
	## [P] On a view link or the editor's link: the image handles Minecraft's GL imports, as [enum ShareKind] bits, and the id
	## of the GPU it draws on.
	## Minecraft offers again, with the next generation, when its window's size changes.
	SHARE_OFFER = 113,
	## [P] On a view link or the editor's link: whether Minecraft imported the pool and read its first picture right, and if
	## not, why.
	SHARE_RESULT = 114,
	## [P] On a view link or the editor's link: Minecraft no longer reads a slot of the pool, so the game or the editor may copy
	## into it again.
	SLOT_RETURN = 115,
	## [P] On the editor's link: a FRAME_CREDIT whose picture comes as a FRAME even while the editor shares its pictures, as
	## Minecraft needs its bytes for the JPEGs that other players see.
	FRAME_BYTES_CREDIT = 116,
}

## The image handles a SHARE_OFFER says Minecraft's GL imports: a D3D12 resource's NT handle, whose adapter id is the GPU's
## 8-byte LUID, and a Vulkan image's opaque fd, whose adapter id is the device UUID, then the driver UUID.
enum ShareKind {
	D3D12 = 1,
	OPAQUE_FD = 2,
}
## [P] Which of a game's pools a share message is about: the world's pictures, with a colour and a depth image in each slot, or
## the 2D over Minecraft's screen, with a colour image.
enum PoolId {
	WORLD = 0,
	CANVAS = 1,
	EDITOR = 2,
}
## The longest adapter id a SHARE_OFFER carries.
const MAX_ADAPTER_ID_BYTES := 32
## The most slots a SHARE_POOL holds, as the mod reads them.
const MAX_POOL_SLOTS := 8
## The most images a slot holds.
const MAX_POOL_IMAGES := 2
## A SHA-256, which a pool's first VIEW_SHARED carries.
const SHARE_DIGEST_BYTES := 32

## What a VIEW_BOUNDS says the game's world draws: nothing, what is inside some boxes, or the whole screen, as a sky does.
enum ViewBoundsKind {
	NOTHING = 0,
	BOXES = 1,
	EVERYWHERE = 2,
}
## [P] The most boxes a VIEW_BOUNDS holds, as the mod reads them.
const MAX_VIEW_BOUNDS_BOXES := 64

## Where Minecraft shows the game's 2D, the CanvasItems of its root viewport: nowhere while none is visible, over Minecraft's
## screen as a HUD when the scene is 3D, or on the Editor Monitor's panel when the scene's root is 2D or Control, which in plain
## Godot fills the game's window.
enum CanvasPlace {
	NONE = 0,
	SCREEN = 1,
	PANEL = 2,
}


## [param editor_window] is the editor window's native handle, which the mod uses to keep
## the window behind Minecraft's.
static func encode_hello(token: String, editor_window: int) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u32(PROTOCOL_VERSION)
	_put_string(payload, token)
	payload.put_u64(editor_window)
	return _message(MessageType.HELLO, payload.data_array)


static func encode_mouse_mode(captured: bool) -> PackedByteArray:
	return _message(MessageType.MOUSE_MODE, PackedByteArray([1 if captured else 0]))


static func encode_cursor_shape(shape: DisplayServer.CursorShape) -> PackedByteArray:
	return _message(MessageType.CURSOR_SHAPE, PackedByteArray([shape]))


## Only the header: the pixels follow it on the wire, so they are never copied into a bigger array.
static func encode_frame_header(size: Vector2i) -> PackedByteArray:
	var header := StreamPeerBuffer.new()
	header.put_u32(1 + 8 + size.x * size.y * 4)
	header.put_u8(MessageType.FRAME)
	header.put_u32(size.x)
	header.put_u32(size.y)
	return header.data_array


## Only the header: the rect's pixels follow it on the wire. A [param rect] of zero size says the 2D did not change, and no pixels
## follow.
static func encode_canvas_frame_header(rect: Rect2i, window_size: Vector2i) -> PackedByteArray:
	var header := StreamPeerBuffer.new()
	header.put_u32(1 + 24 + rect.size.x * rect.size.y * 4)
	header.put_u8(MessageType.CANVAS_FRAME)
	for value in [rect.position.x, rect.position.y, rect.size.x, rect.size.y, window_size.x, window_size.y]:
		header.put_u32(value)
	return header.data_array


## Only the header: the colour and then the depth follow it on the wire, each 4 bytes a pixel.
static func encode_view_frame_header(view: int, size: Vector2i) -> PackedByteArray:
	var header := StreamPeerBuffer.new()
	header.put_u32(1 + 12 + size.x * size.y * 8)
	header.put_u8(MessageType.VIEW_FRAME)
	header.put_u32(view)
	header.put_u32(size.x)
	header.put_u32(size.y)
	return header.data_array


## [param boxes], at most [constant MAX_VIEW_BOUNDS_BOXES], are in the game's world space and only sent for
## [constant ViewBoundsKind.BOXES]. The other kinds send none.
static func encode_view_bounds(kind: int, boxes: Array[AABB]) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u8(kind)
	if kind != ViewBoundsKind.BOXES:
		payload.put_u16(0)
		return _message(MessageType.VIEW_BOUNDS, payload.data_array)
	payload.put_u16(boxes.size())
	for box in boxes:
		for corner: Vector3 in [box.position, box.end]:
			for axis in 3:
				payload.put_float(corner[axis])
	return _message(MessageType.VIEW_BOUNDS, payload.data_array)


static func encode_canvas_place(place: int) -> PackedByteArray:
	return _message(MessageType.CANVAS_PLACE, PackedByteArray([place]))


## [param reason] says why the game does not share the pictures of [param pool], a [enum PoolId], and is empty when it does.
static func encode_share_state(pool: int, shared: bool, reason: String) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u8(pool)
	payload.put_u8(1 if shared else 0)
	_put_string(payload, reason)
	return _message(MessageType.SHARE_STATE, payload.data_array)


## [param handles] holds each slot's images in turn, one in each format. [param memory_bytes] holds what an image in each format
## takes, as the formats' sizes may differ.
static func encode_share_pool(pool: int, generation: int, size: Vector2i, memory_bytes: PackedInt64Array,
		handles: PackedInt64Array) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u8(pool)
	payload.put_u8(generation)
	payload.put_u16(size.x)
	payload.put_u16(size.y)
	payload.put_u8(handles.size() / memory_bytes.size())
	payload.put_u8(memory_bytes.size())
	for bytes in memory_bytes:
		payload.put_u64(bytes)
	for handle in handles:
		payload.put_u64(handle)
	return _message(MessageType.SHARE_POOL, payload.data_array)


## [param digest] is empty but for a pool's first picture.
static func encode_view_shared(view: int, generation: int, slot: int, size: Vector2i, digest: PackedByteArray) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u32(view)
	payload.put_u8(generation)
	payload.put_u8(slot)
	payload.put_u16(size.x)
	payload.put_u16(size.y)
	payload.put_u8(digest.size())
	payload.put_data(digest)
	return _message(MessageType.VIEW_SHARED, payload.data_array)


## [param rect] is where the slot's top left sits in a window of [param window_size]. [param digest] is empty but for a pool's
## first picture.
static func encode_canvas_shared(generation: int, slot: int, rect: Rect2i, window_size: Vector2i,
		digest: PackedByteArray) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u8(generation)
	payload.put_u8(slot)
	for value in [rect.position.x, rect.position.y, rect.size.x, rect.size.y, window_size.x, window_size.y]:
		payload.put_u32(value)
	payload.put_u8(digest.size())
	payload.put_data(digest)
	return _message(MessageType.CANVAS_SHARED, payload.data_array)


## [param size] is the picture's, in the slot's top left. [param digest] is empty but for a pool's first picture.
static func encode_frame_shared(generation: int, slot: int, size: Vector2i, digest: PackedByteArray) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_u8(generation)
	payload.put_u8(slot)
	payload.put_u32(size.x)
	payload.put_u32(size.y)
	payload.put_u8(digest.size())
	payload.put_data(digest)
	return _message(MessageType.FRAME_SHARED, payload.data_array)


static func encode_frame_credit() -> PackedByteArray:
	return _message(MessageType.FRAME_CREDIT, PackedByteArray())


static func encode_window_rect(rect: Rect2i) -> PackedByteArray:
	var payload := StreamPeerBuffer.new()
	payload.put_32(rect.position.x)
	payload.put_32(rect.position.y)
	payload.put_u32(rect.size.x)
	payload.put_u32(rect.size.y)
	return _message(MessageType.WINDOW_RECT, payload.data_array)


## The byte count of the first complete message in [param buffer], length prefix included;
## 0 while it is still incomplete, -1 when its length is impossible or above [param max_bytes].
static func complete_message_size(buffer: PackedByteArray, max_bytes: int) -> int:
	if buffer.size() < LENGTH_BYTES:
		return 0
	var length := buffer.decode_u32(0)
	if length < 1 or length > max_bytes:
		return -1
	if buffer.size() < LENGTH_BYTES + length:
		return 0
	return LENGTH_BYTES + length


## A message as a Dictionary with a [code]&"type"[/code] key, or an empty Dictionary when it is malformed.
static func decode(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES or message.decode_u32(0) + LENGTH_BYTES != message.size():
		return {}
	var reader := StreamPeerBuffer.new()
	reader.data_array = message
	reader.seek(HEADER_BYTES)
	var type := message[LENGTH_BYTES]
	match type:
		MessageType.HELLO:
			var version := reader.get_u32()
			var token := _get_string(reader)
			return {&"type": type, &"version": version, &"token": token, &"editor_window": reader.get_u64()}
		MessageType.FRAME:
			var width := reader.get_u32()
			var height := reader.get_u32()
			if message.size() != FRAME_HEADER_BYTES + width * height * 4:
				return {}
			return {&"type": type, &"size": Vector2i(width, height), &"pixels": message.slice(FRAME_HEADER_BYTES)}
		MessageType.FRAME_CREDIT, MessageType.FRAME_BYTES_CREDIT, MessageType.QUIT_REQUEST, MessageType.STOP_GAME:
			if message.size() != HEADER_BYTES:
				return {}
			return {&"type": type}
		MessageType.WINDOW_RECT:
			if message.size() != HEADER_BYTES + 16:
				return {}
			var x := reader.get_32()
			var y := reader.get_32()
			var width := reader.get_u32()
			var height := reader.get_u32()
			return {&"type": type, &"rect": Rect2i(x, y, width, height)}
		MessageType.KEY:
			if message.size() != HEADER_BYTES + 15:
				return {}
			var keycode := reader.get_u32()
			var label := reader.get_u32()
			var unicode := reader.get_u32()
			var location := reader.get_u8()
			var flags := reader.get_u8()
			return {
				&"type": type, &"keycode": keycode, &"label": label, &"unicode": unicode, &"location": location,
				&"pressed": (flags & 1) != 0, &"echo": (flags & 2) != 0, &"modifiers": reader.get_u8(),
			}
		MessageType.MOUSE_BUTTON:
			if message.size() != HEADER_BYTES + 15:
				return {}
			var button := reader.get_u8()
			var flags := reader.get_u8()
			var modifiers := reader.get_u8()
			var x := reader.get_32()
			var y := reader.get_32()
			return {
				&"type": type, &"button": button, &"pressed": (flags & 1) != 0, &"double_click": (flags & 2) != 0,
				&"modifiers": modifiers, &"position": Vector2i(x, y), &"factor": reader.get_float(),
			}
		MessageType.MOUSE_MOTION:
			if message.size() != HEADER_BYTES + 9:
				return {}
			var modifiers := reader.get_u8()
			var x := reader.get_32()
			var y := reader.get_32()
			return {&"type": type, &"modifiers": modifiers, &"position": Vector2i(x, y)}
		MessageType.MOUSE_RELATIVE:
			if message.size() != HEADER_BYTES + 9:
				return {}
			var modifiers := reader.get_u8()
			var dx := reader.get_32()
			var dy := reader.get_32()
			return {&"type": type, &"modifiers": modifiers, &"relative": Vector2i(dx, dy)}
		MessageType.PICTURE_SCALE:
			if message.size() != HEADER_BYTES + 1:
				return {}
			return {&"type": type, &"divisor": reader.get_u8()}
		MessageType.GAME_SUSPEND:
			if message.size() != HEADER_BYTES + 1:
				return {}
			return {&"type": type, &"suspended": reader.get_u8() != 0}
		MessageType.SHARE_OFFER:
			if message.size() < HEADER_BYTES + 4:
				return {}
			var pool := reader.get_u8()
			var generation := reader.get_u8()
			var kinds := reader.get_u8()
			var id_bytes := reader.get_u8()
			if id_bytes > MAX_ADAPTER_ID_BYTES or message.size() != HEADER_BYTES + 4 + id_bytes + 4:
				return {}
			var adapter := message.slice(HEADER_BYTES + 4, HEADER_BYTES + 4 + id_bytes)
			reader.seek(HEADER_BYTES + 4 + id_bytes)
			var width := reader.get_u16()
			return {&"type": type, &"pool": pool, &"generation": generation, &"kinds": kinds, &"adapter": adapter,
					&"size": Vector2i(width, reader.get_u16())}
		MessageType.SHARE_RESULT:
			if message.size() < HEADER_BYTES + 5:
				return {}
			var pool := reader.get_u8()
			var generation := reader.get_u8()
			var ok := reader.get_u8() != 0
			if message.size() != HEADER_BYTES + 5 + message.decode_u16(HEADER_BYTES + 3):
				return {}
			return {&"type": type, &"pool": pool, &"generation": generation, &"ok": ok, &"reason": _get_string(reader)}
		MessageType.SLOT_RETURN:
			if message.size() != HEADER_BYTES + 3:
				return {}
			var pool := reader.get_u8()
			var generation := reader.get_u8()
			return {&"type": type, &"pool": pool, &"generation": generation, &"slot": reader.get_u8()}
		MessageType.VIEW:
			if message.size() != VIEW_BYTES:
				return {}
			var view := reader.get_u32()
			var width := reader.get_u32()
			var height := reader.get_u32()
			var origin := Vector3(reader.get_float(), reader.get_float(), reader.get_float())
			var x_axis := Vector3(reader.get_float(), reader.get_float(), reader.get_float())
			var y_axis := Vector3(reader.get_float(), reader.get_float(), reader.get_float())
			var z_axis := Vector3(reader.get_float(), reader.get_float(), reader.get_float())
			# The window is where the picture's edges lie at distance 1 along the view, x to the right and y up: its position
			# is the left and bottom edge, its end the right and top. A size of 0 asks for no picture.
			var left := reader.get_float()
			var right := reader.get_float()
			var bottom := reader.get_float()
			var top := reader.get_float()
			return {
				&"type": type, &"view": view, &"size": Vector2i(width, height),
				&"transform": Transform3D(Basis(x_axis, y_axis, z_axis), origin),
				&"window": Rect2(left, bottom, right - left, top - bottom), &"near": reader.get_float(),
				&"far": reader.get_float(),
			}
	return {}


static func _message(type: MessageType, payload: PackedByteArray) -> PackedByteArray:
	var message := StreamPeerBuffer.new()
	message.put_u32(1 + payload.size())
	message.put_u8(type)
	message.put_data(payload)
	return message.data_array


static func _put_string(buffer: StreamPeerBuffer, text: String) -> void:
	var bytes := text.to_utf8_buffer()
	buffer.put_u16(bytes.size())
	buffer.put_data(bytes)


static func _get_string(buffer: StreamPeerBuffer) -> String:
	var byte_count := buffer.get_u16()
	var result: Array = buffer.get_data(byte_count)
	var bytes: PackedByteArray = result[1]
	return bytes.get_string_from_utf8()
