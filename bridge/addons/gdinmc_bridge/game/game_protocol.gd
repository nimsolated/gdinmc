extends RefCounted

## The game link's wire format, shared with the mod's GameMessages.java. Framed as the Bridge's
## messages are: [u32 length][u8 type][payload], little-endian, strings as a u16 byte count and UTF-8.
## No class_name: this is copied into players' projects and must not add global names there.

const GAME_PROTOCOL_VERSION := 1
const HEADER_BYTES := 5

enum MessageType {
	HELLO = 1,
	WELCOME = 101,
}


static func encode_hello(token: String) -> PackedByteArray:
	var bytes := token.to_utf8_buffer()
	var message := StreamPeerBuffer.new()
	message.put_u32(1 + 4 + 2 + bytes.size())
	message.put_u8(MessageType.HELLO)
	message.put_u32(GAME_PROTOCOL_VERSION)
	message.put_u16(bytes.size())
	message.put_data(bytes)
	return message.data_array


## A message from the mod as a Dictionary with a [code]&"type"[/code] key, or an empty Dictionary when
## it is malformed or of a type this game does not read.
static func decode(message: PackedByteArray) -> Dictionary:
	if message.size() < HEADER_BYTES or message.decode_u32(0) + 4 != message.size():
		return {}
	var type := message[4]
	match type:
		MessageType.WELCOME:
			if message.size() != HEADER_BYTES:
				return {}
			return {&"type": type}
	return {}
