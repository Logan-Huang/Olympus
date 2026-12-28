package dev.olympus.server;

import dev.olympus.server.Course.Body;
import dev.olympus.server.Course.Order;
import dev.olympus.server.NavigationRoute.Cell;
import dev.olympus.server.NavigationRoute.Step;
import dev.olympus.server.NavigationRoute.Surface;

import java.util.List;

/**
 * Gets a body to a place at a run: straight there where the ground is open, else along a way that is planned while it runs.
 * It never stands still to think as long as there is known ground ahead in the right direction. Pure.
 */
final class Runner {
    enum State { GOING, HAZARD, NO_WAY }

    /** @param order what the feet do, null to let go of the keys */
    record Move(State state, Order order) {}

    /** How far ahead a clear line to the goal is looked over, and how often. In between {@link Course#LOOK} is enough. */
    private static final double FAR = 14;
    private static final int EVERY = 8;
    /** With less open ground than this on the straight line a search that has not ended is better followed where it leads. */
    private static final double LEAN = 1.5;
    /** The next piece of the way is planned when so few cells are left of the last. */
    private static final int WIDE_REST = 9, NEAR_REST = 3;
    /** A way this much longer than the straight one is not worth it: the caller may know a better one. */
    private static final double DETOUR = 3, SLACK = 24;

    /** So often somebody hemmed in by others looks for a gap before it gives up. */
    private static final int PATIENCE = 60;
    /** After so many failures in one place somebody in a crowd plans again only every third tick. */
    private static final int HEMMED = 4, PAUSE = 3;

    /**
     * Whoever has stood among others for so long, or dodged to and fro with them on one spot, goes on right through them, as
     * people do in a crowd, and for so long at a time.
     */
    private static final int WAIT = 12, DANCE = 40, PRESS = 30;
    /** Farther than this from where it stood a body is on its way again. */
    private static final double STOOD = 0.5, PLACE = 1.5;

    /**
     * Whoever hops or paces and gets nowhere has to say so. The short search has no memory and only ever goes nearer: of 4,819
     * errands over hills that arrived, the longest took 78 ticks for the next quarter of a block. A long walk may have to go
     * away from the goal, but not stay on one spot, unless there is a crowd to wait for.
     */
    private static final double NEARER = 0.25, SPOT = 2.5;
    private static final int SHORT = 80, LONG = 100, QUEUE = 400;

    private final double radius;
    private double x, y, z;
    private final RoutePlan plan;
    private final Course course = new Course();
    private int ticks, failures;
    /** The straight line was not open when it was last looked over. */
    private boolean detour;
    /** On the way down that line while the first search goes on. */
    private boolean leaning;
    private boolean aside;
    /** What the search was heading for in the last tick hangs behind this step of the way, or is all there is of it. */
    private Step firm;
    private boolean lead;
    private int retries;
    private double failedX, failedZ;
    private double nearest = Double.POSITIVE_INFINITY, spotX = Double.NaN, spotZ;
    private int since, far;
    private double stoodX = Double.NaN, stoodZ;
    /** Where the body last had to turn off the straight line. */
    private double turnedX = Double.NaN, turnedZ;
    private int stood, pressing;

    Runner(double x, double y, double z, double radius, boolean wide) { this(x, y, z, radius, wide, false); }

