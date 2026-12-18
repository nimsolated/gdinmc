#version 150

#moj_import <fog.glsl>

// The game's picture over Minecraft's frame. The colour is premultiplied on a clear background; the depth holds each pixel's
// distance along the view, packed into 24 bits between GameNearFar on a log scale, white where the game drew nothing solid.
uniform sampler2D ColourSampler;
uniform sampler2D DepthSampler;

uniform vec2 GameNearFar;
// Minecraft's depth at a distance d is MinecraftDepth.x + MinecraftDepth.y / d in normalized device coordinates.
uniform vec2 MinecraftDepth;
// The tangent of half the field of view across and up, to find a pixel's place from its distance.
uniform vec2 TanHalfFov;
uniform mat3 ViewToWorld;
// 0 draws the solid pixels with their depth, 1 blends the rest over the frame.
uniform int Pass;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform int FogShape;

in vec2 screenUv;

out vec4 fragColor;

void main() {
    // The picture's first row is its top.
    vec2 uv = vec2(screenUv.x, 1.0 - screenUv.y);
    vec4 colour = texture(ColourSampler, uv);
    vec3 bytes = floor(texture(DepthSampler, uv).rgb * 255.0 + 0.5);
    float depthBits = bytes.r * 65536.0 + bytes.g * 256.0 + bytes.b;
    bool solid = depthBits < 16777215.0;
    bool drawnFirst = solid && colour.a >= 0.999;
    if (Pass == 0 ? !drawnFirst : drawnFirst || colour.a <= 0.001) {
        discard;
    }
    if (solid) {
        float distanceAlongView = GameNearFar.x * exp(depthBits / 16777215.0 * log(GameNearFar.y / GameNearFar.x));
        gl_FragDepth = (MinecraftDepth.x + MinecraftDepth.y / distanceAlongView) * 0.5 + 0.5;
        vec3 inView = vec3((screenUv * 2.0 - 1.0) * TanHalfFov, -1.0) * distanceAlongView;
        // Premultiplied, so the fog's share is the pixel's own coverage of it.
        float fog = linear_fog(vec4(0.0, 0.0, 0.0, 1.0), fog_distance(ViewToWorld * inView, FogShape), FogStart, FogEnd,
                vec4(1.0, 1.0, 1.0, FogColor.a)).r;
        colour.rgb = mix(colour.rgb, FogColor.rgb * colour.a, fog);
    } else {
        // Blended surfaces have no depth, and draw over Minecraft's world.
        gl_FragDepth = 0.0;
    }
    fragColor = colour;
}
