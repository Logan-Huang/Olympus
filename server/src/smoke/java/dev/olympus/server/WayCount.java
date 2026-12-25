package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.mixin.HeldKeys;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * How residents get to places: of all ticks with somewhere to go the share at a run, at a walk and standing, why it was no
 * run, and the way walked against the straight line, by job. One look at each resident a tick, right after the bodies have
 * moved. It changes nothing. A way is one walk that a job asked for, from its first tick to its last.
 */
final class WayCount {
    /** Blocks a tick at a steady sprint. What a tick falls short of that is time lost. */
    private static final double SPRINT = 0.2806;
    private static final double[] BINS = {4, 8, 16, 32};
    private static final String[] NAMES = {"under 4", "4 to 8", "8 to 16", "16 to 32", "over 32"};

    private static final int VAIN = 100, TRACE = 60;
    /** A jump within so many ticks after a landing is one of a row. */
    private static final int AGAIN = 12;

    private static final class Way {
        Object walk;
        String job, who, end = "OPEN";
        Vec3 from, to;
        BlockPos goal;
        int began, ticks, run, walked, stood, food;
        /** Ticks in the air after a run-up that were too slow for {@link #run}. To the eye they belong to the run. */
        int leaps;
        double length, nearest = Double.POSITIVE_INFINITY;
        /** Ticks in stretches of {@link #VAIN} or more that brought it no block nearer to the goal. */
        int vain, stale;
        /** Standing at the goal, once there: for a log to fall, for somebody to take what is handed over. Part of the ticks. */
        int waits;
        boolean there;
        /** Where it was every {@link #TRACE} ticks, and how long the way was for somebody who knows the whole map. */
        final StringBuilder trace = new StringBuilder();
        double shortest = Double.NaN;
        final Map<String, double[]> causes = new HashMap<>();
        double straight() { return to.subtract(from).horizontalDistance(); }
        double lost() { return ticks - straight() / SPRINT; }
    }

    private static final class Body {
        Way way;
        Vec3 at;
        float yaw;
        int since = Integer.MAX_VALUE / 2;
        /** When the feet were last on the ground: how high, whether at a run, and how long before that they had landed. */
        double floor;
        boolean ran, flew;
        int grounded = AGAIN;
    }

    private static final class Sum {
        int ways, failed, ticks, run, walked, stood, vain, waits, leaps;
        double length, straight;
        /** Of the ways whose shortest length is known. */
        double shortest, over;
        final Map<String, double[]> causes = new HashMap<>();
        void add(Way w) {
            ways++;
            if (w.end.startsWith("FAILED")) failed++;
            ticks += w.ticks;
            run += w.run;
            walked += w.walked;
            stood += w.stood;
            vain += w.vain;
            waits += w.waits;
            leaps += w.leaps;
            length += w.length;
            straight += w.straight();
            if (w.shortest > 0) {
                shortest += w.shortest;
                over += w.length;
            }
            w.causes.forEach((cause, spent) -> { var row = causes.computeIfAbsent(cause, c -> new double[2]); row[0] += spent[0]; row[1] += spent[1]; });
        }
    }

    private final Logger log;
    private final Map<UUID, Body> bodies = new HashMap<>();
    private final List<Way> ways = new ArrayList<>();
    private final Map<String, Integer> pauses = new HashMap<>();
    private int tick, present;

    WayCount(Logger log) { this.log = log; }

