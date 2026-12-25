package dev.olympus.server;

import net.minecraft.core.BlockPos;

import java.util.HashSet;
import java.util.Set;

/**
 * Whether the way to a place that somebody has seen still leads anywhere. Only two things count: coming nearer than ever before, and
 * ground that this way has not crossed yet, since the way round a ravine leads away from the goal at first. How long the way ahead is
 * nobody knows where nobody has been. Whoever goes to and fro in front of a cliff soon has no new ground left. Pure, unit tested.
 */
final class Headway {
    /** Ticks without either after which the place is given up. */
    static final int PATIENCE = 600;
    /** Places this close together are one, or every tree of a wood would get a time of its own. */
    private static final int SAME = 16;
    /** New ground helps only up to so many blocks farther from the place than at the start, and in so many squares of eight. */
    private static final int ASTRAY = 32, SQUARES = 64;

    private boolean known;
    private int x, z, idle, lost;
    private double first, nearest;
    private final Set<Long> ground = new HashSet<>();

    /** Asked now and then on the way. @param left blocks to the place from here, @param passed ticks since the last time */
    boolean stuck(int toX, int toZ, double left, BlockPos feet, int passed) {
        boolean other = !known || Math.hypot(toX - x, toZ - z) > SAME;
        if (other) {
            known = true;
            x = toX;
            z = toZ;
            first = nearest = left;
            ground.clear();
        }
        boolean nearer = left <= nearest - 1;
        if (nearer) nearest = left;
        boolean fresh = left <= first + ASTRAY && ground.size() < SQUARES
                && ground.add((long) (feet.getX() >> 3) << 32 | Integer.toUnsignedLong(feet.getZ() >> 3));
        idle = other || nearer || fresh ? 0 : idle + passed;
        lost = other || nearer ? 0 : lost + passed;
        return idle >= PATIENCE;
    }

    /** Ticks since this way last came nearer to the place. They were for nothing when it is given up. */
    int lost() { return lost; }
}
