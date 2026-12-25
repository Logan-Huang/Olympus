package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.function.Function;

/**
 * Ground that goes down step by step along a straight line, as it was seen before the body went over the first edge. It tells
 * whether somebody who keeps running now can still come to rest on it: then nobody has to stop on every step. Pure.
 */
final class Slope {
    private static final double TINY = 1e-6;
    /**
     * The body counts as two centimetres wider than it is for what it comes up against. For the edge behind it that would be the
     * wrong way round: it would brake in the air instead of on the ground and land a third of a block farther on. There it counts
     * as two centimetres narrower.
     */
    private static final double FRAY = 0.04;
    /** A fall of more than three blocks hurts. Two steps at once are enough. */
    private static final double FALL = 2.1;

    private final double x, z, ux, uz;
    private final double[] from, to, on, height;

    /** @param from where along the line a cell is reached, {@code on} from where it carries the body, {@code to} how long */
    private Slope(double x, double z, double ux, double uz, double[] from, double[] to, double[] on, double[] height) {
        this.x = x;
        this.z = z;
        this.ux = ux;
        this.uz = uz;
        this.from = from;
        this.to = to;
        this.on = on;
        this.height = height;
    }

    /** Looks at each cell once that a body crosses on the way, some twenty for six blocks. */
    static Slope along(Function<Cell, Surface> view, double x, double z, double ux, double uz, double length, double half) {
        double dx = ux * length, dz = uz * length;
        var cells = Sweep.cells(x, z, dx, dz, half);
        double[] from = new double[cells.size()], to = new double[from.length], on = new double[from.length], height = new double[from.length];
        for (int i = 0; i < from.length; i++) {
            var cell = cells.get(i);
            var surface = view.apply(cell);
            from[i] = Sweep.entry(x, z, dx, dz, half, cell) * length;
            to[i] = length - Sweep.entry(x + dx, z + dz, -dx, -dz, half - FRAY, cell) * length;
            on[i] = Sweep.entry(x, z, dx, dz, half - FRAY, cell) * length;
            height[i] = surface.usable() ? surface.y() : Double.NaN;
        }
        return new Slope(x, z, ux, uz, from, to, on, height);
    }

    /** What the feet stand on or come down on there. NaN when the body would touch a wall or ground nobody has seen. */
    private double floor(double at, double y) {
        double floor = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < from.length; i++) {
            if (at < from[i] - TINY || at > to[i] + TINY) continue;
            if (!(height[i] <= y + 1.0 / 16 + TINY)) return Double.NaN;
            if (at >= on[i] - TINY) floor = Math.max(floor, height[i]);
        }
        return floor;
    }

    /**
     * Whether a body that pushes on in this tick and brakes from the next one on comes to rest on this ground, not farther
     * than {@code limit} along the line and without a fall that hurts. At most 60 ticks ahead.
     */
    boolean holds(Course.Body b, boolean run, double limit) {
        double s = (b.x() - x) * ux + (b.z() - z) * uz, v = b.vx() * ux + b.vz() * uz, y = b.y(), up = b.up(), top = y;
        boolean ground = b.ground();
        for (int tick = 0; tick < 60; tick++) {
            double accel = ground ? run && tick == 0 ? Gait.RUN : Gait.WALK : run && tick == 0 ? Stride.AIR_RUN : Gait.AIR;
            double move = tick == 0 ? v + accel : Math.max(0, v - accel);
            // The way down comes first in a tick, the way forward after it.
            double floor = floor(s, y);
            if (Double.isNaN(floor)) return false;
            boolean lands = up <= 0 && y + up <= floor;
            y = lands ? floor : y + up;
            if (lands) {
                if (top - y > FALL) return false;
                top = y;
            }
            up = ((lands ? 0 : up) - Stride.GRAVITY) * Stride.VERTICAL_KEEP;
            s += move;
            if (s > limit) return false;
            v = move * (ground ? Stride.GROUND_KEEP : Stride.AIR_KEEP);
            ground = lands;
            if (ground && move == 0) return true;
        }
        return false;
    }
}
