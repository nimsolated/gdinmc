package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Instances;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Sprite;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/**
 * The game's objects as the render thread knows them: which are live, what they draw and where, in the game's space. Ids index
 * plain arrays, since the game keeps them small and reuses them. The GPU side of meshes, textures and materials is the
 * renderer's; this keeps only what drawing and culling need, and each collision object's latest BODY. A soft body's POINTS place
 * each vertex of its mesh's first surface in the game's space, so its transform is the identity while they come. Touched by the
 * render thread only, which is also the client tick's; the reader thread fills an {@link Inbox}.
 */
public final class GameObjects {

    /**
     * How many RGBA texels wide a MultiMesh's instance texture is: the least GL_MAX_TEXTURE_SIZE OpenGL 3.2 allows, so it always
     * fits. Each instance takes 4 texels of a row, as {@link #instanceTexels} lays them out and game_object.vsh reads them.
     */
    public static final int INSTANCE_TEXTURE_WIDTH = 1024;
    public static final int INSTANCES_PER_ROW = INSTANCE_TEXTURE_WIDTH / 4;

    private static final int FIRST_CAPACITY = 16;
    /** The box of the unit quad every sprite draws, in the quad's own space. */
    private static final float[] UNIT_QUAD = {0, 0, 0, 1, 1, 0};
    private static final int[] NO_MATERIALS = {};

    private boolean[] live = new boolean[FIRST_CAPACITY];
    private boolean[] visible = new boolean[FIRST_CAPACITY];
    /** Whether the object has had a transform yet. One comes in the frame of its OBJECT, so this only guards a broken game. */
    private boolean[] placed = new boolean[FIRST_CAPACITY];
    private int[] mesh = new int[FIRST_CAPACITY];
    private int[][] materials = new int[FIRST_CAPACITY][];
    /** Per object, its latest BODY, or null for an object that draws. */
    private @Nullable Body[] bodies = new Body[FIRST_CAPACITY];
    private float[] transforms = new float[FIRST_CAPACITY * GameMessages.TRANSFORM_FLOATS];
    private int[] light = new int[FIRST_CAPACITY];
    private boolean[] behindTranslucent = new boolean[FIRST_CAPACITY];
    /** Per object, its sprite frame, or null for an object that draws a mesh. */
    private @Nullable Sprite[] sprites = new Sprite[FIRST_CAPACITY];
    /** Per sprite, where its unit quad lies in its own space, in a transform's order. */
    private float[] quads = new float[FIRST_CAPACITY * GameMessages.TRANSFORM_FLOATS];
    /** Per object, its MultiMesh instances, or null for an object that draws its mesh once. */
    private @Nullable Instances[] instances = new Instances[FIRST_CAPACITY];
    /** Per MultiMesh object, the box round all its instances in its own space, as {@link #meshBounds} holds a mesh's. */
    private float[] instanceBounds = new float[FIRST_CAPACITY * 6];
    private boolean[] meshLive = new boolean[FIRST_CAPACITY];
    /** Per mesh, its box in its own space: min x, y, z then max x, y, z. */
    private float[] meshBounds = new float[FIRST_CAPACITY * 6];
    // shortcut: every mesh's first surface stays on the heap in case a soft body draws it, upgrade to keeping only the meshes
    // soft bodies draw if a game's large meshes make the heap matter.
    /** Per mesh, its first surface, whose vertices an object's points move; null for a mesh not live or with no surface. */
    private @Nullable Surface[] firstSurfaces = new Surface[FIRST_CAPACITY];
    /** Per object, x, y, z per vertex of its mesh's first surface from its latest POINTS, reused while the object lives. */
    private float[][] points = new float[FIRST_CAPACITY][];
    /** Per object, how many vertices its points place, or 0 for an object its transform places. */
    private int[] pointCounts = new int[FIRST_CAPACITY];
    /** Per object, whether its points changed since the renderer last took them. */
    private boolean[] pointsMoved = new boolean[FIRST_CAPACITY];
    /** Per object with points, their box: min x, y, z then max x, y, z. */
    private float[] pointBounds = new float[FIRST_CAPACITY * 6];
    private int count;
    private long transformChanges;
    /** Render thread only, as the whole store is. */
    private final float[] scratch = new float[GameMessages.TRANSFORM_FLOATS];
    private final double[] instanceBox = new double[6];
    /** A billboard sprite's transform this frame, turned to the camera. */
    private final float[] facing = new float[GameMessages.TRANSFORM_FLOATS];

