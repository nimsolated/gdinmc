extends GdUnitTestSuite
## The Bridge encodes and decodes exactly the bytes in protocol_examples.txt, which the mod's tests read too.

const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const EXAMPLES_PATH := "res://test/protocol_examples.txt"

var _examples: Dictionary[String, PackedByteArray] = {}


func before() -> void:
	for line in FileAccess.get_file_as_string(EXAMPLES_PATH).split("\n"):
		var trimmed := line.strip_edges()
		if trimmed.is_empty() or trimmed.begins_with("#"):
			continue
		var parts := trimmed.split("=")
		_examples[parts[0].strip_edges()] = parts[1].strip_edges().hex_decode()


func test_hello_matches_the_example() -> void:
	assert_array(BridgeProtocol.encode_hello("abc123", 0x000a0b2c)).is_equal(_examples["hello"])
	var hello := BridgeProtocol.decode(_examples["hello"])
	assert_int(hello[&"type"]).is_equal(BridgeProtocol.MessageType.HELLO)
	assert_int(hello[&"version"]).is_equal(16)
	assert_str(hello[&"token"]).is_equal("abc123")
	assert_int(hello[&"editor_window"]).is_equal(0x000a0b2c)


func test_frame_header_then_pixels_match_the_example() -> void:
	var pixels := "ff00008000ff00ff".hex_decode()
	var message := BridgeProtocol.encode_frame_header(Vector2i(2, 1))
	message.append_array(pixels)
	assert_array(message).is_equal(_examples["frame"])
	var frame := BridgeProtocol.decode(_examples["frame"])
	assert_int(frame[&"type"]).is_equal(BridgeProtocol.MessageType.FRAME)
	assert_that(frame[&"size"]).is_equal(Vector2i(2, 1))
	assert_array(frame[&"pixels"]).is_equal(pixels)


func test_view_matches_the_example() -> void:
	assert_dict(BridgeProtocol.decode(_examples["view"])).is_equal({
		&"type": BridgeProtocol.MessageType.VIEW, &"view": 7, &"size": Vector2i(4, 2),
		&"transform": Transform3D(Basis.IDENTITY, Vector3(1, 2, 3)), &"window": Rect2(-0.5, -0.25, 1.25, 0.75),
		&"near": 0.05000000074505806, &"far": 256.0,
	})


func test_view_bounds_match_the_example() -> void:
	var boxes: Array[AABB] = [AABB(Vector3(-1, -2, -3), Vector3(5, 7, 9)), AABB(Vector3(16, 0, 16), Vector3.ONE)]
	assert_array(BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.BOXES, boxes)).is_equal(_examples["view_bounds"])
	# Any kind but boxes sends none.
	var everywhere := "04000000070200 00".replace(" ", "").hex_decode()
	assert_array(BridgeProtocol.encode_view_bounds(BridgeProtocol.ViewBoundsKind.EVERYWHERE, boxes)).is_equal(everywhere)


func test_canvas_frame_header_then_pixels_match_the_example() -> void:
	var message := BridgeProtocol.encode_canvas_frame_header(Rect2i(3, 4, 2, 1), Vector2i(1280, 720))
	assert_int(message.size()).is_equal(BridgeProtocol.CANVAS_FRAME_HEADER_BYTES)
	message.append_array("ff00008000ff00ff".hex_decode())
	assert_array(message).is_equal(_examples["canvas_frame"])
	assert_array(BridgeProtocol.encode_canvas_frame_header(Rect2i(), Vector2i(1280, 720))).is_equal(
			_examples["canvas_frame_unchanged"])


func test_canvas_place_matches_the_example() -> void:
	assert_array(BridgeProtocol.encode_canvas_place(BridgeProtocol.CanvasPlace.PANEL)).is_equal(_examples["canvas_place"])


