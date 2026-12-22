package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * The quickest way for a body out of a small hole: walk, step up, drop, raise the floor with a carried block, take a block
 * out of the wall, or go through a door. Pure. Costs are ticks. It knows only what the caller has seen.
 */
final class HolePlan {
    /** LOW can be stood in, as a slab. TALL can be stood on but not jumped onto from the ground, as a fence. BAD is fluid, fire and the like. */
    enum Kind { OPEN, LOW, FIRM, TALL, DOOR, BAD, UNKNOWN }
    enum Act { WALK, CLIMB, DROP, PILLAR, DOOR, GATHER }

    /** A block, in the numbers of the world. */
    record At(int x, int y, int z) {
        At above() { return above(1); }
        At above(int up) { return new At(x, y + up, z); }
        At below() { return above(-1); }
        At below(int down) { return above(-down); }
        At relative(Side side) { return new At(x + side.x, y, z + side.z); }
        private long column() { return ((long) x << 32) | (z & 0xffffffffL); }
    }

    enum Side {
        NORTH(0, -1), SOUTH(0, 1), WEST(-1, 0), EAST(1, 0);
        final int x, z;
        Side(int x, int z) {
            this.x = x;
            this.z = z;
        }
    }

    static final int NEVER = -1;
    /** A place with more columns than this in reach of the feet is no hole. */
    static final int ROOM = 24;
    /** Blocks in the pack beyond this many make no difference. */
    static final int STOCK = 6;
    static final int RISE = 6;
    private static final int STATES = 6000, FALL = 3, WALK = 5, CLIMB = 9, DROP = 6, PILLAR = 14, DOOR = 16, GATHER = 16, HIDDEN = 5;

    interface Ground {
        Kind kind(At pos);
        /** Ticks to break it with what is carried, or {@link #NEVER}. */
        int cut(At pos);
        /** Leaves a block in the pack that can be stood on. */
        boolean gift(At pos);
        /** Comes down when nothing is under it. */
        boolean loose(At pos);
        /** Whether a block may be put here. */
        default boolean place(At pos) { return true; }
        /** Added to the cost of getting out here, such as where the same hole was left before. */
        default int dislike(At feet) { return 0; }
    }

    /** @param cuts blocks to take away before the move, nearest first. For {@link Act#GATHER} the block to take for its own sake. */
    record Step(Act act, At from, At to, List<At> cuts) {}
    /** @param open it ends on ground that is seen or likely to be open, not only higher up in the earth */
    record Plan(List<Step> steps, int cost, boolean open) {
        Step first() { return steps.getFirst(); }
    }

    /**
     * Where the feet can go from here as things are.
     * @param room more columns than a hole has
     * @param doubt something out of view may be another way on
     * @param brink a side falls away further than anybody would drop
     */
    record Pocket(Set<At> cells, boolean room, boolean doubt, boolean brink) {
        boolean hole() { return !room; }
        boolean column(int x, int z) {
            for (var cell : cells) if (cell.x() == x && cell.z() == z) return true;
            return false;
        }
    }

    /** Vanilla's time to break a block on dry land with both feet on the ground, with two ticks to turn to it. */
    static int effort(float hardness, float speed, boolean right) {
        return 2 + (int) Math.ceil(hardness * (right ? 30 : 100) / speed);
    }

    private record State(At feet, int stock) {}
    private record Reached(State state, int cost) {}
    private record Link(State before, Step step) {}

    private final Ground ground;
    private final int supply, worth;
    private final double dx, dz;

    /**
     * @param supply blocks in the pack that may be put down
     * @param worth what one of them is worth, in ticks of work
     * @param dx,dz where the job lies, or zero
     */
    HolePlan(Ground ground, int supply, int worth, double dx, double dz) {
        this.ground = ground;
        this.supply = Math.clamp(supply, 0, STOCK);
        this.worth = worth;
        double length = Math.hypot(dx, dz);
        this.dx = length < 0.01 ? 0 : dx / length;
        this.dz = length < 0.01 ? 0 : dz / length;
    }

    static Pocket pocket(Ground ground, At start) { return pocket(ground, start, ROOM); }

    /** @param room columns a hole has at most */
    static Pocket pocket(Ground ground, At start, int room) {
        var cells = new HashSet<At>();
        var columns = new HashSet<Long>();
        var queue = new ArrayDeque<At>();
        boolean doubt = false, brink = false;
        cells.add(start);
        columns.add(start.column());
        queue.add(start);
        while (!queue.isEmpty()) {
            var feet = queue.remove();
            for (var side : Side.values()) {
                var next = feet.relative(side);
                var to = step(ground, feet, next);
                if (to == UNSEEN) doubt = true;
                else if (to == BRINK) brink = true;
                else if (to != null && cells.add(to)) {
                    columns.add(to.column());
                    if (columns.size() > room) return new Pocket(Set.copyOf(cells), true, doubt, brink);
                    queue.add(to);
                }
            }
        }
        return new Pocket(Set.copyOf(cells), false, doubt, brink);
    }

