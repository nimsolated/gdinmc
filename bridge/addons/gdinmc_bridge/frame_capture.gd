extends RefCounted

## Sends the editor's picture only when the mod has asked for one with a credit, so
## the editor does no extra work while the Editor Screen is closed. An idle editor
## draws nothing new, so it sends nothing either.

const BridgeConnection := preload("bridge_connection.gd")
const BridgeProtocol := preload("bridge_protocol.gd")
## A read that never came back must not keep an idle editor drawing.
const MAX_FLUSHES := 8

var _viewport: Viewport
var _connection: BridgeConnection
## Forward+ and Mobile only. Compatibility has no RenderingDevice and reads with the blocking get_image().
var _device := RenderingServer.get_rendering_device()
## The viewport's texture changes with every resize, so its format is looked up again then.
var _device_texture := RID()
var _device_texture_size := Vector2i.ZERO
var _device_texture_is_rgba8 := false
var _credits := 0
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


func _init(viewport: Viewport, connection: BridgeConnection) -> void:
	_viewport = viewport
	_connection = connection


func start() -> void:
	RenderingServer.frame_post_draw.connect(_on_frame_post_draw)


func stop() -> void:
	_stopped = true
	if RenderingServer.frame_post_draw.is_connected(_on_frame_post_draw):
		RenderingServer.frame_post_draw.disconnect(_on_frame_post_draw)


func add_credit() -> void:
	_credits += 1
	# The last picture stays in the viewport's texture, so it can go out now without a redraw.
	if _unsent_picture:
		_capture()


## Runs every main loop iteration. An editor that stopped drawing would hold back its last
## pictures, which the player would see only after the next change. So while reads are out and
## the editor has nothing new to draw, the Bridge draws the same picture again.
func flush_reads() -> void:
	if _pending_reads > 0 and _flushes < MAX_FLUSHES and not _stopped and not RenderingServer.has_changed():
		_flushes += 1
		_flushing = true
		RenderingServer.force_draw(false)
		_flushing = false


func pending_reads() -> int:
	return _pending_reads


func _on_frame_post_draw() -> void:
	if _flushing:
		return
	if _credits > 0:
		_capture()
	else:
		_unsent_picture = true


func _capture() -> void:
	_credits -= 1
	_unsent_picture = false
	if _device and _device_texture_ready():
		# The blocking read waits for the GPU to finish, about 39 ms at 1080p on Forward+. This one
		# arrives a few frames later and costs the editor's frame nothing.
		var size := _device_texture_size
		_pending_reads += 1
		_device.texture_get_data_async(_device_texture, 0, func(pixels: PackedByteArray) -> void:
			_pending_reads -= 1
			_flushes = 0
			_send(size, pixels))
		return
	var image := _viewport.get_texture().get_image()
	if image == null:
		return
	if not _logged_format:
		_logged_format = true
		print_verbose("GDinMC Bridge: the viewport's picture is %s in format %d" % [image.get_size(), image.get_format()])
	if image.get_format() != Image.FORMAT_RGBA8:
		image.convert(Image.FORMAT_RGBA8)
	_send(image.get_size(), image.get_data())


## Whether the viewport's texture can be read as it is: 8-bit RGBA, as the mod expects.
func _device_texture_ready() -> bool:
	var texture := RenderingServer.texture_get_rd_texture(_viewport.get_texture().get_rid())
	if texture != _device_texture:
		_device_texture = texture
		var format := _device.texture_get_format(texture)
		_device_texture_size = Vector2i(format.width, format.height)
		_device_texture_is_rgba8 = format.format in [
			RenderingDevice.DATA_FORMAT_R8G8B8A8_UNORM, RenderingDevice.DATA_FORMAT_R8G8B8A8_SRGB]
		print_verbose("GDinMC Bridge: the viewport's texture is %s in format %d" % [_device_texture_size, format.format])
	return _device_texture_is_rgba8


func _send(size: Vector2i, pixels: PackedByteArray) -> void:
	# A read that comes back after the connection ended has nowhere to go.
	if _stopped or pixels.size() != size.x * size.y * 4:
		return
	_connection.send(BridgeProtocol.encode_frame_header(size))
	_connection.send(pixels)
