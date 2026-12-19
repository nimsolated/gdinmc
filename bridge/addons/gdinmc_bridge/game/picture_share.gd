extends RefCounted

## [P] Shares the game's pictures with Minecraft on the GPU when Minecraft offers to. The game makes a pool of images Minecraft's
## GL imports, copies each picture into a free slot of it and says which with a VIEW_SHARED, sent by a worker thread once the GPU
## has run the copy. What GDScript cannot do, reaching the renderer's GPU objects, is in the Bridge's optional native library
## (ADR 0009). It loads only here, in a game, when an offer comes: the editor never loads it, so it never holds the file. A
## pool's first picture also goes on the socket with a SHA-256 of its bytes, which Minecraft checks against what its GL reads.
## Until Minecraft says the proof passed, and for good if it failed, pictures go on the socket. A newer offer, which Minecraft
## sends when its window's size changes, replaces the pool, and its generation tells the messages about each pool apart.
## Minecraft sends a SLOT_RETURN or SHARE_RESULT about the pool it imported, which a newer offer may have replaced by the time it
## arrives, so those of another generation are dropped.

const BridgeProtocol := preload("../bridge_protocol.gd")
const PictureSlots := preload("picture_slots.gd")
const LIBRARY_DESCRIPTION := "res://addons/gdinmc_bridge/native/share.cfg"
const LIBRARY_CLASS := &"GDinMCSharedPictures"
## The library share.cfg names for each system the Bridge ships one for.
const LIBRARY_FILES: Dictionary[String, String] = {
	"Windows": "res://addons/gdinmc_bridge/native/gdinmc_share.dll",
	"Linux": "res://addons/gdinmc_bridge/native/gdinmc_share.so",
}
## [P] How many pictures the pool holds: one Minecraft shows, one it is letting go of and two on their way.
const POOL_SLOTS := 4
## [P] How long one wait for the GPU lasts, so a lost device cannot hold the worker.
const GPU_WAIT_MSEC := 100

## Where a picture goes: on the socket, into a slot of the pool, or both, for the pool's proof.
enum Route {
	SOCKET,
	SHARED,
	PROOF,
}

enum State {
	NO_POOL,
	PROVING,
	AWAITING_RESULT,
	SHARING,
}

var _library: Object
## Sends one message from any thread.
var _send: Callable
var _state := State.NO_POOL
## The generation of the offer the pool answers.
var _generation := 0
var _pool_size := Vector2i.ZERO
## Each slot's colour texture, then its depth texture.
var _textures: Array[RID] = []
var _slots: PictureSlots
## The copies recorded since the last frame was drawn. They go to the worker once the next frame, which carries them, is.
var _unsubmitted: Array[Dictionary] = []
var _worker: Thread
var _jobs_ready := Semaphore.new()
## Guards the fields after it, which the worker shares with the main thread.
var _jobs_lock := Mutex.new()
var _jobs: Array[Dictionary] = []
var _stopping := false


func _init(send: Callable) -> void:
	_send = send


## The messages that answer [param offer], a decoded SHARE_OFFER: a SHARE_STATE, then a SHARE_POOL when the game shares.
func answer(offer: Dictionary) -> Array[PackedByteArray]:
	close()
	var reason := reason_not_shared(offer, describe(), RenderingServer.get_current_rendering_method())
	var pool := {}
	if reason.is_empty():
		pool = _library.create_pool(POOL_SLOTS, offer[&"size"])
		reason = pool.get(&"reason", "")
	if not reason.is_empty():
		return [BridgeProtocol.encode_share_state(false, reason)]
	_generation = offer[&"generation"]
	_pool_size = offer[&"size"]
	_textures.assign(pool[&"textures"])
	_slots = PictureSlots.new(POOL_SLOTS)
	_state = State.PROVING
	_stopping = false
	_worker = Thread.new()
	_worker.start(_wait_for_gpu)
	return [BridgeProtocol.encode_share_state(true, ""),
			BridgeProtocol.encode_share_pool(_generation, _pool_size, pool[&"memory_bytes"], pool[&"handles"])]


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