    /** Once for each resident and tick, after the bodies have moved. */
    void look(String who, EntityPlayerMPFake p, String state, int now) {
        tick = now;
        present++;
        var note = WayNotes.NOW.remove(p.getUUID());
        var body = bodies.computeIfAbsent(p.getUUID(), id -> new Body());
        var before = body.at == null ? p.position() : body.at;
        double moved = p.position().subtract(before).horizontalDistance();
        float turned = Math.abs(Mth.wrapDegrees(p.getYRot() - body.yaw));
        body.at = p.position();
        body.yaw = p.getYRot();
        if (moved > 3) moved = 0; // Woke up at the spawn.
        if (p.onGround()) {
            body.grounded = body.flew ? 1 : body.grounded + 1;
            body.floor = p.getY();
            body.ran = p.isSprinting() && moved >= 0.16;
        }
        body.flew = !p.onGround();
        if (note != null && note.outer == null) note.outer = note.navigator;
        if (note == null || note.outer == null) {
            if (body.way != null) close(body);
            body.since++;
            if (moved < 0.02 && p.onGround() && !p.isSwinging() && !p.isUsingItem() && !p.isSleeping() && p.containerMenu == p.inventoryMenu)
                pauses.merge(CrewClock.plain(state), 1, Integer::sum);
            return;
        }
        // Whoever steers without a walk of its own begins another way with another goal.
        if (body.way != null && (body.way.walk != note.outer || note.outer == note.navigator && note.goal != null && body.way.goal != null
                && Vec3.atBottomCenterOf(body.way.goal).distanceTo(note.goal) > 3)) close(body);
        if (body.way == null) {
            var way = body.way = new Way();
            way.walk = note.outer;
            way.who = who;
            way.job = note.outer.getClass().getSimpleName() + " " + WayNotes.of(note.outer) + " " + CrewClock.plain(state);
            way.from = before;
            way.began = now;
            way.food = p.getFoodData().getFoodLevel();
            way.goal = goal(note);
        }
        var way = body.way;
        way.ticks++;
        way.length += moved;
        way.to = p.position();
        if (way.ticks % TRACE == 1 && way.trace.length() < 600) way.trace.append(p.blockPosition().toShortString().replace(" ", "")).append(' ');
        boolean run = p.isSprinting() && moved >= 0.16;
        if (run) way.run++;
        else if (moved >= 0.06) way.walked++;
        else way.stood++;
        if (!run && !p.onGround() && body.ran && moved >= 0.06) way.leaps++;
        // The first ticks inside the radius belong to the way: it ends with a body at rest.
        boolean inside = note.outer == note.navigator && note.goal.subtract(p.position()).horizontalDistance() <= note.radius + 0.1;
        boolean waits = way.there && inside && moved < 0.06;
        if (waits) way.waits++;
        way.there = inside && (way.there || moved < 0.06);
        var row = way.causes.computeIfAbsent(run ? "run" : waits ? "wait at the goal" : (moved >= 0.06 ? "walk " : "stand ") + cause(note, p, turned, body), c -> new double[2]);
        row[0]++;
        row[1] += 1 - Math.min(1, moved / SPRINT);
        double left = way.goal == null ? 0 : Vec3.atBottomCenterOf(way.goal).subtract(p.position()).horizontalDistance();
        if (left <= way.nearest - 1) {
            way.nearest = left;
            way.stale = 0;
        } else if (way.goal != null && ++way.stale >= VAIN) way.vain += way.stale == VAIN ? VAIN : 1;
        body.since = 0;
        if (note.outer == note.navigator && left <= note.radius + 0.1) way.end = "SUCCESS";
        if (note.outcome != null && !note.outcome.equals("RUNNING")) {
            way.end = note.detail == null ? note.outcome : note.outcome + "(" + note.detail + ")";
            close(body);
        }
    }

    private void close(Body body) {
        ways.add(body.way);
        body.way = null;
    }

    private static BlockPos goal(WayNotes.Note note) {
        if (note.outer instanceof Walk walk) return BlockPos.containing(WayCount.<Vec3>get(walk, "goal"));
        if (note.outer instanceof Trek trek) return get(trek, "goal");
        return note.goal == null ? null : BlockPos.containing(note.goal);
    }

