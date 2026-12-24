package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Plays {@link TwinSitesProbe} and asks at every "no reachable click": was there one? The test may look at the whole world,
 * the crew may not. For a legal click that was there it names the rule of the crew that turned the footing down.
 * Takes the same {@code -Ptwin...} values. It measures and never fails for an unfinished house or a leftover.
 */
public final class ClickAudit implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    /** One cell is looked at again after so many ticks. In between, its last answer counts. */
    private static final int FRESH = 400;

    /** What the crew's rules say about a footing with a legal click. The later ones came closer to using it. */
    private enum Rule { UNSEEN, NO_FOOTING, HEAD_IN_PLAN, PIT, SHUTS_IN, MARKED_UNREACHABLE, TEAMMATE, RISE, COLUMN_IN_PLAN, NO_ROUTE, PILLAR, OPEN }

    private static final class Site {
        int noClick;
        int[] tries;
        final Map<Object, Integer> jobs = new IdentityHashMap<>();
        final Map<Integer, String> answers = new HashMap<>();
        final Map<Integer, Integer> asked = new HashMap<>();
        final Map<String, Integer> counts = new HashMap<>(), kinds = new HashMap<>();
        final Map<String, Integer> shown = new HashMap<>();
    }

    private final TwinSitesProbe scene = new TwinSitesProbe();
    private final Map<SchematicBuild, Site> sites = new IdentityHashMap<>();
    private int ticks;

    @Override public int limit() { return scene.limit(); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        boolean over;
        try {
            over = scene.tick(server, command);
        } catch (AssertionError end) {
            String said = String.valueOf(end.getMessage());
            if (!said.startsWith("TIMED OUT") && !said.startsWith("Left behind")) throw end;
            LOG.info("AUDIT scene: {}", said);
            over = true;
        }
        ticks++;
        List<?> orders = get(scene, "sites");
        for (var order : orders) {
            List<SchematicBuild> builds = get(order, "builds");
            for (var build : builds) look(build, sites.computeIfAbsent(build, b -> new Site()));
        }
        if (over || ticks % 2000 == 0) for (var e : sites.entrySet()) {
            var s = e.getValue();
            LOG.info("LAB_RESULT case=audit site={} tick={} noClick={} {}", name(e.getKey()), ticks, s.noClick, top(s.counts, 30));
            LOG.info("AUDIT kinds site={} {}", name(e.getKey()), top(s.kinds, 40));
        }
        return over;
    }

    private void look(SchematicBuild build, Site s) {
        int[] tries = get(build, "tries");
        int noClick = build.stats().deferrals("no reachable click");
        List<Object> members = get(build, "members");
        if (s.tries != null && noClick > s.noClick) for (int t = 0; t < tries.length; t++) {
            if (tries[t] <= s.tries[t]) continue;
            String answer = s.answers.get(t);
            if (answer == null || ticks - s.asked.get(t) >= FRESH) {
                Object worker = null;
                for (var m : members) if (Integer.valueOf(t).equals(s.jobs.get(m))) worker = m;
                if (worker == null) worker = members.stream().filter(m -> get(m, "body") != null && get(m, "job") == null).findFirst().orElse(null);
                if (worker == null || get(worker, "body") == null) continue;
                answer = classify(build, worker, t, s);
                s.answers.put(t, answer);
                s.asked.put(t, ticks);
            }
            s.counts.merge(answer, 1, Integer::sum);
            SchematicPlan plan = get(build, "plan");
            var target = plan.targets.get(t);
            s.kinds.merge(target.item() + "@y" + target.y() + " " + answer, 1, Integer::sum);
        }
        s.noClick = noClick;
        s.tries = tries.clone();
        for (var m : members) {
            var job = get(m, "job");
            s.jobs.put(m, job == null ? Integer.valueOf(-1) : (Integer) call(job, "target"));
        }
    }

    private String classify(SchematicBuild build, Object worker, int t, Site s) {
        EntityPlayerMPFake p = get(worker, "body");
        SchematicPlan plan = get(build, "plan");
        SchematicSight sight = get(build, "sight");
        SitePits pits = get(build, "pits");
        java.util.BitSet done = get(build, "done");
        var target = plan.targets.get(t);
        var level = p.level();
        var pos = build.origin.offset(target.x(), target.y(), target.z());
        if (done.get(t)) return "done meanwhile";
        if (target.mode() != SchematicPlan.Mode.PLACE) return "other mode " + target.mode();
        boolean face = false, coming = false;
        for (var side : Direction.values()) {
            var beside = pos.relative(side);
            if (!level.getBlockState(beside).getShape(level, beside).isEmpty()) face = true;
            int next = call(build, "targetAt", beside);
            coming |= next >= 0 && !done.get(next);
        }
        if (!face) return coming ? "IMPOSSIBLE no face, neighbour still unbuilt" : "IMPOSSIBLE no face, none in the plan";
        if (Place.occupied(p, pos)) return "IMPOSSIBLE somebody stands in the cell";
        BlockState want = call(build, "want", target);
        var stack = new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(target.item())));
        var miss = SchematicPlace.miss;
        try {
            Rule best = null;
            String where = "";
            var closest = ClickStats.Miss.NONE;
            int footings = 0, legal = 0;
            for (int dy = -5; dy <= 2; dy++) for (int dx = -4; dx <= 4; dx++) for (int dz = -4; dz <= 4; dz++) {
                var feet = pos.offset(dx, dy, dz);
                if (dx * dx + dz * dz > 18 || dx == 0 && dz == 0 && dy >= -1 || !free(level, feet) || !free(level, feet.above())) continue;
                boolean walk = sturdy(level, feet.below());
                BlockPos base = feet;
                if (!walk) {
                    if (feet.getY() <= build.origin.getY()) continue;
                    base = feet.below();
                    while (free(level, base) && feet.getY() - base.getY() < 24) base = base.below();
                    if (!sturdy(level, base)) continue;
                    base = base.above();
                }
                footings++;
                if (SchematicPlace.plan(p, feet, pos, want, stack, new int[]{600}) == null) {
                    if (SchematicPlace.miss.ordinal() > closest.ordinal()) closest = SchematicPlace.miss;
                    continue;
                }
                legal++;
                var rule = walk ? footing(build, worker, p, sight, pits, feet, pos) : column(build, worker, p, sight, plan, done, base, feet);
                if (best == null || rule.ordinal() > best.ordinal()) {
                    best = rule;
                    where = (walk ? "footing " : "pillar " + base.subtract(build.origin).toShortString() + " to ") + feet.subtract(build.origin).toShortString();
                }
            }
            String answer = footings == 0 ? "IMPOSSIBLE no footing in the world" : best == null ? "IMPOSSIBLE no click from any footing: "
                    + closest.name().toLowerCase(java.util.Locale.ROOT) : "POSSIBLE turned down by " + best;
            if (s.shown.merge(answer, 1, Integer::sum) <= 8) LOG.info("AUDIT site={} tick={} cell={},{},{}={} want={} answer=\"{}\" footings={} legal={} {} worker={}@{} tries={}",
                    name(build), ticks, target.x(), target.y(), target.z(), target.item(), want, answer, footings, legal, where,
                    p.getScoreboardName(), p.blockPosition().subtract(build.origin).toShortString(), ((int[]) get(build, "tries"))[t]);
            return answer;
        } finally {
            SchematicPlace.miss = miss;
        }
    }

    /** The rules of the search for a place to walk to, in its own order. */
    private static Rule footing(SchematicBuild build, Object worker, EntityPlayerMPFake p, SchematicSight sight, SitePits pits, BlockPos feet, BlockPos pos) {
        int now = p.level().getServer().getTickCount();
        if (!sight.known(feet) || !sight.known(feet.above()) || !sight.known(feet.below())) return Rule.UNSEEN;
        if (!(boolean) call(build, "standable", p, feet)) return Rule.NO_FOOTING;
        if (call(build, "unbuilt", feet.above())) return Rule.HEAD_IN_PLAN;
        if (pits.avoid(p, feet, now) || (boolean) call(worker, "hole", p, feet)) return Rule.PIT;
        if (pits.shutsIn(feet, pos)) return Rule.SHUTS_IN;
        if (!(boolean) call(worker, "reachable", feet)) return Rule.MARKED_UNREACHABLE;
        if (call(worker, "crowded", feet)) return Rule.TEAMMATE;
        List<?> way = call(build, "route", p, feet, 2400);
        return way.size() <= 1 && !p.blockPosition().equals(feet) ? Rule.NO_ROUTE : Rule.OPEN;
    }

    private static Rule column(SchematicBuild build, Object worker, EntityPlayerMPFake p, SchematicSight sight, SchematicPlan plan,
                               java.util.BitSet done, BlockPos base, BlockPos top) {
        for (var at = top.above(); at.getY() >= base.getY() - 1; at = at.below()) if (!sight.known(at)) return Rule.UNSEEN;
        if (!(boolean) call(build, "standable", p, base)) return Rule.NO_FOOTING;
        for (var at = base; at.getY() < top.getY(); at = at.above()) {
            int t = call(build, "targetAt", at);
            if (t >= 0 && done.get(t)) return Rule.COLUMN_IN_PLAN;
        }
        int rise = base.getY() - p.getBlockY();
        if (rise > 1 || rise < -3) return Rule.RISE;
        if (!(boolean) call(worker, "available", p, base)) return Rule.MARKED_UNREACHABLE;
        List<?> way = call(build, "route", p, base, 2400);
        return way.size() <= 1 && !p.blockPosition().equals(base) ? Rule.NO_ROUTE : Rule.PILLAR;
    }

    private static boolean free(ServerLevel level, BlockPos at) {
        var state = level.getBlockState(at);
        return state.getCollisionShape(level, at).isEmpty() && state.getFluidState().isEmpty();
    }

    private static String name(SchematicBuild build) { return ((SchematicPlan) get(build, "plan")).name; }

    private static boolean sturdy(ServerLevel level, BlockPos at) { return level.getBlockState(at).isFaceSturdy(level, at, Direction.UP); }

    private static String top(Map<String, Integer> counts, int most) {
        return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()))
                .limit(most).map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining("; "));
    }

    private static final Map<String, AccessibleObject> MEMBERS = new HashMap<>();

    @SuppressWarnings("unchecked") private static <T> T get(Object owner, String name) {
        try {
            var field = (Field) MEMBERS.computeIfAbsent(owner.getClass().getName() + "." + name, key -> {
                for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) try {
                    var f = type.getDeclaredField(name);
                    f.setAccessible(true);
                    return f;
                } catch (NoSuchFieldException up) { }
                throw new AssertionError("No field " + key);
            });
            return (T) field.get(owner);
        } catch (IllegalAccessException failure) {
            throw new AssertionError(failure);
        }
    }

    @SuppressWarnings("unchecked") private static <T> T call(Object owner, String name, Object... args) {
        try {
            var method = (Method) MEMBERS.computeIfAbsent(owner.getClass().getName() + "." + name + Arrays.stream(args).map(a -> a.getClass().getName()).toList(), key -> {
                for (Class<?> type = owner.getClass(); type != null; type = type.getSuperclass()) for (var m : type.getDeclaredMethods()) {
                    if (!m.getName().equals(name) || m.getParameterCount() != args.length || !fits(m.getParameterTypes(), args)) continue;
                    m.setAccessible(true);
                    return m;
                }
                throw new AssertionError("No method " + key);
            });
            return (T) method.invoke(owner, args);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static boolean fits(Class<?>[] types, Object[] args) {
        for (int i = 0; i < args.length; i++) {
            var type = types[i] == int.class ? Integer.class : types[i] == double.class ? Double.class : types[i] == boolean.class ? Boolean.class : types[i];
            if (!type.isInstance(args[i])) return false;
        }
        return true;
    }
}
