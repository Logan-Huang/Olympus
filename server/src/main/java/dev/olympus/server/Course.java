package dev.olympus.server;

import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;

/**
 * The feet of a walk: which way the keys push this tick to get along a planned way as fast as a careful runner does. The
 * planned cells are a corridor and not a list of places to visit. The body heads straight for the farthest of them it can
 * reach in a line, at any angle, runs there, and brakes only for what lies at the end: a turn costs nothing, an edge or a
 * place to stop on costs the last block. Every tick it can still come to rest on ground it has seen. Pure.
 */
final class Course {
    /** The body as the tick begins. {@code up} is its motion upward, {@code yaw} where the eyes look. */
    record Body(double x, double y, double z, double vx, double vz, double up, float yaw, boolean ground, boolean sprinting) {
        double speed() { return Math.hypot(vx, vz); }
    }

    /**
     * What the feet do.
     *
     * @param run whether to do it at a run, as soon as the head has come round
     * @param dx where the eyes go, {@code dy} and {@code dz} with it: the place the feet are after
     * @param clear how much ground ahead is known to be good
     */
    record Order(Gait.Push push, boolean run, boolean jump, double dx, double dy, double dz, double clear) {}

    /** Ground looked at ahead of a run, every tick. A run that has to end needs a third of a block, this is six times as much. */
    static final double LOOK = 2.25;
    /** A straight line to a planned cell is at most this long. */
    static final double REACH = 9;
    /** Beyond a turn, for what is left of the old direction. */
    private static final double SWING = 0.35;
    private static final double HALF = 0.3, MARGIN = 0.05;
    /** The body stops this far before a cell it may not touch. */
    private static final double SPARE = 0.03;
    /** Closer than this nobody breaks into a run. */
    private static final double RUN_FROM = 1.2, RUN_TO = 0.6;
    /** A body that comes down has its middle at least this far over the new level, and as much ground beyond it to stop on. */
    private static final double LANDED = 0.45, STOPPING = 0.4;
    /** A run pushes a jump the way the eyes look. */
    private static final float AHEAD = 12;

    private final Deque<Step> path;
    private final boolean climbs;
    private Flight flight;

    Course() { this(new ArrayDeque<>()); }

    /** Follows somebody else's way and takes off it what lies behind the body. */
    Course(Deque<Step> path) { this(path, false); }

    /** @param climbs whether each jump up is thought through to where it comes down and to the step after it, see {@link Climb} */
    Course(Deque<Step> path, boolean climbs) {
        this.path = path;
        this.climbs = climbs;
    }

    /** A jump or a fall under way: the direction, where it should come down, and how far beyond that it may. For a jump that was thought through its
     * steps as well, as seen from there. */
    private record Flight(double ux, double uz, double x, double y, double z, double room, boolean run, Climb.Steps climb) {
        Flight(double ux, double uz, double x, double y, double z, double room, boolean run) { this(ux, uz, x, y, z, room, run, null); }
    }

    /** The steps down that lie ahead in one line, from before the first edge until the body stands on the last of them. */
    private Slope slope;
    private double slopeEnd;

    boolean isEmpty() { return path.isEmpty(); }
    int size() { return path.size(); }
    /** From here through all the steps. */
    double length(double x, double z) {
        double length = 0;
        for (var step : path) {
            length += step.cell().distance(x, z);
            x = step.cell().x() + 0.5;
            z = step.cell().z() + 0.5;
        }
        return length;
    }
    Step first() { return path.peekFirst(); }
    Step last() { return path.peekLast(); }
    boolean flying() { return flight != null; }

    void clear() {
        path.clear();
        flight = null;
        slope = null;
    }

    void add(Step step) { path.addLast(step); }

    /** Takes back everything behind this step, or the whole way when the step is not on it any more. */
    void cut(Step end) {
        while (!path.isEmpty() && !path.getLast().equals(end)) path.removeLast();
    }

