#version 150

#moj_import <fog.glsl>

// The game's newest picture over Minecraft's frame. The colour is premultiplied on a clear background; the depth holds each pixel's
// distance along the picture's view. A shared picture's depth keeps it as a float, the far plane where the game drew nothing solid.
// The view link's packs it into 24 bits between GameNearFar on a log scale, white where the game drew nothing solid.
// The camera has moved since the game drew the picture, so each pixel looks for the picture's pixel that now lands on it.
uniform sampler2D ColourSampler;
uniform sampler2D DepthSampler;

uniform vec2 GameNearFar;
// Minecraft's depth at a distance d is MinecraftDepth.x + MinecraftDepth.y / d in normalized device coordinates.
uniform vec2 MinecraftDepth;
// The tangents of half the field of view across and up of Minecraft's camera.
uniform vec2 TanHalfFov;
// The tangents at which the picture's left and bottom, and its right and top edges lie. It may show only part of the screen, or
// reach past it.
uniform vec2 PictureTanMin;
uniform vec2 PictureTanMax;
// Takes a point from the picture camera's view space into Minecraft's camera's: PictureToView * point + PictureToViewShift.
uniform mat3 PictureToView;
uniform vec3 PictureToViewShift;
uniform mat3 ViewToWorld;
// 0 draws the solid pixels with their depth, 1 blends the rest over the frame.
uniform int Pass;
// The picture's size in pixels. A shared picture fills only the top left of its slot's images.
uniform ivec2 PictureSize;
// 1 when the depth holds floats.
uniform int DepthIsFloat;
uniform float FogStart;
uniform float FogEnd;
uniform vec4 FogColor;
uniform int FogShape;

in vec2 screenUv;

out vec4 fragColor;

const float EMPTY = 16777215.0;

// The picture's pixel at a place in it, 0 to 1 from its bottom left. The picture's first row is its top.
ivec2 texelAt(vec2 place) {
    return clamp(ivec2(vec2(place.x, 1.0 - place.y) * vec2(PictureSize)), ivec2(0), PictureSize - 1);
}

// Where the game drew nothing solid, the surface lies at infinity.
const float NOTHING = 1e30;

// The distance along the picture's view of what the picture shows at a texel, or NOTHING.
float surfaceAt(ivec2 texel) {
    if (DepthIsFloat != 0) {
        float distanceAlongView = texelFetch(DepthSampler, texel, 0).r;
        return distanceAlongView >= GameNearFar.y ? NOTHING : distanceAlongView;
    }
    vec3 bytes = floor(texelFetch(DepthSampler, texel, 0).rgb * 255.0 + 0.5);
    float depthBits = bytes.r * 65536.0 + bytes.g * 256.0 + bytes.b;
    return depthBits >= EMPTY ? NOTHING : GameNearFar.x * exp(depthBits / EMPTY * log(GameNearFar.y / GameNearFar.x));
}

vec3 inView(vec2 place, float distanceAlongView) {
    return PictureToView * (vec3(mix(PictureTanMin, PictureTanMax, place), -1.0) * distanceAlongView) + PictureToViewShift;
}

// The search for the picture's pixel along a pixel's ray: steps of about this many of the picture's pixels, at most this many, then
// this many halvings.
const float SEARCH_STEP = 4.0;
const int MAX_SEARCH_STEPS = 64;
const int REFINING_STEPS = 6;
// The game's surfaces nearer the camera than this, in blocks, move as if this near, which keeps the search short.
const float NEAREST = 0.25;
// A ray this far behind a surface, as a share of its distance, passes behind it rather than meeting it.
const float THICKNESS = 0.5;

// The ray's point at the distance 1 / s along Minecraft's view sits at (rayInPicture + cameraInPicture * s) / s in the picture
// camera's view space.
vec3 rayInPicture;
vec3 cameraInPicture;

vec2 placeAt(float s) {
    vec3 scaled = rayInPicture + cameraInPicture * s;
    return (scaled.xy / -scaled.z - PictureTanMin) / (PictureTanMax - PictureTanMin);
}

// Where the ray's point at 1 / s lies against what the picture shows there: in front of it, meeting it (at or a little behind it),
// or behind it, with the distance along the picture's view of what it shows there.
const int IN_FRONT = 0;
const int MEETING = 1;
const int BEHIND = 2;

int sideAt(float s, out float surface) {
    vec3 scaled = rayInPicture + cameraInPicture * s;
    surface = surfaceAt(texelAt((scaled.xy / -scaled.z - PictureTanMin) / (PictureTanMax - PictureTanMin)));
    if (surface >= NOTHING) {
        return s <= 0.0 ? MEETING : IN_FRONT;
    }
    float scaledSurface = surface * s;
    if (-scaled.z < scaledSurface) {
        return IN_FRONT;
    }
    return -scaled.z <= scaledSurface * (1.0 + THICKNESS) ? MEETING : BEHIND;
}

