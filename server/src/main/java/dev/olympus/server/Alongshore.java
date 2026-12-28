package dev.olympus.server;

import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/**
 * Along a bank that lies between a swimmer and the shore that they make for. They stood still in front of it, for 80 ticks at each shore that the crew knew,
 * with a low place three blocks off round the corner. Keeps to the side once taken. At most six looks at the water ahead a tick. Pure.
 */
final class Alongshore {
    private static final double[] TURNS = {Math.PI / 4, Math.PI / 2, Math.PI * 3 / 4};
    /** To the right or to the left, 0 before the first bank. */
    private int side;

    /** Another shore: whoever has found nothing on this side feels along the other one. */
    void other() { side = -side; }

    /** @param free whether there is water to swim in ahead. @return where to swim, or null when there is a wall on all sides */
    Vec3 turn(Vec3 heading, Predicate<Vec3> free) {
        if (side != 0) {
            var on = turn(heading, free, side);
            if (on != null) return on;
            side = -side;
            return turn(heading, free, side);
        }
        for (double turn : TURNS) for (int way : new int[]{1, -1}) {
            var on = turned(heading, way * turn);
            if (!free.test(on)) continue;
            side = way;
            return on;
        }
        return null;
    }

    private static Vec3 turn(Vec3 heading, Predicate<Vec3> free, int side) {
        for (double turn : TURNS) {
            var on = turned(heading, side * turn);
            if (free.test(on)) return on;
        }
        return null;
    }

    private static Vec3 turned(Vec3 heading, double by) {
        double cos = Math.cos(by), sin = Math.sin(by);
        return new Vec3(heading.x * cos - heading.z * sin, 0, heading.x * sin + heading.z * cos);
    }
}
