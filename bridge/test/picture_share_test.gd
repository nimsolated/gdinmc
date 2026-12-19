extends GdUnitTestSuite
## How a game answers Minecraft's offer to share its pictures on the GPU.

const BridgeProtocol := preload("res://addons/gdinmc_bridge/bridge_protocol.gd")
const PictureShare := preload("res://addons/gdinmc_bridge/game/picture_share.gd")

var _d3d12_offer := {&"kinds": BridgeProtocol.ShareKind.D3D12, &"adapter": PackedByteArray([0xc3, 0x85, 1, 0, 0, 0, 0, 0])}


func test_a_game_on_minecraft_s_gpu_with_a_kind_minecraft_imports_can_share() -> void:
	var described := {&"backend": "D3D12", &"kind": BridgeProtocol.ShareKind.D3D12, &"adapter": _d3d12_offer[&"adapter"]}
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, described)).is_empty()


func test_another_gpu_another_kind_or_the_library_s_own_reason_stops_the_share() -> void:
	var other_gpu := {&"backend": "D3D12", &"kind": BridgeProtocol.ShareKind.D3D12, &"adapter": PackedByteArray([1, 0, 0, 0, 0, 0, 0, 0])}
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, other_gpu)).is_equal("Minecraft and the game draw on different GPUs")
	var vulkan := {&"backend": "Vulkan", &"kind": BridgeProtocol.ShareKind.OPAQUE_FD, &"adapter": _d3d12_offer[&"adapter"]}
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, vulkan)).is_equal("Minecraft's GL cannot import Vulkan images")
	assert_str(PictureShare.reason_not_shared(_d3d12_offer, {&"reason": "no RenderingDevice"})).is_equal("no RenderingDevice")


func test_headless_the_game_says_why_it_cannot_share() -> void:
	var library: String = PictureShare.LIBRARY_FILES.get(OS.get_name(), "")
	var described := PictureShare.new().describe()
	# With the library built, the headless test run has no RenderingDevice. Without it, the script says the library is missing.
	if FileAccess.file_exists(library):
		assert_str(described[&"reason"]).starts_with("The game has no RenderingDevice")
	else:
		assert_str(described[&"reason"]).starts_with("The Bridge has no sharing library")
	var answer := PictureShare.new().answer(_d3d12_offer)
	assert_int(answer[BridgeProtocol.LENGTH_BYTES]).is_equal(BridgeProtocol.MessageType.SHARE_STATE)
	assert_int(answer[BridgeProtocol.HEADER_BYTES]).is_equal(0)
