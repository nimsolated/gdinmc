extends RefCounted

## Sends the editor's picture only when the mod has asked for one with a credit, so
## the editor does no extra work while the Editor Monitor is out of view. An idle editor
## draws nothing new, so it sends nothing either. The mod may ask for half-size
## pictures, which the GPU shrinks before they are read. A game's 2D sends only the rect
## that [member region] gives, and says so when it did not change. While [member use_share] is
## on, the picture goes into a slot of [member share]'s pool on the GPU instead, except
## for a credit that asks for its bytes.

const BridgeConnection := preload("bridge_connection.gd")
const BridgeProtocol := preload("bridge_protocol.gd")
const PictureShare := preload("game/picture_share.gd")
## A read that never came back must not keep an idle editor drawing.
const MAX_FLUSHES := 8

## For a game's 2D: gives the rect of the viewport that may hold some, and makes each picture a CANVAS_FRAME of only that rect.
## Empty for the editor, which sends its whole picture as a FRAME.
var region := Callable()
## The pool the pictures go into while [member use_share] is on: the editor's, or a game's for its 2D. The capture hands it the
## copies it recorded once the frame that carries them is drawn, before it records more, as a game's view hands its own pool the
## world's.
var share: PictureShare
var use_share := false

var _viewport: Viewport
var _connection: BridgeConnection
## Forward+ and Mobile only. Compatibility has no RenderingDevice and reads with the blocking get_image().
var _device := RenderingServer.get_rendering_device()
## The viewport's texture changes with every resize, so its format is looked up again then.
var _device_texture := RID()
var _device_texture_size := Vector2i.ZERO
var _device_texture_is_rgba8 := false
var _credits := 0
## Credits among [member _credits] whose picture goes over the connection even while [member share] shares.
var _bytes_credits := 0
## The editor drew a picture the mod has not had yet. True at first, so the first credit gets one.
var _unsent_picture := true
var _stopped := false
## Asynchronous reads not back yet. A read comes back only after the editor draws more frames.
var _pending_reads := 0
## True while the Bridge draws a frame only to bring reads back.
var _flushing := false
## Frames drawn to bring reads back since a read last came back.
var _flushes := 0
var _logged_format := false
## 2 while the mod asks for half-size pictures, else 1.
var _divisor := 1
## Draws the editor's picture at half size. Made the first time the mod asks for half size.
var _small_picture: SubViewport
## Godot draws a viewport's children first, so the small picture shows the editor's frame before the last.
var _behind := false
var _catching_up := false
## The editor drew a frame since the last flush_reads().
var _drew := false
## The window size, rect and pixels of the last CANVAS_FRAME that had some, to tell an unchanged 2D. The mod keeps that
## frame's window size for an unchanged one, so a resize sends the pixels again.
var _last_window_size := Vector2i.ZERO
var _last_rect := Rect2i()
var _last_pixels := PackedByteArray()
var _device_texture_format := 0
## RenderingDevice only: the texture the GPU copies the region into, as a read takes only a whole texture.
var _region_texture := RID()
var _region_texture_size := Vector2i.ZERO
var _region_texture_format := 0


func _init(viewport: Viewport, connection: BridgeConnection) -> void:
	_viewport = viewport
	_connection = connection


func start() -> void:
	RenderingServer.frame_post_draw.connect(_on_frame_post_draw)


func stop() -> void:
	_stopped = true
	if RenderingServer.frame_post_draw.is_connected(_on_frame_post_draw):
		RenderingServer.frame_post_draw.disconnect(_on_frame_post_draw)
	if is_instance_valid(_small_picture):
		_small_picture.queue_free()
	_small_picture = null
	if _region_texture.is_valid():
		_device.free_rid(_region_texture)
	_region_texture = RID()