    /** One past the highest id an object could have. */
    public int capacity() {
        return live.length;
    }

    public int count() {
        return count;
    }

    public boolean live(int id) {
        return id >= 0 && id < live.length && live[id];
    }

    public boolean visible(int id) {
        return live(id) && visible[id];
    }

    /** Float {@code i} of the object's transform: basis.x, basis.y, basis.z then the origin at 9 to 11, in the game's space. */
    public float transform(int id, int i) {
        return transforms[id * GameMessages.TRANSFORM_FLOATS + i];
    }

    /** How many transforms the store has taken, so a check can tell a moving game from a still one. */
    public long transformChanges() {
        return transformChanges;
    }

    /** Whether the object has had its first transform. */
    public boolean placed(int id) {
        return live(id) && placed[id];
    }

    /** The collision object's latest BODY, or null for an object that draws. */
    public @Nullable Body body(int id) {
        return live(id) ? bodies[id] : null;
    }

    /** Whether the object has something to draw now. */
    public boolean draws(int id) {
        if (!live(id) || !visible[id] || !placed[id]) {
            return false;
        }
        Sprite sprite = sprites[id];
        return sprite != null ? sprite.texture() >= 0 : meshLive(mesh[id]) && instanceCount(id) != 0;
    }

    public @Nullable Sprite sprite(int id) {
        return sprites[id];
    }

    /** How many times the object draws its mesh, one per MultiMesh instance, or -1 for an object that draws it once. */
    public int instanceCount(int id) {
        Instances own = instances[id];
        return own != null ? own.count() : -1;
    }

    public int mesh(int id) {
        return mesh[id];
    }

    /** The first surface of a live mesh, or null. */
    public @Nullable Surface firstSurface(int mesh) {
        return meshLive(mesh) ? firstSurfaces[mesh] : null;
    }

    /** How many vertices of its mesh's first surface the object's points place, or 0 when its transform places its mesh. */
    public int pointCount(int id) {
        return pointCounts[id];
    }

    /** The object's points, x, y, z for each of {@link #pointCount} vertices in the game's space. */
    public float[] points(int id) {
        return points[id];
    }

    /** Whether the object's points changed since the last call, which takes the change. */
    public boolean takePointsMoved(int id) {
        boolean moved = pointsMoved[id];
        pointsMoved[id] = false;
        return moved;
    }

    /** The material of the object's surface, or -1 for the default. */
    public int material(int id, int surface) {
        int[] own = materials[id];
        return surface < own.length ? own[surface] : -1;
    }

    /** The light the renderer last found for the object, packed as {@code LevelRenderer.getLightColor} packs it, or -1. */
    public int light(int id) {
        return light[id];
    }

    public void setLight(int id, int packed) {
        light[id] = packed;
    }

    /** Whether the renderer last found water, stained glass or another translucent block between the camera and the object. */
    public boolean behindTranslucent(int id) {
        return behindTranslucent[id];
    }

    public void setBehindTranslucent(int id, boolean behind) {
        behindTranslucent[id] = behind;
    }

    /**
     * Fills {@code out} with the transform, in the game's space, that places what the object draws: a sprite's quad, turned to the
     * camera when it is a billboard, or the object's mesh, which a MultiMesh's instances then place again on the GPU: the identity
     * when points place it. {@code camera} is the camera's right, up and back in the game's space, 9 floats.
     */
    public void placement(int id, float[] camera, float[] out) {
        Sprite sprite = sprites[id];
        if (sprite != null && sprite.billboard() != GameMessages.BILLBOARD_DISABLED) {
            int t = id * GameMessages.TRANSFORM_FLOATS;
            billboard(sprite.billboard(), camera, transforms, t, facing);
            compose(facing, 0, quads, t, out);
        } else {
            placement(id, out);
        }
    }