    /**
     * Over level ground to a place, braking as late as it can.
     *
     * @param stop whether the body has to stand there, or goes on another way
     * @param clear how far the way is known to be good, at most this far it goes
     */
    static Order level(Body b, Function<Cell, Surface> view, double dx, double dy, double dz, boolean stop, boolean run, double clear) {
        double gap = Math.hypot(dx, dz);
        if (gap < 1e-6) return new Order(brake(b), false, false, dx, dy, dz, clear);
        boolean cut = clear < gap + (stop ? 0 : SWING);
        double to = cut ? Math.min(gap, Math.max(0, clear - SPARE)) : gap;
        // A run that has begun goes on until it has to brake. Nobody begins one for the last block.
        boolean ends = stop || cut, fast = run && (ends ? to > (b.sprinting ? RUN_TO : RUN_FROM) : gap > 0.3);
        var push = to < 1e-3 ? brake(b) : Gait.level(dx / gap * to, dz / gap * to, b.vx, b.vz, ends, fast && b.sprinting);
        // Down from a sprint jump the body is faster than a run gets on the ground. As long as there is room nobody lets go of the keys for that.
        double forward = (b.vx * dx + b.vz * dz) / gap, next = forward + Gait.RUN;
        if (fast && b.sprinting && forward > 0.153 && Math.abs(b.vz * dx - b.vx * dz) / gap < 0.03 && (!ends || next * (1 + Stride.GROUND_KEEP) < to))
            push = new Gait.Push(dx / gap, dz / gap);
        // A body that lets go slides on, twice as far as it went in this tick. Before a hazard that counts.
        if (cut && push.equals(Gait.Push.NONE) && forward / (1 - Stride.GROUND_KEEP) > clear) push = brake(b);
        // What is left of an earlier direction counts as well.
        if (!rests(b, view, push, fast)) push = brake(b);
        return new Order(push, fast, false, dx, dy, dz, clear);
    }

    /** Whether the body can still stop on known ground after this push. */
    static boolean rests(Body b, Function<Cell, Surface> view, Gait.Push push, boolean run) {
        double accel = run && b.sprinting ? Gait.RUN : Gait.WALK;
        double mx = b.vx + push.x() * accel, mz = b.vz + push.z() * accel, move = Math.hypot(mx, mz);
        if (move < 0.03) return true;
        double way = Math.max(move, move * (1 + Stride.GROUND_KEEP) - Gait.WALK) + 0.02;
        return Lane.along(view, b.x, b.z, mx / move, mz / move, way, HALF, b.y).clear() >= way;
    }

    static Gait.Push brake(Body b) {
        double speed = b.speed();
        return speed < 0.03 ? Gait.Push.NONE : new Gait.Push(-b.vx / speed, -b.vz / speed);
    }

    /**
     * One tick along the way on the ground.
     *
     * @param stop whether the way ends at its last cell. Otherwise more of it is coming.
     * @return null when the way cannot be walked from here any more and has to be planned again
     */
    Order follow(Body b, Function<Cell, Surface> view, boolean run, boolean stop) {
        flight = null;
        slope = null;
        var beside = beside(b, view, run);
        if (beside != null) return beside;
        if (!rejoin(b, view)) return null;
        for (int more = 0; more < 2 && path.size() > 1; more++) if (!reach(b, view)) break;
        while (!path.isEmpty() && passed(b, view)) path.removeFirst();
        var aim = path.peekFirst();
        if (aim == null) return new Order(brake(b), false, false, b.vx, 0, b.vz, 0);
        double dx = dx(b, aim), dz = dz(b, aim), gap = Math.hypot(dx, dz);
        if (!level(b, aim)) return change(b, view, aim, run, stop && path.size() == 1);
        boolean last = path.size() == 1 && stop;
        double length = Math.min(LOOK, last ? gap : gap + SWING);
        var lane = gap < 1e-6 ? new Lane.Reach(0, false, 0) : Lane.along(view, b.x, b.z, dx / gap, dz / gap, length, HALF, b.y);
        if (lane.clear() < Math.min(gap, length) - 0.05 && lane.clear() < 0.3 && b.speed() < 0.05) return null;
        return level(b, view, dx, aim.y() - b.y, dz, last, run, lane.clear() < length ? lane.clear() : Double.POSITIVE_INFINITY);
    }

