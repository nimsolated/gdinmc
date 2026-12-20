package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.collision.OwnerCollision;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.BlockCells;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.Placement;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Makes the world's blocks solid in one running game and gives the Owner a body there (ADR 0006), and makes the game's bodies
 * solid for the Owner. Each client tick it reads the blocks that changed or came into the regions the game asked for, sends the new
 * shapes and the cells that changed, then the Owner's box and lead when they moved. One for each live game, in that game's
 * placement; the game's own bodies go with its process. Main thread only.
 */
final class GameBlocks {

    private static final Logger LOGGER = LogUtils.getLogger();
    /** Scratch for every game, which tick and move one after another on the main thread. */
    private static final LevelReader READER = new LevelReader();
    private static final double[] OWNER_BOX = new double[6];
    private static final double[] OWNER_LEAD = new double[3];
    private static final double[] MOVING_BOX = new double[6];
    private static final double[] MOVE = new double[3];
    private static final double[] EDGE_BOX = new double[6];
    /** Reused every tick that sends, by every game, so a tick allocates nothing once they have grown. A send copies them. */
    private static ByteBuffer cellsMessage = ByteBuffer.allocate(0);
    private static ByteBuffer ownerMessage = ByteBuffer.allocate(0);
    /** For the client run: how many ticks every BLOCK_SHAPES and BLOCK_CELLS waits before it goes, as on a slow machine. */
    static int answersHeldTicks;

    private final GameLink.Game game;
    private final Placement placement;
    private final BlockCells cells;
    /** The game's bodies, which the Owner meets. */
    private final GameBodies bodies = new GameBodies();
    private final OwnerCollision collision = new OwnerCollision();
    private final double[] sentOwnerBox = new double[6];
    private final double[] sentOwnerLead = new double[3];
    private int shapesSent;
    private boolean warned;
    private boolean ownerSent;
    private boolean ownerPresent;
    /** Whether the game's first regions were answered. */
    private boolean regionsAnswered;
    /** The client run's held answers, oldest first, and the ticks this game has had. */
    private final ArrayDeque<Held> held = new ArrayDeque<>();
    private long ticks;

    GameBlocks(GameLink.Game game, Placement placement) {
        this.game = game;
        this.placement = placement;
        cells = new BlockCells(placement);
    }

    GameLink.Game game() {
        return game;
    }

    Placement placement() {
        return placement;
    }

    GameBodies bodies() {
        return bodies;
    }

    /** The game's blocks, which the same game's entities are near or not. */
    BlockCells cells() {
        return cells;
    }

    /** How many cells the game's regions over its column x, z cover, for the client run. */
    long cellsOver(int x, int z) {
        return cells.cellsOver(x, z);
    }

    void tick(ClientLevel level, LocalPlayer player) {
        // Held back while the game reads too slowly, as at a breakpoint. Nothing is lost: the next scan and OWNER compare with what went.
        ticks++;
        if (!game.backlogged()) {
            while (!held.isEmpty() && held.peek().dueTick() <= ticks) {
                game.send(held.poll().message());
            }
            send(level, player);
        }
        // After the lead went out, so the next tick's move meets the bodies where they are now.
        game.inbox().replay(bodies);
        collision.update(bodies);
    }

    /** Sends a BLOCK_SHAPES or BLOCK_CELLS, or for the client run holds a copy back answersHeldTicks ticks. */
    private void answer(ByteBuffer message) {
        if (answersHeldTicks == 0) {
            game.send(message);
        } else {
            held.add(new Held(ticks + answersHeldTicks, ByteBuffer.allocate(message.remaining()).put(message.duplicate()).flip()));
        }
    }

    private record Held(long dueTick, ByteBuffer message) {
    }

    /** The new shapes and the cells that changed since the last send, then the Owner's box and lead when they moved. */
    private void send(ClientLevel level, LocalPlayer player) {
        // The game holds its physics until its first regions are answered, so that answer goes even when they hold no block.
        boolean firstAnswer = cells.take(game.regions()) && !regionsAnswered;
        READER.level = level;
        if (!cells.scan(READER) && !warned) {
            warned = true;
            LOGGER.warn("The game's bodies need more than {} block cells around them, so the blocks past that are not solid in the game",
                    BlockCells.MAX_BLOCK_CELLS);
        }
        READER.level = null;
        READER.chunk = null;
        List<double[]> shapes = cells.shapes();
        // Before the cells that name them.
        if (shapes.size() > shapesSent) {
            answer(GameMessages.encodeBlockShapes(shapes, shapesSent));
            shapesSent = shapes.size();
        }
        if (cells.changeCount() > 0 || firstAnswer) {
            regionsAnswered = true;
            cellsMessage = GameMessages.encodeBlockCells(cellsMessage, cells.changes(), cells.changeCount());
            answer(cellsMessage);
        }
        sendOwner(player);
    }

