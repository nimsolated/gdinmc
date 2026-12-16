extends GdUnitTestSuite
## The game side encodes and decodes exactly the bytes in game_protocol_examples.txt, which the mod's tests read too.

const GameProtocol := preload("res://addons/gdinmc_bridge/game/game_protocol.gd")
const EXAMPLES_PATH := "res://test/game_protocol_examples.txt"

var _examples: Dictionary[String, PackedByteArray] = {}


func before() -> void:
	for line in FileAccess.get_file_as_string(EXAMPLES_PATH).split("\n"):
		var trimmed := line.strip_edges()
		if trimmed.is_empty() or trimmed.begins_with("#"):
			continue
		var parts := trimmed.split("=")
		_examples[parts[0].strip_edges()] = parts[1].strip_edges().hex_decode()


func test_hello_matches_the_example() -> void:
	assert_array(GameProtocol.encode_hello("abc123")).is_equal(_examples["hello"])


func test_welcome_matches_the_example() -> void:
	assert_dict(GameProtocol.decode(_examples["welcome"])).is_equal({&"type": GameProtocol.MessageType.WELCOME})


func test_a_welcome_with_a_payload_is_refused() -> void:
	assert_dict(GameProtocol.decode("020000006500".hex_decode())).is_empty()


func test_a_message_whose_length_disagrees_is_refused() -> void:
	assert_dict(GameProtocol.decode("0200000065".hex_decode())).is_empty()
