package io.github.nimsolated.gdinmc.collision;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Body;
import io.github.nimsolated.gdinmc.game.GameMessages.BodyShape;
import io.github.nimsolated.gdinmc.game.GameObjects;
import java.util.Arrays;

/**
 * Makes the game's bodies solid for the Owner, in the game's space. Each tick {@link #update} takes the bodies' shapes and where
 * they are now; {@link #adjust} then changes the Owner's movement before Minecraft clips it against blocks. The movement goes in
 * substeps short enough that the box cannot cross half of itself, and after each the box is pushed out of whatever it overlaps,
 * so a body that moved into the Owner pushes it too. Coming down, the box lands on a top rather than sinking in, so the push does
 * not take feet near the top's edge off it. A surface flat enough to walk on pushes straight up, so the Owner does not
 * slide down a ramp; a steeper one pushes level, so the Owner cannot climb it. A low edge that cuts a move on the ground is
 * stepped onto, as Minecraft steps onto a slab. Before all that, the body stood on last tick carries the Owner by the move of the
 * point under its feet, turning included. Only bodies whose mask holds {@link #OWNER_LAYER} count. Allocates only when a body's
 * shapes change.
 */
public final class OwnerCollision {

    /** Layer 32, the one the game puts the Owner on: a body collides with the Owner when its mask holds it. */
    public static final int OWNER_LAYER = 1 << 31;
    /** Less than half the Owner's width, so a substep cannot carry the box past a thin body's middle. */
    static final double SUBSTEP_BLOCKS = 0.25;
    /** shortcut: a move longer than 4 blocks a tick takes longer substeps and can pass a thin body; raise it if falls get faster. */
    static final int MAX_SUBSTEPS = 16;
    /** Godot's own floor angle, a CharacterBody3D's floor_max_angle of 45 degrees. */
    static final double WALKABLE_NORMAL_Y = Math.cos(Math.PI / 4);
    /** How often one substep pushes out of everything, for a box caught between surfaces. */
    private static final int PUSHES = 4;
    private static final int FIRST_CAPACITY = 16;

    /**
     * After {@link #adjust}: the move from where the Owner ends to where it would end if moving rigid bodies did not stop it. The
     * Owner's body in the game goes there, so it pushes them out of the Owner's way instead of the Owner stopping for good.
     */
    public final double[] lead = new double[3];

    private Solid[] solids = new Solid[FIRST_CAPACITY];
    /** The ids of the solids placed this tick, in id order. */
    private int[] active = new int[FIRST_CAPACITY];
    private int activeCount;
    /** The body that pushed the Owner up last, so the next tick carries the Owner with it, or -1. */
    private int standingOn = -1;
    private boolean carryDue;
    private boolean touchedRigid;
    /** While set, {@link #pushOut} only tells whether the box overlaps anything, and moves nothing. */
    private boolean probing;
    private final Penetration penetration = new Penetration();
    /** The box's centre before the move, then after the carry, and the box's half size. */
    private final double[] start = new double[3];
    private final double[] carried = new double[3];
    private final double[] half = new double[3];
    private final double[] own = new double[3];
    private final double[] end = new double[3];
    private final double[] endWithoutRigid = new double[3];
    private final double[] stepped = new double[3];
    private final double[] probe = new double[3];
    private final double[] inverse = new double[12];
    private final double[] point = new double[3];
    private final double[] triangle = new double[9];
    private final double[] contact = new double[4];

    /** Takes the bodies and their transforms as they are this tick. Call it once a tick, after the Owner moved. */
    public void update(GameObjects objects) {
        if (solids.length < objects.capacity()) {
            solids = Arrays.copyOf(solids, objects.capacity());
            active = new int[objects.capacity()];
        }
        carryDue = true;
        Arrays.fill(lead, 0);
        activeCount = 0;
        for (int id = 0; id < solids.length; id++) {
            Body body = objects.body(id);
            if (body == null || (body.mask() & OWNER_LAYER) == 0) {
                solids[id] = null;
                continue;
            }
            Solid solid = solids[id];
            if (solid == null || solid.body != body) {
                solid = new Solid(body);
                solids[id] = solid;
            }
            if (!objects.placed(id)) {
                continue;
            }
            if (solid.placed) {
                System.arraycopy(solid.current, 0, solid.previous, 0, 12);
                solid.moved = true;
            }
            for (int i = 0; i < 12; i++) {
                solid.current[i] = objects.transform(id, i);
            }
            solid.placed = true;
            solid.place(point);
            active[activeCount++] = id;
        }
    }