## Copies the picture of [param view], [param colour] and [param depth] being its viewports' textures, into a free slot when the
## game shares and it fits, and says where it goes. A PROOF picture goes on the socket too, and its bytes to [method prove].
func copy(view: int, colour: RID, depth: RID, size: Vector2i) -> Route:
	if _state != State.PROVING and _state != State.SHARING or size.x > _pool_size.x or size.y > _pool_size.y:
		return Route.SOCKET
	var slot := _slots.take()
	if slot < 0:
		return Route.SOCKET
	var device := RenderingServer.get_rendering_device()
	for image in 2:
		var source := RenderingServer.texture_get_rd_texture(colour if image == 0 else depth)
		if device.texture_copy(source, _textures[2 * slot + image], Vector3.ZERO, Vector3.ZERO, Vector3(size.x, size.y, 1), 0, 0, 0,
				0) != OK:
			_slots.give_back(slot)
			return Route.SOCKET
	_unsubmitted.append({&"view": view, &"generation": _generation, &"slot": slot, &"size": size, &"digest": PackedByteArray()})
	return Route.PROOF if _state == State.PROVING else Route.SHARED


## Gives the PROOF picture's [param colour] and [param depth] bytes, as the socket sends them.
func prove(colour: PackedByteArray, depth: PackedByteArray) -> void:
	_unsubmitted.back()[&"digest"] = digest(colour, depth)
	_state = State.AWAITING_RESULT


## Hands the copies recorded before the frame just drawn to the worker, as that frame carried them to the GPU.
func submit_copies() -> void:
	if _unsubmitted.is_empty():
		return
	var fence: int = _library.mark_submitted()
	_jobs_lock.lock()
	for job in _unsubmitted:
		job[&"fence"] = fence
		_jobs.append(job)
	_jobs_lock.unlock()
	for _job in _unsubmitted:
		_jobs_ready.post()
	_unsubmitted.clear()


## Takes Minecraft's SHARE_RESULT: once the proof passed the game shares, and after a failure, which a failed import sends
## before any proof, it frees the pool.
func take_result(result: Dictionary) -> void:
	if result[&"generation"] != _generation:
		return
	if not result[&"ok"]:
		close()
	elif _state == State.AWAITING_RESULT:
		# Minecraft pulled the handles before it imported.
		_library.close_handles()
		_state = State.SHARING


func return_slot(generation: int, slot: int) -> void:
	if _slots and generation == _generation:
		_slots.give_back(slot)


## Stops the worker and frees the pool. The game's view calls it when it ends.
func close() -> void:
	if _worker:
		_jobs_lock.lock()
		_stopping = true
		_jobs_lock.unlock()
		_jobs_ready.post()
		_worker.wait_to_finish()
		_worker = null
		_jobs.clear()
	if _library:
		_library.close_pool()
	_unsubmitted.clear()
	_textures.clear()
	_slots = null
	_state = State.NO_POOL


## Why the game cannot share with the Minecraft that sent [param offer], given the library's [param described] renderer and the
## game's [param rendering_method], or "" when it can.
static func reason_not_shared(offer: Dictionary, described: Dictionary, rendering_method: String) -> String:
	if described.has(&"reason"):
		return described[&"reason"]
	if offer[&"kinds"] & described[&"kind"] == 0:
		return "Minecraft's GL cannot import %s images" % described[&"backend"]
	if offer[&"adapter"] != described[&"adapter"]:
		return "Minecraft and the game draw on different GPUs"
	if rendering_method == "mobile":
		return "On Mobile the game draws its pictures in half floats, which it does not share yet"
	var size: Vector2i = offer[&"size"]
	if size.x <= 0 or size.y <= 0:
		return "Minecraft's window has no size"
	return ""


## The SHA-256 a pool's first VIEW_SHARED carries: of the picture's colour bytes, then its depth bytes.
static func digest(colour: PackedByteArray, depth: PackedByteArray) -> PackedByteArray:
	var hashing := HashingContext.new()
	hashing.start(HashingContext.HASH_SHA256)
	hashing.update(colour)
	hashing.update(depth)
	return hashing.finish()


## On the worker: sends each copy's VIEW_SHARED once the GPU has run it.
func _wait_for_gpu() -> void:
	while true:
		_jobs_ready.wait()
		_jobs_lock.lock()
		var job: Dictionary = {} if _stopping or _jobs.is_empty() else _jobs.pop_front()
		_jobs_lock.unlock()
		if job.is_empty():
			return
		while not _library.await_gpu(job[&"fence"], GPU_WAIT_MSEC):
			if _is_stopping():
				return
		_send.call(BridgeProtocol.encode_view_shared(job[&"view"], job[&"generation"], job[&"slot"], job[&"size"],
				job[&"digest"]))


func _is_stopping() -> bool:
	_jobs_lock.lock()
	var stopping := _stopping
	_jobs_lock.unlock()
	return stopping
