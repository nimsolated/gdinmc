extends RefCounted

## Sends the editor's picture only when the mod has asked for one with a credit, so
## the editor does no extra work while the Editor Screen is closed. An idle editor
## draws nothing new, so it sends nothing either.

const BridgeConnection := preload("bridge_connection.gd")
const BridgeProtocol := preload("bridge_protocol.gd")

var _viewport: Viewport
var _connection: BridgeConnection
var _credits := 0
## The editor drew a picture the mod has not had yet. True at first, so the first credit gets one.
var _unsent_picture := true
var _logged_format := false


func _init(viewport: Viewport, connection: BridgeConnection) -> void:
	_viewport = viewport
	_connection = connection


func start() -> void:
	RenderingServer.frame_post_draw.connect(_on_frame_post_draw)


func stop() -> void:
	if RenderingServer.frame_post_draw.is_connected(_on_frame_post_draw):
		RenderingServer.frame_post_draw.disconnect(_on_frame_post_draw)


func add_credit() -> void:
	_credits += 1
	# The last picture stays in the viewport's texture, so it can go out now without a redraw.
	if _unsent_picture:
		_send()


func _on_frame_post_draw() -> void:
	if _credits > 0:
		_send()
	else:
		_unsent_picture = true


func _send() -> void:
	var image := _viewport.get_texture().get_image()
	if image == null:
		return
	if not _logged_format:
		_logged_format = true
		print_verbose("GDinMC Bridge: the viewport's picture is %s in format %d" % [image.get_size(), image.get_format()])
	if image.get_format() != Image.FORMAT_RGBA8:
		image.convert(Image.FORMAT_RGBA8)
	_credits -= 1
	_unsent_picture = false
	_connection.send(BridgeProtocol.encode_frame_header(image.get_size()))
	_connection.send(image.get_data())