    /** Forgets every body, when a game ends. */
    public void clear() {
        Arrays.fill(solids, null);
        activeCount = 0;
        standingOn = -1;
        Arrays.fill(lead, 0);
    }

    /**
     * Changes {@code move}, the Owner's movement x, y, z this tick, so the box min x, y, z then max x, y, z ends out of every body,
     * and sets {@link #lead}. {@code onGround} and {@code stepHeight} are the Owner's, as Minecraft's own step reads them. Leaves
     * {@code move} alone when either is not finite.
     */
    public void adjust(double[] box, double[] move, boolean onGround, double stepHeight) {
        Arrays.fill(lead, 0);
        for (int i = 0; i < 6; i++) {
            if (!Double.isFinite(box[i]) || i < 3 && !Double.isFinite(move[i])) {
                return;
            }
        }
        for (int i = 0; i < 3; i++) {
            start[i] = (box[i] + box[3 + i]) / 2;
            half[i] = (box[3 + i] - box[i]) / 2;
            carried[i] = start[i];
            own[i] = move[i];
        }
        carry();
        touchedRigid = false;
        standingOn = -1;
        System.arraycopy(carried, 0, end, 0, 3);
        slide(end, own[0], own[1], own[2], false);
        if (touchedRigid) {
            // The Owner pushes a moving rigid body rather than step onto it.
            System.arraycopy(carried, 0, endWithoutRigid, 0, 3);
            slide(endWithoutRigid, own[0], own[1], own[2], true);
        } else if (stepHeight > 0) {
            stepUp(onGround, stepHeight);
        }
        for (int i = 0; i < 3; i++) {
            if (!Double.isFinite(end[i])) {
                return;
            }
        }
        for (int i = 0; i < 3; i++) {
            double moved = end[i] - start[i];
            // end - start rounds in the last bits, and vanilla takes any change in y for a landing, so an axis nothing pushed or
            // carried keeps its move exactly.
            move[i] = Math.abs(moved - own[i]) < Penetration.TOUCHING ? own[i] : moved;
            lead[i] = touchedRigid ? endWithoutRigid[i] - end[i] : 0;
        }
    }

    /**
     * Whether the box min x, y, z then max x, y, z overlaps any body by more than a touch, where {@link #update} last placed them.
     * Moves nothing, so Minecraft's edge check for a sneaking Owner can ask it whether a body holds the Owner up.
     */
    public boolean overlaps(double[] box) {
        for (int i = 0; i < 3; i++) {
            probe[i] = (box[i] + box[3 + i]) / 2;
            half[i] = (box[3 + i] - box[i]) / 2;
        }
        return overlapsAt(probe, false);
    }

    /**
     * Moves {@link #carried}, once a tick, as the point under the Owner's feet moved with the body it stood on. Not in substeps: the
     * body is already where it moved to, so stepping the Owner after it would push it up twice.
     */
    private void carry() {
        if (!carryDue) {
            return;
        }
        carryDue = false;
        Solid solid = standingOn >= 0 && standingOn < solids.length ? solids[standingOn] : null;
        if (solid == null || !solid.moved || !Shapes.invert(solid.previous, inverse)) {
            return;
        }
        double footY = start[1] - half[1];
        // Where the foot point sat on the body before it moved, then where that spot is now.
        Shapes.transform(inverse, start[0], footY, start[2], point, 0);
        Shapes.transform(solid.current, point[0], point[1], point[2], point, 0);
        carried[0] = point[0];
        carried[1] = point[1] + half[1];
        carried[2] = point[2];
    }

    /**
     * Moves the box at centre c by x, y, z in substeps. Each goes level and pushes the box out, then up and pushes it out again, or
     * down onto what is under it as {@link #lower} lands it, so feet over a sliver of a top stay on it.
     */
    private void slide(double[] c, double x, double y, double z, boolean withoutRigid) {
        int steps = (int) Math.clamp(Math.ceil(Math.sqrt(x * x + y * y + z * z) / SUBSTEP_BLOCKS), 1, MAX_SUBSTEPS);
        for (int step = 0; step < steps; step++) {
            c[0] += x / steps;
            c[2] += z / steps;
            pushOutAll(c, withoutRigid);
            if (y < 0) {
                lower(c, -y / steps, withoutRigid);
            } else if (y > 0) {
                c[1] += y / steps;
                pushOutAll(c, withoutRigid);
            }
        }
    }

