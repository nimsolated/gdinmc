#version 150

#moj_import <fog.glsl>

uniform sampler2D Sampler0;

uniform float AlphaCutoff;
uniform int Flags;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;

in float vertexDistance;
in vec4 vertexColor;
in vec2 texCoord0;

out vec4 fragColor;

void main() {
    // Flags 16: the material has a texture.
    vec4 color = (Flags & 16) != 0 ? texture(Sampler0, texCoord0) * vertexColor : vertexColor;
    if (color.a < AlphaCutoff) {
        discard;
    }
    fragColor = linear_fog(color, vertexDistance, FogStart, FogEnd, FogColor);
}
