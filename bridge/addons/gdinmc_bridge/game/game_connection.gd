extends RefCounted

## The Game Process's side of the game link: connects out to the mod, sends the HELLO and
## splits the incoming bytes into messages. Everything runs on the main thread.
## shortcut: put_data waits until the system takes the bytes, so a stalled Minecraft stalls
## the game; move writes to a thread only if a profile shows the main thread waiting there.

signal message_received(message: Dictionary)
signal connection_lost

const BridgeProtocol := preload("../bridge_protocol.gd")
const GameProtocol := preload("game_protocol.gd")
## The largest message from the mod is a BLOCK_CELLS where every kept cell leaves and as many come: twice
## MAX_BLOCK_CELLS cells of 16 bytes, about 1 MiB. A bigger length means the stream is broken.
const MAX_INCOMING_MESSAGE_BYTES := 1 << 21

var _peer := StreamPeerTCP.new()
## Sent once the socket connects. Empty after that.
var _hello := PackedByteArray()
var _incoming := PackedByteArray()
var _lost := false


func connect_to_mod(port: int, token: String) -> Error:
	var error := _peer.connect_to_host("127.0.0.1", port)
	if error == OK:
		_hello = GameProtocol.encode_hello(token)
	return error


## Sends what is due and turns what came in into messages. Call it every frame.
func poll() -> void:
	if _lost:
		return
	_peer.poll()
	match _peer.get_status():
		StreamPeerTCP.STATUS_CONNECTING:
			return
		StreamPeerTCP.STATUS_CONNECTED:
			pass
		_:
			_lose()
			return
	if not _hello.is_empty():
		_peer.set_no_delay(true)
		var hello := _hello
		_hello = PackedByteArray()
		send(hello)
	var available := _peer.get_available_bytes()
	if available > 0:
		var result := _peer.get_partial_data(available)
		if result[0] != OK:
			_lose()
			return
		_incoming.append_array(result[1])
	while not _lost:
		# The game link is framed as the Bridge's link is.
		var size := BridgeProtocol.complete_message_size(_incoming, MAX_INCOMING_MESSAGE_BYTES)
		if size == 0:
			break
		var message := GameProtocol.decode(_incoming.slice(0, size)) if size > 0 else {}
		if message.is_empty():
			_lose()
			return
		_incoming = _incoming.slice(size)
		message_received.emit(message)


func send(bytes: PackedByteArray) -> void:
	if not _lost and _peer.put_data(bytes) != OK:
		_lose()


func close() -> void:
	_lost = true
	_peer.disconnect_from_host()


func _lose() -> void:
	close()
	connection_lost.emit()