    /**
     * An open door leaves room for the body and little more. Whoever comes in line with its leaf goes over to the free side,
     * forward as long as there is room before the door. Looks at the next two cells.
     */
    private Order beside(Body b, Function<Cell, Surface> view, boolean run) {
        int index = 0;
        for (var step : path) {
            if (++index > 2 || !level(b, step)) return null;
            var leaf = view.apply(step.cell()).leaf();
            if (leaf == null) continue;
            // The way goes along the leaf.
            boolean alongX = leaf.maxZ() - leaf.minZ() < leaf.maxX() - leaf.minX();
            double side = alongX ? b.z : b.x, at = alongX ? b.x : b.z, min = alongX ? leaf.minZ() : leaf.minX(), max = alongX ? leaf.maxZ() : leaf.maxX();
            int row = alongX ? step.cell().z() : step.cell().x(), door = alongX ? step.cell().x() : step.cell().z();
            boolean low = (min + max) / 2 < row + 0.5;
            double from = low ? max + HALF : row + HALF, to = low ? row + 1 - HALF : min - HALF;
            double before = at < door + 0.5 ? door - HALF - at : at - (door + 1 + HALF);
            if (Math.floor(side) != row || side >= from + 0.005 && side <= to - 0.005 || from >= to || before < -0.01 || before > LOOK) return null;
            double over = (from + to) / 2 - side, on = Math.max(0, before - 0.05) * (at < door + 0.5 ? 1 : -1);
            double dx = alongX ? on : over, dz = alongX ? over : on, gap = Math.hypot(dx, dz);
            double clear = Lane.along(view, b.x, b.z, dx / gap, dz / gap, gap, HALF, b.y).clear();
            if (clear < Math.min(gap, 0.05)) return null;
            var order = level(b, view, dx, 0, dz, true, run, clear < gap ? clear : Double.POSITIVE_INFINITY);
            // The eyes stay on the door.
            return new Order(order.push(), order.run(), false, dx(b, step), 0, dz(b, step), order.clear());
        }
        return null;
    }

    /** After a jump, a fall or a push the body may stand further along the way, or beside it. */
    private boolean rejoin(Body b, Function<Cell, Surface> view) {
        var first = path.peekFirst();
        if (first == null) return true;
        int index = 0;
        // Already in one of the next cells, or with the middle over it while the heels still stand on the last step.
        for (var step : path) {
            if (index >= 5) break;
            if (step.cell().x() == Math.floor(b.x) && step.cell().z() == Math.floor(b.z) && (level(b, step) || step.y() < b.y && b.y - step.y() < 1.01)) {
                for (int i = 0; i < index; i++) path.removeFirst();
                return true;
            }
            index++;
        }
        index = 0;
        for (var step : path) {
            if (index >= 5) break;
            if (level(b, step) ? straight(b, view, step, index == 0 ? 0 : MARGIN, index == 0 ? LOOK : REACH) : index == 0 && stepped(b, view, step)) {
                for (int i = 0; i < index; i++) path.removeFirst();
                return true;
            }
            index++;
        }
        return centre(b, view);
    }

    /** From a corner of the cell underfoot the way may be shut while it is open from the middle: first there, then. From there the look
     * goes as much farther as the body goes back. Otherwise what shuts the way is just out of view, and the body goes to and fro. */
    private boolean centre(Body b, Function<Cell, Surface> view) {
        var here = new Cell((int) Math.floor(b.x), (int) Math.floor(b.z));
        var first = path.peekFirst();
        var floor = view.apply(here);
        double back = Math.hypot(here.x() + 0.5 - b.x, here.z() + 0.5 - b.z);
        if (first == null || !Lane.level(floor, b.y) || back < 0.1) return false;
        var middle = new Body(here.x() + 0.5, b.y, here.z() + 0.5, 0, 0, b.up, b.yaw, true, b.sprinting);
        if (!(level(b, first) ? straight(middle, view, first, 0, LOOK + back) : stepped(middle, view, first))) return false;
        path.addFirst(new Step(here, floor.y()));
        return true;
    }

