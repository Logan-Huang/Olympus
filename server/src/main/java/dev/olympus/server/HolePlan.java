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
    /** LOW can be stood in, as a slab. TALL can be stood on but not jumped onto from the ground, as a fence. WET is water. BAD is lava, fire and the like. */
    enum Kind { OPEN, LOW, FIRM, TALL, DOOR, WET, BAD, UNKNOWN }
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
    private static final int STROLL = 150;
    /** Dislike for a place that could not be got to. */
    static final int REFUSED = 500;
    static final int REPEATED_EXIT = 150;
    private static final int STATES = 1500, FALL = 3, WALK = 5, CLIMB = 9, DROP = 6, PILLAR = 14, DOOR = 16, GATHER = 16, HIDDEN = 5, WADE = 12, EDGE = 8;

    interface Ground {
        Kind kind(At pos);
        /** Ticks to break it with what is carried, or {@link #NEVER}. */
        int cut(At pos);
        /** Leaves a block in the pack that can be stood on. */
        boolean gift(At pos);
        /** Comes down when nothing is under it. */
        boolean loose(At pos);
        /** Ticks to take out a block from under the own feet, where somebody of the crew has stood on what is under it, laid it there and knows of no change since. */
        default int sink(At pos) { return NEVER; }
        /** Whether a block may be put here. */
        default boolean place(At pos) { return true; }
        /** Added to the cost of getting out here, such as where the same hole was left before. */
        default int dislike(At feet) { return 0; }
        /** Only open-ground walks may already be standing at a previous exit. */
        default int strollCost(At start, At from, At to) { return dislike(to); }
        /** The hole itself, which cannot be walked to any more from a block or two up, or a cell cut on this very way out. No ground outside. */
        default boolean inside(At feet) { return false; }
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
        /** With this much ground in view and more of it hidden, as on a stair or behind trees, there is a way on. */
        private static final int SOME = 12;
        boolean hole() { return !room && !(doubt && cells.size() >= SOME); }
        boolean reaches(int y) {
            for (var cell : cells) if (cell.y() >= y) return true;
            return false;
        }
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
    private record Reached(State state, int cost, boolean repeatedDrop) {}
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

    /** Whether a way out gets anywhere: feet where they had not been, or a block cut or placed. Each plan alone looks fine. */
    static final class Headway {
        /** Longer than any walk across a pocket, and a cut counts once it is through. */
        static final int TICKS = 300;
        private final java.util.Set<At> stood = new java.util.HashSet<>();
        private int blocks, since;

        /** @return false after a long time to and fro. Then the time starts again. */
        boolean made(At feet, int blocks, int now) {
            boolean gain = stood.add(feet) | blocks != this.blocks;
            boolean lost = !gain && now - since > TICKS;
            this.blocks = blocks;
            if (gain || lost) since = now;
            return !lost;
        }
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

    /** Whether somebody who lands there has more than a corner to stand in, as far as can be seen. Looks at three cells at most. */
    static boolean wayOn(Ground ground, At landing) { return pocket(ground, landing, 2).room(); }

    /** The ordinary look can count wading room that a dry stroll cannot use. */
    static boolean besideWater(Ground ground, At feet) {
        if (ground.kind(feet) != Kind.OPEN || ground.kind(feet.below()) != Kind.FIRM) return false;
        for (var side : Side.values()) {
            var next = feet.relative(side);
            if (ground.kind(next) == Kind.WET || ground.kind(next) == Kind.OPEN && ground.kind(next.below()) == Kind.WET)
                return true;
        }
        return false;
    }

    static boolean enclosedShore(Ground ground, At feet, Pocket pocket) {
        if (pocket.room() || pocket.doubt() || pocket.brink() || pocket.cells().size() <= ROOM || pocket.cells().size() > WIDE
                || !besideWater(ground, feet)) return false;
        boolean wet = false;
        for (var cell : pocket.cells()) if (ground.kind(cell) == Kind.WET) {
            if (ground.kind(cell.above()) != Kind.OPEN) return false;
            // Water under an unseen surface stops a step without setting Pocket.doubt.
            for (var side : Side.values()) {
                var next = cell.relative(side);
                if (pocket.cells().contains(next)) continue;
                var edge = ground.kind(next);
                if (edge == Kind.UNKNOWN || edge == Kind.WET) return false;
            }
            wet = true;
        }
        return wet;
    }

    /**
     * Some steps over open ground, for a body that gets nowhere although nothing holds it. To the furthest place within a
     * few yards, rather on the side of the job. Empty when there is none worth the name. Whoever stands in water wades to the nearest dry
     * places first.
     */
    static List<Step> away(Ground ground, At start, double dx, double dz) {
        var came = new HashMap<At, At>();
        var queue = new ArrayDeque<At>();
        came.put(start, null);
        queue.add(start);
        boolean wades = ground.kind(start) == Kind.WET;
        double length = Math.max(0.01, Math.hypot(dx, dz)), most = wades ? 0 : 3;
        At best = null;
        while (!queue.isEmpty() && came.size() < STROLL) {
            var feet = queue.remove();
            double x = feet.x() - start.x(), z = feet.z() - start.z();
            double score = Math.min(7, Math.hypot(x, z)) + (x * dx + z * dz) / length * 0.3;
            if (score > most && ground.kind(feet) != Kind.WET) {
                most = score;
                best = feet;
            }
            for (var side : Side.values()) {
                var to = step(ground, feet, feet.relative(side));
                if (to == null || to == UNSEEN || to == BRINK || came.containsKey(to) || !wades && ground.kind(to) == Kind.WET
                        || ground.strollCost(start, feet, to) >= REFUSED) continue;
                came.put(to, feet);
                queue.add(to);
            }
        }
        var steps = new ArrayList<Step>();
        for (var at = best; at != null && came.get(at) != null; at = came.get(at)) {
            var from = came.get(at);
            steps.addFirst(new Step(at.y() > from.y() ? Act.CLIMB : at.y() < from.y() ? Act.DROP : Act.WALK, from, at, List.of()));
        }
        return steps;
    }

    /** Columns of a wide pit that are looked at, and sides of them with a wall two blocks high that make it one. */
    static final int WIDE = 64, WALLS = 8;

    /**
     * Whether that is the floor of a pit, however wide, as a sand bed that a crew has dug out: walls beside it, and nowhere up
     * in the part looked at. Asked for somebody whom walking about has led nowhere.
     */
    static boolean sunk(Ground ground, At feet, Pocket pocket) {
        if (pocket.reaches(feet.y() + 2)) return false;
        int walls = 0;
        for (var cell : pocket.cells()) for (var side : Side.values()) {
            var next = cell.relative(side);
            if (ground.kind(next) == Kind.FIRM && ground.kind(next.above()) == Kind.FIRM) walls++;
        }
        return walls >= WALLS;
    }

    /** Only ground this high is out. The floor of a wide pit goes on beyond what has been looked at. */
    HolePlan above(int y) {
        least = y;
        return this;
    }

    /** A repeated landing is still available when it is the only way out. */
    HolePlan avoidingDrop(At landing) {
        repeatedLanding = landing;
        return this;
    }

    private int least = Integer.MIN_VALUE;
    private At repeatedLanding;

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
        if (low == Kind.WET) return head == Kind.OPEN || head == Kind.WET ? next : null;
        if (low != Kind.OPEN && low != Kind.LOW) return null;
        if (head != Kind.OPEN) return head == Kind.UNKNOWN ? UNSEEN : null;
        if (low == Kind.LOW) return next;
        for (int down = 1; down <= FALL + 1; down++) {
            var floor = ground.kind(next.below(down));
            if (floor == Kind.OPEN) continue;
            if (floor == Kind.LOW) return down <= FALL ? next.below(down) : BRINK;
            return floor == Kind.FIRM || floor == Kind.TALL ? next.below(down - 1) : floor == Kind.WET ? next.below(down) : floor == Kind.UNKNOWN ? UNSEEN : null;
        }
        return BRINK;
    }

    /** Sides on which a foot too far falls deep, or nobody knows how deep. */
    static int edges(Ground ground, At feet) {
        int count = 0;
        for (var side : Side.values()) {
            var next = feet.relative(side);
            if (ground.kind(next) != Kind.OPEN) continue;
            var floor = Kind.OPEN;
            for (int down = 1; down <= FALL + 1 && floor == Kind.OPEN; down++) floor = ground.kind(next.below(down));
            if (floor == Kind.OPEN || floor == Kind.UNKNOWN || floor == Kind.BAD) count++;
        }
        return count;
    }

    /**
     * Whether it goes down on some side further than anybody steps, as far as can be seen. From the middle of a block nobody sees
     * the ground right beside a tall pillar: its own edge hides it. Looks at five blocks a side at most.
     */
    static boolean steep(Ground ground, At feet) {
        for (var side : Side.values()) {
            var next = feet.relative(side);
            boolean open = ground.kind(next) == Kind.OPEN && ground.kind(next.above()) == Kind.OPEN;
            for (int down = 1; down <= FALL && open; down++) open = ground.kind(next.below(down)) == Kind.OPEN;
            if (open) return true;
        }
        return false;
    }

    /**
     * Whether the air goes on round the feet, further than any hole is wide. In a hole the block somebody has laid under the own feet is a step on the way
     * up, and often one out of water that comes in, however deep it goes down beside it. Looks at {@link #ROOM} columns and those beside them at most.
     */
    static boolean airy(Ground ground, At feet) {
        var seen = new HashSet<At>();
        var queue = new ArrayDeque<At>();
        seen.add(feet);
        queue.add(feet);
        while (!queue.isEmpty()) {
            var at = queue.remove();
            for (var side : Side.values()) {
                var next = at.relative(side);
                if (ground.kind(next) != Kind.OPEN || ground.kind(next.above()) != Kind.OPEN || !seen.add(next)) continue;
                if (seen.size() > ROOM) return true;
                queue.add(next);
            }
        }
        return false;
    }

    /** Water, or something as bad, beside the feet there or one below them. */
    private static boolean wet(Ground ground, At feet) {
        for (var side : Side.values()) for (int down = 0; down <= 1; down++) {
            var kind = ground.kind(feet.relative(side).below(down));
            if (kind == Kind.WET || kind == Kind.BAD) return true;
        }
        return false;
    }

    /** Whether something is seen there to stand on, or to swim in. */
    static boolean floor(Ground ground, At feet) {
        var own = ground.kind(feet);
        var under = ground.kind(feet.below());
        return own == Kind.LOW || own == Kind.WET || under == Kind.FIRM || under == Kind.TALL;
    }

    private static boolean raised(Ground ground, At feet) { return ground.kind(feet.below()) == Kind.TALL; }

    /** Down from a tower it is taken apart, and no block is put back on the way. */
    HolePlan sinking(boolean sinks) {
        this.sinks = sinks;
        return this;
    }

    private boolean sinks;

    /**
     * The cheapest way from here to open ground outside the pocket. Without one in reach the cheapest way up, along a wall that may
     * have an end. With a deep fall beside it and free air all round, the way down through the own tower. Null for none of these.
     */
    Plan find(At start, Pocket pocket) {
        lower = null;
        high = sinks || (pocket.brink() || steep(ground, start)) && ground.sink(start.below()) >= 0 && airy(ground, start);
        boolean perch = pocket.cells().size() == 1 && edges(ground, start) >= 3;
        var plan = search(start, pocket, perch, false);
        if (plan != null) return plan;
        var down = lower;
        // Nothing to step on and no room for more, or something overhead that stays: down first, and through below it.
        delve = true;
        plan = search(start, pocket, perch, false);
        delve = false;
        return plan != null ? plan : down;
    }

    private boolean delve, high;
    /** The lowest place that taking out the blocks under the feet leads to. */
    private Plan lower;

    /** The block under the feet is taken out to stand on the next one. A pit cut in the cell beside is a way through below something, and up again after it. */
    static boolean sinks(Act act, At from, At to) { return act == Act.DROP && to.equals(from.below()); }
    static boolean sinks(Step step) { return sinks(step.act(), step.from(), step.to()); }

    /** Something beside a body there that may end in a step out. In the open air another block under the feet leads nowhere. */
    private boolean walled(At feet) {
        for (var side : Side.values()) {
            var next = feet.relative(side);
            if (ground.kind(next) != Kind.OPEN || ground.kind(next.above()) != Kind.OPEN) return true;
        }
        return false;
    }

    private int states;
    int states() { return states; }

    /** One ordinary search from dry ground. No exploratory descent or partial lift beside a pond. */
    Plan dryExit(At start, Pocket pocket) {
        lower = null;
        high = false;
        return search(start, pocket, pocket.cells().size() == 1 && edges(ground, start) >= 3, true);
    }

    private Plan search(At start, Pocket pocket, boolean perch, boolean dry) {
        // By the blocks in hand. More of them for no more ticks is always as good.
        var best = new HashMap<At, int[]>();
        var links = new HashMap<State, Link>();
        var queue = new PriorityQueue<Reached>(Comparator.comparingInt(Reached::cost));
        var first = new State(start, supply);
        better(best, first, 0);
        queue.add(new Reached(first, 0, false));
        State climbed = null, goal = null, sunk = null;
        int climbedCost = 0, sunkCost = 0, goalCost = Integer.MAX_VALUE, taken = 0;
        while (!queue.isEmpty() && taken++ < STATES) {
            var reached = queue.remove();
            states++;
            var state = reached.state();
            if (reached.cost() > best.get(state.feet())[state.stock()]) continue;
            if (reached.cost() >= goalCost) break;
            var feet = state.feet();
            // On a lone post, height alone can keep looking like progress on every replan, also beside a single wall without an end in view.
            boolean overPost = perch && feet.column() == start.column() && feet.y() > start.y();
            if (!overPost && links.containsKey(state) && out(links.get(state).step(), pocket)) {
                // A new view can end the escape at the first drop, before the planned exit.
                // Score it once here, keeping physical costs and the bounded queue unchanged.
                int penalty = ground.dislike(feet);
                if (reached.repeatedDrop()) penalty = Math.max(penalty, REPEATED_EXIT);
                int cost = reached.cost() + penalty + bias(feet.x() - start.x(), feet.z() - start.z());
                if (cost < goalCost) {
                    goal = state;
                    goalCost = cost;
                }
                continue;
            }
            // Where the feet can walk to anyway is no gain.
            if (!dry && !overPost && !sinks && feet.y() > start.y() && (climbed == null || feet.y() > climbed.feet().y())
                    && feet.y() - start.y() <= 3 && !pocket.cells().contains(feet) && walled(feet)) {
                climbed = state;
                climbedCost = reached.cost();
            }
            if (high && feet.y() < start.y() && (sunk == null || feet.y() < sunk.feet().y()) && links.containsKey(state) && sinks(links.get(state).step())) {
                sunk = state;
                sunkCost = reached.cost();
            }
            if (Math.abs(feet.x() - start.x()) > RISE || Math.abs(feet.z() - start.z()) > RISE
                    || feet.y() - start.y() > RISE || start.y() - feet.y() > 3) continue;
            for (var link : moves(state)) {
                if (dry && !dryStep(ground, link.step())) continue;
                // What is under the block that is taken out from under the feet is known, but nobody sees it.
                if (!dry && perch && (feet.equals(start) || overPost) && !sinks(link.step()) && !seen(ground, link.step())) continue;
                int cost = reached.cost() + link.cost();
                if (!better(best, link.state(), cost)) continue;
                links.put(link.state(), new Link(state, link.step()));
                boolean repeat = reached.repeatedDrop() || state == first && repeatedLanding != null
                        && link.step().act() == Act.DROP && link.step().cuts().isEmpty()
                        && repeatedLanding.equals(link.step().to()) && pocket.cells().contains(repeatedLanding);
                queue.add(new Reached(link.state(), cost, repeat));
            }
        }
        if (goal != null) return plan(links, first, goal, goalCost, true);
        if (climbed != null) return plan(links, first, climbed, climbedCost, false);
        if (sunk != null) lower = plan(links, first, sunk, sunkCost, false);
        return null;
    }

    private static Plan plan(Map<State, Link> links, State first, State end, int cost, boolean open) {
        var steps = new ArrayList<Step>();
        for (var at = end; links.containsKey(at) && !at.equals(first); at = links.get(at).before()) steps.addFirst(links.get(at).step());
        return new Plan(List.copyOf(steps), cost, open);
    }

    static boolean dryStep(Ground ground, Step step) {
        if (step.act() == Act.DOOR || step.act() == Act.GATHER || ground.kind(step.to()) == Kind.WET
                || ground.dislike(step.to()) >= REFUSED || !seen(ground, step)) return false;
        if (step.act() == Act.PILLAR) return ground.place(step.from()) && ground.kind(step.to()) == Kind.OPEN
                && (ground.kind(step.to().above()) == Kind.OPEN || step.cuts().contains(step.to().above()));
        if (!step.cuts().isEmpty()) return step.act() != Act.DROP;
        // A saved step must still land on the same visible support after the rise.
        var beside = new At(step.to().x(), step.from().y(), step.to().z());
        return step.to().equals(step(ground, step.from(), beside));
    }

    /** A higher ledge must be more than air guessed beyond a wall. Known cuts still pay their usual cost. */
    private static boolean seen(Ground ground, Step step) {
        if (step.act() == Act.GATHER) return true;
        var to = step.to();
        if (ground.kind(to) == Kind.UNKNOWN || ground.kind(to.above()) == Kind.UNKNOWN) return false;
        if (step.act() == Act.PILLAR) return true;
        if (step.act() == Act.CLIMB && ground.kind(step.from().above(2)) == Kind.UNKNOWN) return false;
        return floor(ground, to);
    }

    private static boolean better(Map<At, int[]> best, State state, int cost) {
        var costs = best.computeIfAbsent(state.feet(), at -> {
            var none = new int[STOCK + 1];
            java.util.Arrays.fill(none, Integer.MAX_VALUE);
            return none;
        });
        for (int more = state.stock(); more <= STOCK; more++) if (costs[more] <= cost) return false;
        costs[state.stock()] = cost;
        return true;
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
        if (feet.y() < least) return false;
        if (step.act() == Act.DOOR) return true;
        // On top of a fence nobody walks on.
        if (ground.kind(feet.below()) == Kind.TALL || ground.inside(feet)) return false;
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
                    moves.add(new Move(new State(next.above(), stock), CLIMB + EDGE * edges(ground, next.above()) + cuts.cost + lean(side), new Step(Act.CLIMB, feet, next.above(), cuts.list())));
            }
            // Straight on, through it if need be.
            var cuts = new Cuts();
            if (low == Kind.WET) {
                if (ground.kind(next.above()) == Kind.OPEN) moves.add(new Move(new State(next, stock), WADE + lean(side), new Step(Act.WALK, feet, next, List.of())));
            } else if (low == Kind.LOW || cuts.open(next, false)) {
                if (cuts.open(next.above(), false)) {
                    if (low == Kind.LOW) moves.add(new Move(new State(next, stock), WALK + cuts.cost, new Step(Act.WALK, feet, next, cuts.list())));
                    else for (int down = 1; down <= FALL + 1; down++) {
                        var floor = ground.kind(next.below(down));
                        if (floor == Kind.OPEN) continue;
                        // A floor out of view may be a long way down. Behind a wall it can be looked at once the wall is open.
                        if (floor != Kind.FIRM && floor != Kind.TALL && (floor != Kind.UNKNOWN || down > 1 || cuts.blocks.isEmpty())) break;
                        var to = next.below(down - 1);
                        moves.add(new Move(new State(to, stock), (down == 1 ? WALK : DROP + 2 * down) + (floor == Kind.UNKNOWN ? HIDDEN : 0) + EDGE * edges(ground, to) + cuts.cost + lean(side),
                                new Step(down == 1 ? Act.WALK : Act.DROP, feet, to, cuts.list())));
                        break;
                    }
                }
            }
            if (delve && low != Kind.LOW && low != Kind.WET) {
                var pit = new Cuts();
                var floor = ground.kind(next.below(2));
                var under = ground.kind(next.below());
                if ((floor == Kind.FIRM || floor == Kind.UNKNOWN) && (under == Kind.FIRM || under == Kind.UNKNOWN)
                        && pit.open(next.above(), false) && pit.open(next, false) && pit.open(next.below(), false))
                    moves.add(new Move(new State(next.below(), stock), DROP + 2 + HIDDEN + pit.cost, new Step(Act.DROP, feet, next.below(), pit.list())));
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
        // The block under the own feet, only when somebody has stood on the one below it, and not down to the water.
        var under = feet.below();
        if (high) {
            int cut = ground.sink(under);
            if (cut >= 0 && !wet(ground, under)) moves.add(new Move(new State(under, stock), DROP + 2 + cut, new Step(Act.DROP, feet, under, List.of(under))));
        }
        var rise = rise(feet, stock);
        if (rise != null) moves.add(rise);
        return moves;
    }

    /** Same checks as a planned pillar, one observed layer at a time. */
    Step digUp(At feet) {
        if (ground.kind(feet.above(2)) == Kind.UNKNOWN) return null;
        var rise = rise(feet, supply);
        return rise == null ? null : rise.step();
    }

    private Move rise(At feet, int stock) {
        if (stock <= 0 || !ground.place(feet) || ground.kind(feet) != Kind.OPEN) return null;
        var cuts = new Cuts();
        if (!cuts.open(feet.above(2), true)) return null;
        return new Move(new State(feet.above(), stock - 1), PILLAR + worth + cuts.cost,
                new Step(Act.PILLAR, feet, feet.above(), cuts.list()));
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