    /** The first reason that holds, from what the walk is doing down to what the feet may do. */
    private static String cause(WayNotes.Note note, EntityPlayerMPFake p, float turned, Body body) {
        if (p.isInLiquid()) return "swimming";
        if (note.inner instanceof Walk walk) {
            for (var part : List.of("flight", "swim", "shelf")) if (get(walk, part) != null) return part;
            if (WayCount.<Integer>get(walk, "giveWay") > 0) return "giving way";
            Object journey = get(walk, "journey");
            if (journey != null) {
                Object clearing = get(walk, "clearing");
                if (clearing instanceof CanopyStep step && step.active()) return "opening leaves";
                if (get(journey, "search") != null) return "settled look";
                if (get(journey, "target") == null && note.navigator == null) return "stop before a look";
            }
            if (get(walk, "trail") != null) return "looking for a trail";
        } else if (note.inner instanceof Trek trek) {
            for (var part : List.of("hole", "descent", "swim")) if (get(trek, part) != null) return "trek " + part;
            if (note.navigator == null) return "trek plan";
        }
        var navigator = note.navigator;
        if (navigator == null) return !note.pressed ? "no steps" : !note.wanted ? "site steps walked" : note.runs ? "site steps getting up speed" : "site steps head still turning";
        Runner runner = get(navigator, "runner");
        boolean planned = !WayCount.<Collection<?>>get(navigator, "path").isEmpty() || runner != null && !runner.course().isEmpty();
        if (get(navigator, "search") != null || runner != null && runner.searching() && !planned) return "route search";
        var keys = (HeldKeys) Survival.inputs(p);
        boolean still = keys.olympus$forward() == 0 && keys.olympus$strafing() == 0;
        double left = note.goal == null ? 99 : note.goal.subtract(p.position()).horizontalDistance();
        if (still && turned > 15) return "turning";
        if (still) return left <= note.radius + 0.6 ? "arriving" : "keys up";
        if (!p.onGround()) return air(navigator, runner, note, body);
        if (p.isShiftKeyDown()) return "sneaking";
        if (note.emergency) return "hurt walk";
        if (!note.run) return "small radius";
        if (!MealPolicy.runs(p.getFoodData().getFoodLevel(), Meal.slot(p) >= 0, WayCount.<Boolean>get(navigator, "conserveFood"))) return "saving food";
        if (p.getHealth() < 12) return "health";
        if (planned) return planned(navigator, runner, note, p);
        if (p.isSprinting()) return "picking up speed";
        if (p.horizontalCollision) return "against a wall";
        if (left - note.radius < 2.25) return "last blocks";
        float course = note.goal == null ? p.getYRot() : (float) Math.toDegrees(Math.atan2(-(note.goal.x - p.getX()), note.goal.z - p.getZ()));
        if (Math.abs(Heading.difference(course, p.getYRot())) >= 10) return "bend";
        return note.lane ? "lane" : "no room ahead";
    }

    /** How the jump or the fall began, and where it goes. */
    private static String air(Object navigator, Runner runner, WayNotes.Note note, Body body) {
        var next = next(navigator, runner);
        double rise = next == null ? 0 : next.y() - body.floor;
        return "in the air " + (rise > 0.6 ? "up" : rise < -0.6 ? "down" : "level") + (body.ran ? " from a run" : body.grounded < AGAIN ? " from a walk again" : " from a walk")
                + (runner == null && !note.pressed ? " old feet" : "");
    }

    private static String planned(Object navigator, Runner runner, WayNotes.Note note, EntityPlayerMPFake p) {
        if (!note.pressed) return "planned old feet";
        if (note.wanted) return note.runs ? "planned getting up speed" : "planned head still turning";
        var next = next(navigator, runner);
        double rise = next == null ? 0 : next.y() - p.getY(), gap = next == null ? 0 : Math.hypot(next.cell().x() + 0.5 - p.getX(), next.cell().z() + 0.5 - p.getZ());
        if (rise > 0.6) return "planned up to a step";
        if (rise < -0.6) return "planned down to a step";
        return gap < 1.3 ? "planned short piece" : "planned ground not clear";
    }

    private static NavigationRoute.Step next(Object navigator, Runner runner) {
        if (runner != null && !runner.course().isEmpty()) return runner.course().first();
        Course guided = get(navigator, "guided");
        if (runner == null && guided != null && !guided.isEmpty()) return guided.first();
        return ((Collection<?>) WayCount.<Object>get(navigator, "path")).stream().map(NavigationRoute.Step.class::cast).findFirst().orElse(null);
    }

    void report(String when) { report(when, null); }

