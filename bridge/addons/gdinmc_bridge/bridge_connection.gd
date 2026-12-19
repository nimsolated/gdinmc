extends RefCounted

## The Bridge's side of the local connection: connects out to the mod, sends the
## handshake and splits the incoming bytes into messages.
##
## Two threads of its own do the socket's work, so the editor's main thread never
## waits on a send: handing a picture at 1920x1080 to the system takes 3 to 5 ms.
## The writer sends each message the moment it is queued. The reader looks for the
## mod's messages every millisecond. StreamPeerTCP is not safe to use from two
## threads at once, so each call into it holds _socket_lock.

signal message_received(message: Dictionary)
signal connection_lost

const BridgeProtocol := preload("bridge_protocol.gd")
## The mod only sends small messages, so a bigger length means the stream is broken.
const MAX_INCOMING_MESSAGE_BYTES := 1 << 16
## How long the reader sleeps when nothing came in.
const READ_EVERY_MSEC := 1

var _peer := StreamPeerTCP.new()
var _socket_lock := Mutex.new()
var _reader := Thread.new()
var _writer := Thread.new()
## Posted for every queued message, when the socket connects and when the threads must end.
var _wake := Semaphore.new()
## Guards the fields after it, which the threads share with the main thread.
var _lock := Mutex.new()
var _outgoing: Array[PackedByteArray] = []
var _received := PackedByteArray()
var _connected := false
var _ended := false
var _stopping := false
## The main thread's own.
var _incoming := PackedByteArray()
var _lost := false


## [param hello] is the first message, which carries the session token: the editor's HELLO, or a game's VIEW_HELLO.
func connect_to_mod(port: int, hello: PackedByteArray) -> Error:
	var error := _peer.connect_to_host("127.0.0.1", port)
	if error == OK:
		_outgoing.append(hello)
		_reader.start(_read_loop)
		_writer.start(_write_loop)
	return error


func is_lost() -> bool:
	return _lost


## Runs on the main thread: turns what the reader received into messages.
func poll() -> void:
	if _lost:
		return
	_lock.lock()
	_incoming.append_array(_received)
	_received.clear()
	var ended := _ended
	_lock.unlock()
	while not _lost:
		var size := BridgeProtocol.complete_message_size(_incoming, MAX_INCOMING_MESSAGE_BYTES)
		if size == 0:
			break
		var message := BridgeProtocol.decode(_incoming.slice(0, size)) if size > 0 else {}
		if message.is_empty():
			_lose()
			return
		_incoming = _incoming.slice(size)
		message_received.emit(message)
	if ended:
		_lose()


## Queues the bytes for the writer, which sends them in the order they were queued.
## The array is shared, not copied, so a picture costs the main thread nothing here.
func send(bytes: PackedByteArray) -> void:
	if _lost:
		return
	_lock.lock()
	_outgoing.append(bytes)
	_lock.unlock()
	_wake.post()


## Queues the parts of one message together, so a message another thread sends cannot land between them.
func send_all(parts: Array[PackedByteArray]) -> void:
	if _lost:
		return
	_lock.lock()
	_outgoing.append_array(parts)
	_lock.unlock()
	_wake.post()


## A deliberate close, so no [signal connection_lost]. Once the socket is up, what was queued still goes out first.
func close() -> void:
	_lost = true
	_end_threads()


func _lose() -> void:
	if _lost:
		return
	_lost = true
	_end_threads()
	push_warning("GDinMC Bridge: lost the connection to Minecraft")
	connection_lost.emit()


func _end_threads() -> void:
	if _reader.is_started():
		_lock.lock()
		_stopping = true
		_lock.unlock()
		_wake.post()
		_reader.wait_to_finish()
		_writer.wait_to_finish()
	_peer.disconnect_from_host()


func _read_loop() -> void:
	while not _stop_requested():
		_socket_lock.lock()
		_peer.poll()
		var status := _peer.get_status()
		var received := PackedByteArray()
		var ok := status in [StreamPeerTCP.STATUS_CONNECTING, StreamPeerTCP.STATUS_CONNECTED]
		var just_connected := false
		if status == StreamPeerTCP.STATUS_CONNECTED:
			just_connected = not _is_connected()
			if just_connected:
				_peer.set_no_delay(true)
			var available := _peer.get_available_bytes()
			if available > 0:
				var result: Array = _peer.get_partial_data(available)
				ok = result[0] == OK
				received = result[1]
		_socket_lock.unlock()
		if not ok:
			_end()
			return
		_lock.lock()
		_connected = _connected or just_connected
		_received.append_array(received)
		_lock.unlock()
		if just_connected:
			_wake.post()
		if received.is_empty():
			OS.delay_msec(READ_EVERY_MSEC)


func _write_loop() -> void:
	while true:
		_wake.wait()
		_lock.lock()
		var outgoing: Array[PackedByteArray] = []
		if _connected:
			outgoing = _outgoing
			_outgoing = []
		var stopping := _stopping
		var ended := _ended
		_lock.unlock()
		if ended:
			return
		for bytes in outgoing:
			_socket_lock.lock()
			var error := _peer.put_data(bytes)
			_socket_lock.unlock()
			if error != OK:
				_end()
				return
		if stopping:
			return


## The socket closed or failed: both threads stop, and the main thread hears of it on its next poll.
func _end() -> void:
	_lock.lock()
	_ended = true
	_lock.unlock()
	_wake.post()


func _stop_requested() -> bool:
	_lock.lock()
	var stopping := _stopping or _ended
	_lock.unlock()
	return stopping


func _is_connected() -> bool:
	_lock.lock()
	var connected := _connected
	_lock.unlock()
	return connected
