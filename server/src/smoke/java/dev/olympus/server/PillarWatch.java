package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Every pillar of one site from the way to its foot until its builder is off it: ticks up, on top and down, what was laid from it, and what
 * could still have been laid from its top when it was taken down. Within reach means 4.5 blocks from the eye, not that it was in view.
 * Looks only: one pass over the crew a tick, one over the open blocks when somebody starts down and once more 200 ticks later.
 */
final class PillarWatch {
    private static final int LATER = 200;
    private static final double REACH = 4.5;

    private static final class Pillar {
        String agent;
        int x, z, from, foot, up, top, down, laid, height;
        /** Blocks within reach of the top that are open at the start of the way down, those that this pack holds a piece for, and all that are not laid. */
        int open = -1, own;
        Set<String> near = Set.of();
        String of = "", before = "";
    }

    private static final class Hand { Pillar now; int foot, offAt = -1, offX, offZ, target = -1; }
    private record Later(Pillar pillar, int due) {}

    private final Logger log;
    private final Map<Object, Hand> hands = new IdentityHashMap<>();
    private final List<Later> later = new java.util.ArrayList<>();
    private final Map<String, Integer> sum = new LinkedHashMap<>();
    private BitSet stood = new BitSet();

    PillarWatch(Logger log) { this.log = log; }

    void look(SchematicBuild build, ServerLevel level, int now) {
        if (build.verified() == 0 && hands.isEmpty() && !build.active()) return;
        List<Object> members = TwinSitesProbe.field(SchematicBuild.class, build, "members");
        Set<BlockPos> scaffold = TwinSitesProbe.field(SchematicBuild.class, build, "scaffold");
        SchematicPlan plan = TwinSitesProbe.field(SchematicBuild.class, build, "plan");
        BitSet done = TwinSitesProbe.field(SchematicBuild.class, build, "done"), fresh = (BitSet) done.clone();
        fresh.andNot(stood);
        stood = (BitSet) done.clone();
        for (int t = fresh.nextSetBit(0); t >= 0; t = fresh.nextSetBit(t + 1)) credit(members, t, plan.targets.get(t), build.corner());
        for (var worker : members) {
            EntityPlayerMPFake p = get(worker, "body");
            var hand = hands.computeIfAbsent(worker, w -> new Hand());
            if (p == null || (boolean) get(worker, "ended")) {
                // The last column of a house comes down in the tick in which its builder is done.
                if (hand.now != null) end(hand, now, hand.now.down > 0 ? "down" : "left");
                continue;
            }
            Object job = get(worker, "job");
            hand.target = job == null ? -1 : TwinSitesProbe.<Integer>field(job.getClass(), job, "target");
            Skill child = get(worker, "child");
            var feet = p.blockPosition();
            if (child instanceof SchematicBuild.SchematicPillar pillar) climb(build, level, worker, hand, p, pillar, scaffold, now);
            else if (hand.now != null) {
                if (feet.getX() == hand.now.x && feet.getZ() == hand.now.z && scaffold.contains(feet.below())) hand.now.top++;
                else end(hand, now, hand.now.down > 0 ? "down" : "left");
            } else if (child instanceof Walk && get(worker, "pending") != null) hand.foot++;
        }
        for (var it = later.iterator(); it.hasNext(); ) {
            var look = it.next();
            if (now < look.due()) continue;
            it.remove();
            say(look.pillar(), build.waits(build.total()));
        }
    }