    /** {@link #placement(int, float[], float[])} without the camera: a billboard sprite's quad as its node holds it. */
    private void placement(int id, float[] out) {
        int t = id * GameMessages.TRANSFORM_FLOATS;
        if (pointCounts[id] > 0) {
            Arrays.fill(out, 0f);
            out[0] = 1f;
            out[4] = 1f;
            out[8] = 1f;
        } else if (sprites[id] != null) {
            compose(transforms, t, quads, t, out);
        } else {
            System.arraycopy(transforms, t, out, 0, GameMessages.TRANSFORM_FLOATS);
        }
    }

    /**
     * Fills {@code box} with the whole object's box in the game's space, min x, y, z then max x, y, z, round every instance of a
     * MultiMesh. The object must draw.
     */
    public void bounds(int id, double[] box) {
        Sprite sprite = sprites[id];
        if (sprite != null && sprite.billboard() != GameMessages.BILLBOARD_DISABLED) {
            billboardBox(id * GameMessages.TRANSFORM_FLOATS, box);
            return;
        }
        if (pointCounts[id] > 0) {
            for (int i = 0; i < 6; i++) {
                box[i] = pointBounds[id * 6 + i];
            }
            return;
        }
        placement(id, scratch);
        if (sprite != null) {
            transformBox(scratch, UNIT_QUAD, 0, box);
        } else if (instances[id] != null) {
            transformBox(scratch, instanceBounds, id * 6, box);
        } else {
            transformBox(scratch, meshBounds, mesh[id] * 6, box);
        }
    }

    /** Takes one of the game's rare messages. Textures and materials are only the renderer's. */
    public void apply(Message message) {
        switch (message) {
            case Mesh m -> {
                growMeshes(m.id());
                meshLive[m.id()] = true;
                measure(m);
                for (int id = 0; id < live.length; id++) {
                    if (live[id] && mesh[id] == m.id()) {
                        measureInstances(id);
                    }
                }
            }
            case GameObject o -> {
                take(o.id());
                if (mesh[o.id()] != o.mesh()) {
                    // The points were for the last mesh's vertices; the game sends the new mesh's after this.
                    pointCounts[o.id()] = 0;
                }
                visible[o.id()] = o.visible();
                mesh[o.id()] = o.mesh();
                materials[o.id()] = o.materials();
                bodies[o.id()] = null;
                measureInstances(o.id());
            }
            // A collision object draws nothing, but its transforms come as an object's do.
            case Body b -> {
                take(b.id());
                visible[b.id()] = false;
                mesh[b.id()] = -1;
                pointCounts[b.id()] = 0;
                materials[b.id()] = NO_MATERIALS;
                bodies[b.id()] = b;
            }
            case Sprite s when live(s.id()) -> {
                sprites[s.id()] = s;
                quad(s, quads, s.id() * GameMessages.TRANSFORM_FLOATS);
            }
            case Instances i when live(i.id()) -> {
                instances[i.id()] = i;
                measureInstances(i.id());
            }
            case Free f when f.kind() == GameMessages.FREE_OBJECT && live(f.id()) -> {
                live[f.id()] = false;
                materials[f.id()] = null;
                sprites[f.id()] = null;
                instances[f.id()] = null;
                bodies[f.id()] = null;
                points[f.id()] = null;
                pointCounts[f.id()] = 0;
                count--;
            }
            case Free f when f.kind() == GameMessages.FREE_MESH && meshLive(f.id()) -> {
                meshLive[f.id()] = false;
                firstSurfaces[f.id()] = null;
            }
            default -> {
            }
        }
    }