## 2 for half-size pictures, anything else for full size.
func set_divisor(divisor: int) -> void:
	_divisor = 2 if divisor == 2 else 1
	if _divisor == 2 and not _small_picture:
		_small_picture = SubViewport.new()
		_small_picture.disable_3d = true
		_small_picture.gui_disable_input = true
		_small_picture.size = _half_size()
		var editor_picture := TextureRect.new()
		editor_picture.texture = _viewport.get_texture()
		editor_picture.expand_mode = TextureRect.EXPAND_IGNORE_SIZE
		editor_picture.stretch_mode = TextureRect.STRETCH_SCALE
		# Halved with linear filtering, each pixel is the average of the 2x2 editor pixels it covers.
		editor_picture.texture_filter = CanvasItem.TEXTURE_FILTER_LINEAR
		editor_picture.set_anchors_preset(Control.PRESET_FULL_RECT)
		_small_picture.add_child(editor_picture)
		_viewport.add_child(_small_picture)
	if _small_picture:
		_small_picture.render_target_update_mode = SubViewport.UPDATE_ALWAYS if _divisor == 2 else SubViewport.UPDATE_DISABLED
	# The picture at the new size is not drawn yet.
	_behind = true


## A slot of [member share]'s pool came back, so a picture that waited for one goes now.
func slot_returned() -> void:
	if _unsent_picture and _credits > 0:
		_capture()


## A credit [param for_bytes] asks for a picture over the connection.
func add_credit(for_bytes := false) -> void:
	_credits += 1
	if for_bytes:
		_bytes_credits += 1
	# The last picture stays in the viewport's texture, so it can go out now without a redraw.
	if _unsent_picture:
		_capture()


## Runs every main loop iteration. An editor that stopped drawing would hold back its last
## pictures, which the player would see only after the next change. So once the editor has
## stopped drawing, the Bridge draws the same picture again: once to bring the small picture
## up to date, and while reads are out or copies wait for a frame to carry them to the GPU.
func flush_reads() -> void:
	# Checked a main loop iteration late: an editor that is drawing brings its reads back itself, and
	# has_changed() misses the redraws that Godot queues for later in this iteration.
	var idle := not _drew and not RenderingServer.has_changed()
	_drew = false
	if _stopped or not idle:
		return
	if _behind:
		_behind = false
		_catching_up = true
		RenderingServer.force_draw(false)
		_catching_up = false
	elif (_pending_reads > 0 or share and share.has_unsubmitted()) and _flushes < MAX_FLUSHES:
		_flushes += 1
		_flushing = true
		RenderingServer.force_draw(false)
		_flushing = false


func _on_frame_post_draw() -> void:
	if share:
		share.submit_copies()
	if _flushing:
		return
	if not _catching_up:
		_drew = true
		_behind = _divisor == 2
	if _divisor == 2:
		# Follows the editor's size a frame late, as its content does.
		_small_picture.size = _half_size()
	if _credits > 0:
		_capture()
	else:
		_unsent_picture = true


func _capture() -> void:
	var for_bytes := _bytes_credits > 0
	if share and use_share and not for_bytes and share.is_full():
		# The picture waits in the viewport's texture until Minecraft gives a slot back.
		_unsent_picture = true
		return
	_credits -= 1
	_bytes_credits = maxi(_bytes_credits - 1, 0)
	_unsent_picture = false
	var source: Viewport = _small_picture if _divisor == 2 else _viewport
	if _device and _device_texture_ready(source):
		# The blocking read waits for the GPU to finish, about 39 ms at 1080p on Forward+. This one
		# arrives a few frames later and costs the editor's frame nothing.
		var size := _device_texture_size
		var rect := _rect_in(size)
		if share and use_share and not for_bytes and _put_in_pool(source, size, rect):
			return
		var texture := _device_texture if rect.size == size else _copy_region(rect)
		_pending_reads += 1
		_device.texture_get_data_async(texture, 0, func(pixels: PackedByteArray) -> void:
			_pending_reads -= 1
			_flushes = 0
			_send(size, rect, pixels))
		return
	var image := source.get_texture().get_image()
	if image == null:
		return
	if not _logged_format:
		_logged_format = true
		print_verbose("GDinMC Bridge: the viewport's picture is %s in format %d" % [image.get_size(), image.get_format()])
	var window_size := image.get_size()
	var rect := _rect_in(window_size)
	if rect.size != window_size:
		image = image.get_region(rect)
	if image.get_format() != Image.FORMAT_RGBA8:
		image.convert(Image.FORMAT_RGBA8)
	_send(window_size, rect, image.get_data())


