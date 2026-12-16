package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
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
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Makes the world's blocks solid in the running game and gives the Owner a body there (ADR 0006). Each client tick it reads the
 * blocks in the regions the game asked for, sends the new shapes and the cells that changed, then the Owner's box when it moved.
 * Main thread only.
 */
final class GameBlocks {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final LevelReader READER = new LevelReader();
    private static final double[] OWNER_BOX = new double[6];
    private static final double[] SENT_OWNER_BOX = new double[6];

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
    }

    /** Forgets the game, at every ending. The game's own bodies go with its process. */
    static void clear() {
        game = null;
        placement = null;
        cells = null;
    }

    static void tick(ClientLevel level, LocalPlayer player) {
        if (game == null || placement == null || cells == null) {
            return;
        }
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

    /** The Owner's box in the game, sent when it changed. A dead or spectating Owner has no body there. */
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
        if (ownerSent && present == ownerPresent && Arrays.equals(OWNER_BOX, SENT_OWNER_BOX)) {
            return;
        }
        ownerSent = true;
        ownerPresent = present;
        System.arraycopy(OWNER_BOX, 0, SENT_OWNER_BOX, 0, 6);
        ownerMessage = GameMessages.encodeOwner(ownerMessage, present, OWNER_BOX);
        game.send(ownerMessage);
    }

    /** Reads the client's copy of the world. A column whose chunk is not loaded reads as air. */
    private static final class LevelReader implements BlockCells.Reader {

        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private @Nullable ClientLevel level;
        private @Nullable LevelChunk chunk;

        @Override
        public boolean column(int x, int z) {
            chunk = level.getChunkSource().getChunk(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), false);
            return chunk != null;
        }

        @Override
        public @Nullable Object shape(int x, int y, int z) {
            BlockState state = chunk.getBlockState(pos.set(x, y, z));
            if (state.isAir()) {
                return null;
            }
            VoxelShape shape = state.getCollisionShape(level, pos);
            return shape.isEmpty() ? null : shape;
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
