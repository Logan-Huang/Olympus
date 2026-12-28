package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/**
 * What a crew gets out of every climb, from the first temporary block under a builder's feet to its return to the ground.
 * How high, how long, how many blocks, and the health the crew lost. For every stop on a column also what the plan gave it, who
 * laid that, and why the rest was still open when the builder went down. Looks at each worker once a tick, right after its
 * turn, and changes nothing. With a trace every change of what a builder does becomes one line.
 */
final class ClimbLedger {
    /** Rays for one block when a builder starts down, and the blocks round it that are looked at. */
    private static final int RAYS = 200, REACH = 5;
    /** Ticks from a click to the look that finds the block standing, at the most. */
    private static final int CONFIRM = 6;

    private static final class Hand {
        Object job;
        int target = -1, laid, began, low, high, laidPlanned, laidByOthers, stops, firstPlan;
        boolean climbing, leaving;
        String state = "";
        int since;
        long clicked;
        /** The last click: when, from where, for which block, and whether from the column. */
        int clickAt = -100, clickFor = -1;
        Vec3 clickEye = Vec3.ZERO;
        boolean clickAloft, clickHigh, boarded;
        int laidOnHouse;
        String first = "";
        float health = -1;
        /** Where it last stood, and what it did there, for the line about lost health. */
        String stood = "-", before = "-";
        final java.util.ArrayDeque<String> trail = new java.util.ArrayDeque<>();
        int[] section = {};
        /** Planned for a stop on the present column, and those that gave no click when last tried. */
        final TreeSet<Integer> planned = new TreeSet<>();
        Set<Integer> missed = Set.of();
        /** Where the last climb ended, to see how far away the next one is. */
        BlockPos last;
    }

    private final Map<Object, Hand> hands = new IdentityHashMap<>();
    /** Climbs by the blocks laid from each of them. */
    private final TreeMap<Integer, Integer> yield = new TreeMap<>();
    private final Map<String, Integer> open = new HashMap<>(), beside = new HashMap<>(), next = new HashMap<>();
    private final boolean trace;
    final List<String> lines = new ArrayList<>();
    private BitSet stood = new BitSet();
    private double hurt;
    private int now, climbs, blocks, raised, ticks, ground, upTicks, downTicks, roof, housed;
    private int stops, planned, firstPlans, plannedLaid, othersLaid, extra, leftOver, rest, couldLay, nobody;

    ClimbLedger(boolean trace) { this.trace = trace; }

