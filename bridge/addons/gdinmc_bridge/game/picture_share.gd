extends RefCounted

## [P] Answers Minecraft's SHARE_OFFER: whether the game can share its pictures with Minecraft on the GPU and, if not, why. The one
## thing GDScript cannot do, reaching the renderer's GPU objects, is in the Bridge's optional native library (ADR 0009). It loads
## only here, in a game, when an offer comes: the editor never loads it, so it never holds the file.

const BridgeProtocol := preload("../bridge_protocol.gd")
const LIBRARY_DESCRIPTION := "res://addons/gdinmc_bridge/native/share.cfg"
const LIBRARY_CLASS := &"GDinMCSharedPictures"
## The library share.cfg names for each system the Bridge ships one for.
const LIBRARY_FILES: Dictionary[String, String] = {
	"Windows": "res://addons/gdinmc_bridge/native/gdinmc_share.dll",
	"Linux": "res://addons/gdinmc_bridge/native/gdinmc_share.so",
}

var _library: Object


## The SHARE_STATE that answers [param offer], a decoded SHARE_OFFER.
func answer(offer: Dictionary) -> PackedByteArray:
	var reason := reason_not_shared(offer, describe())
	# shortcut: no image pool yet, so a game that could share still says no; the D3D12 pool replaces this.
	if reason.is_empty():
		reason = "The game could share its pictures, but this Bridge does not yet"
	return BridgeProtocol.encode_share_state(false, reason)


## What the library says of the game's renderer: its [code]backend[/code], [code]kind[/code] and [code]adapter[/code] id, or a
## [code]reason[/code] it cannot share.
func describe() -> Dictionary:
	if _library == null:
		var file: String = LIBRARY_FILES.get(OS.get_name(), "")
		if file.is_empty() or not OS.has_feature("x86_64") or not FileAccess.file_exists(file):
			return {&"reason": "The Bridge has no sharing library for %s on %s" % [OS.get_name(), Engine.get_architecture_name()]}
		if not ClassDB.class_exists(LIBRARY_CLASS):
			GDExtensionManager.load_extension(LIBRARY_DESCRIPTION)
		if not ClassDB.class_exists(LIBRARY_CLASS):
			return {&"reason": "The Bridge's sharing library did not load"}
		_library = ClassDB.instantiate(LIBRARY_CLASS)
	return _library.describe()


## Why the game cannot share with the Minecraft that sent [param offer], given the library's [param described] renderer, or ""
## when it can.
static func reason_not_shared(offer: Dictionary, described: Dictionary) -> String:
	if described.has(&"reason"):
		return described[&"reason"]
	if offer[&"kinds"] & described[&"kind"] == 0:
		return "Minecraft's GL cannot import %s images" % described[&"backend"]
	if offer[&"adapter"] != described[&"adapter"]:
		return "Minecraft and the game draw on different GPUs"
	return ""