func test_view_frame_header_then_colour_and_depth_match_the_example() -> void:
	var colour := PackedByteArray([0xff, 0, 0, 0x80, 0, 0xff, 0, 0xff])
	var depth := PackedByteArray([0x0a, 0x0b, 0x0c, 0, 0xff, 0xff, 0xff, 0])
	var message := BridgeProtocol.encode_view_frame_header(7, Vector2i(2, 1)) + colour + depth
	assert_array(message).is_equal(_examples["view_frame"])


func test_share_offer_and_share_state_match_the_examples() -> void:
	var offer := BridgeProtocol.decode(_examples["share_offer"])
	assert_int(offer[&"type"]).is_equal(BridgeProtocol.MessageType.SHARE_OFFER)
	assert_int(offer[&"pool"]).is_equal(BridgeProtocol.PoolId.CANVAS)
	assert_int(offer[&"generation"]).is_equal(5)
	assert_int(offer[&"kinds"]).is_equal(BridgeProtocol.ShareKind.D3D12)
	assert_str(offer[&"adapter"].hex_encode()).is_equal("c385010000000000")
	assert_that(offer[&"size"]).is_equal(Vector2i(1280, 720))
	# An id longer than any GPU's, with no bytes after it.
	assert_dict(BridgeProtocol.decode(PackedByteArray([5, 0, 0, 0, 113, 1, 5, 1, 33]))).is_empty()
	# The size cut off.
	assert_dict(BridgeProtocol.decode(_examples["share_offer"].slice(0, -1))).is_empty()
	assert_array(BridgeProtocol.encode_share_state(BridgeProtocol.PoolId.CANVAS, false, "no RenderingDevice")).is_equal(
			_examples["share_state"])


func test_the_pool_s_messages_match_the_examples() -> void:
	assert_array(BridgeProtocol.encode_share_pool(BridgeProtocol.PoolId.WORLD, 5, Vector2i(1280, 720),
			PackedInt64Array([3735552, 3997696]), PackedInt64Array([0x1a4, 0x1a8]))).is_equal(_examples["share_pool"])
	var digest := PackedByteArray()
	for byte in 32:
		digest.append(byte)
	assert_array(BridgeProtocol.encode_view_shared(7, 5, 2, Vector2i(640, 360), digest)).is_equal(_examples["view_shared"])
	assert_array(BridgeProtocol.encode_canvas_shared(5, 2, Rect2i(3, 4, 2, 1), Vector2i(1280, 720), digest)).is_equal(
			_examples["canvas_shared"])
	assert_array(BridgeProtocol.encode_frame_shared(5, 2, Vector2i(640, 360), digest)).is_equal(_examples["frame_shared"])
	var result := BridgeProtocol.decode(_examples["share_result"])
	assert_int(result[&"type"]).is_equal(BridgeProtocol.MessageType.SHARE_RESULT)
	assert_int(result[&"pool"]).is_equal(BridgeProtocol.PoolId.CANVAS)
	assert_int(result[&"generation"]).is_equal(5)
	assert_bool(result[&"ok"]).is_false()
	assert_str(result[&"reason"]).is_equal("GL read other bytes")
	assert_dict(BridgeProtocol.decode(_examples["share_result"].slice(0, -1))).is_empty()
	var slot_return := BridgeProtocol.decode(_examples["slot_return"])
	assert_int(slot_return[&"type"]).is_equal(BridgeProtocol.MessageType.SLOT_RETURN)
	assert_int(slot_return[&"pool"]).is_equal(BridgeProtocol.PoolId.CANVAS)
	assert_int(slot_return[&"generation"]).is_equal(5)
	assert_int(slot_return[&"slot"]).is_equal(3)


func test_frame_credit_matches_the_example() -> void:
	assert_array(BridgeProtocol.encode_frame_credit()).is_equal(_examples["frame_credit"])
	assert_int(BridgeProtocol.decode(_examples["frame_credit"])[&"type"]).is_equal(BridgeProtocol.MessageType.FRAME_CREDIT)
	assert_int(BridgeProtocol.decode(_examples["frame_bytes_credit"])[&"type"]).is_equal(
			BridgeProtocol.MessageType.FRAME_BYTES_CREDIT)