    /** @param column any ground at the goal will do. Its height is then that of the feet, see {@link Walk#overland} */
    Runner(double x, double y, double z, double radius, boolean wide, boolean column) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.radius = radius;
        plan = new RoutePlan(x, column ? Double.NaN : y, z, radius, wide);
    }

    boolean searching() { return plan.searching(); }
    Course course() { return course; }
    /** The way that is planned ends at the goal. */
    boolean arrives() { return !course.isEmpty() && plan.reached(); }
    /** How far it is from here by the way that is planned, unseen ground counted as open. Zero on the straight line and in a tick that searches. */
    double land(double x, double z) {
        if (!plan.wide() || aside || lead || plan.searching() || plan.busy() || course.isEmpty() && !plan.barren()) return 0;
        return course.length(x, z) + plan.beyond();
    }
    /** All the ground the feet can get to has been seen, and none of it leads on. Somebody who stands in the way is no wall. */
    boolean shutIn() { return plan.wide() && plan.barren() && !plan.crowded(); }
    /** On the direct line to the goal. */
    boolean straight() { return course.isEmpty(); }

    /** The goal moved a little, as somebody does who is being followed. The nearest the body has been still counts: a goal may rise with every hop. */
    void aim(double x, double y, double z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    /** Seen to be shut on this walk, see {@link LandRoute#shut}. */
    boolean shut(Footpaths.Stand from, Footpaths.Stand to) { return plan.shut(from, to); }

    /** Steps out of the way of somebody who comes along the same line. */
    void aside(List<Step> steps) {
        drop();
        steps.forEach(course::add);
        aside = true;
    }

    /** Forget the way but not the ground. */
    private void drop() {
        course.clear();
        plan.drop();
        aside = lead = false;
    }

    /** Something may have been in the way that has moved: what was not open is looked at again. */
    void replan() {
        drop();
        plan.reconsider();
    }

    /** The walk may go down to this height from now on. Only what was too low before is looked at again. */
    void deepen(double lowest) { plan.deepen(lowest); }

    /** The search has gone on. What it was only heading for makes room for what it has found or heads for now. */
    private void retract() {
        if (!lead) return;
        lead = false;
        course.cut(firm);
    }

    /**
     * @param run whether the body may run at all
     * @param through whether it goes on from the goal another way, without a stop
     * @param patient whether to go round a hazard ahead instead of reporting it
     * @param budget cells the plan may expand in this tick
     * @param direct whether the straight line to the goal may be tried
     * @param missed a landing that two jumps from here have missed
     */
    Move tick(Body b, RoutePlan.Ground ground, boolean run, boolean through, boolean patient, int budget, boolean direct, Cell missed) {
        ticks++;
        plan.rest();
        if (gains(b)) since = ticks;
        if (!b.ground()) {
            // Nothing to steer by but the landing. The eyes and the head are free.
            if (!course.isEmpty()) {
                extend();
                if (plan.searching() && plan.advance(b.x(), b.z(), ground, budget) && !lead) for (var step : plan.take()) course.add(step);
            }
            return new Move(State.GOING, course.air(b));
        }
        if (ticks - since > (!plan.wide() ? SHORT : plan.crowded() ? QUEUE : leaves() ? LONG + LONG / 2 : LONG)) return new Move(State.NO_WAY, null);
        if (!(Math.hypot(b.x() - stoodX, b.z() - stoodZ) <= STOOD)) {
            stoodX = b.x();
            stoodZ = b.z();
            stood = ticks;
        }
        // Not in the small steps of somebody at work, nor to take the very place somebody has at the goal.
        if (ticks > pressing && (ticks - stood > WAIT || ticks - since > DANCE) && plan.wide() && (radius >= 1 || Math.hypot(x - b.x(), z - b.z()) > radius + PLACE) && ground.company()) {
            pressing = ticks + PRESS;
            drop();
            plan.doubt();
        }
        if (ticks <= pressing) ground.press();
        if (missed != null && !course.isEmpty() && missed.equals(course.first().cell()) && course.first().y() > b.y() + 0.6) replan();
        double dx = x - b.x(), dy = y - b.y(), dz = z - b.z(), gap = Math.hypot(dx, dz);
        boolean level = Math.abs(dy) <= NavigationRoute.verticalTolerance(radius);
        // What the body still slides after it has arrived. Where there is no room for that it brakes before.
        double need = through ? gap + 0.35 : Math.max(0.1, gap - radius + 0.05), rest = through ? need : need + 0.4;
        boolean waiting = course.isEmpty();
        double clear = 0;
        if (waiting) aside = false;
        boolean open = direct && !aside && missed == null && (level || gap > radius + 0.3) && gap > 1e-6;
        boolean look = open && (ticks >= far || waiting && detour && !leaning) && (rest <= Course.LOOK || ground.far());
        if (look) far = ticks + EVERY;
        if (open && (waiting || look)) {
            double length = Math.min(rest, look ? FAR : Course.LOOK);
            var lane = Lane.along(ground::at, b.x(), b.z(), dx / gap, dz / gap, length, 0.3, b.y());
            clear = lane.clear();
            // Under a goal that is much higher the open line ends at the foot of the wall. Somebody on stairs still comes nearer on it.
            // The way out of a dead end begins where the line into it is open for a while. The wall or the water at its end is not forgotten there.
            if (clear >= Math.min(need, length) && (look || !detour) && (level || gap - Math.min(need, length) >= Math.abs(dy) - 1)
                    && !(look && length < need && plan.barred(b.x(), b.y(), b.z(), length, tried(b, dx / gap, dz / gap)))) {
                var straight = Course.level(b, ground::at, dx, dy, dz, !through, run, clear < length ? clear : Double.POSITIVE_INFINITY);
                // Too close to a block for one press of a key: the line is open and still nobody gets on along it.
                if (!straight.push().equals(Gait.Push.NONE) || b.speed() > 0.01) {
                    course.clear();
                    plan.drop();
                    detour = leaning = lead = false;
                    return new Move(State.GOING, straight);
                }
            }
            if (waiting && lane.danger() && clear < 1 && !patient) return new Move(State.HAZARD, null);
        }
        if (lead) {
            retract();
            waiting = course.isEmpty();
        }
        // Hemmed in by others: a gap shows itself soon enough to whoever looks for one now and then, and not all in the same tick.
        if (waiting && failures > HEMMED && plan.crowded() && Math.floorMod(ticks + (int) Math.floor(b.x()) + (int) Math.floor(b.z()), PAUSE) != 0)
            return new Move(State.GOING, new Order(Course.brake(b), false, false, dx, dy, dz, 0));
        boolean fresh = !detour;
        detour = true;
        if (fresh) {
            turnedX = b.x();
            turnedZ = b.z();
        }
        if (waiting && !plan.searching() && !plan.ready()) {
            var here = new Cell((int) Math.floor(b.x()), (int) Math.floor(b.z()));
            var floor = ground.at(here);
            // Half over an edge, or against a wall that was not there before: first to the middle of the cell underfoot.
            double cx = here.x() + 0.5 - b.x(), cz = here.z() + 0.5 - b.z();
            if (here.distance(x, z) <= radius && level && Math.hypot(cx, cz) > 0.1 && Lane.level(floor, b.y()))
                return new Move(State.GOING, Course.level(b, ground::at, cx, 0, cz, true, false, Double.POSITIVE_INFINITY));
            if (!floor.usable()) return new Move(State.HAZARD, null);
            plan.begin(here, floor, missed);
            if (!Lane.level(floor, b.y())) {
                // The middle of the body is over the edge already. Down it goes, and on from there.
                course.add(new Step(here, floor.y()));
                waiting = false;
            }
        }
        if (!waiting) extend();
        if (plan.ready() || plan.searching() && plan.advance(b.x(), b.z(), ground, budget)) {
            if (waiting && plan.blind()) {
                // From the far edge of its own block a body does not see the step down behind it. From the middle it does.
                double cx = Math.floor(b.x()) + 0.5 - b.x(), cz = Math.floor(b.z()) + 0.5 - b.z();
                if (Math.hypot(cx, cz) > 0.1) {
                    plan.drop();
                    return new Move(State.GOING, Course.level(b, ground::at, cx, 0, cz, true, false, Double.POSITIVE_INFINITY));
                }
            }
            if (plan.wide() && waiting && !plan.barren() && plan.length() > DETOUR * gap + SLACK) return new Move(State.NO_WAY, null);
            for (var step : plan.take()) course.add(step);
            if (waiting) course.join(b, ground::at);
        } else if (plan.searching() && course.size() <= 2 && !(waiting && (fresh || leaning) && clear > LEAN)) {
            var way = plan.lead();
            if (!way.isEmpty()) {
                firm = course.last();
                lead = true;
                way.forEach(course::add);
                if (waiting) course.join(b, ground::at);
            }
        }
        if (course.isEmpty()) {
            if (!plan.searching() && plan.barren()) {
                // Something that moves may have been in the way. Look once more.
                // People go on sooner or later, a wall does not.
                if (++retries > (plan.crowded() ? PATIENCE : 1)) return new Move(State.NO_WAY, null);
                replan();
                return new Move(State.GOING, new Order(Course.brake(b), false, false, dx, dy, dz, 0));
            }
            // The first search goes on, and so does the body as far as the straight line is open.
            if (fresh || leaning) {
                leaning = true;
                return new Move(State.GOING, Course.level(b, ground::at, dx, dy, dz, true, run, clear));
            }
            return new Move(State.GOING, new Order(Course.brake(b), false, false, dx, dy, dz, 0));
        }
        leaning = false;
        boolean last = plan.reached() || plan.barren();
        var order = course.follow(b, ground::at, run, lead || last && !through);
        if (order == null) {
            // Something new stands in the way, or the body was pushed off it. Plan again from here, at once if the looks last.
            course.clear();
            plan.drop();
            plan.doubt();
            lead = aside = false;
            if (Math.hypot(b.x() - failedX, b.z() - failedZ) > 1.5) failures = retries = 0;
            failedX = b.x();
            failedZ = b.z();
            if (++failures > 40) return new Move(State.NO_WAY, null);
            var here = new Cell((int) Math.floor(b.x()), (int) Math.floor(b.z()));
            var floor = ground.at(here);
            if (Lane.level(floor, b.y())) {
                plan.begin(here, floor, missed);
                if (plan.advance(b.x(), b.z(), ground, budget)) {
                    for (var step : plan.take()) course.add(step);
                    course.join(b, ground::at);
                    order = course.isEmpty() ? null : course.follow(b, ground::at, run, plan.reached() && !through || plan.barren());
                }
                if (order != null) return new Move(State.GOING, order);
                if (failures % 5 != 0) return new Move(State.GOING, new Order(Course.brake(b), false, false, dx, dy, dz, 0));
                course.clear();
                plan.drop();
            }
            double cx = Math.floor(b.x()) + 0.5 - b.x(), cz = Math.floor(b.z()) + 0.5 - b.z();
            return new Move(State.GOING, Course.level(b, ground::at, cx, 0, cz, true, false, Double.POSITIVE_INFINITY));
        }
        return new Move(State.GOING, order);
    }

    /**
     * This line leads past the place where the body turned off it before. In a long hollow the wall at its end is out of view again after a
     * few steps back, and it would go to and fro in there.
     */
    private boolean tried(Body b, double ux, double uz) {
        double px = turnedX - b.x(), pz = turnedZ - b.z();
        return px * ux + pz * uz > 0 && Math.abs(px * uz - pz * ux) < PLACE;
    }

    /** A way was found that leads out of the place where the walk looked about for so long. It gets the time to be begun. */
    private boolean leaves() { return !lead && !course.isEmpty() && course.last().cell().distance(spotX, spotZ) > 2 * SPOT; }

    /** Whether the walk has got anywhere since the last time it did. */
    private boolean gains(Body b) {
        if (plan.wide()) {
            if (Math.hypot(b.x() - spotX, b.z() - spotZ) < SPOT) return false;
            spotX = b.x();
            spotZ = b.z();
            return true;
        }
        double left = Math.max(0, Math.hypot(x - b.x(), z - b.z()) - radius) + Math.max(0, Math.abs(y - b.y()) - NavigationRoute.verticalTolerance(radius));
        if (left > nearest - NEARER) return false;
        nearest = left;
        return true;
    }

    /** Plans on from the end of the way that is known, before the body gets there. */
    private void extend() {
        if (aside || plan.searching() || plan.reached() || plan.barren() || plan.blind() && course.size() > 2 && ticks % 3 != 0
                || course.size() > (plan.wide() ? WIDE_REST : NEAR_REST)) return;
        if (lead) return;
        var floor = plan.floor(course.last());
        if (floor.usable()) plan.begin(course.last().cell(), floor, null);
    }
}
