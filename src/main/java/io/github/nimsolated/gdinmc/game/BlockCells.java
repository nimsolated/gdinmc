package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jetbrains.annotations.Nullable;

/**
 * The world's blocks as the running game knows them (ADR 0006): the cells inside the regions the game asks for, each with the
 * collision shape it was last sent. {@link #scan} reads only what can have changed since the last scan: the cells marked dirty by
 * block changes, the cells a region newly covers past its old box of the same key, and the few whose block changes shape by itself, and
 * keeps what changed for the
 * caller to send. A chunk load or unload reads the regions' cells in that chunk's columns again. A cell whose shape is the same object as
 * last time is unchanged and costs nothing. Shapes go to the game once each, interned by their box list. Main thread only, but for {@link Regions}.
 */
public final class BlockCells {

    /**
     * The most cells the regions cover inside the world's height: whole regions while they fit, the first that does not cut to whole x
     * slices, none after.
     */
    public static final int MAX_BLOCK_CELLS = 32768;

    /** The most chunks a scan reads one by one; past them it reads every cell, as a chunk load near the Owner every tick does not need. */
    static final int MAX_DIRTY_CHUNKS = 64;

    /** Reads the world, in the world's block coordinates. */
    public interface Reader {
        /** Gets the column at x, z ready to read, and tells whether it is loaded. An unloaded column reads as air. */
        boolean column(int x, int z);

        /** The collision shape at x, y, z of the column, compared by identity; null for none. */
        @Nullable Object shape(int x, int y, int z);

        /** Whether the block {@link #shape} last read can change its shape with no block change, as a moving piston does. */
        boolean volatileShape();

        /** The boxes of a shape, min x, y, z then max x, y, z each, in its block's space, where the block is 0 to 1. */
        double[] boxes(Object shape);

        /** The lowest y a block can have in the world. */
        int minBuildHeight();

        /** One past the highest y a block can have in the world. */
        int maxBuildHeight();
    }

    private final Placement placement;
    /** Where the cells' corner sits in the game's space, so a box there can be compared with the regions. */
    private final double[] cellOrigin;
    /** The cells holding a block, by position. {@link #probe} looks a position up without allocating. */
    private final Map<Cell, Cell> kept = new HashMap<>();
    /** The same cells in a list, so a sweep walks them without an iterator. */
    private final List<Cell> keptList = new ArrayList<>();
    private final Cell probe = new Cell();
    private final Map<BoxList, Integer> shapeIds = new HashMap<>();
    /** Per shape id, its boxes in its cell's space on the game's axes. */
    private final List<double[]> shapes = new ArrayList<>();
    private final double[] region = new double[6];
    /** The game's regions as last taken, in cells, and whether the next scan has yet to see them. */
    private int[] regions = new int[0];
    private int regionCount;
    private boolean regionsMoved;
    /** The regions as the world's block boxes, min x, y, z then max x, y, z each, cut to the cap; then the same before they moved. */
    private int[] boxes = new int[0];
    private int boxCount;
    private int[] oldBoxes = new int[0];
    private int oldBoxCount;
    /** Each box's key, then the old boxes' keys; per box the old box of its key or -1, and per old box the box of its key or -1. */
    private int[] keys = new int[0];
    private int[] oldKeys = new int[0];
    private int[] oldOf = new int[0];
    private int[] newOf = new int[0];
    private boolean cut;
    /** The world's blocks changed since the last scan, x, y, z each; past {@link #MAX_BLOCK_CELLS} of them, every cell is. */
    private int[] dirty = new int[3 * 64];
    private int dirtyCount;
    /** The chunks loaded or unloaded since the last scan, x then z each. */
    private final int[] dirtyChunks = new int[2 * MAX_DIRTY_CHUNKS];
    private int dirtyChunkCount;
    private boolean allDirty;
    /** Cells read while their block could change shape by itself, x, y, z each, read again every scan until it cannot. */
    private int[] volatiles = new int[3 * 8];
    private int volatileCount;
    /** Per change since the scan began: the cell x, y, z and its shape id or {@link GameMessages#NO_BLOCK}. */
    private int[] changes = new int[64];
    private int changeCount;
    private int scans;