    private static final At UNSEEN = new At(0, Integer.MAX_VALUE, 0), BRINK = new At(0, Integer.MIN_VALUE, 0);

    /** Where a step to this side ends without touching a block, or null for nowhere. */
    private static At step(Ground ground, At feet, At next) {
        var low = ground.kind(next);
        var head = ground.kind(next.above());
        if (low == Kind.UNKNOWN) return head == Kind.OPEN || head == Kind.UNKNOWN ? UNSEEN : null;
        if (low == Kind.FIRM || low == Kind.TALL && raised(ground, feet)) {
            if (head != Kind.OPEN) return head == Kind.UNKNOWN ? UNSEEN : null;
            var top = ground.kind(next.above(2));
            var own = ground.kind(feet.above(2));
            if (top == Kind.OPEN && own == Kind.OPEN) return next.above();
            return top != Kind.OPEN && top != Kind.UNKNOWN || own != Kind.OPEN && own != Kind.UNKNOWN ? null : UNSEEN;
        }
        if (low != Kind.OPEN && low != Kind.LOW) return null;
        if (head != Kind.OPEN) return head == Kind.UNKNOWN ? UNSEEN : null;
        if (low == Kind.LOW) return next;
        for (int down = 1; down <= FALL + 1; down++) {
            var floor = ground.kind(next.below(down));
            if (floor == Kind.OPEN) continue;
            if (floor == Kind.LOW) return down <= FALL ? next.below(down) : BRINK;
            return floor == Kind.FIRM || floor == Kind.TALL ? next.below(down - 1) : floor == Kind.UNKNOWN ? UNSEEN : null;
        }
        return BRINK;
    }

    private static boolean raised(Ground ground, At feet) { return ground.kind(feet.below()) == Kind.TALL; }

    /** The cheapest way from here to open ground outside the pocket. Without one in reach, the cheapest way up. Null for neither. */
    Plan find(At start, Pocket pocket) {
        var best = new HashMap<State, Integer>();
        var links = new HashMap<State, Link>();
        var queue = new PriorityQueue<Reached>(Comparator.comparingInt(Reached::cost));
        var first = new State(start, supply);
        best.put(first, 0);
        queue.add(new Reached(first, 0));
        State climbed = null, goal = null;
        int climbedCost = 0, goalCost = Integer.MAX_VALUE, taken = 0;
        while (!queue.isEmpty() && taken++ < STATES) {
            var reached = queue.remove();
            var state = reached.state();
            if (reached.cost() > best.get(state)) continue;
            if (reached.cost() >= goalCost) break;
            var feet = state.feet();
            if (links.containsKey(state) && out(links.get(state).step(), pocket)) {
                int cost = reached.cost() + ground.dislike(feet) + bias(feet.x() - start.x(), feet.z() - start.z());
                if (cost < goalCost) {
                    goal = state;
                    goalCost = cost;
                }
                continue;
            }
            if (feet.y() > start.y() && (climbed == null || feet.y() > climbed.feet().y()) && feet.y() - start.y() <= 3) {
                climbed = state;
                climbedCost = reached.cost();
            }
            if (Math.abs(feet.x() - start.x()) > RISE || Math.abs(feet.z() - start.z()) > RISE
                    || feet.y() - start.y() > RISE || start.y() - feet.y() > 3) continue;
            for (var link : moves(state)) {
                int cost = reached.cost() + link.cost();
                var old = best.get(link.state());
                if (old != null && old <= cost) continue;
                best.put(link.state(), cost);
                links.put(link.state(), new Link(state, link.step()));
                queue.add(new Reached(link.state(), cost));
            }
        }
        if (goal == null && climbed == null) return null;
        var end = goal != null ? goal : climbed;
        var steps = new ArrayList<Step>();
        for (var at = end; links.containsKey(at) && !at.equals(first); at = links.get(at).before()) steps.addFirst(links.get(at).step());
        return new Plan(List.copyOf(steps), goal != null ? goalCost : climbedCost, goal != null);
    }

    /** Up to ten ticks more on the side away from the job. */
    private int bias(int x, int z) {
        double length = Math.hypot(x, z);
        return length < 0.5 || dx == 0 && dz == 0 ? 0 : (int) Math.round(5 - 5 * (x * dx + z * dz) / length);
    }

    /** Ground nobody had to dig for, that the feet could not get to before. */
    private boolean out(Step step, Pocket pocket) {
        var feet = step.to();
        if (step.act() == Act.GATHER || step.act() == Act.PILLAR || pocket.cells().contains(feet)) return false;
        if (step.act() == Act.DOOR) return true;
        return free(feet) && free(feet.above()) && !step.cuts().contains(feet) && !step.cuts().contains(feet.above());
    }

