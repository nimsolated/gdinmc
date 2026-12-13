extends RefCounted

## The Bridge's side of the local connection: connects out to the mod, sends the
## handshake and splits the incoming bytes into messages.

signal message_received(message: Dictionary)
signal connection_lost

const BridgeProtocol := preload("bridge_protocol.gd")
## The mod only sends small messages, so a bigger length means the stream is broken.
const MAX_INCOMING_MESSAGE_BYTES := 1 << 16

var _peer := StreamPeerTCP.new()
var _incoming := PackedByteArray()
var _token := ""
var _editor_window := 0
var _hello_sent := false
var _lost := false


func connect_to_mod(port: int, token: String, editor_window: int) -> Error:
	_token = token
	_editor_window = editor_window
	return _peer.connect_to_host("127.0.0.1", port)


func is_lost() -> bool:
	return _lost


func poll() -> void:
	if _lost:
		return
	_peer.poll()
	var status := _peer.get_status()
	if status == StreamPeerTCP.STATUS_CONNECTING:
		return
	if status != StreamPeerTCP.STATUS_CONNECTED:
		_lose()
		return
	if not _hello_sent:
		_hello_sent = true
		_peer.set_no_delay(true)
		send(BridgeProtocol.encode_hello(_token, _editor_window))
	var available := _peer.get_available_bytes()
	if available > 0:
		var received: Array = _peer.get_partial_data(available)
		if received[0] != OK:
			_lose()
			return
		_incoming.append_array(received[1])
	while not _lost:
		var size := BridgeProtocol.complete_message_size(_incoming, MAX_INCOMING_MESSAGE_BYTES)
		if size == 0:
			return
		var message := BridgeProtocol.decode(_incoming.slice(0, size)) if size > 0 else {}
		if message.is_empty():
			_lose()
			return
		_incoming = _incoming.slice(size)
		message_received.emit(message)


## Blocks until the bytes are handed to the system, which is quick on a local connection.
func send(bytes: PackedByteArray) -> void:
	if _lost:
		return
	if _peer.put_data(bytes) != OK:
		_lose()


## A deliberate close, so no [signal connection_lost].
func close() -> void:
	_lost = true
	_peer.disconnect_from_host()


func _lose() -> void:
	if _lost:
		return
	_lost = true
	_peer.disconnect_from_host()
	push_warning("GDinMC Bridge: lost the connection to Minecraft")
	connection_lost.emit()