    public BlockCells(Placement placement) {
        this.placement = placement;
        cellOrigin = placement.cellOrigin();
    }

    /** Takes the game's latest regions, if new ones came since the last call, and says whether they did. */
    public boolean take(Regions latest) {
        synchronized (latest) {
            if (!latest.fresh) {
                return false;
            }
            if (regions.length < latest.count * GameMessages.REGION_INTS) {
                regions = new int[latest.boxes.length];
            }
            System.arraycopy(latest.boxes, 0, regions, 0, latest.count * GameMessages.REGION_INTS);
            regionCount = latest.count;
            latest.fresh = false;
            regionsMoved = true;
            return true;
        }
    }

    /** Notes that the world's block at x, y, z changed, for the next scan to read if a region covers it. */
    public void markDirty(int x, int y, int z) {
        if (allDirty) {
            return;
        }
        if (dirtyCount == MAX_BLOCK_CELLS) {
            markAllDirty();
            return;
        }
        if (dirty.length < (dirtyCount + 1) * 3) {
            dirty = Arrays.copyOf(dirty, dirty.length * 2);
        }
        dirty[dirtyCount * 3] = x;
        dirty[dirtyCount * 3 + 1] = y;
        dirty[dirtyCount * 3 + 2] = z;
        dirtyCount++;
    }

    /** Has the next scan read the regions' cells in the chunk at {@code chunkX}, {@code chunkZ}, which loaded or unloaded. */
    public void markChunkDirty(int chunkX, int chunkZ) {
        if (allDirty) {
            return;
        }
        for (int i = 0; i < dirtyChunkCount; i++) {
            if (dirtyChunks[i * 2] == chunkX && dirtyChunks[i * 2 + 1] == chunkZ) {
                return;
            }
        }
        if (dirtyChunkCount == MAX_DIRTY_CHUNKS) {
            markAllDirty();
            return;
        }
        dirtyChunks[dirtyChunkCount * 2] = chunkX;
        dirtyChunks[dirtyChunkCount * 2 + 1] = chunkZ;
        dirtyChunkCount++;
    }

    /** Has the next scan read every cell of the regions, as after the view radius changed and dropped chunks with no unload. */
    public void markAllDirty() {
        allDirty = true;
        dirtyCount = 0;
        dirtyChunkCount = 0;
    }

    /**
     * Reads the cells that can have changed since the last scan and notes what did; a cell that left every region is removed. Returns
     * false while the regions cover more than {@link #MAX_BLOCK_CELLS}, which leaves the cells past the cut out.
     */
    public boolean scan(Reader reader) {
        scans++;
        changeCount = 0;
        boolean moved = regionsMoved;
        if (moved) {
            regionsMoved = false;
            cutRegions(reader.minBuildHeight(), reader.maxBuildHeight());
        }
        // First, so a cell the reads below add is not read twice.
        readVolatiles(reader);
        if (allDirty) {
            allDirty = false;
            for (int r = 0; r < boxCount; r++) {
                int at = r * 6;
                readBox(boxes[at], boxes[at + 1], boxes[at + 2], boxes[at + 3], boxes[at + 4], boxes[at + 5], r, false, reader);
            }
            for (int i = keptList.size() - 1; i >= 0; i--) {
                Cell cell = keptList.get(i);
                if (cell.scan != scans) {
                    remove(cell);
                }
            }
            return !cut;
        }
        if (moved) {
            for (int i = keptList.size() - 1; i >= 0; i--) {
                Cell cell = keptList.get(i);
                // The cell's old box, moved to its new index, holds it unless that box moved away from it.
                cell.region = regionOf(cell.x, cell.y, cell.z, cell.region < oldBoxCount ? newOf[cell.region] : -1);
                if (cell.region < 0) {
                    remove(cell);
                }
            }
            for (int r = 0; r < boxCount; r++) {
                readNewCells(r, reader);
            }
        }
        for (int c = 0; c < dirtyChunkCount; c++) {
            readChunk(dirtyChunks[c * 2], dirtyChunks[c * 2 + 1], reader);
        }
        dirtyChunkCount = 0;
        for (int i = 0; i < dirtyCount; i++) {
            int x = dirty[i * 3];
            int y = dirty[i * 3 + 1];
            int z = dirty[i * 3 + 2];
            int r = regionOf(x, y, z, -1);
            if (r >= 0 && read(x, y, z, reader.column(x, z), r, reader)) {
                noteVolatile(x, y, z);
            }
        }
        dirtyCount = 0;
        return !cut;
    }