func test_window_rect_matches_the_example() -> void:
	var rect := Rect2i(-8, 23, 1920, 1080)
	assert_array(BridgeProtocol.encode_window_rect(rect)).is_equal(_examples["window_rect"])
	assert_that(BridgeProtocol.decode(_examples["window_rect"])[&"rect"]).is_equal(rect)


func test_input_matches_the_examples() -> void:
	assert_dict(BridgeProtocol.decode(_examples["key"])).is_equal({
		&"type": BridgeProtocol.MessageType.KEY, &"keycode": KEY_W, &"label": KEY_Z, &"unicode": 90, &"location": KEY_LOCATION_UNSPECIFIED,
		&"pressed": true, &"echo": true, &"modifiers": 1,
	})
	assert_dict(BridgeProtocol.decode(_examples["mouse_button"])).is_equal({
		&"type": BridgeProtocol.MessageType.MOUSE_BUTTON, &"button": MOUSE_BUTTON_LEFT, &"pressed": true, &"double_click": true,
		&"modifiers": 2, &"position": Vector2i(640, 360), &"factor": 1.0,
	})
	assert_dict(BridgeProtocol.decode(_examples["mouse_motion"])).is_equal({
		&"type": BridgeProtocol.MessageType.MOUSE_MOTION, &"modifiers": 0, &"position": Vector2i(1279, -3),
	})
	assert_dict(BridgeProtocol.decode(_examples["mouse_relative"])).is_equal({
		&"type": BridgeProtocol.MessageType.MOUSE_RELATIVE, &"modifiers": 1, &"relative": Vector2i(40, -3),
	})


func test_quit_request_matches_the_example() -> void:
	assert_dict(BridgeProtocol.decode(_examples["quit_request"])).is_equal({&"type": BridgeProtocol.MessageType.QUIT_REQUEST})


func test_picture_scale_matches_the_example() -> void:
	assert_dict(BridgeProtocol.decode(_examples["picture_scale"])).is_equal(
			{&"type": BridgeProtocol.MessageType.PICTURE_SCALE, &"divisor": 2})


func test_cursor_shape_matches_the_example() -> void:
	assert_array(BridgeProtocol.encode_cursor_shape(DisplayServer.CURSOR_IBEAM)).is_equal(_examples["cursor_shape"])


func test_mouse_mode_matches_the_example() -> void:
	assert_array(BridgeProtocol.encode_mouse_mode(true)).is_equal(_examples["mouse_mode"])


func test_complete_message_size_waits_for_the_whole_message() -> void:
	var two_messages := _examples["frame_credit"] + _examples["hello"]
	assert_int(BridgeProtocol.complete_message_size(two_messages, 1024)).is_equal(_examples["frame_credit"].size())
	assert_int(BridgeProtocol.complete_message_size(_examples["hello"].slice(0, 6), 1024)).is_equal(0)
	assert_int(BridgeProtocol.complete_message_size(PackedByteArray([1, 0]), 1024)).is_equal(0)


func test_a_broken_stream_is_refused() -> void:
	# A length past the limit, a zero length, and a message whose payload does not fit its type.
	assert_int(BridgeProtocol.complete_message_size(_examples["hello"], 8)).is_equal(-1)
	assert_int(BridgeProtocol.complete_message_size(PackedByteArray([0, 0, 0, 0, 7]), 1024)).is_equal(-1)
	assert_dict(BridgeProtocol.decode(PackedByteArray([2, 0, 0, 0, 101, 0]))).is_empty()
	assert_dict(BridgeProtocol.decode(_examples["frame"].slice(0, 13))).is_empty()


func test_game_control_matches_the_examples() -> void:
	assert_dict(BridgeProtocol.decode(_examples["stop_game"])).is_equal({&"type": BridgeProtocol.MessageType.STOP_GAME})
	assert_dict(BridgeProtocol.decode(_examples["game_suspend"])).is_equal({
		&"type": BridgeProtocol.MessageType.GAME_SUSPEND, &"suspended": true,
	})
