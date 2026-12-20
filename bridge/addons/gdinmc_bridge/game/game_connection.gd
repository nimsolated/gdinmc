extends RefCounted

## The Game Process's side of the game link: connects out to the mod, sends the HELLO and
## splits the incoming bytes into messages. Everything runs on the main thread, which never waits
## on a write: what the socket does not take at once waits in a queue that send() and poll() write.
## No writer thread: StreamPeerTCP is not safe to use from two threads, and a lock round it would make
## the main thread's reads wait behind a write stuck on a Minecraft that stopped reading.

signal message_received(message: Dictionary)
signal connection_lost

const BridgeProtocol := preload("../bridge_protocol.gd")
const GameProtocol := preload("game_protocol.gd")
## The largest message from the mod is a BLOCK_CELLS where every kept cell leaves and as many come: twice
## MAX_BLOCK_CELLS cells of 16 bytes, about 1 MiB. A bigger length means the stream is broken.
const MAX_INCOMING_MESSAGE_BYTES := 1 << 21
## Past this much waiting to go out, [method backlogged] tells the senders to hold back.
const BACKLOG_BYTES := 4 << 20
## Past this much waiting, Minecraft has stopped reading for good, so the link drops.
const MAX_QUEUED_BYTES := 256 << 20
## What waits is cut into pieces this big, so a partly written piece costs at most this much to copy.
const PIECE_BYTES := 1 << 16

var _peer := StreamPeerTCP.new()
## Sent once the socket connects. Empty after that.
var _hello := PackedByteArray()
var _incoming := PackedByteArray()
## Copies of what the socket has not taken yet, oldest first, and their size.
var _outgoing: Array[PackedByteArray] = []
var _queued_bytes := 0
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
	_write()
	if _lost:
		return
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


## Writes [param bytes] after what waits, and queues a copy of what the socket does not take now, so the
## caller may reuse its buffer. Never waits.
func send(bytes: PackedByteArray) -> void:
	if _lost:
		return
	_write()
	if _lost:
		return
	var sent := 0
	if _outgoing.is_empty():
		sent = _put(bytes)
		if sent < 0:
			return
	for at in range(sent, bytes.size(), PIECE_BYTES):
		_outgoing.push_back(bytes.slice(at, at + PIECE_BYTES))
	_queued_bytes += bytes.size() - sent
	if _queued_bytes > MAX_QUEUED_BYTES:
		push_warning("GDinMC: Minecraft read nothing while %d MiB waited for it" % (_queued_bytes >> 20))
		_lose()


## True while more than [constant BACKLOG_BYTES] wait to go out: Minecraft reads too slowly or not at all.
func backlogged() -> bool:
	return _queued_bytes > BACKLOG_BYTES


## Whether the link has ended, lost or closed.
func is_lost() -> bool:
	return _lost


func close() -> void:
	_lost = true
	_outgoing.clear()
	_queued_bytes = 0
	_peer.disconnect_from_host()


## Writes what waits, oldest first, until the socket takes no more.
func _write() -> void:
	while not _outgoing.is_empty():
		var piece := _outgoing[0]
		var sent := _put(piece)
		if sent < 0:
			return
		_queued_bytes -= sent
		if sent < piece.size():
			if sent > 0:
				_outgoing[0] = piece.slice(sent)
			return
		_outgoing.pop_front()


## Hands the socket what it takes of [param bytes] now, and returns how much that was, or -1 once the link is lost.
## put_partial_data is the one write that never waits. It makes a 2-entry Array per call, which GDScript frees at once by its
## reference count, with no collector pause. Gathering a frame's sends into one write would reallocate a buffer every frame and
## hold each message until the frame ends, so the Array stays.
func _put(bytes: PackedByteArray) -> int:
	var result := _peer.put_partial_data(bytes)
	if result[0] != OK:
		_lose()
		return -1
	return result[1]


func _lose() -> void:
	close()
	connection_lost.emit()