    /** A step up or down that lies ahead in a straight line, or right beside the body. */
    private static boolean stepped(Body b, Function<Cell, Surface> view, Step step) {
        double dx = dx(b, step), dz = dz(b, step), gap = Math.hypot(dx, dz);
        return gap < 1.9 || gap < REACH + 2 && Lane.along(view, b.x, b.z, dx / gap, dz / gap, Math.min(gap, LOOK), HALF, b.y, step.y()).clear() >= Math.min(gap, LOOK);
    }

    /** Heads for the next cell instead when it lies in a straight line as well. */
    private boolean reach(Body b, Function<Cell, Surface> view) {
        var it = path.iterator();
        var first = it.next();
        var next = it.next();
        // Over an edge as well, to the last cell of the lower level that lies in line.
        if (!level(b, first) && (first.y() > b.y || Math.abs(first.y() - next.y()) > 0.01)) return false;
        double dx = dx(b, next), dz = dz(b, next), gap = Math.hypot(dx, dz);
        if (gap > REACH || gap < 1e-6) return false;
        // But not to one under a floor, the own one most of all: off a wall and then back through the door in it.
        if (!level(b, next) && Math.abs(view.apply(next.cell()).y() - next.y()) > 0.1) return false;
        boolean open = level(b, next) ? straight(b, view, next, MARGIN, REACH)
                : Lane.along(view, b.x, b.z, dx / gap, dz / gap, gap, HALF, b.y, next.y()).clear() >= gap;
        if (open) path.removeFirst();
        return open;
    }

    /** @param look how much of the line has to be open. The rest is looked at on the way. */
    private static boolean straight(Body b, Function<Cell, Surface> view, Step step, double margin, double look) {
        double dx = dx(b, step), dz = dz(b, step), gap = Math.hypot(dx, dz), length = Math.min(gap, look);
        return gap < 1e-6 || gap <= REACH + 2 && Lane.along(view, b.x, b.z, dx / gap, dz / gap, length, HALF + margin, b.y).clear() >= length;
    }

    /** A new way was planned from where the body stood a moment ago. Go on from here, not back to there. */
    void join(Body b, Function<Cell, Surface> view) {
        int index = 0, best = 0;
        for (var step : path) {
            if (index > 12) break;
            if (index > 0 && level(b, step) && straight(b, view, step, MARGIN, REACH)) best = index;
            index++;
        }
        for (int i = 0; i < best; i++) path.removeFirst();
        var first = path.peekFirst();
        if (first != null && level(b, first) && !straight(b, view, first, 0, LOOK)) centre(b, view);
    }

    /** At the first cell, or past it with the next one open from here. */
    private boolean passed(Body b, Function<Cell, Surface> view) {
        var it = path.iterator();
        var step = it.next();
        if (!level(b, step)) return false;
        double dx = dx(b, step), dz = dz(b, step), gap = Math.hypot(dx, dz);
        if (gap < 0.15) return true;
        if (!it.hasNext() || gap >= 0.6 || gap >= 0.3 && dx * b.vx + dz * b.vz >= 0) return false;
        var next = it.next();
        return !level(b, next) || straight(b, view, next, 0, LOOK);
    }

