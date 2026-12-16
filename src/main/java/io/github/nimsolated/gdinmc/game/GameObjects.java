package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.GameObject;
import io.github.nimsolated.gdinmc.game.GameMessages.Mesh;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.game.GameMessages.Surface;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import org.jetbrains.annotations.Nullable;

/**
 * The game's objects as the render thread knows them: which are live, what they draw and where, in the game's space. Ids index
 * plain arrays, since the game keeps them small and reuses them. The GPU side of meshes, textures and materials is the
 * renderer's; this keeps only what drawing and culling need, and each collision object's latest BODY. Touched by the render thread
 * only, which is also the client tick's; the reader thread fills an {@link Inbox}.
 */
public final class GameObjects {

    private static final int FIRST_CAPACITY = 16;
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
    private boolean[] meshLive = new boolean[FIRST_CAPACITY];
    /** Per mesh, its box in its own space: min x, y, z then max x, y, z. */
    private float[] meshBounds = new float[FIRST_CAPACITY * 6];
    private int count;
    private long transformChanges;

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
        return live(id) && visible[id] && placed[id] && meshLive(mesh[id]);
    }

    public int mesh(int id) {
        return mesh[id];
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

    /** Fills {@code box} with the object's box in the game's space, min x, y, z then max x, y, z. Its mesh must be live. */
    public void bounds(int id, double[] box) {
        int t = id * GameMessages.TRANSFORM_FLOATS;
        int b = mesh[id] * 6;
        // Arvo's method: each output axis adds, per input axis, the smaller and the larger of the two scaled corners.
        for (int i = 0; i < 3; i++) {
            double min = transforms[t + 9 + i];
            double max = min;
            for (int j = 0; j < 3; j++) {
                float m = transforms[t + j * 3 + i];
                double a = m * meshBounds[b + j];
                double c = m * meshBounds[b + 3 + j];
                min += Math.min(a, c);
                max += Math.max(a, c);
            }
            box[i] = min;
            box[3 + i] = max;
        }
    }

    /** Takes one of the game's rare messages. Textures and materials are only the renderer's. */
    public void apply(Message message) {
        switch (message) {
            case Mesh m -> {
                growMeshes(m.id());
                meshLive[m.id()] = true;
                measure(m);
            }
            case GameObject o -> {
                take(o.id());
                visible[o.id()] = o.visible();
                mesh[o.id()] = o.mesh();
                materials[o.id()] = o.materials();
                bodies[o.id()] = null;
            }
            // A collision object draws nothing, but its transforms come as an object's do.
            case Body b -> {
                take(b.id());
                visible[b.id()] = false;
                mesh[b.id()] = -1;
                materials[b.id()] = NO_MATERIALS;
                bodies[b.id()] = b;
            }
            case Free f when f.kind() == GameMessages.FREE_OBJECT && live(f.id()) -> {
                live[f.id()] = false;
                materials[f.id()] = null;
                bodies[f.id()] = null;
                count--;
            }
            case Free f when f.kind() == GameMessages.FREE_MESH && meshLive(f.id()) -> meshLive[f.id()] = false;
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

    /** Forgets every object and mesh, at a game's end. */
    public void clear() {
        Arrays.fill(live, false);
        Arrays.fill(meshLive, false);
        Arrays.fill(materials, null);
        Arrays.fill(bodies, null);
        count = 0;
    }

    /** Makes the id live, a new object at its first message. */
    private void take(int id) {
        growObjects(id);
        if (!live[id]) {
            live[id] = true;
            placed[id] = false;
            light[id] = -1;
            count++;
        }
    }

    private boolean meshLive(int id) {
        return id >= 0 && id < meshLive.length && meshLive[id];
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
    }

    private void growMeshes(int id) {
        if (id < meshLive.length) {
            return;
        }
        int capacity = Math.max(id + 1, meshLive.length * 2);
        meshLive = Arrays.copyOf(meshLive, capacity);
        meshBounds = Arrays.copyOf(meshBounds, capacity * 6);
    }

    /**
     * What one game has sent and the render thread has not taken yet. The reader thread fills one batch while the render thread
     * replays the other, so a frame's TRANSFORMS cost no allocation once the batches have grown to the largest burst. Each game
     * has its own, so a game's leftovers can never reach the next game's objects.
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

        /**
         * Called by the render thread: applies everything that came since the last call to {@code objects} in the order the game
         * sent it, and hands each rare message to {@code gpu} right after {@code objects} has it.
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

    /** Transform entries in arrays that grow and never shrink, and the rare messages between them. */
    private static final class Batch {

        private int[] ids = new int[64];
        private float[] values = new float[64 * GameMessages.TRANSFORM_FLOATS];
        private int entries;
        private final List<Message> messages = new ArrayList<>();
        /** Per message, how many entries the batch held when it came, so the replay keeps the stream's order. */
        private int[] messageAt = new int[16];

        void add(Message message) {
            if (messages.size() == messageAt.length) {
                messageAt = Arrays.copyOf(messageAt, messageAt.length * 2);
            }
            messageAt[messages.size()] = entries;
            messages.add(message);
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
        }

        void clear() {
            entries = 0;
            messages.clear();
        }
    }
}