    private void climb(SchematicBuild build, ServerLevel level, Object worker, Hand hand, EntityPlayerMPFake p, SchematicBuild.SchematicPillar pillar, Set<BlockPos> scaffold, int now) {
        BlockPos top = TwinSitesProbe.field(SchematicBuild.SchematicPillar.class, pillar, "top");
        int x = top == null ? p.getBlockX() : top.getX(), z = top == null ? p.getBlockZ() : top.getZ();
        if (hand.now != null && (hand.now.x != x || hand.now.z != z)) end(hand, now, hand.now.down > 0 ? "down" : "left");
        if (hand.now == null) {
            hand.now = new Pillar();
            hand.now.agent = TwinSitesProbe.<Agent>field(worker.getClass(), worker, "agent").alias();
            hand.now.x = x;
            hand.now.z = z;
            hand.now.from = now;
            hand.now.foot = hand.foot;
            hand.now.before = hand.offAt < 0 ? "first" : (now - hand.offAt) + "@" + Math.max(Math.abs(x - hand.offX), Math.abs(z - hand.offZ));
            hand.foot = 0;
        }
        var its = hand.now;
        if (!pillar.down) {
            its.up++;
            return;
        }
        if (its.down++ > 0) return;
        var of = new TreeMap<String, Integer>();
        for (var at = p.blockPosition().below(); scaffold.contains(at) && its.height < 64; at = at.below(), its.height++)
            of.merge(BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath(), 1, Integer::sum);
        its.of = of.toString().replace(" ", "");
        var held = SchematicSupply.held(p);
        var near = new java.util.HashSet<String>();
        its.open = 0;
        for (var e : build.waits(build.total()).entrySet()) {
            if (!within(p.getEyePosition(), build.corner(), e.getKey())) continue;
            near.add(e.getKey());
            if (!free(e.getValue())) continue;
            its.open++;
            if (held.containsKey(e.getKey().substring(e.getKey().indexOf('=') + 1))) its.own++;
        }
        its.near = near;
        later.add(new Later(its, now + LATER));
    }

    private static boolean free(String why) { return why.startsWith("open") || why.startsWith("busy") || why.startsWith("taken"); }

    private static boolean within(Vec3 eye, BlockPos corner, String cell) {
        var at = cell.substring(0, cell.indexOf('=')).split(",");
        return eye.distanceTo(Vec3.atCenterOf(corner.offset(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2])))) <= REACH;
    }

    /** Whose job it was, or else the nearest one who has laid it in passing. */
    private void credit(List<Object> members, int target, SchematicPlan.Target block, BlockPos corner) {
        var at = Vec3.atCenterOf(corner.offset(block.x(), block.y(), block.z()));
        Hand best = null;
        double least = 5.5;
        for (var worker : members) {
            var hand = hands.get(worker);
            EntityPlayerMPFake p = get(worker, "body");
            if (hand == null || p == null) continue;
            if (hand.target == target) {
                best = hand;
                break;
            }
            double far = p.getEyePosition().distanceTo(at);
            if (far < least) {
                least = far;
                best = hand;
            }
        }
        if (best != null && best.now != null) best.now.laid++;
    }

    private void end(Hand hand, int now, String how) {
        var its = hand.now;
        hand.now = null;
        hand.offAt = now;
        hand.offX = its.x;
        hand.offZ = its.z;
        add("pillars", 1);
        add(how, 1);
        add("foot", its.foot);
        add("up", its.up);
        add("top", its.top);
        add("downTicks", its.down);
        add("laid", its.laid);
        add("height", its.height);
        log.info("PILLAR agent={} at={},{} from={} foot={} up={} top={} down={} height={} laid={} open={} own={} of={} since_last={} end={}", its.agent, its.x, its.z, its.from, its.foot, its.up,
                its.top, its.down, its.height, its.laid, its.open, its.own, its.of, its.before, how);
    }

    /** What has gone in or become open since the way down began. */
    private void say(Pillar its, Map<String, String> waits) {
        int laid = 0, open = 0;
        for (var cell : its.near) if (!waits.containsKey(cell)) laid++;
        else if (free(waits.get(cell))) open++;
        if (its.open >= 3 || laid + open >= 3) add("tooEarly", 1);
        if (its.own >= 3) add("ownThree", 1);
        log.info("PILLAR_LATER agent={} at={},{} from={} open={} own={} near={} laid200={} open200={}", its.agent, its.x, its.z, its.from, its.open, its.own, its.near.size(), laid, open);
    }

    void report() { log.info("PILLAR_SUM {}", sum); }

    /** One of the sums over all pillars that are finished, by its name in the last line. */
    int sum(String what) { return sum.getOrDefault(what, 0); }

    private void add(String what, int n) { sum.merge(what, n, Integer::sum); }

    private static <T> T get(Object worker, String name) { return TwinSitesProbe.field(worker.getClass(), worker, name); }
}
