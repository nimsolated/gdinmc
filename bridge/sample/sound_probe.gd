extends Node3D

## Plays a tone from the Owner's right in GDinMC's client test run, and shows which ear hears it louder by the scale of a body
## the run finds: LEFT_LOUDER or RIGHT_LOUDER, NEITHER_LOUDER until it knows. Its Quiet body rises by 1 while the amplifier
## GDinMC puts on the Master bus for Minecraft's master volume is at QUIET_DB or lower. Plays only in the test run.

const LEFT_LOUDER := 0.61
const RIGHT_LOUDER := 0.62
const NEITHER_LOUDER := 0.6
## How much more power one side needs to count as louder. Godot pans a source well off to one side by far more.
const MARGIN := 1.5
const MIX_RATE := 44100
const TONE_HZ := 440.0
## About a tenth of a second of sound, so one reading follows a turn of the listener quickly.
const FRAMES_PER_READING := 4096
## [P] The amplifier's level at which the game counts as quiet: well under Minecraft's quietest volume above 0.
const QUIET_DB := -60.0

@onready var _tone: AudioStreamPlayer3D = $Tone
@onready var _louder: StaticBody3D = $Louder
@onready var _quiet: StaticBody3D = $Quiet
@onready var _quiet_rest_y := _quiet.position.y
var _capture: AudioEffectCapture


func _ready() -> void:
	if OS.get_environment("GDINMC_TEST") != "1":
		set_process(false)
		return
	var samples := PackedByteArray()
	samples.resize(MIX_RATE * 2)
	for i in MIX_RATE:
		samples.encode_s16(i * 2, int(sin(TAU * TONE_HZ * i / MIX_RATE) * 16000))
	var tone := AudioStreamWAV.new()
	tone.format = AudioStreamWAV.FORMAT_16_BITS
	tone.mix_rate = MIX_RATE
	tone.loop_mode = AudioStreamWAV.LOOP_FORWARD
	tone.loop_end = MIX_RATE
	tone.data = samples
	_tone.stream = tone
	# Hears what the game plays after Godot's panning, also with the test run's silent audio driver.
	_capture = AudioEffectCapture.new()
	AudioServer.add_bus_effect(0, _capture)
	_tone.play()


func _process(_delta: float) -> void:
	var quiet_y := _quiet_rest_y + (1.0 if _master_amplifier_db() <= QUIET_DB else 0.0)
	if not is_equal_approx(_quiet.position.y, quiet_y):
		_quiet.position.y = quiet_y
	if _capture == null or _capture.get_frames_available() < FRAMES_PER_READING:
		return
	var left := 0.0
	var right := 0.0
	for frame: Vector2 in _capture.get_buffer(_capture.get_frames_available()):
		left += frame.x * frame.x
		right += frame.y * frame.y
	var louder := NEITHER_LOUDER
	if right > left * MARGIN:
		louder = RIGHT_LOUDER
	elif left > right * MARGIN:
		louder = LEFT_LOUDER
	_louder.scale = Vector3.ONE * louder


## The level of the first amplifier on the Master bus, or 0 dB without one.
func _master_amplifier_db() -> float:
	for at in AudioServer.get_bus_effect_count(0):
		var amplifier := AudioServer.get_bus_effect(0, at) as AudioEffectAmplify
		if amplifier:
			return amplifier.volume_db
	return 0.0