    /** The changes the last scan found: the cell x, y, z then a shape id or {@link GameMessages#NO_BLOCK}, 4 ints each. */
    public int[] changes() {
        return changes;
    }

    public int changeCount() {
        return changeCount;
    }

    /** Every shape so far, by id: its boxes in its cell's space on the game's axes. A shape keeps its id for the whole game. */
    public List<double[]> shapes() {
        return shapes;
    }

    /** How many cells hold a block now. */
    public int size() {
        return keptList.size();
    }

    /**
     * Whether {@code box}, min x, y, z then max x, y, z in the game's space, touches a region the game last asked for, so a Minecraft
     * Entity there gets a body where blocks are solid. Faces that meet count.
     */
    public boolean touches(double[] box) {
        // In cells, as the regions are.
        double minX = box[0] - cellOrigin[0];
        double minY = box[1] - cellOrigin[1];
        double minZ = box[2] - cellOrigin[2];
        double maxX = box[3] - cellOrigin[0];
        double maxY = box[4] - cellOrigin[1];
        double maxZ = box[5] - cellOrigin[2];
        // shortcut: the regions as asked, not cut to MAX_BLOCK_CELLS, so past the cap a body can stand where no block is solid; test
        // the cut boxes if a game hits the cap.
        for (int at = 0; at < regionCount * GameMessages.REGION_INTS; at += GameMessages.REGION_INTS) {
            if (minX <= regions[at + 3] && regions[at] <= maxX && minY <= regions[at + 4] && regions[at + 1] <= maxY
                    && minZ <= regions[at + 5] && regions[at + 2] <= maxZ) {
                return true;
            }
        }
        return false;
    }

    /**
     * Turns the taken regions into the world's boxes between {@code minY} and {@code maxY}, keeping those of the last scan to tell which
     * cells are new, and matches each box to the old box of its key.
     */
    private void cutRegions(int minY, int maxY) {
        int[] spare = oldBoxes;
        oldBoxes = boxes;
        oldBoxCount = boxCount;
        // Sized as the regions are, which only grow, so a count that rises by one does not allocate each time.
        int capacity = regions.length / GameMessages.REGION_INTS;
        boxes = spare.length < regionCount * 6 ? new int[capacity * 6] : spare;
        int[] spareKeys = oldKeys;
        oldKeys = keys;
        keys = spareKeys.length < regionCount ? new int[capacity] : spareKeys;
        boxCount = regionCount;
        cut = false;
        long room = MAX_BLOCK_CELLS;
        for (int r = 0; r < regionCount; r++) {
            int at = r * GameMessages.REGION_INTS;
            for (int i = 0; i < 6; i++) {
                region[i] = regions[at + i];
            }
            placement.cellsToWorld(region);
            int box = r * 6;
            for (int i = 0; i < 6; i++) {
                boxes[box + i] = (int) region[i];
            }
            // No block is above or below the world, so a body that fell out of it takes none of the cap from the others.
            boxes[box + 1] = Math.max(boxes[box + 1], minY);
            boxes[box + 4] = Math.min(boxes[box + 4], maxY);
            long slice = extent(boxes[box + 1], boxes[box + 4]) * extent(boxes[box + 2], boxes[box + 5]);
            long width = extent(boxes[box], boxes[box + 3]);
            if (slice * width > room) {
                cut = true;
                // Whole x slices, so the cells past the cut leave a flat face and not a ragged column.
                boxes[box + 3] = boxes[box] + (int) (room / slice);
                room = 0;
            } else {
                room -= slice * width;
            }
            keys[r] = regions[at + 6];
        }
        matchOldBoxes();
    }