    /** Pushes the box at c out of what it overlaps, and again for what a push moved it into, a few times at most. */
    private void pushOutAll(double[] c, boolean withoutRigid) {
        for (int push = 0; push < PUSHES && pushOut(c, withoutRigid); push++) {
            // Again, for what the push moved the box into.
        }
    }

    /**
     * Minecraft's step onto a slab, for the game's bodies, which its own step does not see: when the Owner stands or has just
     * landed and a body cut the move level, tries the move again from the step height up, then down onto what is under the box.
     * Keeps it in {@link #end} when it went farther level, as {@code Entity.collide} does, and it ends on a walkable top or on no
     * body at all, so a steep face is not climbed. The raised box must be clear of every body, and a moving rigid body met on the
     * way drops the step: the Owner pushes it instead.
     */
    private void stepUp(boolean onGround, double stepHeight) {
        boolean landed = own[1] < 0 && end[1] - carried[1] - own[1] > Penetration.TOUCHING;
        boolean cut = Math.abs(end[0] - carried[0] - own[0]) > Penetration.TOUCHING
                || Math.abs(end[2] - carried[2] - own[2]) > Penetration.TOUCHING;
        // From the step height down to the landing, or else to where the move asked to end.
        double drop = stepHeight - (landed ? 0 : own[1]);
        if (!(onGround || landed) || !cut || drop <= 0) {
            return;
        }
        stepped[0] = carried[0];
        stepped[1] = (landed ? end[1] : carried[1]) + stepHeight;
        stepped[2] = carried[2];
        // shortcut: a block ceiling right above a Game Object step is not known here, so Minecraft clips the rise and can leave the
        // Owner partly in the step, pass this the nearby block shapes if games build such low passages.
        if (overlapsAt(stepped, false)) {
            return;
        }
        int stoodOn = standingOn;
        slide(stepped, own[0], 0, own[2], false);
        standingOn = -1;
        boolean met = lower(stepped, drop, false);
        boolean farther = Math.hypot(stepped[0] - carried[0], stepped[2] - carried[2])
                > Math.hypot(end[0] - carried[0], end[2] - carried[2]);
        if (!touchedRigid && (!met || standingOn >= 0) && farther) {
            System.arraycopy(stepped, 0, end, 0, 3);
        } else {
            standingOn = stoodOn;
            touchedRigid = false;
        }
    }

    /**
     * Lowers the box at c by up to {@code drop} onto the first body under it, and tells whether it met one. Not pushed out of it
     * after each substep: a push takes the shortest way out, which for feet barely past a top's edge is off the edge. Instead
     * the substep that first overlaps is halved down to a touch, and that last sliver is pushed out.
     */
    private boolean lower(double[] c, double drop, boolean withoutRigid) {
        int steps = (int) Math.clamp(Math.ceil(drop / SUBSTEP_BLOCKS), 1, MAX_SUBSTEPS);
        double clear = c[1];
        for (int step = 0; step < steps; step++) {
            double below = clear - drop / steps;
            c[1] = below;
            if (overlapsAt(c, withoutRigid)) {
                while (clear - below > Penetration.TOUCHING) {
                    c[1] = (clear + below) / 2;
                    if (overlapsAt(c, withoutRigid)) {
                        below = c[1];
                    } else {
                        clear = c[1];
                    }
                }
                c[1] = below;
                pushOut(c, withoutRigid);
                return true;
            }
            clear = below;
        }
        return false;
    }

    /** Whether the box at centre c overlaps any body by more than a touch. */
    private boolean overlapsAt(double[] c, boolean withoutRigid) {
        probing = true;
        boolean overlapping = pushOut(c, withoutRigid);
        probing = false;
        return overlapping;
    }