    void tick(SchematicBuild build) {
        now++;
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, build, "members");
        Set<BlockPos> scaffold = build.pillars();
        BitSet done = TwinSitesProbe.field(SchematicBuild.class, build, "done");
        int floor = build.corner().getY();
        SchematicPlan plan = TwinSitesProbe.field(SchematicBuild.class, build, "plan");
        credit(build, plan, members, done, floor);
        for (var worker : members) {
            EntityPlayerMPFake p = get(worker, "body");
            if (p == null || (boolean) get(worker, "ended")) continue;
            var hand = hands.computeIfAbsent(worker, w -> new Hand());
            Object job = get(worker, "job");
            Skill child = get(worker, "child");
            if (p.getHealth() < hand.health) {
                hurt += hand.health - p.getHealth();
                var source = p.getLastDamageSource();
                Olympus.LOG.info("LAB_HURT agent={} lost={} by={} at={} from={} before=\"{}\" child={}", p.getScoreboardName(), hand.health - p.getHealth(),
                        source == null ? "-" : source.getMsgId(), p.blockPosition().toShortString(), hand.stood, hand.before, child == null ? "-" : child.skillName());
                if (source != null && source.getMsgId().equals("fall")) Olympus.LOG.info("LAB_FALL agent={} {}", p.getScoreboardName(), String.join(" | ", hand.trail));
            }
            hand.health = p.getHealth();
            trail(hand, p, child, members);
            if (p.onGround()) {
                hand.stood = p.blockPosition().toShortString();
                hand.before = (child == null ? "-" : child.skillName()) + ", " + get(worker, "reason");
            }
            if (job != hand.job) {
                hand.job = job;
                hand.target = job == null ? -1 : TwinSitesProbe.<Integer>field(job.getClass(), job, "target");
            }
            if (trace) trace(worker, hand, p, job, child, floor);
            BlockPos top = get(worker, "pillarTop");
            var pillar = child instanceof SchematicBuild.SchematicPillar step ? step : null;
            if (!hand.climbing && (top != null || pillar != null && !pillar.down)) begin(hand, p);
            if (!hand.climbing) continue;
            boolean landed = top == null && pillar == null && p.onGround() && !scaffold.contains(p.blockPosition().below());
            // Whoever picks the next place as it lands has that plan already. It belongs to the next climb.
            if (!landed) stop(worker, hand, top);
            hand.boarded |= (boolean) get(worker, "boarding");
            hand.high = Math.max(hand.high, p.getBlockY());
            hand.low = Math.min(hand.low, p.getBlockY());
            if (pillar != null) { if (pillar.down) downTicks++; else upTicks++; }
            if (pillar != null && pillar.down && !hand.leaving) {
                hand.leaving = true;
                leave(build, plan, worker, hand, p, done);
            } else if (pillar != null && !pillar.down) hand.leaving = false;
            if (landed) end(hand, p);
            Set<Integer> missed = get(worker, "missedHere");
            hand.missed = Set.copyOf(missed);
        }
    }

    /** The last ticks of every body, for the line about a fall: where it was, how fast, at what, and who was closest to it. */
    private static void trail(Hand hand, EntityPlayerMPFake p, Skill child, List<Object> members) {
        EntityPlayerMPFake near = null;
        for (var other : members) {
            EntityPlayerMPFake o = get(other, "body");
            if (o != null && o != p && (near == null || o.distanceToSqr(p) < near.distanceToSqr(p))) near = o;
        }
        var v = p.getDeltaMovement();
        String step = "";
        if (child != null && child.getClass().getSimpleName().equals("Follow")) {
            List<SchematicRoute.Step> steps = TwinSitesProbe.field(child.getClass(), child, "steps");
            int index = TwinSitesProbe.<Integer>field(child.getClass(), child, "index");
            step = " to " + (index < steps.size() ? steps.get(index).feet().toString().replaceAll("[^0-9,-]", "") : "end") + (TwinSitesProbe.field(child.getClass(), child, "course") == null ? "" : " run");
        }
        hand.trail.addLast(String.format(Locale.ROOT, "%.2f,%.2f,%.2f v=%.2f,%.2f%s%s %s%s%s", p.getX(), p.getY(), p.getZ(), v.x, v.z, p.onGround() ? "" : " air",
                p.isSprinting() ? " sprint" : "", child == null ? "-" : child.skillName(), step, near == null || near.distanceToSqr(p) > 9 ? ""
                        : String.format(Locale.ROOT, " mate=%s %.2f,%.2f,%.2f", near.getScoreboardName(), near.getX(), near.getY(), near.getZ())));
        if (hand.trail.size() > 60) hand.trail.removeFirst();
    }

    private void begin(Hand hand, EntityPlayerMPFake p) {
        hand.climbing = true;
        hand.leaving = false;
        hand.began = now;
        hand.laid = hand.laidPlanned = hand.laidByOthers = hand.laidOnHouse = hand.stops = hand.firstPlan = 0;
        hand.boarded = false;
        hand.first = hand.job == null ? "-" : TwinSitesProbe.field(hand.job.getClass(), hand.job, "kind").toString();
        hand.low = hand.high = p.getBlockY();
        hand.planned.clear();
        hand.section = new int[0];
        if (hand.last != null) {
            int far = Math.abs(p.getBlockX() - hand.last.getX()) + Math.abs(p.getBlockZ() - hand.last.getZ());
            next.merge(far == 0 ? "same column" : far <= 3 ? "1 to 3 away" : far <= 8 ? "4 to 8 away" : "further", 1, Integer::sum);
        }
    }

    /** A new plan for a place on the column, whether it is climbed for it now or already stands there. */
    private void stop(Object worker, Hand hand, BlockPos top) {
        int[] section = get(worker, "section");
        BlockPos post = get(worker, "post");
        BlockPos[] pending = get(worker, "pending");
        var column = pending != null ? pending[1] : top;
        if (section == hand.section || section.length == 0 || post == null || column == null
                || post.getX() != column.getX() || post.getZ() != column.getZ()) return;
        hand.section = section;
        if (hand.stops++ == 0) hand.firstPlan = section.length;
        for (int t : section) hand.planned.add(t);
    }

    private void end(Hand hand, EntityPlayerMPFake p) {
        hand.climbing = false;
        hand.last = p.blockPosition();
        climbs++;
        blocks += hand.laid;
        raised += hand.high - hand.low;
        ticks += now - hand.began;
        stops += hand.stops;
        firstPlans += hand.firstPlan;
        planned += hand.planned.size();
        plannedLaid += hand.laidPlanned;
        othersLaid += hand.laidByOthers;
        extra += hand.laid - hand.laidPlanned;
        yield.merge(hand.laid, 1, Integer::sum);
        if (trace) lines.add(now + " === " + (hand.boarded ? "boarding " : "") + hand.first + " climb of " + (hand.high - hand.low) + " laid " + hand.laid + " in " + (now - hand.began)
                + ", planned " + hand.planned.size() + " in " + hand.stops + " stops, laid of those " + hand.laidPlanned + ", by others " + hand.laidByOthers + ", from the house " + hand.laidOnHouse);
    }

    /** Every block that stands since the last look goes to a builder who clicked shortly before: the one who has it as its job
     * or in its plan, or else the nearest. What nobody can have laid is counted apart. */
    private void credit(SchematicBuild build, SchematicPlan plan, List<Object> members, BitSet done, int floor) {
        var fresh = (BitSet) done.clone();
        fresh.andNot(stood);
        stood = (BitSet) done.clone();
        for (var worker : members) {
            EntityPlayerMPFake p = get(worker, "body");
            if (p == null) continue;
            var hand = hands.computeIfAbsent(worker, w -> new Hand());
            long pace = TwinSitesProbe.<Long>field(ClickPace.class, get(worker, "hand"), "next");
            if (pace == hand.clicked) continue;
            hand.clicked = pace;
            hand.clickAt = now;
            hand.clickFor = hand.target;
            hand.clickEye = p.getEyePosition();
            hand.clickAloft = build.pillars().contains(p.blockPosition().below()) || !p.onGround();
            hand.clickHigh = p.getBlockY() > floor + 1;
        }
        for (int t = fresh.nextSetBit(0); t >= 0; t = fresh.nextSetBit(t + 1)) {
            var pos = Vec3.atCenterOf(at(build, plan, t));
            Hand by = null;
            double near = 49;
            for (var hand : hands.values()) {
                if (now - hand.clickAt > CONFIRM) continue;
                double d = hand.clickEye.distanceToSqr(pos);
                if (d < 49 && (hand.clickFor == t || hand.target == t)) d -= 200;
                else if (d < 49 && (hand.planned.contains(t) || contains(hand.section, t))) d -= 100;
                if (d < near) { near = d; by = hand; }
            }
            for (var hand : hands.values()) if (hand != by && hand.climbing && hand.planned.contains(t)) hand.laidByOthers++;
            if (by == null) { nobody++; continue; }
            if (by.climbing && by.clickAloft) {
                by.laid++;
                if (by.planned.contains(t)) by.laidPlanned++;
            } else if (by.climbing) { housed++; by.laidOnHouse++; }
            else if (by.clickHigh) roof++;
            else ground++;
        }
    }

    private static boolean contains(int[] section, int t) {
        for (int other : section) if (other == t) return true;
        return false;
    }

    /** The builder starts down. What of its plan is open, and why, and what else it could have laid from here. */
    private void leave(SchematicBuild build, SchematicPlan plan, Object worker, Hand hand, EntityPlayerMPFake p, BitSet done) {
        var why = new TreeMap<String, Integer>();
        for (int t : hand.planned) if (!done.get(t)) why.merge(reason(build, plan, worker, hand, p, t), 1, Integer::sum);
        why.forEach((reason, n) -> { open.merge(reason, n, Integer::sum); leftOver += n; });
        if (!why.isEmpty()) rest++;
        var others = new TreeMap<String, Integer>();
        for (var pos : BlockPos.betweenClosed(p.blockPosition().offset(-REACH, -REACH, -REACH), p.blockPosition().offset(REACH, REACH + 1, REACH))) {
            int t = (int) call(build, "targetAt", new Class<?>[]{BlockPos.class}, pos);
            if (t < 0 || done.get(t) || hand.planned.contains(t) || Vec3.atCenterOf(pos).distanceTo(p.getEyePosition()) > SchematicPlace.REACH + 0.5) continue;
            others.merge(reason(build, plan, worker, hand, p, t), 1, Integer::sum);
        }
        others.forEach((reason, n) -> beside.merge(reason, n, Integer::sum));
        int could = why.getOrDefault("a click is there", 0) + others.getOrDefault("a click is there", 0);
        couldLay += could;
        if (trace) lines.add(now + " === down from " + at(p.blockPosition(), build.corner().getY()) + " open of the plan " + why + " beside it " + others);
    }

    private String reason(SchematicBuild build, SchematicPlan plan, Object worker, Hand hand, EntityPlayerMPFake p, int t) {
        int tick = p.level().getServer().getTickCount();
        BitSet busy = TwinSitesProbe.field(SchematicBuild.class, build, "busy");
        int[] missing = TwinSitesProbe.field(SchematicBuild.class, build, "missing"), beneath = TwinSitesProbe.field(SchematicBuild.class, build, "beneath");
        BitSet done = TwinSitesProbe.field(SchematicBuild.class, build, "done");
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, build, "members");
        SiteStations stations = TwinSitesProbe.field(SchematicBuild.class, build, "stations");
        var target = plan.targets.get(t);
        var pos = at(build, plan, t);
        if (busy.get(t)) return "another builder has it in hand";
        if (stations.others(members.indexOf(worker), t, tick)) return "in the plan of another builder";
        if (missing[t] > 0) return "what it hangs on is missing";
        var held = SchematicSupply.held(p);
        if (target.item() == null) return "no block to place";
        var item = (String) call(build, "carried", new Class<?>[]{EntityPlayerMPFake.class, Map.class, String.class}, p, held, target.item());
        if (item == null) return "not in the pack";
        boolean ready = (boolean) call(build, "ready", new Class<?>[]{int.class, int.class, boolean.class}, t, tick, true);
        if (!ready) return beneath[t] >= 0 && !done.get(beneath[t]) ? "the one below is missing" : "held back by a rule";
        Map<BlockPos, Integer> avoid = get(worker, "avoid");
        String tail = avoid.getOrDefault(pos, 0) > tick ? ", put off before" : hand.missed.contains(t) ? ", tried before" : "";
        var want = (BlockState) call(build, "want", new Class<?>[]{SchematicPlan.Target.class}, target);
        int slot = SchematicBuild.slot(p, item);
        if (slot < 0) return "not in the pack";
        if (!item.equals(target.item())) want = SchematicPlan.bark(plan.state(target), item);
        var aim = SchematicPlace.plan(p, p.blockPosition(), pos, want, p.getInventory().getItem(slot), new int[]{RAYS});
        if (aim != null) return "a click is there" + tail;
        return "no click, " + TwinSitesProbe.<ClickStats.Miss>field(SchematicPlace.class, null, "miss").name().toLowerCase(Locale.ROOT);
    }

    private static final Map<String, Method> METHODS = new HashMap<>();

    private static Object call(SchematicBuild build, String name, Class<?>[] types, Object... args) {
        try {
            var method = METHODS.get(name);
            if (method == null) {
                method = SchematicBuild.class.getDeclaredMethod(name, types);
                method.setAccessible(true);
                METHODS.put(name, method);
            }
            return method.invoke(build, args);
        } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException failure) {
            throw new AssertionError(name, failure);
        }
    }

    private static BlockPos at(SchematicBuild build, SchematicPlan plan, int t) {
        return (BlockPos) call(build, "at", new Class<?>[]{SchematicPlan.Target.class}, plan.targets.get(t));
    }

    private void trace(Object worker, Hand hand, EntityPlayerMPFake p, Object job, Skill child, int floor) {
        Agent agent = get(worker, "agent");
        String target = job == null ? "-" : TwinSitesProbe.field(job.getClass(), job, "kind") + " " + at(TwinSitesProbe.field(job.getClass(), job, "pos"), floor);
        String state = target + " " + (child == null ? "." : child.getClass().getSimpleName() + (child instanceof SchematicBuild.SchematicPillar s ? s.down ? "v" : "^" : ""));
        if (state.equals(hand.state)) return;
        if (now - hand.since > 0) lines.add(hand.since + "+" + (now - hand.since) + " " + agent.alias() + " " + hand.state + " @" + at(p.blockPosition(), floor)
                + (job == null ? " (" + get(worker, "reason") + ")" : ""));
        hand.state = state;
        hand.since = now;
    }

    private static String at(BlockPos pos, int floor) { return Math.floorMod(pos.getX() - 200, 96) + "," + (pos.getY() - floor) + "," + pos.getZ(); }

    /** For the end of a scene. */
    String line(SiteStats stats) {
        return String.format(Locale.ROOT, "climbs=%d blocks/climb=%.1f height=%.1f ticks/climb=%d up=%d down=%d aloft=%d fromPillars=%d onHouseWithPillar=%d onHouse=%d onGround=%d nobody=%d scaffold/100=%.0f hurt=%.1f yield=%s", climbs,
                blocks / (double) Math.max(1, climbs), raised / (double) Math.max(1, climbs), ticks / Math.max(1, climbs), upTicks, downTicks, ticks - upTicks - downTicks,
                blocks, housed, roof, ground, nobody, 100.0 * stats.scaffoldUp() / Math.max(1, stats.paid()), hurt, yield);
    }

    /** Planned and laid, all climbs together, and what was left open when the builders went down. */
    String plans() {
        return String.format(Locale.ROOT, "climbs=%d stops=%d firstPlan=%d planned=%d laidOfThose=%d byOthers=%d leftOpen=%d climbsWithRest=%d besidePlan=%d couldLay=%d open=%s beside=%s next=%s",
                climbs, stops, firstPlans, planned, plannedLaid, othersLaid, leftOver, rest, extra, couldLay, ranked(open), ranked(beside), ranked(next));
    }

    private static List<String> ranked(Map<String, Integer> counts) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).map(e -> e.getKey() + "=" + e.getValue()).toList();
    }

    @SuppressWarnings("unchecked")
    private static <T> T get(Object worker, String name) { return (T) TwinSitesProbe.field(worker.getClass(), worker, name); }
}