    /** Takes the 12 floats from {@code values[from]} as the object's transform. The game may name an object it just freed. */
    public void applyTransform(int id, float[] values, int from) {
        if (!live(id)) {
            return;
        }
        System.arraycopy(values, from, transforms, id * GameMessages.TRANSFORM_FLOATS, GameMessages.TRANSFORM_FLOATS);
        placed[id] = true;
        transformChanges++;
    }

    /**
     * Takes a POINTS: x, y, z from {@code xyz} for each of {@code count} vertices of the object's mesh's first surface. Ignored for
     * an object that is not live or whose first surface has another vertex count: the game may name an object it just freed, or
     * one whose new mesh the mod has not had yet.
     */
    public void applyPoints(int id, float[] xyz, int count) {
        if (!live(id) || sprites[id] != null || instances[id] != null || bodies[id] != null) {
            return;
        }
        Surface surface = firstSurface(mesh[id]);
        if (surface == null || count == 0 || surface.vertexCount() != count) {
            return;
        }
        float[] own = points[id];
        if (own == null || own.length < count * 3) {
            own = new float[count * 3];
            points[id] = own;
        }
        System.arraycopy(xyz, 0, own, 0, count * 3);
        pointCounts[id] = count;
        pointsMoved[id] = true;
        int b = id * 6;
        for (int i = 0; i < 3; i++) {
            pointBounds[b + i] = Float.POSITIVE_INFINITY;
            pointBounds[b + 3 + i] = Float.NEGATIVE_INFINITY;
        }
        for (int p = 0; p < count * 3; p++) {
            pointBounds[b + p % 3] = Math.min(pointBounds[b + p % 3], own[p]);
            pointBounds[b + 3 + p % 3] = Math.max(pointBounds[b + 3 + p % 3], own[p]);
        }
    }

    /** Forgets every object and mesh, at a game's end. */
    public void clear() {
        Arrays.fill(live, false);
        Arrays.fill(meshLive, false);
        Arrays.fill(materials, null);
        Arrays.fill(sprites, null);
        Arrays.fill(instances, null);
        Arrays.fill(bodies, null);
        Arrays.fill(firstSurfaces, null);
        Arrays.fill(points, null);
        Arrays.fill(pointCounts, 0);
        count = 0;
    }

    /**
     * Fills {@code out} with x, y, z per vertex of a surface at {@code positions}: the sum of its triangles' normals, each as long
     * as its triangle is large, made a unit. A vertex whose triangles have no area keeps its normal from {@code fallback}. The
     * triangles are counter-clockwise from the front, as the mod draws them.
     */
    // shortcut: a vertex sums only its own triangles, so a mesh that splits a vertex along a seam (a sphere's, a box's edges)
    // shades the seam hard, upgrade by sending the physics server's normals in POINTS if a soft body shows it.
    public static void normals(float[] positions, int vertices, int[] indices, float[] fallback, float[] out) {
        Arrays.fill(out, 0, vertices * 3, 0f);
        for (int i = 0; i + 2 < indices.length; i += 3) {
            int a = indices[i] * 3;
            int b = indices[i + 1] * 3;
            int c = indices[i + 2] * 3;
            float abx = positions[b] - positions[a];
            float aby = positions[b + 1] - positions[a + 1];
            float abz = positions[b + 2] - positions[a + 2];
            float acx = positions[c] - positions[a];
            float acy = positions[c + 1] - positions[a + 1];
            float acz = positions[c + 2] - positions[a + 2];
            float x = aby * acz - abz * acy;
            float y = abz * acx - abx * acz;
            float z = abx * acy - aby * acx;
            add(out, a, x, y, z);
            add(out, b, x, y, z);
            add(out, c, x, y, z);
        }
        for (int v = 0; v < vertices * 3; v += 3) {
            float squared = out[v] * out[v] + out[v + 1] * out[v + 1] + out[v + 2] * out[v + 2];
            // Not a NaN either: a broken step's points must not light the whole surface black.
            if (squared > 0f && squared < Float.POSITIVE_INFINITY) {
                float length = (float) Math.sqrt(squared);
                out[v] /= length;
                out[v + 1] /= length;
                out[v + 2] /= length;
            } else {
                System.arraycopy(fallback, v, out, v, 3);
            }
        }
    }