    private boolean free(At pos) {
        var kind = ground.kind(pos);
        return kind == Kind.OPEN || kind == Kind.LOW || kind == Kind.UNKNOWN && overRim(pos);
    }

    /** Out of view behind open space at its own height: most likely more of the same. */
    private boolean overRim(At pos) {
        for (var side : Side.values()) if (ground.kind(pos.relative(side)) == Kind.OPEN) return true;
        return false;
    }

    private record Move(State state, int cost, Step step) {}

    private List<Move> moves(State state) {
        var moves = new ArrayList<Move>();
        var feet = state.feet();
        int stock = state.stock();
        for (var side : Side.values()) {
            var next = feet.relative(side);
            var low = ground.kind(next);
            if (low == Kind.DOOR || ground.kind(next.above()) == Kind.DOOR) {
                var beyond = next.relative(side);
                moves.add(new Move(new State(beyond, stock), DOOR, new Step(Act.DOOR, feet, beyond, List.of(next))));
                continue;
            }
            // Up onto it.
            if (low == Kind.FIRM || low == Kind.UNKNOWN || low == Kind.TALL && raised(ground, feet)) {
                var cuts = new Cuts();
                if (cuts.open(feet.above(2), true) && cuts.open(next.above(2), false) && cuts.open(next.above(), false))
                    moves.add(new Move(new State(next.above(), stock), CLIMB + cuts.cost + lean(side), new Step(Act.CLIMB, feet, next.above(), cuts.list())));
            }
            // Straight on, through it if need be.
            var cuts = new Cuts();
            if (low == Kind.LOW || cuts.open(next, false)) {
                if (cuts.open(next.above(), false)) {
                    if (low == Kind.LOW) moves.add(new Move(new State(next, stock), WALK + cuts.cost, new Step(Act.WALK, feet, next, cuts.list())));
                    else for (int down = 1; down <= FALL + 1; down++) {
                        var floor = ground.kind(next.below(down));
                        if (floor == Kind.OPEN) continue;
                        if (floor != Kind.FIRM && floor != Kind.TALL && floor != Kind.UNKNOWN) break;
                        var to = next.below(down - 1);
                        moves.add(new Move(new State(to, stock), (down == 1 ? WALK : DROP + 2 * down) + (floor == Kind.UNKNOWN ? HIDDEN : 0) + cuts.cost + lean(side),
                                new Step(down == 1 ? Act.WALK : Act.DROP, feet, to, cuts.list())));
                        break;
                    }
                }
            }
            // Earth for the pack, out of the wall or out of the floor next door.
            if (stock < STOCK) for (var pos : new At[]{next.above(), next, next.below()}) {
                boolean floor = pos.y() < feet.y();
                if (!ground.gift(pos) || floor && low != Kind.OPEN || !floor && ground.loose(pos.above())) continue;
                int cut = ground.cut(pos);
                if (cut < 0) continue;
                moves.add(new Move(new State(feet, stock + 1), GATHER + cut + (floor ? 12 : 0) + 2 * (stock - supply), new Step(Act.GATHER, feet, feet, List.of(pos))));
                break;
            }
        }
        if (stock > 0 && ground.place(feet) && ground.kind(feet) == Kind.OPEN) {
            var cuts = new Cuts();
            if (cuts.open(feet.above(2), true))
                moves.add(new Move(new State(feet.above(), stock - 1), PILLAR + worth + cuts.cost, new Step(Act.PILLAR, feet, feet.above(), cuts.list())));
        }
        return moves;
    }

    /** Less than a tick would show nothing. It only settles which of two equal sides comes first. */
    private int lean(Side side) { return dx * side.x + dz * side.z < -0.7 ? 1 : 0; }

    /** What has to go before a body fits. */
    private final class Cuts {
        final List<At> blocks = new ArrayList<>();
        int cost;

        boolean open(At pos, boolean overhead) {
            var kind = ground.kind(pos);
            if (kind == Kind.OPEN) return true;
            if (kind == Kind.UNKNOWN) {
                if (overRim(pos)) {
                    cost += HIDDEN;
                    return true;
                }
                int guess = ground.cut(pos);
                if (guess < 0) return false;
                cost += guess;
                blocks.add(pos);
                return true;
            }
            int cut = kind == Kind.FIRM || kind == Kind.TALL || kind == Kind.LOW ? ground.cut(pos) : NEVER;
            if (cut < 0) return false;
            cost += cut;
            blocks.add(pos);
            // Sand and gravel above come down into the gap and have to go too. Never bring them down on the own head.
            for (var above = pos.above(); ground.loose(above); above = above.above()) {
                if (overhead || above.y() - pos.y() > 5) return false;
                int more = ground.cut(above);
                if (more < 0) return false;
                cost += more + 6;
            }
            return true;
        }

        List<At> list() { return List.copyOf(blocks); }
    }
}