// Halves from nearer, where the ray is in front of what the picture shows, to farther, where it meets it or is behind it, down to
// the edge. The ray meets the surface beyond the edge if it meets it right there, or if the same surface lies on both sides (the
// halving may stop short of a far surface). A much nearer surface beyond the edge, which the ray is far behind, is that surface's
// outline, which the ray passes behind. Where the ray comes out from behind a nearer surface onto one it meets, the edge is that
// farther surface's, which fills the gap the picture cannot see.
bool meetsAtEdge(float nearer, float farther, int fartherSide, out float edge) {
    float surface;
    for (int halving = 0; halving < REFINING_STEPS; halving++) {
        float middle = (nearer + farther) * 0.5;
        int sideInMiddle = sideAt(middle, surface);
        if (fartherSide == MEETING ? sideInMiddle == MEETING : sideInMiddle != IN_FRONT) {
            farther = middle;
        } else {
            nearer = middle;
        }
    }
    edge = farther;
    float surfaceBeyond;
    if (fartherSide == MEETING || sideAt(farther, surfaceBeyond) == MEETING) {
        return true;
    }
    sideAt(nearer, surface);
    return surfaceBeyond * (1.0 + THICKNESS) >= surface;
}

// Narrows [low, high] to the s with c + k * s <= 0.
void keep(float c, float k, inout float low, inout float high) {
    if (k > 0.0) {
        high = min(high, -c / k);
    } else if (k < 0.0) {
        low = max(low, -c / k);
    } else if (c > 0.0) {
        high = -1.0;
    }
}

void main() {
    mat3 viewToPicture = transpose(PictureToView);
    rayInPicture = viewToPicture * vec3((screenUv * 2.0 - 1.0) * TanHalfFov, -1.0);
    cameraInPicture = -(viewToPicture * PictureToViewShift);
    // The part of the ray in front of the picture's camera and inside the picture.
    float low = 0.0;
    float high = 1.0 / max(GameNearFar.x, NEAREST);
    keep(rayInPicture.z + 1e-6, cameraInPicture.z, low, high);
    // x <= right * -z, x >= left * -z, and the same up.
    keep(rayInPicture.x + PictureTanMax.x * rayInPicture.z, cameraInPicture.x + PictureTanMax.x * cameraInPicture.z, low, high);
    keep(-rayInPicture.x - PictureTanMin.x * rayInPicture.z, -cameraInPicture.x - PictureTanMin.x * cameraInPicture.z, low, high);
    keep(rayInPicture.y + PictureTanMax.y * rayInPicture.z, cameraInPicture.y + PictureTanMax.y * cameraInPicture.z, low, high);
    keep(-rayInPicture.y - PictureTanMin.y * rayInPicture.z, -cameraInPicture.y - PictureTanMin.y * cameraInPicture.z, low, high);
    if (low > high) {
        discard;
    }
    // From the camera outwards, the first surface of the picture the ray meets.
    float pixels = length((placeAt(high) - placeAt(low)) * vec2(PictureSize));
    int steps = clamp(int(pixels / SEARCH_STEP) + 1, 1, MAX_SEARCH_STEPS);
    float before = high;
    int sideBefore = IN_FRONT;
    float met = -1.0;
    for (int step = 0; step <= steps; step++) {
        float s = mix(high, low, float(step) / float(steps));
        float surface;
        int side = sideAt(s, surface);
        float edge;
        if ((side == MEETING || side == BEHIND && sideBefore == IN_FRONT) && meetsAtEdge(before, s, side, edge)) {
            met = edge;
            break;
        }
        if (side == IN_FRONT && step < steps) {
            // Where the ray reaches the distance of the surface it is in front of. Near that surface's outline the ray can meet it
            // and leave it again between two steps. It looks a hair beyond that distance, because the depth of a flat face rounds a
            // little differently from pixel to pixel.
            float reach = -rayInPicture.z / (surface * 1.0001 + cameraInPicture.z);
            if (reach < s && reach > mix(high, low, float(step + 1) / float(steps))) {
                float surfaceThere;
                int sideThere = sideAt(reach, surfaceThere);
                if (sideThere != IN_FRONT && meetsAtEdge(s, reach, sideThere, edge)) {
                    met = edge;
                    break;
                }
            }
        }
        before = s;
        sideBefore = side;
    }
    if (met < 0.0) {
        discard;
    }
    vec2 place = placeAt(met);
    ivec2 texel = texelAt(place);
    vec4 colour = texelFetch(ColourSampler, texel, 0);
    float surface = surfaceAt(texel);
    bool solid = surface < NOTHING;
    bool drawnFirst = solid && colour.a >= 0.999;
    if (Pass == 0 ? !drawnFirst : drawnFirst || colour.a <= 0.001) {
        discard;
    }
    if (solid) {
        vec3 point = inView(place, surface);
        if (point.z >= 0.0) {
            discard;
        }
        gl_FragDepth = (MinecraftDepth.x + MinecraftDepth.y / -point.z) * 0.5 + 0.5;
        // Premultiplied, so the fog's share is the pixel's own coverage of it.
        float fog = linear_fog(vec4(0.0, 0.0, 0.0, 1.0), fog_distance(ViewToWorld * point, FogShape), FogStart, FogEnd,
                vec4(1.0, 1.0, 1.0, FogColor.a)).r;
        colour.rgb = mix(colour.rgb, FogColor.rgb * colour.a, fog);
    } else {
        // Blended surfaces have no depth, and draw over Minecraft's world.
        gl_FragDepth = 0.0;
    }
    fragColor = colour;
}