    /** Has the next tick read the block at {@code pos}, which changed in the client's world. */
    void blockChanged(BlockPos pos) {
        cells.markDirty(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Has the next tick read every block of the regions, after a chunk came or went with no block change of its own. */
    void chunkChanged() {
        cells.markAllDirty();
    }

    /**
     * The Owner's movement this tick, changed so it ends out of the game's bodies, steps onto their low edges and rides the one it
     * stands on. Minecraft clips what this gives against blocks. A new Vec3 only when the bodies changed the movement.
     */
    Vec3 collide(LocalPlayer player, Vec3 movement) {
        AABB box = player.getBoundingBox();
        MOVING_BOX[0] = box.minX;
        MOVING_BOX[1] = box.minY;
        MOVING_BOX[2] = box.minZ;
        MOVING_BOX[3] = box.maxX;
        MOVING_BOX[4] = box.maxY;
        MOVING_BOX[5] = box.maxZ;
        placement.boxToGame(MOVING_BOX);
        MOVE[0] = movement.x;
        MOVE[1] = movement.y;
        MOVE[2] = movement.z;
        placement.turnToGame(MOVE);
        collision.adjust(MOVING_BOX, MOVE, player.onGround(), player.maxUpStep());
        placement.turnToWorld(MOVE);
        if (MOVE[0] == movement.x && MOVE[1] == movement.y && MOVE[2] == movement.z) {
            return movement;
        }
        return new Vec3(MOVE[0], MOVE[1], MOVE[2]);
    }

    /**
     * Whether a game body is under the Owner's box moved by dx, dz, within {@code height} below its feet: the box Minecraft's edge
     * check for a sneaking player tests against blocks.
     */
    boolean standsOn(LocalPlayer player, double dx, double dz, float height) {
        AABB box = player.getBoundingBox();
        EDGE_BOX[0] = box.minX + dx;
        EDGE_BOX[1] = box.minY - height - 1.0E-5F;
        EDGE_BOX[2] = box.minZ + dz;
        EDGE_BOX[3] = box.maxX + dx;
        EDGE_BOX[4] = box.minY;
        EDGE_BOX[5] = box.maxZ + dz;
        placement.boxToGame(EDGE_BOX);
        return collision.overlaps(EDGE_BOX);
    }

    /**
     * The Owner's box in the game and where its body goes, sent when either changed. A dead or spectating Owner has no body there.
     */
    private void sendOwner(LocalPlayer player) {
        boolean present = !player.isDeadOrDying() && !player.isSpectator();
        AABB box = player.getBoundingBox();
        OWNER_BOX[0] = box.minX;
        OWNER_BOX[1] = box.minY;
        OWNER_BOX[2] = box.minZ;
        OWNER_BOX[3] = box.maxX;
        OWNER_BOX[4] = box.maxY;
        OWNER_BOX[5] = box.maxZ;
        placement.boxToGame(OWNER_BOX);
        for (int i = 0; i < 3; i++) {
            OWNER_LEAD[i] = (OWNER_BOX[i] + OWNER_BOX[3 + i]) / 2 + collision.lead[i];
        }
        if (ownerSent && present == ownerPresent && Arrays.equals(OWNER_BOX, sentOwnerBox)
                && Arrays.equals(OWNER_LEAD, sentOwnerLead)) {
            return;
        }
        ownerSent = true;
        ownerPresent = present;
        System.arraycopy(OWNER_BOX, 0, sentOwnerBox, 0, 6);
        System.arraycopy(OWNER_LEAD, 0, sentOwnerLead, 0, 3);
        ownerMessage = GameMessages.encodeOwner(ownerMessage, present, OWNER_BOX, OWNER_LEAD);
        game.send(ownerMessage);
    }

    /** Reads the client's copy of the world. A column whose chunk is not loaded reads as air. */
    private static final class LevelReader implements BlockCells.Reader {

        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private @Nullable ClientLevel level;
        private @Nullable LevelChunk chunk;
        /** The block {@link #shape} last read. */
        private @Nullable BlockState state;

        @Override
        public boolean column(int x, int z) {
            chunk = level.getChunkSource().getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), false);
            return chunk != null;
        }

        @Override
        public @Nullable Object shape(int x, int y, int z) {
            state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir()) {
                return null;
            }
            VoxelShape shape = state.getCollisionShape(level, pos);
            return shape.isEmpty() ? null : shape;
        }

        @Override
        public boolean volatileShape() {
            // A moving piston or a shulker box: its shape follows its block entity, with no block change.
            return state.getBlock().hasDynamicShape();
        }

        @Override
        public int minBuildHeight() {
            return level.getMinBuildHeight();
        }

        @Override
        public int maxBuildHeight() {
            return level.getMaxBuildHeight();
        }

        @Override
        public double[] boxes(Object shape) {
            List<AABB> boxes = ((VoxelShape) shape).toAabbs();
            double[] values = new double[boxes.size() * 6];
            for (int i = 0; i < boxes.size(); i++) {
                AABB box = boxes.get(i);
                values[i * 6] = box.minX;
                values[i * 6 + 1] = box.minY;
                values[i * 6 + 2] = box.minZ;
                values[i * 6 + 3] = box.maxX;
                values[i * 6 + 4] = box.maxY;
                values[i * 6 + 5] = box.maxZ;
            }
            return values;
        }
    }
}