    /** Up or down to the next cell. */
    private Order change(Body b, Function<Cell, Surface> view, Step step, boolean run, boolean stop) {
        double dx = dx(b, step), dz = dz(b, step), gap = Math.hypot(dx, dz), rise = step.y() - b.y;
        if (gap < 1e-6) return null;
        double ux = dx / gap, uz = dz / gap;
        if (rise < -0.6) {
            var onward = descend(b, view, run, stop);
            if (onward != null) return onward;
        }
        var lane = Lane.along(view, b.x, b.z, ux, uz, gap + 2.8, HALF, b.y, step.y());
        if (lane.clear() < gap) return square(b, view, step, run);
        double forward = b.vx * ux + b.vz * uz, sideways = b.vz * ux - b.vx * uz;
        double room = Math.max(0, lane.clear() - gap - STOPPING);
        if (stop) room = Math.min(room, 0.2);
        if (Math.abs(rise) <= 0.6) return level(b, view, step, dx, rise, dz, stop, run, lane.clear());
        return rise > 0 ? up(b, view, step, stop, new Flight(ux, uz, step.cell().x() + 0.5, step.y(), step.cell().z() + 0.5, room, run), lane, forward, sideways)
                : down(b, step, new Flight(ux, uz, step.cell().x() + 0.5, step.y(), step.cell().z() + 0.5, room, run), lane, gap, forward, sideways);
    }

    /** A half step needs no jump. The feet go over it as over level ground. */
    private static Order level(Body b, Function<Cell, Surface> view, Step step, double dx, double dy, double dz, boolean stop, boolean run, double clear) {
        return level(b, cell -> {
            var surface = view.apply(cell);
            return surface.level(step.y()) ? new Surface(b.y, surface.jumpClear()) : surface;
        }, dx, dy, dz, stop, run, clear);
    }

    private Order up(Body b, Function<Cell, Surface> view, Step step, boolean stop, Flight to, Lane.Reach lane, double forward, double sideways) {
        double dx = to.x - b.x, dy = to.y - b.y, dz = to.z - b.z, edge = lane.touch();
        var approach = level(b, view, step, dx, dy, dz, false, to.run && edge > 0.3, lane.clear());
        boolean straight = Math.abs(sideways) < Gait.SKEW;
        // Every cell the head rises through on this side of the step.
        double from = Math.max(0, edge);
        boolean headroom = view.apply(new Cell((int) Math.floor(b.x), (int) Math.floor(b.z))).jumpClear()
                && view.apply(new Cell((int) Math.floor(b.x + to.ux * from), (int) Math.floor(b.z + to.uz * from))).jumpClear();
        if (!headroom) return edge < 0.05 ? null : approach;
        if (!straight) return approach;
        double away = Heading.difference((float) Math.toDegrees(Math.atan2(-to.ux, to.uz)), b.yaw);
        // On the last step of a way the body has to stop. Everywhere else it goes on.
        if (climbs && !stop) {
            if (edge > Climb.FAR) return approach;
            double gap = Math.hypot(dx, dz);
            var ahead = climb(b, view, step, to, lane, gap, from, dy);
            var move = Climb.start(forward, Math.abs(away) <= AHEAD ? 0 : 1 + (int) ((Math.abs(away) - AHEAD) / 28), ahead);
            if (move.worth() > Double.NEGATIVE_INFINITY) {
                if (!move.jump()) return approach;
                flight = new Flight(to.ux, to.uz, to.x, to.y, to.z, to.room, move.run(), ahead.from(gap));
                // A run needs the key at the takeoff.
                return new Order(move.run() || move.push() > 0 ? new Gait.Push(to.ux, to.uz) : Gait.Push.NONE, move.run(), true, dx, dy, dz, lane.clear());
            }
        }
        if (to.run && b.sprinting && Math.abs(away) <= AHEAD) {
            var leap = Stride.leap(forward, true, dy);
            boolean wide = leap.landing() <= lane.clear() - STOPPING;
            // Held back in the air a running jump comes down on a narrow step too, when it begins far enough off.
            if (wide || edge >= leap.early() && Stride.leap(forward, true, dy, true).landing() <= Math.hypot(dx, dz) + to.room) {
                if (leap.landing() < edge + LANDED) return approach;
                flight = to;
                return new Order(new Gait.Push(to.ux, to.uz), true, true, dx, dy, dz, lane.clear());
            }
        }
        var leap = Stride.leap(forward, false, dy);
        if (edge > 0.35 && leap.landing() < edge + LANDED) return approach;
        flight = to;
        return new Order(new Gait.Push(to.ux, to.uz), false, true, dx, dy, dz, lane.clear());
    }