## Copies [param rect] of [param source]'s picture of [param size] into a slot of [member share]'s pool, and returns whether that
## answered the credit. The pool's first picture is read at once for its digest, which must be known before the frame that
## carries the copy is drawn. It goes only into the slot, and the mod reads it there for the proof and never shows it.
func _put_in_pool(source: Viewport, size: Vector2i, rect: Rect2i) -> bool:
	var route := share.copy([source.get_texture().get_rid()], rect.position, rect.size, {&"rect": rect, &"window_size": size})
	if route == PictureShare.Route.SOCKET:
		return false
	# A new copy may need a flush of its own, for an editor that stops drawing.
	_flushes = 0
	if route == PictureShare.Route.PROOF:
		share.prove([_device.texture_get_data(_device_texture if rect.size == size else _copy_region(rect), 0)])
	# The mod shows the slot, or nothing new, so the next picture on the socket goes whole.
	_last_window_size = Vector2i.ZERO
	return true


## The rect to send of a picture of [param size]: [member region]'s, inside the picture and one pixel at least, or all of it.
func _rect_in(size: Vector2i) -> Rect2i:
	var whole := Rect2i(Vector2i.ZERO, size)
	if not region.is_valid():
		return whole
	var rect := (region.call() as Rect2i).intersection(whole)
	return rect if rect.has_area() else Rect2i(0, 0, 1, 1)


## Copies [param rect] of the viewport's texture into the region texture, made again when the rect's size changes.
func _copy_region(rect: Rect2i) -> RID:
	if rect.size != _region_texture_size or _device_texture_format != _region_texture_format or not _region_texture.is_valid():
		if _region_texture.is_valid():
			# The device frees it once the frames that use it are done, reads included.
			_device.free_rid(_region_texture)
		var format := RDTextureFormat.new()
		format.format = _device_texture_format
		format.width = rect.size.x
		format.height = rect.size.y
		format.usage_bits = RenderingDevice.TEXTURE_USAGE_SAMPLING_BIT | RenderingDevice.TEXTURE_USAGE_CAN_COPY_TO_BIT \
				| RenderingDevice.TEXTURE_USAGE_CAN_COPY_FROM_BIT
		_region_texture = _device.texture_create(format, RDTextureView.new())
		_region_texture_size = rect.size
		_region_texture_format = _device_texture_format
	_device.texture_copy(_device_texture, _region_texture, Vector3(rect.position.x, rect.position.y, 0), Vector3.ZERO,
			Vector3(rect.size.x, rect.size.y, 1), 0, 0, 0, 0)
	return _region_texture


## Whether the viewport's texture can be read as it is: 8-bit RGBA, as the mod expects.
func _device_texture_ready(source: Viewport) -> bool:
	var texture := RenderingServer.texture_get_rd_texture(source.get_texture().get_rid())
	if texture != _device_texture:
		_device_texture = texture
		var format := _device.texture_get_format(texture)
		_device_texture_size = Vector2i(format.width, format.height)
		_device_texture_format = format.format
		_device_texture_is_rgba8 = format.format in [
			RenderingDevice.DATA_FORMAT_R8G8B8A8_UNORM, RenderingDevice.DATA_FORMAT_R8G8B8A8_SRGB]
		print_verbose("GDinMC Bridge: the viewport's texture is %s in format %d" % [_device_texture_size, format.format])
	return _device_texture_is_rgba8


func _half_size() -> Vector2i:
	return Vector2i(_viewport.get_texture().get_size()) / 2


func _send(window_size: Vector2i, rect: Rect2i, pixels: PackedByteArray) -> void:
	# A read that comes back after the connection ended has nowhere to go.
	if _stopped or pixels.size() != rect.size.x * rect.size.y * 4:
		return
	if not region.is_valid():
		_connection.send_all([BridgeProtocol.encode_frame_header(window_size), pixels])
	elif window_size == _last_window_size and rect == _last_rect and pixels == _last_pixels:
		_connection.send(BridgeProtocol.encode_canvas_frame_header(Rect2i(), window_size))
	else:
		_last_window_size = window_size
		_last_rect = rect
		_last_pixels = pixels
		_connection.send_all([BridgeProtocol.encode_canvas_frame_header(rect, window_size), pixels])
