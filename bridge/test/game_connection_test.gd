extends GdUnitTestSuite
## The game link never waits on a write: what Minecraft does not take waits in a queue, in order.

const GameConnection := preload("res://addons/gdinmc_bridge/game/game_connection.gd")
const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const TOKEN := "abc123"
const WAIT_MSEC := 5000

var _server: TCPServer
var _connection: GameConnection
## Stands in for Minecraft.
var _mod: StreamPeerTCP


func before_test() -> void:
	_server = TCPServer.new()
	assert_int(_server.listen(0, "127.0.0.1")).is_equal(OK)
	_connection = GameConnection.new()
	assert_int(_connection.connect_to_mod(_server.get_local_port(), TOKEN)).is_equal(OK)
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while not _server.is_connection_available() and Time.get_ticks_msec() < deadline:
		OS.delay_msec(1)
	_mod = _server.take_connection()
	assert_object(_mod).is_not_null()
	var hello := GameProtocol.encode_hello(TOKEN)
	assert_bool(_read(hello.size()) == hello).is_true()


func after_test() -> void:
	_connection.close()
	if _mod:
		_mod.disconnect_from_host()
	_server.stop()


func test_sends_to_a_minecraft_that_reads_nothing_return_at_once_and_arrive_in_order_once_it_reads() -> void:
	# Four times the backlog, where loopback's buffers take about 2 MiB.
	var message := PackedByteArray()
	message.resize(1 << 16)
	var expected := PackedByteArray()
	var started := Time.get_ticks_msec()
	for m in 256:
		# One buffer, rewritten for each message, as the senders reuse theirs.
		message.fill(m)
		_connection.send(message)
		expected.append_array(message)
	assert_int(Time.get_ticks_msec() - started).is_less(500)
	assert_bool(_connection.backlogged()).is_true()
	assert_bool(_read(expected.size()) == expected).is_true()
	assert_bool(_connection.backlogged()).is_false()


func test_a_minecraft_that_never_reads_drops_the_link_past_256_mib() -> void:
	var lost := [false]
	_connection.connection_lost.connect(func() -> void: lost[0] = true)
	var message := PackedByteArray()
	message.resize(1 << 20)
	for i in 300:
		_connection.send(message)
		if lost[0]:
			break
	assert_bool(lost[0]).is_true()
	assert_bool(_connection.backlogged()).is_false()


## What the mod received, once it has the given number of bytes or the wait ran out. Polls the link meanwhile, which
## writes what waits.
func _read(byte_count: int) -> PackedByteArray:
	var received := PackedByteArray()
	var deadline := Time.get_ticks_msec() + WAIT_MSEC
	while received.size() < byte_count and Time.get_ticks_msec() < deadline:
		_connection.poll()
		_mod.poll()
		var available := _mod.get_available_bytes()
		if available > 0:
			received.append_array(_mod.get_partial_data(available)[1])
		else:
			OS.delay_msec(1)
	return received
