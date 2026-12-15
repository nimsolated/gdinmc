#version 150

#moj_import <light.glsl>
#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform sampler2D Sampler2;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform mat4 ModelMat;
uniform mat3 NormalMat;
uniform int FogShape;

uniform vec3 Light0_Direction;
uniform vec3 Light1_Direction;

uniform ivec2 LightUV;
uniform vec4 Albedo;
uniform vec4 UvTransform;
uniform int Flags;

out float vertexDistance;
out vec4 vertexColor;
out vec2 texCoord0;

void main() {
    // ModelMat ends camera-relative in the world's orientation, where vanilla keeps its entities' positions, normals and lights.
    vec4 position = ModelMat * vec4(Position, 1.0);
    gl_Position = ProjMat * ModelViewMat * position;

    vertexDistance = fog_distance(position.xyz, FogShape);
    // Flags 4: the material takes the vertex colour. Flags 8: unshaded.
    vec4 color = (Flags & 4) != 0 ? Albedo * Color : Albedo;
    if ((Flags & 8) == 0) {
        color = minecraft_mix_light(Light0_Direction, Light1_Direction, normalize(NormalMat * Normal), color)
                * texelFetch(Sampler2, LightUV / 16, 0);
    }
    vertexColor = color;
    texCoord0 = UV0 * UvTransform.xy + UvTransform.zw;
}
