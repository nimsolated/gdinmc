package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.Free;
import io.github.nimsolated.gdinmc.game.GameMessages.Message;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jetbrains.annotations.Nullable;

/**
 * The game's bodies as the client tick knows them: which are live, their latest BODY and their newest transform, in the game's space.
 * Ids index plain arrays, since the game keeps them small and reuses them. Touched by the client tick only; the reader thread fills
 * an {@link Inbox}.
 */
public final class GameBodies {

    private static final int FIRST_CAPACITY = 16;

    private boolean[] live = new boolean[FIRST_CAPACITY];
    /** Whether the body has had a transform yet. One comes in the frame of its BODY, so this only guards a broken game. */
    private boolean[] placed = new boolean[FIRST_CAPACITY];
    private @Nullable Body[] bodies = new Body[FIRST_CAPACITY];
    /** Per body, the newest transform the game sent. */
    private float[] transforms = new float[FIRST_CAPACITY * GameMessages.TRANSFORM_FLOATS];
    private int count;
    private long transformChanges;

    /** One past the highest id a body could have. */
    public int capacity() {
        return live.length;
    }

    public int count() {
        return count;
    }

    public boolean live(int id) {
        return id >= 0 && id < live.length && live[id];
    }

    /** Float {@code i} of the body's newest transform: basis.x, basis.y, basis.z then the origin at 9 to 11, in the game's space. */
    public float transform(int id, int i) {
        return transforms[id * GameMessages.TRANSFORM_FLOATS + i];
    }

    /** How many transforms the store has taken, so a check can tell a moving game from a still one. */
    public long transformChanges() {
        return transformChanges;
    }

    /** Whether the body has had its first transform. */
    public boolean placed(int id) {
        return live(id) && placed[id];
    }

    /** The body's latest BODY, or null for an id that is not live. */
    public @Nullable Body body(int id) {
        return live(id) ? bodies[id] : null;
    }

    /** Takes a BODY or a FREE of a body. */
    public void apply(Message message) {
        switch (message) {
            case Body b -> {
                grow(b.id());
                if (!live[b.id()]) {
                    live[b.id()] = true;
                    placed[b.id()] = false;
                    count++;
                }
                bodies[b.id()] = b;
            }
            case Free f when f.kind() == GameMessages.FREE_OBJECT && live(f.id()) -> {
                live[f.id()] = false;
                bodies[f.id()] = null;
                count--;
            }
            default -> {
            }
        }
    }

    /** Takes the 12 floats from {@code values[from]} as the body's newest transform. The game may name a body it just freed. */
    public void applyTransform(int id, float[] values, int from) {
        if (!live(id)) {
            return;
        }
        System.arraycopy(values, from, transforms, id * GameMessages.TRANSFORM_FLOATS, GameMessages.TRANSFORM_FLOATS);
        placed[id] = true;
        transformChanges++;
    }

    private void grow(int id) {
        if (id < live.length) {
            return;
        }
        int capacity = Math.max(id + 1, live.length * 2);
        live = Arrays.copyOf(live, capacity);
        placed = Arrays.copyOf(placed, capacity);
        bodies = Arrays.copyOf(bodies, capacity);
        transforms = Arrays.copyOf(transforms, capacity * GameMessages.TRANSFORM_FLOATS);
    }

    /**
     * What one game has sent and the client tick has not taken yet. The reader thread fills one batch while the tick replays the
     * other, so TRANSFORMS cost no allocation once the batches have grown to the largest burst. Each game has its own, so a game's
     * leftovers can never reach the next game's bodies.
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

        /** Called by the client tick: applies everything that came since the last call to {@code bodies}, in the order the game sent it. */
        public void replay(GameBodies bodies) {
            Batch batch;
            synchronized (this) {
                batch = filling;
                filling = taken;
                taken = batch;
            }
            try {
                batch.replay(bodies);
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

        void replay(GameBodies bodies) {
            int next = 0;
            for (int entry = 0; entry < entries; entry++) {
                for (; next < messages.size() && messageAt[next] <= entry; next++) {
                    bodies.apply(messages.get(next));
                }
                bodies.applyTransform(ids[entry], values, entry * GameMessages.TRANSFORM_FLOATS);
            }
            for (; next < messages.size(); next++) {
                bodies.apply(messages.get(next));
            }
        }

        void clear() {
            entries = 0;
            messages.clear();
        }
    }
}