    private static void add(float[] out, int at, float x, float y, float z) {
        out[at] += x;
        out[at + 1] += y;
        out[at + 2] += z;
    }

    /** Makes the id live, a new object at its first message. */
    private void take(int id) {
        growObjects(id);
        if (!live[id]) {
            live[id] = true;
            placed[id] = false;
            light[id] = -1;
            behindTranslucent[id] = false;
            sprites[id] = null;
            instances[id] = null;
            pointCounts[id] = 0;
            count++;
        }
    }

    private boolean meshLive(int id) {
        return id >= 0 && id < meshLive.length && meshLive[id];
    }

    /** Lays the unit quad on the sprite's plane as Godot's SpriteBase3D lays a frame out along its axis, its normal along the axis. */
    private static void quad(Sprite sprite, float[] out, int at) {
        float[] rect = sprite.rect();
        int axis = sprite.axis();
        onPlane(axis, rect[2], 0, out, at);
        onPlane(axis, 0, rect[3], out, at + 3);
        Arrays.fill(out, at + 6, at + 9, 0f);
        out[at + 6 + axis] = 1f;
        onPlane(axis, rect[0], rect[1], out, at + 9);
    }

    /** A point at (u, v) on the plane of a sprite facing along {@code axis}: Godot's Z sprite is upright, X and Y turn it after. */
    private static void onPlane(int axis, float u, float v, float[] out, int at) {
        out[at] = axis == 0 ? 0 : u;
        out[at + 1] = axis == 1 ? 0 : v;
        out[at + 2] = axis == 2 ? 0 : axis == 1 ? -v : -u;
    }

    /**
     * Fills {@code out} with the transform Godot draws a billboard sprite with, its node's transform at {@code transform[at]}: the
     * node's origin, and for {@link GameMessages#BILLBOARD_ENABLED} the camera's right, up and back, for
     * {@link GameMessages#BILLBOARD_FIXED_Y} the level right, the world's up and the level back. Each column keeps the length of the
     * node's, as Godot keeps a sprite's scale. {@code camera} is the camera's right, up and back, 9 floats.
     */
    static void billboard(int mode, float[] camera, float[] transform, int at, float[] out) {
        if (mode == GameMessages.BILLBOARD_ENABLED) {
            System.arraycopy(camera, 0, out, 0, 9);
        } else {
            // Godot's normalize(cross(up, back)), which has no length looking straight up or down; the level right is its limit there.
            float x = camera[8];
            float z = -camera[6];
            if (x * x + z * z < 1e-12f) {
                x = camera[0];
                z = camera[2];
            }
            float length = (float) Math.sqrt(x * x + z * z);
            out[0] = x / length;
            out[1] = 0;
            out[2] = z / length;
            out[3] = 0;
            out[4] = 1;
            out[5] = 0;
            // cross(right, up): Godot's back for a camera that does not roll, as vanilla Minecraft's never does.
            out[6] = -out[2];
            out[7] = 0;
            out[8] = out[0];
        }
        for (int column = 0; column < 3; column++) {
            float scale = columnLength(transform, at, column);
            for (int row = 0; row < 3; row++) {
                out[column * 3 + row] *= scale;
            }
        }
        System.arraycopy(transform, at + 9, out, 9, 3);
    }

    /**
     * Fills {@code box} with the cube round a billboard's origin that holds its quad however the camera turns it: as far out as the
     * quad's farthest corner, its node's scale applied.
     */
    private void billboardBox(int t, double[] box) {
        double reach = 0;
        for (int corner = 0; corner < 4; corner++) {
            double squared = 0;
            for (int k = 0; k < 3; k++) {
                double c = quads[t + 9 + k] + (corner & 1) * quads[t + k] + (corner >> 1) * quads[t + 3 + k];
                c *= columnLength(transforms, t, k);
                squared += c * c;
            }
            reach = Math.max(reach, squared);
        }
        reach = Math.sqrt(reach);
        for (int i = 0; i < 3; i++) {
            box[i] = transforms[t + 9 + i] - reach;
            box[3 + i] = transforms[t + 9 + i] + reach;
        }
    }