    /**
     * Fills {@link #oldOf} and {@link #newOf}. A body that comes or goes shifts every box after it by one, so each box first tries the old
     * box its last match's shift points at, and only then looks through them all. Two boxes of one key match the first unmatched.
     */
    private void matchOldBoxes() {
        if (oldOf.length < boxCount) {
            oldOf = new int[keys.length];
        }
        if (newOf.length < oldBoxCount) {
            newOf = new int[oldKeys.length];
        }
        Arrays.fill(newOf, 0, oldBoxCount, -1);
        int shift = 0;
        for (int r = 0; r < boxCount; r++) {
            int old = r + shift;
            if (old >= oldBoxCount || oldKeys[old] != keys[r] || newOf[old] >= 0) {
                old = -1;
                for (int j = 0; j < oldBoxCount; j++) {
                    if (oldKeys[j] == keys[r] && newOf[j] < 0) {
                        old = j;
                        break;
                    }
                }
            }
            oldOf[r] = old;
            if (old >= 0) {
                newOf[old] = r;
                shift = old - r;
            }
        }
    }

    /** A box's size on one axis, held under one past the cap, so a body flung far asks for no more than the cap. */
    private static long extent(int low, int high) {
        return Math.min(Math.max(0L, (long) high - low), MAX_BLOCK_CELLS + 1L);
    }

    /** Reads the cells of region {@code r} that its old box did not cover: up to six slabs, or the whole box when it is new. */
    private void readNewCells(int r, Reader reader) {
        int at = r * 6;
        int old = oldOf[r] * 6;
        int x0 = boxes[at];
        int y0 = boxes[at + 1];
        int z0 = boxes[at + 2];
        int x1 = boxes[at + 3];
        int y1 = boxes[at + 4];
        int z1 = boxes[at + 5];
        if (old < 0) {
            readBox(x0, y0, z0, x1, y1, z1, r, true, reader);
            return;
        }
        // The part the old box shares with the new one; the slabs around it are new.
        int ix0 = Math.max(x0, oldBoxes[old]);
        int iy0 = Math.max(y0, oldBoxes[old + 1]);
        int iz0 = Math.max(z0, oldBoxes[old + 2]);
        int ix1 = Math.min(x1, oldBoxes[old + 3]);
        int iy1 = Math.min(y1, oldBoxes[old + 4]);
        int iz1 = Math.min(z1, oldBoxes[old + 5]);
        if (ix0 >= ix1 || iy0 >= iy1 || iz0 >= iz1) {
            readBox(x0, y0, z0, x1, y1, z1, r, true, reader);
            return;
        }
        readBox(x0, y0, z0, ix0, y1, z1, r, true, reader);
        readBox(ix1, y0, z0, x1, y1, z1, r, true, reader);
        readBox(ix0, y0, z0, ix1, iy0, z1, r, true, reader);
        readBox(ix0, iy1, z0, ix1, y1, z1, r, true, reader);
        readBox(ix0, iy0, z0, ix1, iy1, iz0, r, true, reader);
        readBox(ix0, iy0, iz1, ix1, iy1, z1, r, true, reader);
    }

