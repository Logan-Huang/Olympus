package dev.olympus.server;

import net.minecraft.world.phys.Vec3;

import java.util.function.BooleanSupplier;

/**
 * How far down a walk to a column may go. An ordinary walk over land turns back three blocks below its start, which keeps it out
 * of mines and ends every trip downhill as well. On an open slope the limit follows the feet. It stays where it is in a cave, in
 * front of a wall, as at the far side of a ravine, and between two walls, as in one that runs the same way. A trip of several legs
 * keeps one of these for all of them: a leg has a limit of its own only when it begins on open ground, or nobody would be stopped
 * who goes down into a ravine three blocks at a time. Pure, unit tested.
 */
final class Downhill {
    /** Blocks below the feet that a step may still lead to, and below its start at which a leg ends in any case. */
    private static final int STEPS = 3, DEEP = 19;
    /** A wall counts within so many blocks, ahead and on both sides. */
    static final int AHEAD = 16, ASIDE = 8;

    private int first = Integer.MIN_VALUE, start;

    /** Where a look for open ground ends: so many blocks away and one block lower. After the first step down into a ravine the eyes
     * are still above its rim, and a level look goes over the far side as on an open slope. */
    static Vec3 look(Vec3 eye, Vec3 direction, int most) { return eye.add(direction.scale(most)).add(0, -1, 0); }

    /** @param ahead free blocks towards the goal, as {@link #look} goes, @param left and @param right the same to the sides */
    static boolean open(boolean roofed, double ahead, double left, double right) {
        return !roofed && ahead >= AHEAD && (left >= ASIDE || right >= ASIDE);
    }

    /** A leg begins at this height. @param open asked only where it is lower than the leg before began */
    void leg(int y, BooleanSupplier open) {
        if (y >= first || open.getAsBoolean()) first = y;
        start = Math.min(first - STEPS, y);
    }

    /** The lowest cell of this leg that may be stepped on without having seen that the slope is open. */
    int start() { return start; }

    /** @param open asked only where the limit could follow */
    int floor(int y, int floor, BooleanSupplier open) {
        return y - STEPS < floor && floor > first - DEEP && open.getAsBoolean() ? Math.max(y - STEPS, first - DEEP) : floor;
    }
}