    /** How far along this line the middle of the body may come down on the level of the step, a quarter of a block before it ends. Looks at three blocks of it. */
    private static double top(Body b, Function<Cell, Surface> view, Step step, Flight to, double gap) {
        double at = gap;
        while (at < gap + 3 && Lane.level(view.apply(new Cell((int) Math.floor(b.x + to.ux * (at + 0.25)), (int) Math.floor(b.z + to.uz * (at + 0.25)))), step.y())) at += 0.125;
        return at;
    }

    /** The step ahead, and the one after it when it lies in the same line. Looks at the next four cells of the way. */
    private Climb.Steps climb(Body b, Function<Cell, Surface> view, Step step, Flight to, Lane.Reach lane, double gap, double edge, double rise) {
        int count = 0;
        for (var next : path) {
            if (next == step || Math.abs(next.y() - step.y()) <= 0.1) {
                if (++count > 4) break;
                continue;
            }
            double more = next.y() - step.y(), length = gap + 2.8;
            if (more < 0.6 || more > 1.25) break;
            double at = Sweep.entry(b.x, b.z, to.ux * length, to.uz * length, HALF, next.cell()) * length;
            if (Math.abs(at - lane.clear()) > 0.01) break;
            return new Climb.Steps(edge, rise, at, more, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, 1, to.run);
        }
        // Where the way turns on top.
        int seen = 0;
        double bend = 1;
        for (var next : path) {
            if (next == step) continue;
            double ax = next.cell().x() - step.cell().x(), az = next.cell().z() - step.cell().z(), size = Math.hypot(ax, az);
            if (size > 0) bend = Math.max(0, (ax * to.ux + az * to.uz) / size);
            if (++seen >= 3) break;
        }
        return new Climb.Steps(edge, rise, Double.POSITIVE_INFINITY, 0, Math.min(gap + to.room, top(b, view, step, to, gap)), bend > 0.95 ? Double.POSITIVE_INFINITY : gap, bend, to.run);
    }

    /** Several steps down in one line are taken without a stop on each. Null when that is not possible, or not yet. */
    private Order descend(Body b, Function<Cell, Surface> view, boolean run, boolean stop) {
        Step end = null;
        double level = b.y;
        int count = 0, steps = 0;
        for (var step : path) {
            if (++count > 6 || step.y() > level + 0.01 || level - step.y() > 1.01 || !inLine(b, step, count)) break;
            if (level - step.y() > 0.6) steps++;
            level = step.y();
            end = step;
        }
        if (steps < 1) return null;
        double dx = dx(b, end), dz = dz(b, end), gap = Math.hypot(dx, dz), ux = dx / gap, uz = dz / gap;
        if (Math.abs(b.vz * ux - b.vx * uz) >= Gait.SKEW) return null;
        double limit = gap + (stop && end == path.peekLast() ? 0.1 : 0.3);
        var line = Slope.along(view, b.x, b.z, ux, uz, gap + 0.5, HALF + 0.02);
        for (int pace = run && b.sprinting ? 1 : 0; pace >= 0; pace--) if (line.holds(b, pace > 0, limit)) {
            slope = line;
            slopeEnd = limit;
            var first = path.peekFirst();
            flight = new Flight(ux, uz, first.cell().x() + 0.5, first.y(), first.cell().z() + 0.5, 0, run);
            return new Order(new Gait.Push(ux, uz), run, false, dx, end.y() - b.y, dz, gap);
        }
        return null;
    }

