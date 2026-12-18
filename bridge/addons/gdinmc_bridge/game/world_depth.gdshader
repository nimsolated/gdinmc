// Each pixel's distance along the view, packed into 24 bits: red, green and blue hold the high, middle and low byte of where the
// distance falls between near_plane and far_plane on a log scale. A quad that hangs on the camera and fills its screen draws it last,
// over the scene, from the scene's depth. Godot draws blended surfaces after reading the depth, so they have none and show as far.
shader_type spatial;
render_mode unshaded, depth_draw_never, depth_test_disabled, cull_disabled, fog_disabled, shadows_disabled;

uniform sampler2D depth_texture : hint_depth_texture, filter_nearest;
uniform float near_plane = 0.05;
uniform float far_plane = 1000.0;

void vertex() {
	// Only the camera the quad hangs on draws it. Any other camera, such as one in the game's own SubViewport, gets it off screen.
	bool own_camera = distance(MODEL_MATRIX[3].xyz, INV_VIEW_MATRIX[3].xyz) < 0.001
			&& dot(MODEL_MATRIX[2].xyz, INV_VIEW_MATRIX[2].xyz) > 0.9999;
	POSITION = own_camera ? vec4(VERTEX.xy, 1.0, 1.0) : vec4(2.0, 2.0, 2.0, 1.0);
}

float to_linear(float c) {
	return c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4);
}

void fragment() {
	float raw = texture(depth_texture, SCREEN_UV).x;
#if CURRENT_RENDERER == RENDERER_COMPATIBILITY
	vec3 ndc = vec3(SCREEN_UV, raw) * 2.0 - 1.0;
#else
	vec3 ndc = vec3(SCREEN_UV * 2.0 - 1.0, raw);
#endif
	vec4 view = INV_PROJECTION_MATRIX * vec4(ndc, 1.0);
	float distance_along_view = -view.z / view.w;
	float t = clamp(log(max(distance_along_view, near_plane) / near_plane) / log(far_plane / near_plane), 0.0, 1.0);
	float scaled = floor(t * 16777215.0);
	float r = floor(scaled / 65536.0);
	float g = floor((scaled - r * 65536.0) / 256.0);
	float b = scaled - r * 65536.0 - g * 256.0;
#if CURRENT_RENDERER == RENDERER_COMPATIBILITY
	// Compatibility writes the bytes as they are.
	ALBEDO = vec3(r, g, b) / 255.0;
#else
	// Forward+ and Mobile turn linear colour into sRGB on the way out, so this undoes it and the bytes arrive whole.
	ALBEDO = vec3(to_linear(r / 255.0), to_linear(g / 255.0), to_linear(b / 255.0));
#endif
}