    /** @param level at the end of a scene only: compare every way of eight blocks or more with the shortest one over the real map */
    void report(String when, ServerLevel level) {
        var all = new ArrayList<>(ways);
        for (var body : bodies.values()) if (body.way != null) all.add(body.way);
        if (level != null) for (var way : all) if (way.straight() >= BINS[1])
            way.shortest = CourseLength.shortest(level, BlockPos.containing(way.from.add(0, 0.01, 0)), BlockPos.containing(way.to.add(0, 0.01, 0)), 0);
        var total = new Sum();
        all.forEach(total::add);
        log.info("WAYS {} tick={} residentTicks={} onTheWay={}% {}", when, tick, present, percent(total.ticks, present), line(total));
        log.info("WAYS {} lost {}", when, causes(total, 40));
        for (int bin = 0; bin < NAMES.length; bin++) {
            var sum = new Sum();
            for (var way : all) if (bin(way.straight()) == bin) sum.add(way);
            if (sum.ways > 0) log.info("WAYS {} distance {}: {} | {}", when, NAMES[bin], line(sum), causes(sum, 6));
        }
        var jobs = new HashMap<String, Sum>();
        for (var way : all) jobs.computeIfAbsent(way.job, j -> new Sum()).add(way);
        jobs.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue().ticks)).limit(32)
                .forEach(e -> log.info("WAYS {} job {}: {} | {}", when, e.getKey(), line(e.getValue()), causes(e.getValue(), 10)));
        all.stream().sorted(Comparator.comparingDouble(w -> -w.lost())).limit(24).forEach(w -> log.info(
                "WAYS {} worst {} {} tick={} from={} to={} goal={} end={} food={} ticks={} run={} walk={} stand={} vain={} walked={} straight={} shortest={} | {} | {}", when, w.who, w.job,
                w.began, BlockPos.containing(w.from).toShortString(), BlockPos.containing(w.to).toShortString(), w.goal == null ? "-" : w.goal.toShortString(), w.end, w.food,
                w.ticks, w.run, w.walked, w.stood, w.vain, round(w.length), round(w.straight()), round(w.shortest), causes(w.causes, 4), w.trace));
        all.stream().filter(w -> w.end.startsWith("FAILED")).limit(24).forEach(w -> log.info("WAYS {} failed {} {} tick={} from={} to={} goal={} ticks={} {}", when, w.who, w.job, w.began,
                BlockPos.containing(w.from).toShortString(), BlockPos.containing(w.to).toShortString(), w.goal == null ? "-" : w.goal.toShortString(), w.ticks, w.end));
        log.info("WAYS {} standing between ways {}", when, pauses.entrySet().stream().sorted(Comparator.comparingInt(e -> -e.getValue())).limit(16)
                .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining(" | ")));
    }

    private static int bin(double straight) {
        int bin = 0;
        while (bin < BINS.length && straight >= BINS[bin]) bin++;
        return bin;
    }

    private static String line(Sum s) {
        String real = s.shortest == 0 ? "" : String.format(Locale.ROOT, " overShortest=%.2f", s.over / s.shortest);
        if (s.leaps > 0) real += " runWithItsLeaps=" + percent(s.run + s.leaps, s.ticks) + "%";
        // Without the waits, for the comparison of the walking alone. The figures before it hold everything.
        if (s.waits > 0) real += String.format(Locale.ROOT, " waits=%d withoutWaits(stand=%s%% speed=%.3f)", s.waits,
                percent(s.stood - s.waits, s.ticks - s.waits), s.straight / Math.max(1, s.ticks - s.waits));
        return String.format(Locale.ROOT, "ways=%d failed=%d ticks=%d run=%s%% walk=%s%% stand=%s%% vain=%s%% walked=%.0f straight=%.0f detour=%.2f speed=%.3f", s.ways, s.failed, s.ticks,
                percent(s.run, s.ticks), percent(s.walked, s.ticks), percent(s.stood, s.ticks), percent(s.vain, s.ticks), s.length, s.straight, s.length / Math.max(1, s.straight), s.straight / Math.max(1, s.ticks)) + real;
    }

    private static String causes(Sum s, int most) { return causes(s.causes, most); }

    /** Ticks with this reason, and how many of them a run would have saved. */
    private static String causes(Map<String, double[]> causes, int most) {
        return causes.entrySet().stream().filter(e -> !e.getKey().equals("run")).sorted(Comparator.comparingDouble(e -> -e.getValue()[1])).limit(most)
                .map(e -> String.format(Locale.ROOT, "%s=%.0f/%.0f", e.getKey(), e.getValue()[0], e.getValue()[1])).collect(Collectors.joining(", "));
    }

    private static String percent(double part, double all) { return String.format(Locale.ROOT, "%.0f", 100 * part / Math.max(1, all)); }
    private static String round(double value) { return String.format(Locale.ROOT, "%.1f", value); }

    private static final Map<String, Field> FIELDS = new HashMap<>();

    @SuppressWarnings("unchecked")
    private static <T> T get(Object from, String name) {
        try {
            var key = from.getClass().getName() + "." + name;
            var field = FIELDS.get(key);
            if (field == null) {
                field = from.getClass().getDeclaredField(name);
                field.setAccessible(true);
                FIELDS.put(key, field);
            }
            return (T) field.get(from);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(from.getClass() + " has no " + name, error);
        }
    }
}
