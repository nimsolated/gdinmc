package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.collision.OwnerCollision;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.BlockCells;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.Placement;
import java.nio.ByteBuffer;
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
 * Makes the world's blocks solid in the running game and gives the Owner a body there (ADR 0006), and makes the game's bodies
 * solid for the Owner. Each client tick it reads the blocks that changed or came into the regions the game asked for, sends the new
 * shapes and the cells that changed, then the Owner's box and lead when they moved. Main thread only.
 */
final class GameBlocks {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final LevelReader READER = new LevelReader();
    private static final double[] OWNER_BOX = new double[6];
    private static final double[] SENT_OWNER_BOX = new double[6];
    private static final double[] OWNER_LEAD = new double[3];
    private static final double[] SENT_OWNER_LEAD = new double[3];
    private static final OwnerCollision COLLISION = new OwnerCollision();
    private static final double[] MOVING_BOX = new double[6];
    private static final double[] MOVE = new double[3];
    private static final double[] EDGE_BOX = new double[6];

    private static GameLink.@Nullable Game game;
    private static @Nullable Placement placement;
    private static @Nullable BlockCells cells;
    private static int shapesSent;
    private static boolean warned;
    private static boolean ownerSent;
    private static boolean ownerPresent;
    /** Reused every tick that sends, so a tick allocates nothing once they have grown. */
    private static ByteBuffer cellsMessage = ByteBuffer.allocate(0);
    private static ByteBuffer ownerMessage = ByteBuffer.allocate(0);

    private GameBlocks() {
    }

    static void start(GameLink.Game started, Placement startedPlacement) {
        game = started;
        placement = startedPlacement;
        cells = new BlockCells(startedPlacement);
        shapesSent = 0;
        warned = false;
        ownerSent = false;
        COLLISION.clear();
    }

    /** How many cells the game's regions over its column x, z cover, for the client run; 0 with no game. */
    static long cellsOver(int x, int z) {
        return cells == null ? 0 : cells.cellsOver(x, z);
    }

    /** Forgets the game, at every ending. The game's own bodies go with its process. */
    static void clear() {
        game = null;
        placement = null;
        cells = null;
        COLLISION.clear();
    }

    static void tick(ClientLevel level, LocalPlayer player) {
        if (game == null || placement == null || cells == null) {
            return;
        }
        // Held back while the game reads too slowly, as at a breakpoint. Nothing is lost: the next scan and OWNER compare with what went.
        if (!game.backlogged()) {
            send(level, player);
        }
        // After the lead went out, so the next tick's move meets the bodies where they are now.
        COLLISION.update(GameObjectRenderer.objects());
    }

    /** The new shapes and the cells that changed since the last send, then the Owner's box and lead when they moved. */
    private static void send(ClientLevel level, LocalPlayer player) {
        cells.take(game.regions());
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
            game.send(GameMessages.encodeBlockShapes(shapes, shapesSent));
            shapesSent = shapes.size();
        }
        if (cells.changeCount() > 0) {
            cellsMessage = GameMessages.encodeBlockCells(cellsMessage, cells.changes(), cells.changeCount());
            game.send(cellsMessage);
        }
        sendOwner(player);
    }

    /** Has the next tick read the block at {@code pos}, which changed in the client's world. */
    static void blockChanged(BlockPos pos) {
        if (cells != null) {
            cells.markDirty(pos.getX(), pos.getY(), pos.getZ());
        }
    }

    /** Has the next tick read every block of the regions, after a chunk came or went with no block change of its own. */
    static void chunkChanged() {
        if (cells != null) {
            cells.markAllDirty();
        }
    }

    /**
     * The Owner's movement this tick, changed so it ends out of the game's bodies, steps onto their low edges and rides the one it
     * stands on. Minecraft clips what this gives against blocks. A new Vec3 only when the bodies changed the movement.
     */
    static Vec3 collide(LocalPlayer player, Vec3 movement) {
        if (placement == null) {
            return movement;
        }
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
        COLLISION.adjust(MOVING_BOX, MOVE, player.onGround(), player.maxUpStep());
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
    static boolean standsOn(LocalPlayer player, double dx, double dz, float height) {
        if (placement == null) {
            return false;
        }
        AABB box = player.getBoundingBox();
        EDGE_BOX[0] = box.minX + dx;
        EDGE_BOX[1] = box.minY - height - 1.0E-5F;
        EDGE_BOX[2] = box.minZ + dz;
        EDGE_BOX[3] = box.maxX + dx;
        EDGE_BOX[4] = box.minY;
        EDGE_BOX[5] = box.maxZ + dz;
        placement.boxToGame(EDGE_BOX);
        return COLLISION.overlaps(EDGE_BOX);
    }

    /**
     * The Owner's box in the game and where its body goes, sent when either changed. A dead or spectating Owner has no body there.
     */
    private static void sendOwner(LocalPlayer player) {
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
            OWNER_LEAD[i] = (OWNER_BOX[i] + OWNER_BOX[3 + i]) / 2 + COLLISION.lead[i];
        }
        if (ownerSent && present == ownerPresent && Arrays.equals(OWNER_BOX, SENT_OWNER_BOX)
                && Arrays.equals(OWNER_LEAD, SENT_OWNER_LEAD)) {
            return;
        }
        ownerSent = true;
        ownerPresent = present;
        System.arraycopy(OWNER_BOX, 0, SENT_OWNER_BOX, 0, 6);
        System.arraycopy(OWNER_LEAD, 0, SENT_OWNER_LEAD, 0, 3);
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