    private static float columnLength(float[] transform, int at, int column) {
        int c = at + column * 3;
        return (float) Math.sqrt(transform[c] * transform[c] + transform[c + 1] * transform[c + 1] + transform[c + 2] * transform[c + 2]);
    }

    /** {@code out} is {@code outer} after {@code inner}: inner's basis and origin carried by outer. */
    private static void compose(float[] outer, int o, float[] inner, int i, float[] out) {
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 3; row++) {
                float value = column == 3 ? outer[o + 9 + row] : 0;
                for (int k = 0; k < 3; k++) {
                    value += outer[o + k * 3 + row] * inner[i + column * 3 + k];
                }
                out[column * 3 + row] = value;
            }
        }
    }

    /** Arvo's method: each output axis adds, per input axis, the smaller and the larger of the two scaled corners of the local box. */
    private static void transformBox(float[] transform, float[] local, int at, double[] box) {
        for (int i = 0; i < 3; i++) {
            double min = transform[9 + i];
            double max = min;
            for (int j = 0; j < 3; j++) {
                float m = transform[j * 3 + i];
                double a = m * local[at + j];
                double c = m * local[at + 3 + j];
                min += Math.min(a, c);
                max += Math.max(a, c);
            }
            box[i] = min;
            box[3 + i] = max;
        }
    }

    private void measure(Mesh m) {
        float[] box = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY,
            Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (Surface surface : m.surfaces()) {
            float[] positions = surface.positions();
            for (int p = 0; p < positions.length; p++) {
                box[p % 3] = Math.min(box[p % 3], positions[p]);
                box[3 + p % 3] = Math.max(box[3 + p % 3], positions[p]);
            }
        }
        if (box[0] > box[3]) {
            // A mesh with no vertices draws nothing, so any box is right; a point keeps the culling arithmetic finite.
            Arrays.fill(box, 0);
        }
        System.arraycopy(box, 0, meshBounds, m.id() * 6, 6);
        firstSurfaces[m.id()] = m.surfaces().length > 0 ? m.surfaces()[0] : null;
    }

    /**
     * Unites the boxes of a MultiMesh's instances in its own space, at each change of its instances or its mesh, so culling and
     * lighting it costs what a plain object's do. A MultiMesh with no instances or no mesh draws nothing and keeps its old box.
     */
    private void measureInstances(int id) {
        Instances own = instances[id];
        if (own == null || own.count() == 0 || !meshLive(mesh[id])) {
            return;
        }
        int at = id * 6;
        Arrays.fill(instanceBounds, at, at + 3, Float.POSITIVE_INFINITY);
        Arrays.fill(instanceBounds, at + 3, at + 6, Float.NEGATIVE_INFINITY);
        for (int instance = 0; instance < own.count(); instance++) {
            System.arraycopy(own.transforms(), instance * GameMessages.TRANSFORM_FLOATS, scratch, 0, GameMessages.TRANSFORM_FLOATS);
            transformBox(scratch, meshBounds, mesh[id] * 6, instanceBox);
            for (int i = 0; i < 3; i++) {
                instanceBounds[at + i] = Math.min(instanceBounds[at + i], (float) instanceBox[i]);
                instanceBounds[at + 3 + i] = Math.max(instanceBounds[at + 3 + i], (float) instanceBox[3 + i]);
            }
        }
    }

    /**
     * Writes the first {@code count} instances into {@code out} from index 0 as game_object.vsh reads them from the instance
     * texture: per instance 4 RGBA texels, the transform's three rows (basis x, y and z then origin of each) and the colour, white
     * for a MultiMesh without colours. Instance i's texels are at x = i % {@link #INSTANCES_PER_ROW} * 4, y = i /
     * {@link #INSTANCES_PER_ROW}, so whole rows of the texture are the floats in this order.
     */
    public static void instanceTexels(Instances instances, int count, FloatBuffer out) {
        float[] transforms = instances.transforms();
        float[] colours = instances.colours();
        for (int instance = 0; instance < count; instance++) {
            int t = instance * GameMessages.TRANSFORM_FLOATS;
            int at = instance * 16;
            for (int row = 0; row < 3; row++) {
                for (int column = 0; column < 4; column++) {
                    out.put(at + row * 4 + column, transforms[t + column * 3 + row]);
                }
            }
            for (int c = 0; c < 4; c++) {
                out.put(at + 12 + c, colours != null ? colours[instance * 4 + c] : 1f);
            }
        }
    }

    private void growObjects(int id) {
        if (id < live.length) {
            return;
        }
        int capacity = Math.max(id + 1, live.length * 2);
        live = Arrays.copyOf(live, capacity);
        visible = Arrays.copyOf(visible, capacity);
        placed = Arrays.copyOf(placed, capacity);
        mesh = Arrays.copyOf(mesh, capacity);
        materials = Arrays.copyOf(materials, capacity);
        bodies = Arrays.copyOf(bodies, capacity);
        transforms = Arrays.copyOf(transforms, capacity * GameMessages.TRANSFORM_FLOATS);
        light = Arrays.copyOf(light, capacity);
        behindTranslucent = Arrays.copyOf(behindTranslucent, capacity);
        sprites = Arrays.copyOf(sprites, capacity);
        quads = Arrays.copyOf(quads, capacity * GameMessages.TRANSFORM_FLOATS);
        instances = Arrays.copyOf(instances, capacity);
        points = Arrays.copyOf(points, capacity);
        pointCounts = Arrays.copyOf(pointCounts, capacity);
        pointsMoved = Arrays.copyOf(pointsMoved, capacity);
        pointBounds = Arrays.copyOf(pointBounds, capacity * 6);
        instanceBounds = Arrays.copyOf(instanceBounds, capacity * 6);
    }

    private void growMeshes(int id) {
        if (id < meshLive.length) {
            return;
        }
        int capacity = Math.max(id + 1, meshLive.length * 2);
        meshLive = Arrays.copyOf(meshLive, capacity);
        meshBounds = Arrays.copyOf(meshBounds, capacity * 6);
        firstSurfaces = Arrays.copyOf(firstSurfaces, capacity);
    }

    /**
     * What one game has sent and the render thread has not taken yet. The reader thread fills one batch while the render thread
     * replays the other, so a frame's TRANSFORMS and POINTS cost no allocation once the batches have grown to the largest burst.
     * Each game has its own, so a game's leftovers can never reach the next game's objects.
     */
    public static final class Inbox {

        private Batch filling = new Batch();
        private Batch taken = new Batch();

        /** Called by the reader thread. */
        public synchronized void add(Message message) {
            filling.add(message);
        }

        /** Called by the reader thread with a TRANSFORMS payload, which it decodes straight into the batch. */
        public void addTransforms(ByteBuffer payload) throws ProtocolException {
            int entries = GameMessages.transformCount(payload);
            synchronized (this) {
                filling.addTransforms(payload, entries);
            }
        }

        /** Called by the reader thread with a POINTS payload. A batch keeps only an object's newest. */
        public void addPoints(ByteBuffer payload) throws ProtocolException {
            int id = GameMessages.pointsObject(payload);
            int count = GameMessages.pointCount(payload);
            synchronized (this) {
                filling.addPoints(payload, id, count);
            }
        }

        /**
         * Called by the render thread: applies everything that came since the last call to {@code objects} in the order the game
         * sent it, and hands each rare message to {@code gpu} right after {@code objects} has it. Each object's newest points go
         * last.
         */
        public void replay(GameObjects objects, Consumer<Message> gpu) {
            Batch batch;
            synchronized (this) {
                batch = filling;
                filling = taken;
                taken = batch;
            }
            try {
                batch.replay(objects, gpu);
            } finally {
                batch.clear();
            }
        }
    }

    /** Transform entries in arrays that grow and never shrink, the rare messages between them, and each object's newest points. */
    private static final class Batch {

        private int[] ids = new int[64];
        private float[] values = new float[64 * GameMessages.TRANSFORM_FLOATS];
        private int entries;
        private final List<Message> messages = new ArrayList<>();
        /** Per message, how many entries the batch held when it came, so the replay keeps the stream's order. */
        private int[] messageAt = new int[16];
        /** Per object id, its newest points, x, y, z each, kept for the next batch of it. */
        private float[][] points = new float[16][];
        /** Per object id, how many points to apply, 0 for none. */
        private int[] pointCounts = new int[16];
        private boolean[] listed = new boolean[16];
        /** The ids with points, each once. */
        private int[] pointIds = new int[16];
        private int pointIdCount;

        void add(Message message) {
            if (messages.size() == messageAt.length) {
                messageAt = Arrays.copyOf(messageAt, messageAt.length * 2);
            }
            messageAt[messages.size()] = entries;
            messages.add(message);
            int id = switch (message) {
                case GameObject o -> o.id();
                case Body b -> b.id();
                case Free f when f.kind() == GameMessages.FREE_OBJECT -> f.id();
                default -> -1;
            };
            // Points go last in the replay, and ones from before an object's OBJECT may be for a mesh it no longer draws. The game
            // sends them again after it.
            if (id >= 0 && id < pointCounts.length) {
                pointCounts[id] = 0;
            }
        }

        void addPoints(ByteBuffer payload, int id, int count) {
            if (id >= listed.length) {
                int capacity = Math.max(id + 1, listed.length * 2);
                points = Arrays.copyOf(points, capacity);
                pointCounts = Arrays.copyOf(pointCounts, capacity);
                listed = Arrays.copyOf(listed, capacity);
            }
            float[] own = points[id];
            if (own == null || own.length < count * 3) {
                own = new float[count * 3];
                points[id] = own;
            }
            GameMessages.decodePoints(payload, count, own);
            pointCounts[id] = count;
            if (!listed[id]) {
                listed[id] = true;
                if (pointIdCount == pointIds.length) {
                    pointIds = Arrays.copyOf(pointIds, pointIdCount * 2);
                }
                pointIds[pointIdCount++] = id;
            }
        }

        void addTransforms(ByteBuffer payload, int count) {
            int needed = entries + count;
            if (needed > ids.length) {
                int capacity = Math.max(needed, ids.length * 2);
                ids = Arrays.copyOf(ids, capacity);
                values = Arrays.copyOf(values, capacity * GameMessages.TRANSFORM_FLOATS);
            }
            GameMessages.decodeTransforms(payload, count, ids, values, entries);
            entries = needed;
        }

        void replay(GameObjects objects, Consumer<Message> gpu) {
            int next = 0;
            for (int entry = 0; entry < entries; entry++) {
                for (; next < messages.size() && messageAt[next] <= entry; next++) {
                    objects.apply(messages.get(next));
                    gpu.accept(messages.get(next));
                }
                objects.applyTransform(ids[entry], values, entry * GameMessages.TRANSFORM_FLOATS);
            }
            for (; next < messages.size(); next++) {
                objects.apply(messages.get(next));
                gpu.accept(messages.get(next));
            }
            for (int i = 0; i < pointIdCount; i++) {
                int id = pointIds[i];
                if (pointCounts[id] > 0) {
                    objects.applyPoints(id, points[id], pointCounts[id]);
                }
            }
        }

        void clear() {
            entries = 0;
            messages.clear();
            for (int i = 0; i < pointIdCount; i++) {
                listed[pointIds[i]] = false;
                pointCounts[pointIds[i]] = 0;
            }
            pointIdCount = 0;
        }
    }
}
