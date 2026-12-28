package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoublePredicate;

/**
 * How steeply somebody looks down when they throw an item to another player. A thrown item cannot be picked up for two
 * seconds, so only the place where it comes to rest counts: within the reach of the other one and not within one's own.
 * With one fixed angle it flies past somebody who stands close. Pure.
 */
final class Toss {
    /** How far from the middle of a body an item is picked up: half the body, one block and half the item. */
    static final double REACH = 0.3 + 1 + 0.125;

    /** The same along a line of this direction. The game asks for a box, so it is farther across its corners. */
    static double reach(double x, double z) { return REACH * Math.hypot(x, z) / Math.max(Math.abs(x), Math.abs(z)); }

    /** What the game does with a thrown item: from under the eyes, along the view and a little upward, never twice the same. */
    private static final double HAND = 0.3, SPEED = 0.3, LIFT = 0.1, SPREAD = 0.1, SIDE = 0.02, FALL = 0.04, AIR = 0.98, GROUND = 0.6 * 0.98;
    /** Until it can be picked up. */
    private static final int FLIGHT = 40;
    /** The same with some ticks more, because nobody walks at quite the same pace. */
    static final int LIES = FLIGHT + 10;
    private static final double STEP = 1.0 / 16;
    /** The farthest throws are rare. So much of them may miss. */
    private static final double LOOSE = 0.25;
    /** Nine of ten throws rise more than this one. */
    private static final double WEAK = 0.06;
    private static final int STEEPEST = 70;

    private Toss() {}

    /** Where an item may come to rest, in blocks from the one who throws. */
    record Span(double from, double to) {}
    /** An angle below the horizon in degrees, the nearest and farthest place the item comes to rest, and how much is left of the
     * stretch on the tighter side. Below zero a rare throw misses. */
    record Aim(double pitch, double near, double far, double room) {}
    record Point(double along, double height) {}

    /**
     * Whether somebody who goes on as in the last tick comes within reach of a spot before an item there is anybody's.
     *
     * @param x from the spot to them, as {@code z}, @param stepX their way in one tick, as {@code stepZ}
     */
    static boolean comesBy(double x, double z, double stepX, double stepZ) {
        double from = 0, to = LIES, near = REACH + 0.1;
        for (int axis = 0; axis < 2; axis++) {
            double at = axis == 0 ? x : z, step = axis == 0 ? stepX : stepZ;
            if (Math.abs(step) < 0.001) {
                if (Math.abs(at) > near) return false;
                continue;
            }
            double in = (-near - at) / step, out = (near - at) / step;
            from = Math.max(from, Math.min(in, out));
            to = Math.min(to, Math.max(in, out));
        }
        return from <= to;
    }

    /**
     * The longest stretch on the line to the other one that catches the item, or null: out of one's own reach and within
     * theirs, on this side of them or behind. Asks at most 66 times.
     *
     * @param reach how far either of them reaches on this line
     * @param catches whether an item that far away lies on a floor where only the other one gets it
     */
    static Span span(double range, double reach, DoublePredicate catches) {
        double best = 0, from = Double.NaN;
        Span found = null;
        double start = Math.max(reach, range - reach);
        int steps = (int) ((range + reach - start) / STEP);
        for (int i = 0; i <= steps + 1; i++) {
            double at = start + i * STEP;
            boolean here = i <= steps && catches.test(at);
            if (here && Double.isNaN(from)) from = at;
            if (here || Double.isNaN(from)) continue;
            double to = at - STEP;
            if (to - from > best) { best = to - from; found = new Span(from, to); }
            from = Double.NaN;
        }
        return found;
    }

    /** The angle with the most room on both sides, or null when no throw comes down there. {@code eye} is the height of the
     * eyes over the floor where the item lands. At most 36 angles of 80 ticks. */
    static Aim aim(Span span, double eye) {
        Aim best = null;
        double room = -LOOSE;
        for (int pitch = 0; pitch <= STEEPEST; pitch += 2) {
            double near = rest(pitch, eye, -SPREAD, -SIDE), far = rest(pitch, eye, SPREAD, SIDE);
            double left = Math.min(near - span.from(), span.to() - far);
            if (left > room) { room = left; best = new Aim(pitch, near, far, left); }
        }
        return best;
    }

    /** The way of an ordinary throw through the air, down to the floor, or of a {@code weak} one that hardly rises. */
    static List<Point> flight(double pitch, double eye, boolean weak) {
        var points = new ArrayList<Point>();
        double x = 0, y = eye - HAND, vx = SPEED * Math.cos(Math.toRadians(pitch));
        double vy = LIFT - (weak ? WEAK : 0) - SPEED * Math.sin(Math.toRadians(pitch));
        for (int tick = 0; tick < FLIGHT; tick++) {
            vy -= FALL;
            x += vx;
            y += vy;
            if (y <= 0) break;
            points.add(new Point(x, y));
            vx *= AIR;
            vy *= AIR;
        }
        return points;
    }

    private static double rest(double pitch, double eye, double lift, double side) {
        double x = 0, y = eye - HAND, vx = SPEED * Math.cos(Math.toRadians(pitch)) + side, vy = LIFT + lift - SPEED * Math.sin(Math.toRadians(pitch));
        boolean ground = false;
        for (int tick = 0; tick < FLIGHT; tick++) {
            vy -= FALL;
            if (y + vy <= 0) { y = vy = 0; ground = true; } else y += vy;
            x += vx;
            vx *= ground ? GROUND : AIR;
            vy *= AIR;
        }
        return x;
    }
}
