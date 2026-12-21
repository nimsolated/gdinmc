extends GdUnitTestSuite
## How a game answers Minecraft's offer to share its pictures on the GPU.

const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const PictureShare := preload("res://addons/gdinmc_bridge/game/picture_share.gd")
const PictureSlots := preload("res://addons/gdinmc_bridge/game/picture_slots.gd")

var _d3d12_offer := {&"generation": 1, &"kinds": BridgeProtocol.ShareKind.D3D12, &"adapter": PackedByteArray([0xc3, 0x85, 1, 0, 0, 0, 0, 0]),
		&"size": Vector2i(1280, 720)}
var _d3d12 := {&"backend": "D3D12", &"kind": BridgeProtocol.ShareKind.D3D12, &"adapter": _d3d12_offer[&"adapter"]}


func test_a_game_on_minecraft_s_gpu_with_a_kind_minecraft_imports_can_share() -> void:
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, _d3d12)).is_empty()


func test_another_gpu_another_kind_or_the_library_s_own_reason_stops_the_share() -> void:
	var other_gpu := {&"backend": "D3D12", &"kind": BridgeProtocol.ShareKind.D3D12, &"adapter": PackedByteArray([1, 0, 0, 0, 0, 0, 0, 0])}
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, other_gpu)).is_equal(
			"Minecraft and the game draw on different GPUs")
	var vulkan := {&"backend": "Vulkan", &"kind": BridgeProtocol.ShareKind.OPAQUE_FD, &"adapter": _d3d12_offer[&"adapter"]}
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, vulkan)).is_equal("Minecraft's GL cannot import Vulkan images")
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, {&"reason": "no RenderingDevice"})).is_equal(
			"no RenderingDevice")


func test_a_window_with_no_size_stops_the_share() -> void:
	var minimized := _d3d12_offer.duplicate()
	minimized[&"size"] = Vector2i.ZERO
	assert_str(PictureShare.reason_not_shared(minimized, _d3d12)).is_equal("Minecraft's window has no size")


func test_a_result_or_a_slot_of_a_pool_a_newer_offer_replaced_changes_nothing() -> void:
	var share := PictureShare.new(func(_bytes: PackedByteArray) -> void: pass, BridgeProtocol.PoolId.WORLD)
	share._generation = 2
	share._state = PictureShare.State.AWAITING_RESULT
	share._slots = PictureSlots.new(PictureShare.POOL_SLOTS)
	var lent := share._slots.take()
	share.take_result({&"generation": 1, &"ok": false, &"reason": "GL read other bytes"})
	assert_int(share._state).is_equal(PictureShare.State.AWAITING_RESULT)
	share.return_slot(1, lent)
	assert_int(share._slots.take()).is_not_equal(lent)
	share.return_slot(2, lent)
	assert_int(share._slots.take()).is_equal(lent)


func test_the_proof_s_digest_is_the_sha_256_of_the_colour_then_the_depth() -> void:
	var colour := PackedByteArray([1, 2, 3, 4])
	var depth := PackedByteArray([5, 6, 7, 8])
	assert_str(PictureShare.digest([colour, depth]).hex_encode()).is_equal(
			"66840dda154e8a113c31dd0ad32f7f3a366a80e8136979d8f5a101d3d29d6f72")


func test_headless_the_game_says_why_it_cannot_share() -> void:
	var library: String = PictureShare.LIBRARY_FILES.get(OS.get_name(), "")
	var described := PictureShare.new(func(_bytes: PackedByteArray) -> void: pass, BridgeProtocol.PoolId.WORLD).describe()
	# With the library built, the headless test run has no RenderingDevice. Without it, the script says the library is missing.
	if FileAccess.file_exists(library):
		assert_str(described[&"reason"]).starts_with("The game has no RenderingDevice")
	else:
		assert_str(described[&"reason"]).starts_with("The Bridge has no sharing library")
	var answer := PictureShare.new(func(_bytes: PackedByteArray) -> void: pass, BridgeProtocol.PoolId.CANVAS).answer(_d3d12_offer)
	assert_int(answer.size()).is_equal(1)
	assert_int(answer[0][BridgeProtocol.LENGTH_BYTES]).is_equal(BridgeProtocol.MessageType.SHARE_STATE)
	assert_int(answer[0][BridgeProtocol.HEADER_BYTES]).is_equal(BridgeProtocol.PoolId.CANVAS)
	assert_int(answer[0][BridgeProtocol.HEADER_BYTES + 1]).is_equal(0)


func test_only_the_editor_s_picture_waits_for_a_slot_of_a_sharing_pool() -> void:
	for pool_id: int in [BridgeProtocol.PoolId.EDITOR, BridgeProtocol.PoolId.CANVAS]:
		var share := PictureShare.new(func(_bytes: PackedByteArray) -> void: pass, pool_id)
		share._state = PictureShare.State.SHARING
		share._slots = PictureSlots.new(1)
		assert_bool(share.is_full()).is_false()
		share._slots.take()
		assert_bool(share.is_full()).is_equal(pool_id == BridgeProtocol.PoolId.EDITOR)
