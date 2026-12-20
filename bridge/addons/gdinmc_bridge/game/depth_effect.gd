extends CompositorEffect

## [P] Packs each pixel's distance along the view, as world_depth.gdshader does, from the depth the picture was drawn with, so on
## Forward+ and Mobile no second camera draws the scene again for it. It runs after the transparent surfaces, and the picture camera's
## Compositor lists it after the game's own effects, so an effect that changes the depth is in it. It writes into the textures
## [method aim] gives, which the game's view makes at the picture's size: the packed bytes the view link sends, and the distances as
## floats, which a shared picture's depth image keeps.

## The pass in GLSL. Godot imports a .glsl file only where a RenderingDevice draws, and Compatibility editors and the headless tests
## import the Bridge too, so the effect compiles it where it runs.
const SOURCE := """
#version 450

layout(local_size_x = 8, local_size_y = 8, local_size_z = 1) in;

layout(set = 0, binding = 0) uniform sampler2D scene_depth;
layout(rgba8, set = 0, binding = 1) uniform restrict writeonly image2D packed_depth;
layout(r32f, set = 0, binding = 2) uniform restrict writeonly image2D distances;

layout(push_constant, std430) uniform Params {
	vec2 picture_size;
	float near_plane;
	float far_plane;
} params;

void main() {
	ivec2 pixel = ivec2(gl_GlobalInvocationID.xy);
	ivec2 size = min(ivec2(params.picture_size), imageSize(packed_depth));
	if (pixel.x >= size.x || pixel.y >= size.y) {
		return;
	}
	// The depth is drawn smaller than the picture when the project scales its 3D.
	float raw = textureLod(scene_depth, (vec2(pixel) + 0.5) / params.picture_size, 0.0).r;
	// Godot keeps the depth reversed: 1 at the near plane and 0 at the far one.
	float distance_along_view = params.near_plane * params.far_plane
			/ (params.near_plane + raw * (params.far_plane - params.near_plane));
	float t = clamp(log(max(distance_along_view, params.near_plane) / params.near_plane)
			/ log(params.far_plane / params.near_plane), 0.0, 1.0);
	float scaled = floor(t * 16777215.0);
	float r = floor(scaled / 65536.0);
	float g = floor((scaled - r * 65536.0) / 256.0);
	float b = scaled - r * 65536.0 - g * 256.0;
	imageStore(packed_depth, pixel, vec4(r, g, b, 255.0) / 255.0);
	// Where nothing was drawn the depth stays at the far plane, which Minecraft takes as no surface, so it gets the far plane exactly.
	imageStore(distances, pixel, vec4(raw > 0.0 ? distance_along_view : params.far_plane));
}
"""
const GROUP_SIZE := 8

var _device: RenderingDevice
var _shader := RID()
var _pipeline := RID()
var _sampler := RID()
## Where the draws write and the planes their distances fall between, changed on the render thread so no draw sees half a change.
var _target := RID()
var _distance_target := RID()
var _near_plane := 0.05
var _far_plane := 1000.0
## Kept between draws, so a draw makes nothing new.
var _depth_uniform := RDUniform.new()
var _target_uniform := RDUniform.new()
var _distance_uniform := RDUniform.new()
var _uniforms: Array[RDUniform] = [_depth_uniform, _target_uniform, _distance_uniform]
var _push_constant := PackedByteArray()


func _init() -> void:
	effect_callback_type = EFFECT_CALLBACK_TYPE_POST_TRANSPARENT
	# With MSAA, the renderer resolves the depth the pass reads only when an effect asks.
	access_resolved_depth = true
	_depth_uniform.uniform_type = RenderingDevice.UNIFORM_TYPE_SAMPLER_WITH_TEXTURE
	_depth_uniform.binding = 0
	_target_uniform.uniform_type = RenderingDevice.UNIFORM_TYPE_IMAGE
	_target_uniform.binding = 1
	_distance_uniform.uniform_type = RenderingDevice.UNIFORM_TYPE_IMAGE
	_distance_uniform.binding = 2
	_push_constant.resize(16)
	RenderingServer.call_on_render_thread(_make_pipeline)


## Sets the storage textures the next draws write into, [param target] RGBA8 and [param distance_target] R32F, and the near and far
## planes of their camera.
func aim(target: RID, distance_target: RID, near_plane: float, far_plane: float) -> void:
	RenderingServer.call_on_render_thread(_aim.bind(target, distance_target, near_plane, far_plane))


func _notification(what: int) -> void:
	# The pipeline and the cached uniform sets go with the shader.
	if what == NOTIFICATION_PREDELETE and _device:
		if _shader.is_valid():
			_device.free_rid(_shader)
		if _sampler.is_valid():
			_device.free_rid(_sampler)


func _render_callback(_callback_type: int, render_data: RenderData) -> void:
	var buffers := render_data.get_render_scene_buffers() as RenderSceneBuffersRD
	if buffers == null or not _pipeline.is_valid() or not _target.is_valid():
		return
	var size := buffers.get_target_size()
	_push_constant.encode_float(0, size.x)
	_push_constant.encode_float(4, size.y)
	_push_constant.encode_float(8, _near_plane)
	_push_constant.encode_float(12, _far_plane)
	_depth_uniform.clear_ids()
	_depth_uniform.add_id(_sampler)
	_depth_uniform.add_id(buffers.get_depth_layer(0))
	_target_uniform.clear_ids()
	_target_uniform.add_id(_target)
	_distance_uniform.clear_ids()
	_distance_uniform.add_id(_distance_target)
	var uniform_set := UniformSetCacheRD.get_cache(_shader, 0, _uniforms)
	var list := _device.compute_list_begin()
	_device.compute_list_bind_compute_pipeline(list, _pipeline)
	_device.compute_list_bind_uniform_set(list, uniform_set, 0)
	_device.compute_list_set_push_constant(list, _push_constant, _push_constant.size())
	_device.compute_list_dispatch(list, ceili(size.x / float(GROUP_SIZE)), ceili(size.y / float(GROUP_SIZE)), 1)
	_device.compute_list_end()


func _make_pipeline() -> void:
	_device = RenderingServer.get_rendering_device()
	if _device == null:
		return
	var source := RDShaderSource.new()
	source.source_compute = SOURCE
	var spirv := _device.shader_compile_spirv_from_source(source)
	if not spirv.compile_error_compute.is_empty():
		push_error("GDinMC's depth pass did not compile: %s" % spirv.compile_error_compute)
		return
	_shader = _device.shader_create_from_spirv(spirv, "GDinMC depth")
	_pipeline = _device.compute_pipeline_create(_shader)
	var sampling := RDSamplerState.new()
	sampling.repeat_u = RenderingDevice.SAMPLER_REPEAT_MODE_CLAMP_TO_EDGE
	sampling.repeat_v = RenderingDevice.SAMPLER_REPEAT_MODE_CLAMP_TO_EDGE
	_sampler = _device.sampler_create(sampling)


func _aim(target: RID, distance_target: RID, near_plane: float, far_plane: float) -> void:
	_target = target
	_distance_target = distance_target
	_near_plane = near_plane
	_far_plane = far_plane
