package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

/**
 * Players who touch push each other away, by up to 0.08 blocks a tick. On the ground a foot makes up for it. In the middle of a jump
 * nothing does: a builder went up the half finished roof of a lodge past a column that was still open and fell eleven blocks. In a replay
 * nobody ever falls there alone, and with such a push some do, at that very place. So the jump waits until the other one is past, crouched,
 * because nobody is pushed over an edge who crouches. And nobody walks into somebody who is in the air. Pure.
 */
final class Jostle {
    /** So near each other both ways that two bodies touch, with a little to spare. */
    private static final double TOUCH = 0.7;
    /** From the feet to the top of the head. */
    private static final double BODY = 1.8;
    /** Ticks of a jump onto the next block, and for how many somebody waits for the others at the same step. */
    static final int FLIGHT = 10, PATIENCE = 20;
    /** So many blocks down cost no health. */
    private static final int SHALLOW = 3;
    /** A body slides so many times as far as it went in the last tick. */
    private static final double SLIDE = 1 / (1 - Stride.GROUND_KEEP);

    private Jostle() {}

    /** Where a body is, and how far it goes in a tick. */
    record Body(double x, double y, double z, double vx, double vz) {
        /** @param vx the motion that friction has left over, as the game keeps it */
        static Body of(double x, double y, double z, double vx, double vz, boolean ground) {
            double keep = ground ? Stride.GROUND_KEEP : 1;
            return new Body(x, y, z, vx / keep, vz / keep);
        }
    }

    /** Whether the two touch while the one gets {@code dx, dz} farther in so many ticks and the other goes on the way it goes. */
    static boolean meets(Body one, double dx, double dz, int ticks, Body other) {
        if (Math.abs(one.y - other.y) > BODY + 1) return false;
        for (int tick = 0; tick <= ticks; tick++) {
            double part = (double) tick / ticks;
            if (Math.abs(one.x + dx * part - other.x - other.vx * tick) < TOUCH && Math.abs(one.z + dz * part - other.z - other.vz * tick) < TOUCH) return true;
        }
        return false;
    }

    /** Whether it goes down deep beside one of these two places. At most eighteen columns of six cells. */
    static boolean edge(SchematicRoute.Ground ground, Cell from, Cell to) {
        for (var at : new Cell[]{from, to}) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (deep(ground, at.offset(dx, 0, dz))) return true;
        return false;
    }

    /** Nothing but air here, and for more blocks down than anybody falls unhurt. What nobody has seen counts as ground. */
    private static boolean deep(SchematicRoute.Ground ground, Cell cell) {
        for (int y = 1; y >= -SHALLOW - 1; y--) if (!ground.clear(cell.offset(0, y, 0))) return false;
        return true;
    }

    /** Whether a body that lets go of the keys now slides over such an edge. Four columns, and only while it slides. */
    static boolean slides(SchematicRoute.Ground ground, double x, double y, double z, double vx, double vz) {
        if (Math.hypot(vx, vz) < 0.03) return false;
        double toX = x + vx * SLIDE, toZ = z + vz * SLIDE;
        for (double dx : new double[]{-Gait.HEEL, Gait.HEEL}) for (double dz : new double[]{-Gait.HEEL, Gait.HEEL})
            if (!deep(ground, new Cell((int) Math.floor(toX + dx), (int) Math.floor(y + 0.01), (int) Math.floor(toZ + dz)))) return false;
        return true;
    }
}
