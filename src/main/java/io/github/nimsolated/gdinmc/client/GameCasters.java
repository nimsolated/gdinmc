package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.game.SolidShell;
import java.nio.ByteBuffer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Sends one running game Minecraft's full cubes round the camera that have an open side, so the game's lights throw the blocks'
 * shadows on the game, while the game asks for them. It scans again when the box moves or a block or chunk in it changes, at most
 * {@link #SCANS_A_SECOND} times a second. Main thread only.
 */
final class GameCasters {

    private static final Logger LOGGER = LogUtils.getLogger();
    /** [P] A scan reads up to {@link SolidShell#CELLS} cells, so changes that come faster wait for the next one. */
    private static final int SCANS_A_SECOND = 4;
    private static final long NANOS_BETWEEN_SCANS = 1_000_000_000L / SCANS_A_SECOND;
    /** Shared by every game, which scan one after another on the main thread and send what they found at once. */
    private static final SolidShell SHELL = new SolidShell();
    private static final LevelCells CELLS = new LevelCells();
    /** Reused by every scan, so a scan allocates nothing once it has grown. A send copies it. */
    private static ByteBuffer cubesMessage = ByteBuffer.allocate(0);

    private final GameLink.Game game;
    private final Placement placement;
    /** Whether the game holds the cubes of the box at the origin below. */
    private boolean sent;
    /** Whether a block or chunk in that box changed since. */
    private boolean changed;
    private int originX;
    private int originY;
    private int originZ;
    private long lastScan;
    private boolean warned;

    GameCasters(GameLink.Game game, Placement placement) {
        this.game = game;
        this.placement = placement;
        lastScan = System.nanoTime() - NANOS_BETWEEN_SCANS;
    }

    void tick(ClientLevel level, Vec3 camera) {
        if (!game.castersAsked()) {
            // The game drops its cubes when it stops asking, so it gets them all again when it asks again.
            sent = false;
            return;
        }
        int x = SolidShell.originOf(camera.x, SolidShell.WIDTH);
        int y = SolidShell.originOf(camera.y, SolidShell.HEIGHT);
        int z = SolidShell.originOf(camera.z, SolidShell.WIDTH);
        if (sent && !changed && x == originX && y == originY && z == originZ) {
            return;
        }
        long now = System.nanoTime();
        // Held back while the game reads too slowly, as at a breakpoint: the next tick scans what is there then.
        if (now - lastScan < NANOS_BETWEEN_SCANS || game.backlogged()) {
            return;
        }
        lastScan = now;
        sent = true;
        changed = false;
        originX = x;
        originY = y;
        originZ = z;
        CELLS.level = level;
        SHELL.scan(x, y, z, CELLS);
        CELLS.forget();
        long scanned = System.nanoTime();
        cubesMessage = GameMessages.encodeCasterCubes(cubesMessage, SHELL.cubes(), SHELL.count(), placement);
        game.send(cubesMessage);
        LOGGER.debug("Sent a game {} cubes that cast its shadows, from a scan of {} ms", SHELL.count(), (scanned - now) / 10_000 / 100.0);
        if (SHELL.cut() && !warned) {
            warned = true;
            LOGGER.warn("More than {} of Minecraft's cubes round the camera have an open side, so the lowest of them cast no shadows in the game",
                    SolidShell.MAX_CUBES);
        }
    }

    /** Has the next tick scan again if the block at {@code pos}, which changed in the client's world, is in the box. */
    void blockChanged(BlockPos pos) {
        // A block outside counts as solid for the box's cubes whatever it is, so it changes none of them.
        if (pos.getX() >= originX && pos.getX() < originX + SolidShell.WIDTH && pos.getY() >= originY
                && pos.getY() < originY + SolidShell.HEIGHT && pos.getZ() >= originZ && pos.getZ() < originZ + SolidShell.WIDTH) {
            changed = true;
        }
    }

    /** Has the next tick scan again if the chunk at {@code chunkX}, {@code chunkZ}, which came or went, overlaps the box. */
    void chunkChanged(int chunkX, int chunkZ) {
        int x = SectionPos.sectionToBlockCoord(chunkX);
        int z = SectionPos.sectionToBlockCoord(chunkZ);
        if (x + SectionPos.SECTION_SIZE > originX && x < originX + SolidShell.WIDTH && z + SectionPos.SECTION_SIZE > originZ
                && z < originZ + SolidShell.WIDTH) {
            changed = true;
        }
    }

    /** Has the next tick scan again, after the client dropped chunks with no unload. */
    void chunksChanged() {
        changed = true;
    }

    /**
     * Reads the client's copy of the world for a scan, which walks x fastest, so it keeps the last column's chunk. A cell in a chunk
     * that is not loaded, or above or below the world, holds no cube.
     */
    private static final class LevelCells implements SolidShell.Cells {

        private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        private @Nullable ClientLevel level;
        private @Nullable LevelChunk chunk;
        private boolean read;
        private int chunkX;
        private int chunkZ;

        @Override
        public boolean solid(int x, int y, int z) {
            if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) {
                return false;
            }
            int columnX = SectionPos.blockToSectionCoord(x);
            int columnZ = SectionPos.blockToSectionCoord(z);
            if (!read || columnX != chunkX || columnZ != chunkZ) {
                chunk = level.getChunkSource().getChunk(columnX, columnZ, false);
                read = true;
                chunkX = columnX;
                chunkZ = columnZ;
            }
            return chunk != null && chunk.getBlockState(pos.set(x, y, z)).isSolidRender(level, pos);
        }

        void forget() {
            level = null;
            chunk = null;
            read = false;
        }
    }
}
