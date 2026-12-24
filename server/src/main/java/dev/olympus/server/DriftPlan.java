package dev.olympus.server;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** Which way a passage goes next, one cell at a time, toward something seen earlier. Pure, no world reads. */
final class DriftPlan {
    /** One cell on, and up, level or down by one: a step anybody can walk back over. */
    record Step(Side side, int rise) {}

    /** In the order a stair winds round. */
    enum Side {
        SOUTH(0, 1), WEST(-1, 0), NORTH(0, -1), EAST(1, 0);

        final int x, z;
        Side(int x, int z) { this.x = x; this.z = z; }
        Side opposite() { return values()[(ordinal() + 2) % 4]; }
    }

    /** Heights at which a face can be cut from the floor: from one below the feet to three above them. */
    static final int LOW = -1, HIGH = 3;

    private DriftPlan() {}

    /**
     * @param dx,dy,dz from the feet to the goal
     * @param turn how many steps were made straight above or below the goal. Those wind round like a stair in a tower.
     * @return the step, or null when the goal is close enough to be cut from here
     */
    static Step next(int dx, int dy, int dz, int turn) {
        int rise = dy > HIGH ? 1 : dy < LOW ? -1 : 0;
        int away = Math.max(Math.abs(dx), Math.abs(dz));
        if (rise == 0 && away <= 2 && Math.abs(dx) + Math.abs(dz) <= 3) return null;
        if (rise != 0 && away <= 1) return new Step(Side.values()[Math.floorMod(turn, 4)], rise);
        var side = Math.abs(dx) >= Math.abs(dz) ? dx > 0 ? Side.EAST : Side.WEST : dz > 0 ? Side.SOUTH : Side.NORTH;
        return new Step(side, rise);
    }

    /** The other ways to try from here when that one is shut, nearest to the goal first. */
    static List<Side> others(int dx, int dz, Side shut) {
        return Stream.of(Side.values()).filter(side -> side != shut && side != shut.opposite())
                .sorted(Comparator.comparingInt(side -> -(side.x * dx + side.z * dz))).toList();
    }
}
