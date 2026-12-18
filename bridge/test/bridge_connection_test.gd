extends GdUnitTestSuite
## The connection's own thread does the socket's work, so the editor never waits on the mod.

const BridgeConnection := preload("res://addons/gdinmc_bridge/bridge_connection.gd")
const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const TOKEN := "abc123"
const EDITOR_WINDOW := 7
const WAIT_MSEC := 5000

var _server: TCPServer
var _connection: BridgeConnection
## Stands in for the mod.
var _mod: StreamPeerTCP


func before_test() -> void:
	_server = TCPServer.new()
	assert_int(_server.listen(0, "127.0.0.1")).is_equal(OK)
	_connection = BridgeConnection.new()
	var hello := BridgeProtocol.encode_hello(TOKEN, EDITOR_WINDOW)
	assert_int(_connection.connect_to_mod(_server.get_local_port(), hello)).is_equal(OK)
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while not _server.is_connection_available() and Time.get_ticks_msec() < deadline:
		OS.delay_msec(1)
	_mod = _server.take_connection()
	assert_object(_mod).is_not_null()


func after_test() -> void:
	_connection.close()
	if _mod:
		_mod.disconnect_from_host()
	_server.stop()


func test_a_picture_goes_out_while_the_mod_is_not_reading() -> void:
	var picture := PackedByteArray()
	picture.resize(1920 * 1080 * 4)
	picture.fill(7)
	var started := Time.get_ticks_msec()
	_connection.send(picture)
	_connection.send(BridgeProtocol.encode_mouse_mode(true))
	# Far more than the system's socket buffers hold, so a send on this thread would wait for the mod.
	assert_int(Time.get_ticks_msec() - started).is_less(50)
	var expected := BridgeProtocol.encode_hello(TOKEN, EDITOR_WINDOW) + picture + BridgeProtocol.encode_mouse_mode(true)
	assert_bool(_read(expected.size()) == expected).is_true()


func test_messages_from_the_mod_arrive_on_poll() -> void:
	var messages: Array[Dictionary] = []
	_connection.message_received.connect(func(message: Dictionary) -> void: messages.append(message))
	_mod.put_data(BridgeProtocol.encode_frame_credit())
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while messages.is_empty() and Time.get_ticks_msec() < deadline:
		_connection.poll()
		OS.delay_msec(1)
	assert_int(messages.size()).is_equal(1)
	assert_int(messages[0][&"type"]).is_equal(BridgeProtocol.MessageType.FRAME_CREDIT)


func test_the_mod_closing_loses_the_connection() -> void:
	var lost := [false]
	_connection.connection_lost.connect(func() -> void: lost[0] = true)
	_mod.disconnect_from_host()
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while not lost[0] and Time.get_ticks_msec() < deadline:
		_connection.poll()
		OS.delay_msec(1)
	assert_bool(lost[0]).is_true()
	assert_bool(_connection.is_lost()).is_true()


func test_a_close_sends_what_was_queued_first() -> void:
	var hello := BridgeProtocol.encode_hello(TOKEN, EDITOR_WINDOW)
	assert_bool(_read(hello.size()) == hello).is_true()
	_connection.send(BridgeProtocol.encode_mouse_mode(true))
	_connection.close()
	var mouse_mode := BridgeProtocol.encode_mouse_mode(true)
	assert_bool(_read(mouse_mode.size()) == mouse_mode).is_true()


## What the mod received, once it has the given number of bytes or the wait ran out.
func _read(byte_count: int) -> PackedByteArray:
	var received := PackedByteArray()
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while received.size() < byte_count and Time.get_ticks_msec() < deadline:
		_mod.poll()
		# Godot closes its side only once a closed stream has nothing left to read.
		if _mod.get_status() != StreamPeerTCP.STATUS_CONNECTED:
			break
		var available := _mod.get_available_bytes()
		if available > 0:
			received.append_array(_mod.get_partial_data(available)[1])
		else:
			OS.delay_msec(1)
	return received