    /** Reads every cell of the regions in the chunk's 16 by 16 columns: a load adds its blocks, an unload removes them. */
    private void readChunk(int chunkX, int chunkZ, Reader reader) {
        int x0 = chunkX * 16;
        int z0 = chunkZ * 16;
        for (int r = 0; r < boxCount; r++) {
            int at = r * 6;
            readBox(Math.max(boxes[at], x0), boxes[at + 1], Math.max(boxes[at + 2], z0), Math.min(boxes[at + 3], x0 + 16), boxes[at + 4],
                    Math.min(boxes[at + 5], z0 + 16), r, false, reader);
        }
    }

    /** Reads every cell of a box in region {@code r}, but those holding a block when {@code skipKept}: their changes are marked dirty. */
    private void readBox(int x0, int y0, int z0, int x1, int y1, int z1, int r, boolean skipKept, Reader reader) {
        if (x0 >= x1 || y0 >= y1 || z0 >= z1) {
            return;
        }
        for (int x = x0; x < x1; x++) {
            for (int z = z0; z < z1; z++) {
                boolean loaded = reader.column(x, z);
                for (int y = y0; y < y1; y++) {
                    if (skipKept && kept.containsKey(probe.at(x, y, z))) {
                        continue;
                    }
                    if (read(x, y, z, loaded, r, reader)) {
                        noteVolatile(x, y, z);
                    }
                }
            }
        }
    }

    /** Reads the cells whose block can change shape by itself, and forgets those whose block no longer can or that left the regions. */
    private void readVolatiles(Reader reader) {
        int left = 0;
        for (int i = 0; i < volatileCount; i++) {
            int x = volatiles[i * 3];
            int y = volatiles[i * 3 + 1];
            int z = volatiles[i * 3 + 2];
            int r = regionOf(x, y, z, -1);
            if (r >= 0 && read(x, y, z, reader.column(x, z), r, reader)) {
                volatiles[left * 3] = x;
                volatiles[left * 3 + 1] = y;
                volatiles[left * 3 + 2] = z;
                left++;
            }
        }
        volatileCount = left;
    }

    private void noteVolatile(int x, int y, int z) {
        for (int i = 0; i < volatileCount; i++) {
            if (volatiles[i * 3] == x && volatiles[i * 3 + 1] == y && volatiles[i * 3 + 2] == z) {
                return;
            }
        }
        if (volatiles.length < (volatileCount + 1) * 3) {
            volatiles = Arrays.copyOf(volatiles, volatiles.length * 2);
        }
        volatiles[volatileCount * 3] = x;
        volatiles[volatileCount * 3 + 1] = y;
        volatiles[volatileCount * 3 + 2] = z;
        volatileCount++;
    }

    /** The first region whose box holds the block, trying {@code hint} first, or -1. */
    private int regionOf(int x, int y, int z, int hint) {
        if (hint >= 0 && hint < boxCount && holds(hint, x, y, z)) {
            return hint;
        }
        for (int r = 0; r < boxCount; r++) {
            if (holds(r, x, y, z)) {
                return r;
            }
        }
        return -1;
    }

    private boolean holds(int r, int x, int y, int z) {
        int at = r * 6;
        return x >= boxes[at] && y >= boxes[at + 1] && z >= boxes[at + 2] && x < boxes[at + 3] && y < boxes[at + 4] && z < boxes[at + 5];
    }

    /** Reads one cell of region {@code r} and notes a change, and tells whether its block can change shape by itself. */
    private boolean read(int x, int y, int z, boolean loaded, int r, Reader reader) {
        Object shape = loaded ? reader.shape(x, y, z) : null;
        boolean volatileShape = loaded && reader.volatileShape();
        visit(x, y, z, shape, r, reader);
        return volatileShape;
    }

