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
 * collision shape it was last sent. {@link #scan} reads every cell of the regions once a tick and keeps what changed since the last
 * scan for the caller to send, so placed and broken blocks, chunk loads and chunk unloads all take the one path. A cell whose shape is
 * the same object as last time is unchanged and costs nothing. Shapes go to the game once each, interned by their box list. Main
 * thread only, but for {@link Regions}.
 */
public final class BlockCells {

    /** shortcut: every tick reads every cell of the regions, up to this many; move to block change hooks if a profile shows the scan. */
    public static final int MAX_BLOCK_CELLS = 32768;

    /** Reads the world, in the world's block coordinates. */
    public interface Reader {
        /** Gets the column at x, z ready to read, and tells whether it is loaded. An unloaded column reads as air. */
        boolean column(int x, int z);

        /** The collision shape at x, y, z of the column, compared by identity; null for none. */
        @Nullable Object shape(int x, int y, int z);

        /** The boxes of a shape, min x, y, z then max x, y, z each, in its block's space, where the block is 0 to 1. */
        double[] boxes(Object shape);
    }

    private final Placement placement;
    /** The cells holding a block, by position. {@link #probe} looks a position up without allocating. */
    private final Map<Cell, Cell> kept = new HashMap<>();
    /** The same cells in a list, so the scan's sweep walks them without an iterator. */
    private final List<Cell> keptList = new ArrayList<>();
    private final Cell probe = new Cell();
    private final Map<BoxList, Integer> shapeIds = new HashMap<>();
    /** Per shape id, its boxes in its cell's space on the game's axes. */
    private final List<double[]> shapes = new ArrayList<>();
    private final double[] region = new double[6];
    private int[] regions = new int[0];
    private int regionCount;
    /** Per change since the scan began: the game's cell x, y, z and its shape id or {@link GameMessages#NO_BLOCK}. */
    private int[] changes = new int[64];
    private int changeCount;
    private int scans;

    public BlockCells(Placement placement) {
        this.placement = placement;
    }

    /** Takes the game's latest regions, if new ones came since the last call. */
    public void take(Regions latest) {
        synchronized (latest) {
            if (!latest.fresh) {
                return;
            }
            if (regions.length < latest.count * GameMessages.REGION_INTS) {
                regions = new int[latest.boxes.length];
            }
            System.arraycopy(latest.boxes, 0, regions, 0, latest.count * GameMessages.REGION_INTS);
            regionCount = latest.count;
            latest.fresh = false;
        }
    }

    /**
     * Reads every cell of the regions and notes what changed since the last scan; a cell that left every region is removed. Returns
     * false when it stopped at {@link #MAX_BLOCK_CELLS}, which leaves the cells past it out.
     */
    public boolean scan(Reader reader) {
        scans++;
        changeCount = 0;
        int read = 0;
        for (int r = 0; r < regionCount; r++) {
            int at = r * GameMessages.REGION_INTS;
            for (int i = 0; i < 6; i++) {
                region[i] = regions[at + i];
            }
            placement.boxToWorld(region);
            int x0 = (int) region[0];
            int y0 = (int) region[1];
            int z0 = (int) region[2];
            int x1 = (int) region[3];
            int y1 = (int) region[4];
            int z1 = (int) region[5];
            // An empty axis would loop the other two without reading a cell, so past the cap.
            if (x0 >= x1 || y0 >= y1 || z0 >= z1) {
                continue;
            }
            for (int x = x0; x < x1; x++) {
                for (int z = z0; z < z1; z++) {
                    boolean loaded = reader.column(x, z);
                    for (int y = y0; y < y1; y++) {
                        if (read++ == MAX_BLOCK_CELLS) {
                            sweep();
                            return false;
                        }
                        visit(x, y, z, loaded ? reader.shape(x, y, z) : null, reader);
                    }
                }
            }
        }
        sweep();
        return true;
    }

    /** The changes the last scan found: the game's cell x, y, z then a shape id or {@link GameMessages#NO_BLOCK}, 4 ints each. */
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

    /** How many cells the regions over the game's column x, z cover, a cell in two regions twice, as the cap counts. For the client run. */
    public long cellsOver(int x, int z) {
        long cells = 0;
        for (int at = 0; at < regionCount * GameMessages.REGION_INTS; at += GameMessages.REGION_INTS) {
            if (regions[at] <= x && x < regions[at + 3] && regions[at + 2] <= z && z < regions[at + 5]) {
                cells += (long) (regions[at + 3] - regions[at]) * (regions[at + 4] - regions[at + 1]) * (regions[at + 5] - regions[at + 2]);
            }
        }
        return cells;
    }

    private void visit(int x, int y, int z, @Nullable Object shape, Reader reader) {
        Cell cell = kept.get(probe.at(x, y, z));
        if (cell != null) {
            // A cell in two regions is read twice in one scan.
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
        cell.index = keptList.size();
        kept.put(cell, cell);
        keptList.add(cell);
        change(cell, id);
    }

    /** Removes the cells this scan did not read: they left every region, or lay past the cap. */
    private void sweep() {
        for (int i = keptList.size() - 1; i >= 0; i--) {
            Cell cell = keptList.get(i);
            if (cell.scan != scans) {
                remove(cell);
            }
        }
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
        placement.blockToGame(cell.x, cell.y, cell.z, changes, at);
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
    }
}