    /** Pushes the box at centre c out of each body it overlaps, and tells whether any did. */
    private boolean pushOut(double[] c, boolean withoutRigid) {
        boolean pushed = false;
        for (int a = 0; a < activeCount; a++) {
            int id = active[a];
            Solid solid = solids[id];
            if (withoutRigid && solid.rigid || !solid.endless && apart(solid.bounds, c)) {
                continue;
            }
            for (Part part : solid.parts) {
                if (!part.usable || part.plane == null && apart(part.bounds, c)) {
                    continue;
                }
                if (part.convex != null) {
                    if (penetration.boxAgainst(c, half, part.convex)) {
                        push(c, penetration.normal[0], penetration.normal[1], penetration.normal[2], penetration.depth, solid, id,
                                withoutRigid);
                        pushed = true;
                    }
                } else if (part.triangles != null) {
                    pushed |= pushOutOfTriangles(c, part, solid, id, withoutRigid);
                } else {
                    double[] n = part.worldPlane;
                    double reach = half[0] * Math.abs(n[0]) + half[1] * Math.abs(n[1]) + half[2] * Math.abs(n[2]);
                    double depth = n[3] - (n[0] * c[0] + n[1] * c[1] + n[2] * c[2] - reach);
                    if (depth > Penetration.TOUCHING) {
                        push(c, n[0], n[1], n[2], depth, solid, id, withoutRigid);
                        pushed = true;
                    }
                }
            }
        }
        return pushed;
    }

    /**
     * Pushes the box out of the triangles near it. The pushes along a triangle's own normal go first: on a flat mesh they lift the
     * box clear, so a neighbour's edge then finds nothing, and the box does not catch on the seams between triangles.
     */
    private boolean pushOutOfTriangles(double[] c, Part part, Solid solid, int id, boolean withoutRigid) {
        double[] t = part.inverse;
        double[] query = part.queryBox;
        // The box's bounds in the shape's own space.
        for (int i = 0; i < 3; i++) {
            double centre = t[i] * c[0] + t[3 + i] * c[1] + t[6 + i] * c[2] + t[9 + i];
            double reach = Math.abs(t[i]) * half[0] + Math.abs(t[3 + i]) * half[1] + Math.abs(t[6 + i]) * half[2];
            query[i] = centre - reach;
            query[3 + i] = centre + reach;
        }
        TriangleGrid grid = part.triangles;
        int count = grid.query(query[0], query[1], query[2], query[3], query[4], query[5]);
        float[] vertices = grid.vertices();
        boolean pushed = false;
        for (int round = 0; round < 2; round++) {
            for (int k = 0; k < count; k++) {
                int at = grid.found(k) * 9;
                for (int corner = 0; corner < 3; corner++) {
                    int v = at + corner * 3;
                    Shapes.transform(part.place, vertices[v], vertices[v + 1], vertices[v + 2], triangle, corner * 3);
                }
                int answer = TriangleGrid.boxAgainstTriangle(c, half, triangle, contact);
                if (answer == TriangleGrid.APART || round == 0 && answer != TriangleGrid.ALONG_THE_NORMAL) {
                    continue;
                }
                push(c, contact[0], contact[1], contact[2], contact[3], solid, id, withoutRigid);
                pushed = true;
            }
        }
        return pushed;
    }

    /** Moves the box at c out by depth along n: straight up off a walkable surface, level off a steeper one, else along n. */
    private void push(double[] c, double nx, double ny, double nz, double depth, Solid solid, int id, boolean withoutRigid) {
        if (probing) {
            return;
        }
        if (ny > WALKABLE_NORMAL_Y) {
            c[1] += depth / ny;
            if (!withoutRigid) {
                standingOn = id;
            }
        } else if (ny > 0) {
            // Level along n's level part, as far as clears the same depth: depth / |level|, in the direction level / |level|.
            double level = nx * nx + nz * nz;
            c[0] += nx * depth / level;
            c[2] += nz * depth / level;
        } else {
            c[0] += nx * depth;
            c[1] += ny * depth;
            c[2] += nz * depth;
        }
        if (solid.rigid) {
            touchedRigid = true;
        }
    }

    /** Whether the box at centre c with {@link #half} is apart from {@code bounds}, min x, y, z then max x, y, z. */
    private boolean apart(double[] bounds, double[] c) {
        for (int i = 0; i < 3; i++) {
            if (bounds[3 + i] <= c[i] - half[i] || bounds[i] >= c[i] + half[i]) {
                return true;
            }
        }
        return false;
    }

    /** A body as the Owner collides with it: its parts and where it is this tick and was the tick before. */
    private static final class Solid {