    private void visit(int x, int y, int z, @Nullable Object shape, int r, Reader reader) {
        Cell cell = kept.get(probe.at(x, y, z));
        if (cell != null) {
            cell.region = r;
            // A cell can be read twice in one scan, as when it is both dirty and newly covered.
            if (cell.scan == scans || cell.shape == shape) {
                cell.scan = scans;
                return;
            }
            int id = shape == null ? GameMessages.NO_BLOCK : intern(shape, reader);
            if (id == GameMessages.NO_BLOCK) {
                remove(cell);
                return;
            }
            cell.scan = scans;
            cell.shape = shape;
            if (cell.shapeId != id) {
                cell.shapeId = id;
                change(cell, id);
            }
            return;
        }
        int id = shape == null ? GameMessages.NO_BLOCK : intern(shape, reader);
        if (id == GameMessages.NO_BLOCK) {
            return;
        }
        cell = new Cell().at(x, y, z);
        cell.scan = scans;
        cell.shape = shape;
        cell.shapeId = id;
        cell.region = r;
        cell.index = keptList.size();
        kept.put(cell, cell);
        keptList.add(cell);
        change(cell, id);
    }

    private void remove(Cell cell) {
        kept.remove(cell);
        Cell last = keptList.removeLast();
        if (last != cell) {
            keptList.set(cell.index, last);
            last.index = cell.index;
        }
        change(cell, GameMessages.NO_BLOCK);
    }

    private void change(Cell cell, int shapeId) {
        if (changes.length < (changeCount + 1) * GameMessages.CELL_INTS) {
            changes = Arrays.copyOf(changes, changes.length * 2);
        }
        int at = changeCount * GameMessages.CELL_INTS;
        placement.blockToCell(cell.x, cell.y, cell.z, changes, at);
        changes[at + 3] = shapeId;
        changeCount++;
    }

    /** The id of a shape's box list, turned to the game's axes, or {@link GameMessages#NO_BLOCK} for a shape with no box. */
    private int intern(Object shape, Reader reader) {
        double[] boxes = reader.boxes(shape);
        if (boxes.length == 0) {
            return GameMessages.NO_BLOCK;
        }
        placement.turnInBlock(boxes);
        return shapeIds.computeIfAbsent(new BoxList(boxes), key -> {
            shapes.add(key.boxes());
            return shapes.size() - 1;
        });
    }

    /** A block's position in the world, and what the game was last told about it. Equal by position, so it is its own map key. */
    private static final class Cell {
        private int x;
        private int y;
        private int z;
        private @Nullable Object shape;
        private int shapeId;
        /** The scan that last read it. */
        private int scan;
        /** A region that holds it, tried first when the regions move. */
        private int region;
        /** Where it sits in the kept list. */
        private int index;

        Cell at(int atX, int atY, int atZ) {
            x = atX;
            y = atY;
            z = atZ;
            return this;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Cell cell && cell.x == x && cell.y == y && cell.z == z;
        }

        @Override
        public int hashCode() {
            return (x * 31 + y) * 31 + z;
        }
    }

    /** Equal by content, so blocks of the same shape share one id. */
    private record BoxList(double[] boxes) {
        @Override
        public boolean equals(Object other) {
            return other instanceof BoxList list && Arrays.equals(boxes, list.boxes);
        }

        @Override
        public int hashCode() {
            return Arrays.hashCode(boxes);
        }
    }

    /** The game's latest BLOCK_REGIONS, from the reader thread to the client tick. Only the latest counts. */
    public static final class Regions {

        private int[] boxes = new int[0];
        private int count;
        private boolean fresh;

        /** Called by the reader thread with a BLOCK_REGIONS payload. The boxes grow and never shrink, so a read allocates nothing. */
        public synchronized void add(ByteBuffer payload) throws ProtocolException {
            int regions = GameMessages.regionCount(payload);
            if (boxes.length < regions * GameMessages.REGION_INTS) {
                boxes = new int[regions * GameMessages.REGION_INTS];
            }
            GameMessages.decodeRegions(payload, regions, boxes);
            count = regions;
            fresh = true;
        }

        /** Whether regions came that the client tick has not taken yet. */
        public synchronized boolean fresh() {
            return fresh;
        }
    }
}