    /** Whether the steps before this one, {@code count} with it, lie near enough to the straight way to it. */
    private boolean inLine(Body b, Step to, int count) {
        double dx = dx(b, to), dz = dz(b, to), gap = Math.hypot(dx, dz);
        if (gap < 1e-6 || gap > REACH) return false;
        for (var step : path) {
            if (--count <= 0) return true;
            if (Math.abs(dz(b, step) * dx - dx(b, step) * dz) / gap > 0.2) return false;
        }
        return true;
    }

    private Order down(Body b, Step step, Flight to, Lane.Reach lane, double gap, double forward, double sideways) {
        double dx = to.x - b.x, dy = to.y - b.y, dz = to.z - b.z, edge = lane.touch() + 2 * HALF, height = -dy;
        flight = to;
        // With enough ground behind the edge nobody brakes for it.
        if (Stride.runOff(Math.max(0, forward), edge, height, to.run && b.sprinting) <= lane.clear() - STOPPING
                && Math.abs(sideways) < Gait.SKEW) return new Order(new Gait.Push(to.ux, to.uz), to.run, false, dx, dy, dz, lane.clear());
        return new Order(turned(Gait.down(gap, 0, forward, sideways, Math.max(0.01, edge), 0, height, to.room), to), false, false, dx, dy, dz, lane.clear());
    }

    /** One tick in the air, towards the place the jump or the fall was meant for. Null when nobody jumped. */
    Order air(Body b) {
        var to = flight;
        if (to == null) {
            // Pushed off, or a step that began before the way was planned again.
            var next = path.peekFirst();
            if (next == null || Math.hypot(dx(b, next), dz(b, next)) > 1.9) return null;
            double gap = Math.max(1e-6, Math.hypot(dx(b, next), dz(b, next)));
            to = new Flight(dx(b, next) / gap, dz(b, next) / gap, next.cell().x() + 0.5, next.y(), next.cell().z() + 0.5, 0, false);
        }
        double dx = to.x - b.x, dz = to.z - b.z;
        if (slope != null && slope.holds(b, to.run && b.sprinting, slopeEnd)) return new Order(new Gait.Push(to.ux, to.uz), to.run, false, to.ux * 3, to.y - b.y, to.uz * 3, 0);
        double along = dx * to.ux + dz * to.uz, across = dz * to.ux - dx * to.uz;
        double forward = b.vx * to.ux + b.vz * to.uz, sideways = b.vz * to.ux - b.vx * to.uz;
        var push = Gait.down(along, across, forward, sideways, 0, b.up, b.y - to.y, to.room);
        if (to.climb != null) push = new Gait.Push(Climb.air(forward, b.up, b.y - to.y + to.climb.rise(), b.sprinting, to.climb.from(-along), (int) push.x()), push.z());
        // The eyes stay ahead. The landing itself soon lies under the feet or behind.
        return new Order(turned(push, to), to.run, false, to.ux * Math.max(along, 2), to.y - b.y, to.uz * Math.max(along, 2), 0);
    }

    /** The step is not open from this side: first to the middle of the cell before it. */
    private static Order square(Body b, Function<Cell, Surface> view, Step step, boolean run) {
        var here = new Cell((int) Math.floor(b.x), (int) Math.floor(b.z));
        double dx = here.x() + 0.5 - b.x, dz = here.z() + 0.5 - b.z;
        if (here.blocks(step.cell()) != 1 || Math.hypot(dx, dz) < 0.1 && b.speed() < 0.05 || !Lane.level(view.apply(here), b.y)) return null;
        return level(b, view, dx, 0, dz, true, run, Double.POSITIVE_INFINITY);
    }

    private static Gait.Push turned(Gait.Push push, Flight to) {
        return new Gait.Push(push.x() * to.ux - push.z() * to.uz, push.x() * to.uz + push.z() * to.ux);
    }

    private static boolean level(Body b, Step step) { return Math.abs(step.y() - b.y) <= 1.0 / 16 + 1e-5; }
    private static double dx(Body b, Step step) { return step.cell().x() + 0.5 - b.x; }
    private static double dz(Body b, Step step) { return step.cell().z() + 0.5 - b.z; }
}
