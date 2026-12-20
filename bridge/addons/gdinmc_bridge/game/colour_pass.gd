extends RefCounted

## [P] Makes the picture Mobile draws in half floats into 8-bit sRGB on the GPU, as Color.linear_to_srgb would, into an RGBA8
## texture of its own. The game shares that texture and reads it back for the view link, so a pool's proof digests the bytes
## Minecraft imports.

## The pass in GLSL, compiled where it runs, as depth_effect.gd's is.
const SOURCE := """
#version 450

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;

layout(set = 0, binding = 0) uniform sampler2D picture;
layout(rgba8, set = 0, binding = 1) uniform restrict writeonly image2D picture_bytes;

void main() {
	ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
	ivec2 size = imageSize(picture_bytes);
	if (pixel.x >= size.x || pixel.y >= size.y) {
		return;
	}
	vec4 linear_colour = clamp(texelFetch(picture, pixel, 0), 0.0, 1.0);
	vec3 srgb = mix(12.92 * linear_colour.rgb, 1.055 * pow(linear_colour.rgb, vec3(1.0 / 2.4)) - 0.055,
			step(0.0031308, linear_colour.rgb));
	imageStore(picture_bytes, pixel, vec4(srgb, linear_colour.a));
}
"""
const GROUP_SIZE := 8

var _device := RenderingServer.get_rendering_device()
var _shader := RID()
var _pipeline := RID()
var _sampler := RID()
## The bytes on the RenderingDevice and as the RenderingServer's texture, and their size.
var _bytes := RID()
var _bytes_picture := RID()
var _size := Vector2i.ZERO
var _picture_uniform := RDUniform.new()
var _bytes_uniform := RDUniform.new()
var _uniforms: Array[RDUniform] = [_picture_uniform, _bytes_uniform]


func _init() -> void:
	_picture_uniform.uniform_type = RenderingDevice.UNIFORM_TYPE_SAMPLER_WITH_TEXTURE
	_picture_uniform.binding = 0
	_bytes_uniform.uniform_type = RenderingDevice.UNIFORM_TYPE_IMAGE
	_bytes_uniform.binding = 1
	if _device == null:
		return
	var source := RDShaderSource.new()
	source.source_compute = SOURCE
	var spirv := _device.shader_compile_spirv_from_source(source)
	if not spirv.compile_error_compute.is_empty():
		push_error("GDinMC's colour pass did not compile: %s" % spirv.compile_error_compute)
		return
	_shader = _device.shader_create_from_spirv(spirv, "GDinMC colour")
	_pipeline = _device.compute_pipeline_create(_shader)
	_sampler = _device.sampler_create(RDSamplerState.new())


## Records the pass from [param picture], the RenderingServer's texture of a picture of [param size], and gives the texture its
## bytes go into, which the GPU writes before any copy or read recorded after.
func run(picture: RID, size: Vector2i) -> RID:
	if not _pipeline.is_valid():
		return picture
	if size != _size:
		_free_bytes()
		var format := RDTextureFormat.new()
		format.width = size.x
		format.height = size.y
		format.format = RenderingDevice.DATA_FORMAT_R8G8B8A8_UNORM
		format.usage_bits = RenderingDevice.TEXTURE_USAGE_STORAGE_BIT | RenderingDevice.TEXTURE_USAGE_SAMPLING_BIT \
				| RenderingDevice.TEXTURE_USAGE_CAN_COPY_FROM_BIT
		_bytes = _device.texture_create(format, RDTextureView.new())
		_bytes_picture = RenderingServer.texture_rd_create(_bytes)
		_size = size
	_picture_uniform.clear_ids()
	_picture_uniform.add_id(_sampler)
	_picture_uniform.add_id(RenderingServer.texture_get_rd_texture(picture))
	_bytes_uniform.clear_ids()
	_bytes_uniform.add_id(_bytes)
	var list := _device.compute_list_begin()
	_device.compute_list_bind_compute_pipeline(list, _pipeline)
	_device.compute_list_bind_uniform_set(list, UniformSetCacheRD.get_cache(_shader, 0, _uniforms), 0)
	_device.compute_list_dispatch(list, ceili(size.x / float(GROUP_SIZE)), ceili(size.y / float(GROUP_SIZE)), 1)
	_device.compute_list_end()
	return _bytes_picture


func _notification(what: int) -> void:
	# The pipeline and the cached uniform sets go with the shader.
	if what == NOTIFICATION_PREDELETE and _device:
		_free_bytes()
		if _shader.is_valid():
			_device.free_rid(_shader)
		if _sampler.is_valid():
			_device.free_rid(_sampler)


func _free_bytes() -> void:
	if _bytes_picture.is_valid():
		RenderingServer.free_rid(_bytes_picture)
	if _bytes.is_valid():
		_device.free_rid(_bytes)
	_bytes_picture = RID()
	_bytes = RID()
	_size = Vector2i.ZERO
