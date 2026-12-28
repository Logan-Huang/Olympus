package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import dev.olympus.server.SchematicRoute.Ground;
import dev.olympus.server.SchematicRoute.Step;

import java.util.List;

/**
 * Walking on a building site without stopping at every cell: how far along a yard route a straight line leads, and when a
 * body comes to rest by itself. Pure: the world is read through {@link Ground}.
 */
final class YardStride {
    /** Steps looked ahead. One answer reads at most 8 lines of 27 cells. */
    private static final int AHEAD = 8;
    /** Half a body, and as much room again as the navigator keeps from an edge. */
    private static final double HALF = 0.3 + 0.06, LEVEL = 1.0 / 16;

    /** So far from the middle a body still stands on its own cell with more than half of its width. Under a pillar it stays
     * inside the cell with all of it. */
    static final double REST = 0.3, COLUMN = 0.14;
    /** What a body drifts from the push off the ground to the end of a jump, in ticks of the motion it carries. */
    private static final double JUMP = 1 + Stride.GROUND_KEEP * (1 - Math.pow(Stride.AIR_KEEP, 9)) / (1 - Stride.AIR_KEEP);

    private YardStride() {}

    /** The farthest step that a body at this place reaches over level, clear footing. At least the next one. */
    static int reach(Ground ground, List<Step> steps, int next, double x, double y, double z) {
        int far = next;
        while (far < steps.size() && far < next + AHEAD && steps.get(far).ladder() == null && Math.abs(steps.get(far).y() - y) <= LEVEL) far++;
        for (far--; far > next; far--) if (level(ground, steps.get(far), x, y, z)) return far;
        return next;
    }

    /** Whether a straight line leads there over level, clear footing. */
    static boolean line(Ground ground, Cell to, double x, double y, double z) { return level(ground, new Step(to, y, null), x, y, z); }

    private static boolean level(Ground ground, Step to, double x, double y, double z) {
        for (var at : Sweep.cells(x, z, to.feet().x() + 0.5 - x, to.feet().z() + 0.5 - z, HALF)) {
            double stand = ground.stand(new Cell(at.x(), to.feet().y(), at.z()));
            // Not a number where nobody stands.
            if (!(Math.abs(stand - y) <= LEVEL)) return false;
        }
        return true;
    }

    /** Whether a body that lets go of the keys now comes to rest near the middle of its footing.
     * @param dx how far the middle is from the body, {@code vx} the motion it carries, {@code near} how far off is near */
    static boolean rests(double dx, double dz, double vx, double vz, double near) {
        double slide = 1 / (1 - Stride.GROUND_KEEP);
        return Math.max(Math.abs(dx), Math.abs(dz)) <= near
                && Math.max(Math.abs(dx - vx * slide), Math.abs(dz - vz * slide)) <= near;
    }

    /** Whether a body goes straight up from here and comes down inside its own cell. */
    static boolean takeoff(double dx, double dz, double vx, double vz) {
        return Math.hypot(dx, dz) <= 0.2 && Math.hypot(dx - vx * JUMP, dz - vz * JUMP) <= 0.2;
    }

    /** Ticks in all to get back over the foot of a column. */
    static final int BACK = 30;

    /**
     * Whether somebody who has slipped off the foot of a column steps back onto it. In seven lodges 17 climbs ended within a few ticks because of that, at the first
     * block, and the cell they were for was laid 160 to 1,600 ticks later.
     * @param dx cells to the column, @param free it takes a body at this height, so no block of the column stands there yet, @param ticks spent on it so far
     */
    static boolean stepsBack(int dx, int dz, boolean free, int ticks) { return Math.abs(dx) + Math.abs(dz) == 1 && free && ticks < BACK; }

    /** Whether a body goes to this cell in one line or one step. Reads at most 60 cells, for walks of up to 16 blocks. */
    static boolean open(Ground ground, Cell to, double x, double y, double z) {
        return Math.hypot(to.x() + 0.5 - x, to.z() + 0.5 - z) <= 1.5 || level(ground, new Step(to, y, null), x, y, z);
    }
}