        final Body body;
        final boolean rigid;
        final Part[] parts;
        final double[] previous = new double[12];
        final double[] current = new double[12];
        /** The union of the parts' bounds in the game's space, but for planes. */
        final double[] bounds = new double[6];
        /** Whether a part is a plane, which no bounds hold. */
        boolean endless;
        boolean placed;
        boolean moved;

        Solid(Body body) {
            this.body = body;
            rigid = (body.flags() & GameMessages.MOVING_RIGID_BODY) != 0;
            parts = new Part[body.shapes().length];
            for (int i = 0; i < parts.length; i++) {
                parts[i] = new Part(body.shapes()[i]);
            }
        }

        /** Places the parts by {@link #current}, using {@code point} as scratch. */
        void place(double[] point) {
            Arrays.fill(bounds, 0, 3, Double.POSITIVE_INFINITY);
            Arrays.fill(bounds, 3, 6, Double.NEGATIVE_INFINITY);
            endless = false;
            for (Part part : parts) {
                Shapes.compose(current, part.local, part.place);
                part.usable = Shapes.invert(part.place, part.inverse);
                if (part.plane != null) {
                    endless = true;
                    part.placePlane();
                    continue;
                }
                if (part.convex != null) {
                    part.convex.bounds(part.bounds, point);
                } else {
                    part.boundTriangles();
                }
                for (int i = 0; i < 3; i++) {
                    bounds[i] = Math.min(bounds[i], part.bounds[i]);
                    bounds[3 + i] = Math.max(bounds[3 + i], part.bounds[3 + i]);
                }
            }
        }
    }

    /** One shape of a body: convex, triangles or a plane. */
    private static final class Part {

        /** The shape's place in its body. */
        final double[] local = new double[12];
        /** From the shape's own space to the game's, this tick. */
        final double[] place;
        final double[] inverse = new double[12];
        final double[] bounds = new double[6];
        final double[] queryBox = new double[6];
        final Shapes.Convex convex;
        final TriangleGrid triangles;
        /** A plane's normal x, y, z then distance in its own space, or null. */
        final double[] plane;
        /** The plane in the game's space, its normal a unit. */
        final double[] worldPlane = new double[4];
        /** Whether its transform can be inverted; a shape scaled flat to nothing is left out. */
        boolean usable;

        Part(BodyShape shape) {
            for (int i = 0; i < 12; i++) {
                local[i] = shape.transform()[i];
            }
            float[] values = shape.values();
            if (Shapes.convex(shape.type())) {
                convex = new Shapes.Convex(shape.type(), values);
                place = convex.place;
                triangles = null;
                plane = null;
            } else if (shape.type() == GameMessages.SHAPE_TRIANGLES) {
                convex = null;
                place = new double[12];
                triangles = new TriangleGrid(values);
                plane = null;
            } else {
                convex = null;
                place = new double[12];
                triangles = null;
                plane = new double[] {values[0], values[1], values[2], values[3]};
            }
        }

        /** The triangles' box in the game's space, from their box in their own: Arvo's method, as for a mesh's. */
        void boundTriangles() {
            double[] own = triangles.bounds();
            for (int i = 0; i < 3; i++) {
                double min = place[9 + i];
                double max = min;
                for (int j = 0; j < 3; j++) {
                    double m = place[j * 3 + i];
                    double a = m * own[j];
                    double b = m * own[3 + j];
                    min += Math.min(a, b);
                    max += Math.max(a, b);
                }
                bounds[i] = min;
                bounds[3 + i] = max;
            }
        }

        /** The plane in the game's space. A point x of the plane has n . x = d, so a moved point M x + t has (M^-T n) . y = d + (M^-T n) . t. */
        void placePlane() {
            double nx = inverse[0] * plane[0] + inverse[1] * plane[1] + inverse[2] * plane[2];
            double ny = inverse[3] * plane[0] + inverse[4] * plane[1] + inverse[5] * plane[2];
            double nz = inverse[6] * plane[0] + inverse[7] * plane[1] + inverse[8] * plane[2];
            double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (length < 1e-12) {
                usable = false;
                return;
            }
            worldPlane[0] = nx / length;
            worldPlane[1] = ny / length;
            worldPlane[2] = nz / length;
            worldPlane[3] = (plane[3] + nx * place[9] + ny * place[10] + nz * place[11]) / length;
        }
    }
}
