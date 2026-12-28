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
        /** For a way over the site the same once more, with what lay ahead of the feet, see {@link SiteWayCause}. */
        final Map<String, double[]> brakes = new HashMap<>();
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
        /** The highest place since the feet were last on the ground, the health a tick ago and the last way over the site. */
        double top = Double.NaN;
        float health = Float.NaN;
        int siteWay = -1000;
        /** Where the feet were last on the ground, on which way and before which of its steps. */
        Vec3 off = Vec3.ZERO;
        Object offWay;
        int offIndex;
        /** The way over the site of a tick ago: whether it was at a run, whether on its own keys, for how long, and the ticks at its last step. */
        Object feet;
        boolean runs, swift, last;
        int spent, stall, atEnd;
        final Track track = new Track();
    }

    /** The last two blocks walked on one way, to find its turns. */
    private static final class Track {
        private record Point(double x, double z, double walked) {}
        private final java.util.ArrayDeque<Point> points = new java.util.ArrayDeque<>();
        private double walked, turned;

        void clear() {
            points.clear();
            walked = turned = 0;
        }

        /** @return the angle between the last block and the one before it, at most once a block, or -1 */
        double angle(Vec3 at, double moved) {
            if (moved < 0.01) return -1;
            walked += moved;
            points.add(new Point(at.x, at.z, walked));
            Point first = null, middle = null;
            for (var p : points) {
                if (p.walked <= walked - 2) first = p;
                if (p.walked <= walked - 1) middle = p;
            }
            if (first == null) return -1;
            while (points.getFirst() != first) points.removeFirst();
            double ax = middle.x - first.x, az = middle.z - first.z, bx = at.x - middle.x, bz = at.z - middle.z, a = Math.hypot(ax, az), b = Math.hypot(bx, bz);
            if (a < 0.75 || b < 0.75 || walked - turned < 1) return -1;
            double angle = Math.toDegrees(Math.acos(Math.clamp((ax * bx + az * bz) / (a * b), -1, 1)));
            if (angle < 60) return -1;
            turned = walked;
            return angle;
        }
    }

    /** What the feet did in one part of the world. A turn of 60 to 120 degrees within two blocks is one at a right angle, a sharper one goes back. */
    private static final class Ground {
        int ticks, run, leaps, square, back;
        double walked, ran;
        @Override public String toString() {
            return String.format(Locale.ROOT, "ticks=%d run=%.1f%% runWithItsLeaps=%.1f%% blocks=%.0f ranOfThem=%.1f%% rightAngles=%d per100=%.1f back=%d per100=%.1f", ticks, 100.0 * run / Math.max(1, ticks),
                    100.0 * (run + leaps) / Math.max(1, ticks), walked, 100 * ran / Math.max(1, walked), square, 100 * square / Math.max(1, walked), back, 100 * back / Math.max(1, walked));
        }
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
        /** Only the length of a way over the site and what braked it. */
        void brakes(Way w) {
            ways++;
            ticks += w.ticks;
            length += w.length;
            w.brakes.forEach((cause, spent) -> { var row = causes.computeIfAbsent(cause, c -> new double[2]); row[0] += spent[0]; row[1] += spent[1]; });
        }
    }

    private final Logger log;
    private final Map<UUID, Body> bodies = new HashMap<>();
    private final List<Way> ways = new ArrayList<>();
    private final Map<String, Integer> pauses = new HashMap<>();
    /** Falls of more than two and of more than three blocks and what cost health: everywhere, and on ways over the site or up to a second later. */
    private final Map<String, double[]> harm = new java.util.TreeMap<>();
    /** How the ways over the site were walked to their end, and where a run or the own keys were given up. */
    private final Map<String, Integer> feet = new java.util.TreeMap<>();
    private final Map<String, Ground> grounds = new java.util.TreeMap<>();
    private BlockPos plot;
    private int plotWidth, plotLength;
    private int tick, present, siteTicks, falls;
    private SchematicBuild site;

    WayCount(Logger log) { this.log = log; }

    /** Where the house stands or will stand. */
    void plot(SchematicBuild build, SchematicPlan plan) {
        site = build;
        plot = build.origin;
        plotWidth = plan.width();
        plotLength = plan.length();
    }

    /** Inside the plot or up to 16 blocks beside it. */
    private boolean onSite(Vec3 at) {
        return plot != null && at.x >= plot.getX() - 16 && at.x <= plot.getX() + plotWidth + 16 && at.z >= plot.getZ() - 16 && at.z <= plot.getZ() + plotLength + 16;
    }

    private boolean outside(Vec3 at) {
        return plot == null || at.x < plot.getX() || at.x > plot.getX() + plotWidth || at.z < plot.getZ() || at.z > plot.getZ() + plotLength;
    }

    private void ground(Ground sum, double moved, boolean run, boolean leap, double angle) {
        sum.ticks++;
        sum.walked += moved;
        if (run) sum.run++;
        if (leap) sum.leaps++;
        if (run || leap) sum.ran += moved;
        if (angle > 120) sum.back++;
        else if (angle >= 0) sum.square++;
    }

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
        harm(p, body, note, now, moved);
        feet(p, body, note);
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
            body.track.clear();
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
        boolean leap = !run && !p.onGround() && body.ran && moved >= 0.06;
        if (leap) way.leaps++;
        double angle = body.track.angle(p.position(), moved);
        boolean here = onSite(p.position());
        ground(grounds.computeIfAbsent(here ? "on the site" : "elsewhere", k -> new Ground()), moved, run, leap, angle);
        if (here && note.outer.getClass().getSimpleName().equals("Follow")) ground(grounds.computeIfAbsent("on the site by its own steps", k -> new Ground()), moved, run, leap, angle);
        // The first ticks inside the radius belong to the way: it ends with a body at rest.
        boolean inside = note.outer == note.navigator && note.goal.subtract(p.position()).horizontalDistance() <= note.radius + 0.1;
        boolean waits = way.there && inside && moved < 0.06;
        if (waits) way.waits++;
        way.there = inside && (way.there || moved < 0.06);
        var row = way.causes.computeIfAbsent(run ? "run" : waits ? "wait at the goal" : (moved >= 0.06 ? "walk " : "stand ") + cause(note, p, turned, body), c -> new double[2]);
        row[0]++;
        row[1] += 1 - Math.min(1, moved / SPRINT);
        if (note.outer.getClass().getSimpleName().equals("Follow") && !waits) {
            var brake = way.brakes.computeIfAbsent(run ? "run" + SiteWayCause.mate(p) : SiteWayCause.of(note.outer, p, note.pressed, note.wanted, note.runs, body.ran), c -> new double[2]);
            brake[0]++;
            brake[1] += 1 - Math.min(1, moved / SPRINT);
        }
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

    private void harm(EntityPlayerMPFake p, Body body, WayNotes.Note note, int now, double moved) {
        if (note != null && note.outer != null && note.outer.getClass().getSimpleName().equals("Follow")) {
            body.siteWay = now;
            siteTicks++;
        }
        String where = now - body.siteWay <= 20 ? "site " : "elsewhere ";
        double fell = Double.isNaN(body.top) || moved > 3 ? 0 : body.top - p.getY();
        if (p.onGround() || p.isInWater() || p.onClimbable() || moved > 3) body.top = p.getY();
        else body.top = Double.isNaN(body.top) ? p.getY() : Math.max(body.top, p.getY());
        if (p.onGround() && fell > 2.01) harm.computeIfAbsent(where + (fell > 3.01 ? "fell over three" : "fell over two"), k -> new double[2])[0]++;
        if (p.onGround() && fell > 3.01 && falls++ < 200) log.info("WAYS fall {} {}tick={} fell={} off={} at={} speed={} {}", p.getScoreboardName(), where, now,
                String.format(Locale.ROOT, "%.2f", fell), spot(body.off), spot(p.position()), String.format(Locale.ROOT, "%.2f", p.getDeltaMovement().horizontalDistance()), planned(body.offWay, body.offIndex) + around(body.offWay, body.off));
        if (p.onGround()) {
            body.off = p.position();
            body.offWay = note == null ? null : note.outer;
            body.offIndex = body.offWay != null && body.offWay.getClass().getSimpleName().equals("Follow") ? get(body.offWay, "index") : 0;
        }
        float lost = body.health - p.getHealth();
        body.health = p.getHealth();
        if (!(lost > 0)) return;
        var source = p.getLastDamageSource();
        var row = harm.computeIfAbsent(where + "hurt by " + (source == null ? "?" : source.getMsgId()), k -> new double[2]);
        row[0]++;
        row[1] += lost;
    }

    private static String spot(Vec3 at) { return String.format(Locale.ROOT, "%.2f,%.2f,%.2f", at.x, at.y, at.z); }

    /** The next steps of a way over the site from where the body stands, for a fall that begins now. */
    private static String planned(Object way, int index) {
        String name = way == null ? "no way" : way.getClass().getSimpleName();
        if (!name.equals("Follow")) return name;
        List<SchematicRoute.Step> steps = get(way, "steps");
        var text = new StringBuilder(has(way, "course") && get(way, "course") != null ? "Follow at a run:" : "Follow:");
        for (int i = Math.max(0, index - 1); i < Math.min(steps.size(), index + 5); i++)
            text.append(' ').append(steps.get(i).feet().x()).append(',').append(steps.get(i).y()).append(',').append(steps.get(i).feet().z()).append(steps.get(i).ladder() != null ? "L" : "");
        return text.toString();
    }

    /** Steps of a way to the end of the walk on foot without a fall over three blocks, as the crew knows the ground just after one. */
    private String around(Object way, Vec3 off) {
        if (site == null || way == null || !way.getClass().getSimpleName().equals("Follow")) return "";
        List<SchematicRoute.Step> steps = get(way, "steps");
        SchematicRoute.Ground ground;
        try {
            var method = SchematicBuild.class.getDeclaredMethod("ground");
            method.setAccessible(true);
            ground = (SchematicRoute.Ground) method.invoke(site);
        } catch (ReflectiveOperationException error) {
            return " around=?";
        }
        // The body can hang over the edge with its middle. Its last whole step is where the way round begins.
        var from = steps.stream().filter(step -> Math.abs(step.y() - off.y) < 0.1).min(Comparator.comparingDouble(step ->
                Math.hypot(step.feet().x() + 0.5 - off.x, step.feet().z() + 0.5 - off.z))).orElse(null);
        var to = steps.getLast().feet();
        if (from == null) return " around=?";
        var far = new HashMap<SchematicRoute.Cell, Integer>(Map.of(from.feet(), 0));
        var next = new java.util.ArrayDeque<>(List.of(from.feet()));
        while (!next.isEmpty() && far.size() < 6000) {
            var at = next.poll();
            if (at.equals(to)) return " around=" + far.get(at);
            double stand = ground.stand(at);
            for (int side = 0; side < 4; side++) for (int dy = 1; dy >= -3; dy--) {
                var cell = at.offset(side == 0 ? 1 : side == 1 ? -1 : 0, dy, side == 2 ? 1 : side == 3 ? -1 : 0);
                double y = ground.stand(cell);
                if (far.containsKey(cell) || Double.isNaN(y) || y - stand < -3.01 || !SchematicRoute.canStep(ground, at, stand, cell, y)) continue;
                far.put(cell, far.get(at) + 1);
                next.add(cell);
            }
        }
        return next.isEmpty() ? " around=none of " + far.size() : " around=far";
    }

    /** Whether a way over the site ends at rest by itself, or only because its patience for a step or for standing about ran out. */
    private void feet(EntityPlayerMPFake p, Body body, WayNotes.Note note) {
        var way = note != null && note.outer != null && note.outer.getClass().getSimpleName().equals("Follow") ? note.outer : null;
        if (way == null) {
            body.feet = null;
            return;
        }
        boolean runs = has(way, "course") && get(way, "course") != null, swift = get(way, "swift");
        String where = body.last ? "at the end " : "on the way ", why = body.stall >= 10 ? "stood" : body.spent >= 60 ? "too long" : "no way on";
        if (body.feet != way) body.atEnd = 0;
        else {
            if (body.runs && !runs) feet.merge(where + "run given up, " + why, 1, Integer::sum);
            if (body.swift && !swift) feet.merge(where + "own keys given up, " + (body.stall >= 10 ? "stood" : "too long"), 1, Integer::sum);
        }
        List<SchematicRoute.Step> steps = get(way, "steps");
        var end = steps.getLast();
        if (Math.hypot(end.feet().x() + 0.5 - p.getX(), end.feet().z() + 0.5 - p.getZ()) < 0.6 && Math.abs(end.y() - p.getY()) < 0.3) body.atEnd++;
        if ("SUCCESS".equals(note.outcome)) {
            String how = runs ? "arrived at a run" : swift ? "arrived from cell to cell" : "arrived with the navigator";
            feet.merge(how, 1, Integer::sum);
            feet.merge(how + ", ticks at the end", body.atEnd, Integer::sum);
            if (body.atEnd > 20) feet.merge(how + " after more than 20 ticks at the end", 1, Integer::sum);
        }
        body.feet = way;
        body.runs = runs;
        body.swift = swift;
        body.last = WayCount.<Integer>get(way, "index") == steps.size() - 1;
        body.spent = get(way, "ticks");
        body.stall = get(way, "stall");
    }

    /** An older version of the way may lack the field. */
    private static boolean has(Object from, String name) {
        return java.util.Arrays.stream(from.getClass().getDeclaredFields()).anyMatch(field -> field.getName().equals(name));
    }

    /** How the ways over the site ended, places left out. */
    private static String ending(String end) {
        return !end.startsWith("FAILED") ? end : end.replaceAll("\\[[^]]*]|-?\\d+", "").replaceAll("[ ,]+", " ").trim();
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
        // Keys do little in the air. How the body took off decides about these ticks.
        if (navigator == null && note.pressed && !p.onGround()) return "site steps in the air " + (p.getY() < body.floor - 0.1 ? "down" : "up") + (body.ran ? " from a run" : " from a walk");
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
        var ends = new java.util.TreeMap<String, Integer>();
        for (var way : all) if (way.job.startsWith("Follow")) ends.merge(ending(way.end), 1, Integer::sum);
        log.info("WAYS {} harm residentTicks={} siteWayTicks={} {} | ends of site ways {}", when, present, siteTicks, harm.entrySet().stream()
                .map(e -> e.getKey() + "=" + (int) e.getValue()[0] + (e.getValue()[1] > 0 ? "/" + round(e.getValue()[1]) : "")).collect(Collectors.joining(", ")), ends);
        log.info("WAYS {} feet of site ways {}", when, feet);
        for (boolean outside : new boolean[]{false, true}) for (boolean far : new boolean[]{false, true}) {
            var sum = new Sum();
            for (var way : all) if (way.job.startsWith("Follow") && outside(way.from) == outside && way.ticks >= VAIN == far) sum.brakes(way);
            if (sum.ways > 0) log.info("WAYS {} site ways {}, {}: ways={} ticks={} walked={} speed={} lost={} | {}", when, outside ? "from outside the plot" : "inside the plot",
                    far ? "100 ticks or more" : "under 100 ticks", sum.ways, sum.ticks, round(sum.length), String.format(Locale.ROOT, "%.3f", sum.length / Math.max(1, sum.ticks)),
                    round(sum.ticks - sum.length / SPRINT), sum.causes.entrySet().stream().sorted(Comparator.comparingDouble(e -> -e.getValue()[1])).limit(40)
                            .map(e -> String.format(Locale.ROOT, "%s=%.0f/%.0f", e.getKey(), e.getValue()[0], e.getValue()[1])).collect(Collectors.joining("; ")));
        }
        grounds.forEach((where, sum) -> log.info("WAYS {} ground {}: {}", when, where, sum));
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
    static <T> T get(Object from, String name) {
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
