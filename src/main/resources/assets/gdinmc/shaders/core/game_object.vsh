#version 150

#moj_import <light.glsl>
#moj_import <fog.glsl>

in vec3 Position;
in vec2 UV0;
in vec4 Color;
in vec3 Normal;

uniform sampler2D Sampler2;
uniform sampler2D InstanceData;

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
    mat4 model = ModelMat;
    mat3 normalMat = NormalMat;
    vec4 tint = vec4(1.0);
    // Flags 32: a MultiMesh. Its instance's transform rows and colour are the 4 texels at its place in InstanceData, 256 a row.
    if ((Flags & 32) != 0) {
        ivec2 at = ivec2(gl_InstanceID % 256 * 4, gl_InstanceID / 256);
        mat4 placed = transpose(mat4(texelFetch(InstanceData, at, 0), texelFetch(InstanceData, at + ivec2(1, 0), 0),
                texelFetch(InstanceData, at + ivec2(2, 0), 0), vec4(0.0, 0.0, 0.0, 1.0)));
        model = ModelMat * placed;
        normalMat = NormalMat * transpose(inverse(mat3(placed)));
        tint = texelFetch(InstanceData, at + ivec2(3, 0), 0);
    }
    // ModelMat ends camera-relative in the world's orientation, where vanilla keeps its entities' positions, normals and lights.
    vec4 position = model * vec4(Position, 1.0);
    gl_Position = ProjMat * ModelViewMat * position;

    vertexDistance = fog_distance(position.xyz, FogShape);
    // Flags 4: the material takes the vertex colour, which Godot multiplies by the instance's. Flags 8: unshaded.
    vec4 color = (Flags & 4) != 0 ? Albedo * Color * tint : Albedo;
    if ((Flags & 8) == 0) {
        color = minecraft_mix_light(Light0_Direction, Light1_Direction, normalize(normalMat * Normal), color)
                * texelFetch(Sampler2, LightUV / 16, 0);
    }
    vertexColor = color;
    texCoord0 = UV0 * UvTransform.xy + UvTransform.zw;
}
