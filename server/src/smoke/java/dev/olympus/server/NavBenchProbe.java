package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Disposable flat world only. A fixed set of obstacle courses measures ordinary walks:
 * arrival, ticks, stops, sprinting, turning, damage and the server time spent in each walk tick.
 * The fixture arranges blocks, positions and vitals. Every walk uses the production skill.
 */
public final class NavBenchProbe {
    /** Time on the processor, not on the wall: other programs run on the same machine. */
    private static final java.lang.management.ThreadMXBean CLOCK = java.lang.management.ManagementFactory.getThreadMXBean();
    private static final int FEET = -60;
    private static final int GROUND = FEET - 1;
    /** The first four walk every course. The others come for the crowds, so that they stand in nobody's way before. */
    private static final List<String> FEW = List.of("Atlas", "Hermes", "Athena", "Apollo");
    private static final List<String> CREW = java.util.stream.Stream.concat(FEW.stream(), Roster.SLOTS.stream().filter(s -> !FEW.contains(s))).toList();

    /** @param facing degrees the head is turned away from the goal at the start */
    private record Leg(int actor, Vec3 start, BlockPos goal, double radius, float facing) {
        Leg(int actor, Vec3 start, BlockPos goal, double radius) { this(actor, start, goal, radius, 0); }
    }
    /** What {@link Gather} and other work do for the last blocks: a {@link Navigator} that looks for no way round and may say that there is none. */
    private static final class Errand {
        final Navigator navigator = new Navigator();
        final Vec3 goal;
        final double radius;
        String detail = "";
        Errand(Leg leg) {
            goal = Vec3.atBottomCenterOf(leg.goal);
            radius = leg.radius;
        }
        Skill.Outcome tick(EntityPlayerMPFake p) {
            var result = navigator.tick(p, goal, radius);
            detail = result.name();
            return result == Navigator.Result.WALKING ? Skill.Outcome.RUNNING : result == Navigator.Result.ARRIVED ? Skill.Outcome.SUCCESS : Skill.Outcome.FAILED;
        }
    }
    /** On the generated ground of the default seed instead of the built courses, with {@code -PnavWild=errands}. */
    private static final int WILD = Integer.getInteger("olympus.test.navWild", 0);
    /** Nobody may hop or pace on one spot longer than this before the walk ends. */
    private static final int SPOT_TICKS = 110;
    /** @param shut nobody gets out here unharmed, and everybody has to say so instead of trying */
    private record Course(String name, int timeout, Consumer<ServerLevel> build, List<Leg> legs,
                          java.util.function.BiConsumer<ServerLevel, Integer> change, boolean shut) {
        Course(String name, int timeout, Consumer<ServerLevel> build, List<Leg> legs, java.util.function.BiConsumer<ServerLevel, Integer> change) {
            this(name, timeout, build, legs, change, false);
        }
        Course(String name, int timeout, Consumer<ServerLevel> build, List<Leg> legs) {
            this(name, timeout, build, legs, (level, tick) -> {});
        }
    }

    private static final class Run {
        final Leg leg;
        final Walk walk;
        final Errand errand;
        Vec3 spot;
        int since, stay, air;
        Skill.Outcome outcome = Skill.Outcome.RUNNING;
        String detail = "";
        int ticks, idle, starts, sprint, wet, trespass;
        final double shortest;
        double travelled, turn, peakTurn, lowest = Double.POSITIVE_INFINITY;
        long nanos, maxNanos;
        Vec3 last;
        float yaw;
        boolean moving = true;

        Run(Course course, Leg leg, double shortest) {
            this.leg = leg;
            this.shortest = shortest;
            boolean rock = course.name.startsWith("rock");
            this.walk = new Walk(leg.goal, leg.radius);
            if (rock || course.name.startsWith("rift") || course.name.startsWith("built")) walk.surfaceTrip(BlockPos.containing(leg.start));
            if (rock) walk.overland(new Downhill());
            this.errand = WILD > 0 && !rock ? new Errand(leg) : null;
        }
    }

    private static final List<String> ONLY = java.util.Arrays.stream(
            System.getProperty("olympus.test.navCourses", "").split(",")).filter(n -> !n.isBlank()).toList();
    private boolean scattered;
    private final List<Course> courses = java.util.stream.IntStream.range(0, Integer.getInteger("olympus.test.navRepeat", 1)).boxed()
            .flatMap(i -> (WILD > 0 ? wild() : courses()).stream().filter(c -> ONLY.isEmpty() || ONLY.contains(c.name))).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    private final List<String> lines = new ArrayList<>();
    private int invited;
    /** What all walkers of a course cost together, tick by tick. */
    private final List<Long> crowd = new ArrayList<>();
    private int course = -1, wait, ticks;
    private List<Run> runs = List.of();
    private int arrived, refused, failed, legs, totalTicks, totalIdle, totalSprint, totalStarts, totalRelays;
    private int trampled, trespassed;
    private final List<String> stuck = new ArrayList<>();
    private int longTicks, longSprint, totalWet;
    private double totalTravelled, totalShortest;
    private long totalNanos, peakNanos, walkTicks;
    private double totalDamage;
    private static final WalkSamples SAMPLES = Boolean.getBoolean("olympus.test.navProfile") ? new WalkSamples() : null;
    private static final boolean TRACE = Boolean.getBoolean("olympus.test.navTrace");

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (invited == 0) {
            invited = FEW.size();
            server.tickRateManager().setTickRate(100);
            for (var alias : FEW.subList(1, FEW.size())) command.accept("spawn " + alias);
        }
        boolean over = runs.isEmpty() && wait == 0;
        if (over && invited < CREW.size() && course + 1 < courses.size() && courses.get(course + 1).legs.size() > invited) {
            for (var alias : CREW.subList(invited, CREW.size())) command.accept("spawn " + alias);
            invited = CREW.size();
        }
        var crew = CREW.subList(0, invited).stream().map(a -> server.getPlayerList().getPlayerByName("AI." + a)).toList();
        if (crew.stream().anyMatch(java.util.Objects::isNull)) return false;
        var level = server.overworld();
        if (WILD > 0 && !scattered) {
            scattered = true;
            scatter(level);
        }
        if (course < 0 || over) {
            if (++course >= courses.size()) return finish();
            var next = courses.get(course);
            next.build.accept(level);
            for (var leg : next.legs) {
                var p = crew.get(leg.actor);
                var delta = Vec3.atBottomCenterOf(leg.goal).subtract(leg.start);
                p.snapTo(leg.start, (float) Math.toDegrees(Math.atan2(-delta.x, delta.z)) + leg.facing, 0);
                p.connection.resetPosition();
                p.setDeltaMovement(Vec3.ZERO);
            }
            wait = 40;
            return false;
        }
        if (wait > 0) {
            var next = courses.get(course);
            for (var leg : next.legs) {
                var p = crew.get(leg.actor);
                p.setHealth(p.getMaxHealth());
                p.getFoodData().setFoodLevel(20);
                p.getFoodData().setSaturation(5);
            }
            if (--wait > 0) return false;
            boolean grounded = next.legs.stream().allMatch(l -> crew.get(l.actor).onGround());
            if (!grounded) {
                wait = 1;
                if (++ticks > 400) throw new AssertionError("Course " + next.name + " start never settled");
                return false;
            }
            ticks = 0;
            runs = next.legs.stream().map(l -> new Run(next, l, CourseLength.shortest(level, BlockPos.containing(l.start), l.goal, l.radius))).toList();
            if (WILD == 0 && runs.stream().anyMatch(r -> Double.isNaN(r.shortest) != next.shut)) throw new AssertionError("Course " + next.name + (next.shut ? " is not shut" : " has no way through"));
            if (TRACE && WILD == 0) map(level, next);
            if (TRACE && next.legs.size() == 1) layers(level, next);
            for (var run : runs) {
                var p = crew.get(run.leg.actor);
                if (next.name.equals("recessed")) {
                    var view = new NavigationTerrain((EntityPlayerMPFake) p, false);
                    var forward = new NavigationRoute.Cell(p.getBlockX() + 1, p.getBlockZ());
                    if (!view.at(forward).level(p.getY() - 1))
                        throw new AssertionError("Visible lower tread missed at the edge of a step");
                }
                run.last = p.position();
                run.yaw = p.getYRot();
                run.lowest = p.getHealth();
            }
            return false;
        }
        var current = courses.get(course);
        current.change.accept(level, ++ticks);
        boolean active = false;
        long together = 0;
        for (var run : runs) {
            if (run.outcome != Skill.Outcome.RUNNING) continue;
            var p = (EntityPlayerMPFake) crew.get(run.leg.actor);
            if (SAMPLES != null) SAMPLES.watch(Thread.currentThread());
            long begin = CLOCK.getCurrentThreadCpuTime();
            run.outcome = run.errand != null ? run.errand.tick(p) : run.walk.tick(p);
            long spent = CLOCK.getCurrentThreadCpuTime() - begin;
            if (SAMPLES != null) SAMPLES.watch(null);
            run.nanos += spent;
            together += spent;
            run.maxNanos = Math.max(run.maxNanos, spent);
            run.ticks++;
            observe(run, p);
            if (TRACE) trace(current, run, p);
            if (run.outcome == Skill.Outcome.RUNNING && ticks >= current.timeout) {
                run.outcome = Skill.Outcome.FAILED;
                run.detail = "probe timeout";
            }
            if (run.outcome != Skill.Outcome.RUNNING) {
                if (run.detail.isEmpty()) run.detail = run.errand != null ? run.errand.detail : run.walk.detail();
                if (run.errand != null) run.errand.navigator.stop(p);
                else run.walk.stop(p);
            } else active = true;
        }
        crowd.add(together);
        if (active) return false;
        crowd(current);
        for (var run : runs) report(current, run, crew.get(run.leg.actor));
        if (current.name.equals("village")) trampled += NavCountry.trampled(level);
        runs = List.of();
        return false;
    }

    /** What a tick with everybody on the way costs. The last ticks, when most have arrived, are left out. */
    private void crowd(Course course) {
        if (runs.size() > 2) {
            var by = runs.stream().mapToInt(r -> r.ticks).sorted().toArray();
            var full = crowd.subList(0, Math.min(crowd.size(), by[by.length / 2])).stream().sorted().toList();
            LoggerFactory.getLogger("olympus-test").info(String.format(java.util.Locale.ROOT,
                    "NAVCROWD course=%s walkers=%d arrived=%d first=%d half=%d last=%d tickMicros=%.0f p99=%.0f max=%.0f single=%.0f", course.name, runs.size(),
                    runs.stream().filter(r -> r.outcome == Skill.Outcome.SUCCESS).count(), by[0], by[by.length / 2], by[by.length - 1],
                    full.stream().mapToLong(n -> n).average().orElse(0) / 1000, full.get(full.size() * 99 / 100) / 1000.0, full.getLast() / 1000.0,
                    runs.stream().mapToLong(r -> r.maxNanos).max().orElse(0) / 1000.0));
        }
        crowd.clear();
    }

    private static void observe(Run run, ServerPlayer p) {
        var position = p.position();
        double step = position.subtract(run.last).horizontalDistance();
        if (step > 1.0) throw new AssertionError("Unphysical step of " + step + " for " + p.getScoreboardName());
        run.travelled += step;
        run.last = position;
        float angle = Math.abs(net.minecraft.util.Mth.wrapDegrees(p.getYRot() - run.yaw));
        run.yaw = p.getYRot();
        run.turn += angle;
        run.peakTurn = Math.max(run.peakTurn, angle);
        run.lowest = Math.min(run.lowest, p.getHealth());
        if (run.spot == null || position.subtract(run.spot).horizontalDistance() > 2.5) {
            run.spot = position;
            run.since = run.ticks;
        }
        run.stay = Math.max(run.stay, run.ticks - run.since);
        if (!p.onGround() && !p.isSprinting()) run.air++;
        if (p.isSprinting()) run.sprint++;
        if (p.isInWater()) run.wet++;
        if (NavGrounds.trespass(p)) run.trespass++;
        double remaining = Vec3.atBottomCenterOf(run.leg.goal).subtract(position).horizontalDistance();
        boolean still = p.onGround() && p.getDeltaMovement().horizontalDistance() < 0.03;
        if (still && remaining > run.leg.radius + 0.5) {
            run.idle++;
            run.moving = false;
        } else if (!still && !run.moving) {
            run.moving = true;
            run.starts++;
        }
    }

    /** The course from above: how high the ground is, # for what nobody walks over, w for liquid. */
    private static void map(ServerLevel level, Course course) {
        int x1 = Integer.MAX_VALUE, z1 = x1, x2 = Integer.MIN_VALUE, z2 = x2;
        for (var leg : course.legs) for (var at : List.of(BlockPos.containing(leg.start), leg.goal)) {
            x1 = Math.min(x1, at.getX() - 5); x2 = Math.max(x2, at.getX() + 5);
            z1 = Math.min(z1, at.getZ() - 9); z2 = Math.max(z2, at.getZ() + 9);
        }
        LoggerFactory.getLogger("olympus-test").info("NAVMAP {} x={}..{} z={}..{}", course.name, x1, x2, z1, z2);
        for (int z = z1; z <= z2; z++) {
            var row = new StringBuilder();
            for (int x = x1; x <= x2; x++) {
                int y = FEET + 7;
                while (y > FEET - 2 && (level.getBlockState(new BlockPos(x, y - 1, z)).is(net.minecraft.tags.BlockTags.LEAVES) && y > FEET + 2
                        || level.getBlockState(new BlockPos(x, y - 1, z)).getCollisionShape(level, new BlockPos(x, y - 1, z)).isEmpty())) y--;
                var under = level.getBlockState(new BlockPos(x, y - 1, z));
                boolean ground = under.is(Blocks.GRASS_BLOCK) || under.is(Blocks.DIRT_PATH) || under.is(Blocks.DIRT);
                row.append(!level.getFluidState(new BlockPos(x, GROUND, z)).isEmpty() ? 'w' : under.is(Blocks.FARMLAND) ? 'f' : ground && y == FEET ? '.' : ground ? (char) ('0' + y - FEET) : '#');
            }
            LoggerFactory.getLogger("olympus-test").info("NAVMAP {}", row);
        }
    }

    /** Every tick of a leg, to see where the time goes. Only with -PnavTrace=true. */
    private static void trace(Course course, Run run, ServerPlayer p) {
        var motion = p.getDeltaMovement();
        var keys = (dev.olympus.server.mixin.HeldKeys) Survival.inputs((EntityPlayerMPFake) p);
        LoggerFactory.getLogger("olympus-test").info(String.format(java.util.Locale.ROOT,
                "NAVTRACE %s %s t=%d at=%.2f,%.2f,%.2f v=%.3f yaw=%.0f course=%.0f keys=%.2f,%.2f %s%s", course.name, p.getScoreboardName(),
                run.ticks, p.getX(), p.getY() - FEET, p.getZ(), motion.horizontalDistance(), net.minecraft.util.Mth.wrapDegrees(p.getYRot()),
                Math.toDegrees(Math.atan2(-motion.x, motion.z)), keys.olympus$forward(), keys.olympus$strafing(),
                p.isSprinting() ? "run" : "walk", p.onGround() ? "" : " air"));
    }

    private void report(Course course, Run run, ServerPlayer p) {
        boolean there = run.outcome == Skill.Outcome.SUCCESS, ok = there != course.shut && !run.detail.equals("probe timeout");
        double straight = Vec3.atBottomCenterOf(run.leg.goal).subtract(run.leg.start).horizontalDistance();
        double damage = p.getMaxHealth() - run.lowest;
        legs++;
        if (ok && there) {
            arrived++;
            totalTicks += run.ticks;
        } else if (ok) refused++;
        else failed++;
        totalIdle += run.idle;
        totalSprint += run.sprint;
        totalStarts += run.starts;
        totalRelays += run.walk.relayed();
        totalNanos += run.nanos;
        walkTicks += run.ticks;
        peakNanos = Math.max(peakNanos, run.maxNanos);
        totalDamage += damage;
        totalWet += run.wet;
        trespassed += run.trespass;
        if (ok && run.shortest > 1) {
            totalTravelled += run.travelled;
            totalShortest += run.shortest;
        }
        if (straight > 8) {
            longTicks += run.ticks;
            longSprint += run.sprint;
        }
        var line = String.format(java.util.Locale.ROOT,
                "NAVBENCH course=%s agent=%s result=%s ticks=%d straight=%.1f travelled=%.1f idle=%d restarts=%d sprint=%d"
                        + " relays=%d turn=%.0f peakTurn=%.1f damage=%.1f meanMicros=%.1f maxMicros=%.1f shortest=%.1f way=%.2f running=%.2f wet=%d trespass=%d stay=%d walkAir=%d detail=\"%s\"",
                course.name, p.getScoreboardName(), !ok ? "FAILED" : there ? "ARRIVED" : "REFUSED", run.ticks, straight, run.travelled,
                run.idle, run.starts, run.sprint, run.walk.relayed(), run.turn, run.peakTurn, damage,
                run.ticks == 0 ? 0 : run.nanos / 1000.0 / run.ticks, run.maxNanos / 1000.0, run.shortest,
                run.shortest > 1 ? run.travelled / run.shortest : 0, run.sprint / (double) Math.max(1, run.ticks), run.wet, run.trespass, run.stay, run.air, run.detail);
        if (run.stay > SPOT_TICKS && WILD > 0) stuck.add(course.name + " " + p.getScoreboardName() + " for " + run.stay + " ticks near " + p.blockPosition().toShortString());
        lines.add(line);
        LoggerFactory.getLogger("olympus-test").info(line);
    }

    private boolean finish() {
        if (SAMPLES != null) SAMPLES.print();
        var summary = String.format(java.util.Locale.ROOT,
                "NAVBENCH_SUMMARY legs=%d arrived=%d refused=%d failed=%d arrivedTicks=%d idle=%d restarts=%d sprint=%d relays=%d"
                        + " damage=%.1f meanMicros=%.1f maxMicros=%.1f way=%.2f longRunning=%.2f wet=%d",
                legs, arrived, refused, failed, totalTicks, totalIdle, totalStarts, totalSprint, totalRelays, totalDamage,
                walkTicks == 0 ? 0 : totalNanos / 1000.0 / walkTicks, peakNanos / 1000.0,
                totalShortest == 0 ? 0 : totalTravelled / totalShortest, longSprint / (double) Math.max(1, longTicks), totalWet);
        LoggerFactory.getLogger("olympus-test").info(summary);
        if (legs == 0 || ONLY.stream().anyMatch(name -> courses.stream().noneMatch(c -> c.name.equals(name))))
            throw new AssertionError("Unknown navigation course in " + ONLY);
        if (!stuck.isEmpty()) throw new AssertionError("Hopped or paced on one spot: " + stuck);
        if (totalDamage > 0) throw new AssertionError("A course caused damage");
        if (trampled > 0) throw new AssertionError(trampled + " cells of a field were trampled");
        if (totalWet > 0) throw new AssertionError("A walk went into the water");
        if (Boolean.getBoolean("olympus.test.navStrict") && (failed > 0 || trespassed > 0))
            throw new AssertionError(failed + " benchmark legs failed, " + trespassed + " ticks on ground to keep off");
        return true;
    }

    private static Vec3 at(int x, int y, int z) { return Vec3.atBottomCenterOf(new BlockPos(x, y, z)); }

    private static void fill(ServerLevel level, int x1, int y1, int z1, int x2, int y2, int z2, BlockState state) {
        for (var pos : BlockPos.betweenClosed(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2))) level.setBlock(pos, state, 2);
    }

    private static void wall(ServerLevel level, int x1, int z1, int x2, int z2) {
        fill(level, x1, FEET, z1, x2, FEET + 1, z2, Blocks.STONE.defaultBlockState());
    }

    private static int hash(int x, int z) {
        int h = x * 73856093 ^ z * 19349663;
        h ^= h >>> 13;
        return Math.floorMod(h * 0x5bd1e995, 1 << 20);
    }

    /**
     * Two walks that once hopped on one spot for 270 and 242 ticks, since no way leads up there, and as many errands of 4 to 16
     * blocks around the start as asked for. Some have no way either. Then somebody has to say so soon.
     */
    private static List<Course> wild() {
        var list = new ArrayList<Course>();
        java.util.function.Consumer<ServerLevel> as = level -> {};
        list.add(new Course("hades", 400, as, List.of(new Leg(0, at(12, 94, 68), new BlockPos(21, 95, 77), 1.65))));
        list.add(new Course("hadesLedge", 400, as, List.of(new Leg(0, at(15, 95, 69), new BlockPos(21, 95, 77), 1.65))));
        list.add(new Course("apollo", 400, as, List.of(new Leg(0, at(5, 93, 69), new BlockPos(-1, 94, 75), 1.65))));
        list.add(new Course("apolloLedge", 400, as, List.of(new Leg(0, at(0, 93, 72), new BlockPos(-1, 94, 75), 1.65))));
        return list;
    }

    private void scatter(ServerLevel level) {
        // From the yard of an ordered cottage up to open rock, as somebody goes who fetches stone, and the same from two spots on
        // the slope where residents stood for 450 ticks.
        int[][] ways = {{2, 29, 11, 14}, {11, 22, 11, 14}, {10, 21, 16, 6}, {-2, 33, 16, 6}};
        for (int i = 0; i < ways.length; i++) {
            var from = surface(level, ways[i][0], ways[i][1]);
            var to = surface(level, ways[i][2], ways[i][3]);
            if (from != null && to != null) courses.add(new Course("rock" + i, 700, any -> {}, List.of(new Leg(0, Vec3.atBottomCenterOf(from), to, 3))));
            else LoggerFactory.getLogger("olympus-test").info("NAVBENCH rock{} has no ground at {} or {}", i, from, to);
        }
        var random = new java.util.Random(11);
        for (int n = 0; n < WILD; n += FEW.size()) {
            var legs = new ArrayList<Leg>();
            for (int i = 0; i < FEW.size(); i++) {
                // Each of the four keeps to a quarter of its own.
                int side = i % 2 * 2 - 1, ahead = i / 2 * 2 - 1;
                for (int look = 0; look < 200 && legs.size() == i; look++) {
                    var start = surface(level, side * (20 + random.nextInt(50)), 40 + ahead * (20 + random.nextInt(50)));
                    double turn = random.nextDouble() * 2 * Math.PI, far = 4 + random.nextInt(13);
                    if (start == null) continue;
                    var goal = surface(level, start.getX() + (int) Math.round(far * Math.cos(turn)), start.getZ() + (int) Math.round(far * Math.sin(turn)));
                    if (goal != null && Math.abs(goal.getY() - start.getY()) < 6) legs.add(new Leg(i, Vec3.atBottomCenterOf(start), goal, 1.65, random.nextInt(360)));
                }
            }
            if (legs.size() == FEW.size()) courses.add(new Course("errand" + n / FEW.size(), 700, any -> {}, legs));
        }
    }

    /** Where somebody can stand under the sky or the leaves of a tree, null on water, on a trunk and in a bush. */
    private static BlockPos surface(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        var feet = new BlockPos(x, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z), z);
        var floor = level.getBlockState(feet.below());
        return floor.isCollisionShapeFullBlock(level, feet.below()) && !floor.is(net.minecraft.tags.BlockTags.LOGS)
                && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty() && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
                && level.getFluidState(feet).isEmpty() ? feet : null;
    }

    /** The blocks around a walk, one layer after the other from two below the goal to four above it. */
    private static void layers(ServerLevel level, Course course) {
        var log = LoggerFactory.getLogger("olympus-test");
        var from = BlockPos.containing(course.legs.getFirst().start);
        var to = course.legs.getFirst().goal;
        int x1 = Math.min(from.getX(), to.getX()) - 6, x2 = Math.max(from.getX(), to.getX()) + 6, z1 = Math.min(from.getZ(), to.getZ()) - 6, z2 = Math.max(from.getZ(), to.getZ()) + 6;
        for (int y = Math.min(from.getY(), to.getY()) - 2; y <= Math.max(from.getY(), to.getY()) + 4; y++) {
            log.info("NAVLAYER {} y={} x={}..{} z={}..{}", course.name, y, x1, x2, z1, z2);
            for (int z = z1; z <= z2; z++) {
                var row = new StringBuilder();
                for (int x = x1; x <= x2; x++) {
                    var pos = new BlockPos(x, y, z);
                    var state = level.getBlockState(pos);
                    row.append(x == to.getX() && z == to.getZ() ? '*' : !state.getFluidState().isEmpty() ? 'w' : state.is(net.minecraft.tags.BlockTags.LOGS) ? 'T'
                            : state.is(net.minecraft.tags.BlockTags.LEAVES) ? 'L' : state.isCollisionShapeFullBlock(level, pos) ? '#' : state.getCollisionShape(level, pos).isEmpty() ? state.isAir() ? '.' : ',' : 'o');
                }
                log.info("NAVLAYER {}", row);
            }
        }
    }

    private static List<Course> courses() {
        var list = new ArrayList<Course>();
        int x = 120;
        int[] band = {-200};
        java.util.function.IntSupplier next = () -> band[0] += 40;
        int z;

        z = band[0];
        list.add(new Course("open40", 700, level -> {}, List.of(new Leg(0, at(x, FEET, z), new BlockPos(x + 40, FEET, z), 1))));

        int zd = next.getAsInt();
        list.add(new Course("diagonal28", 700, level -> {},
                List.of(new Leg(0, at(x, FEET, zd), new BlockPos(x + 28, FEET, zd + 28), 1))));

        int zw = next.getAsInt();
        list.add(new Course("wall", 900, level -> wall(level, x + 12, zw - 7, x + 12, zw + 7),
                List.of(new Leg(0, at(x, FEET, zw), new BlockPos(x + 24, FEET, zw), 1))));

        int zp = next.getAsInt();
        list.add(new Course("pocket", 1200, level -> {
            wall(level, x + 4, zp - 4, x + 4, zp + 4);
            wall(level, x - 4, zp - 4, x + 4, zp - 4);
            wall(level, x - 4, zp + 4, x + 4, zp + 4);
        }, List.of(new Leg(0, at(x, FEET, zp), new BlockPos(x + 16, FEET, zp), 1))));

        int zs = next.getAsInt();
        list.add(new Course("slalom", 1000, level -> {
            wall(level, x + 6, zs - 6, x + 6, zs + 2);
            wall(level, x + 12, zs - 2, x + 12, zs + 6);
            wall(level, x + 18, zs - 6, x + 18, zs + 2);
        }, List.of(new Leg(0, at(x, FEET, zs), new BlockPos(x + 26, FEET, zs), 1))));

        int zu = next.getAsInt();
        list.add(new Course("stairs6", 900, level -> {
            for (int k = 1; k <= 6; k++)
                fill(level, x + 3 * k, FEET + k - 1, zu - 2, x + 30, FEET + k - 1, zu + 2, Blocks.STONE.defaultBlockState());
        }, List.of(new Leg(0, at(x, FEET, zu), new BlockPos(x + 27, FEET + 6, zu), 1))));

        int zv = next.getAsInt();
        list.add(new Course("descent", 900, level -> {
            int[] heights = {1, 2, 3, 5, 6};
            for (int k = 0; k < heights.length; k++)
                fill(level, x + 3 * (k + 1), FEET, zv - 2, x + 30, FEET + heights[k] - 1, zv + 2, Blocks.STONE.defaultBlockState());
        }, List.of(new Leg(0, at(x + 28, FEET + 6, zv), new BlockPos(x - 4, FEET, zv), 1))));

        int zf = next.getAsInt();
        list.add(new Course("pillars", 900, level -> {
            for (int px = x + 3; px <= x + 31; px++) for (int pz = zf - 5; pz <= zf + 5; pz++)
                if (hash(px, pz) % 6 == 0) fill(level, px, FEET, pz, px, FEET + 1, pz, Blocks.OAK_LOG.defaultBlockState());
        }, List.of(new Leg(0, at(x, FEET, zf), new BlockPos(x + 34, FEET, zf), 1))));

        int zb = next.getAsInt();
        list.add(new Course("bumps", 900, level -> {
            for (int px = x + 3; px <= x + 27; px++) for (int pz = zb - 3; pz <= zb + 3; pz++)
                if (hash(px, pz) % 5 == 0) level.setBlock(new BlockPos(px, FEET, pz), Blocks.DIRT.defaultBlockState(), 2);
        }, List.of(new Leg(0, at(x, FEET, zb), new BlockPos(x + 30, FEET, zb), 1))));

        int zh = next.getAsInt();
        list.add(new Course("hazards", 900, level -> {
            fill(level, x + 8, GROUND, zh - 1, x + 10, GROUND, zh + 1, Blocks.LAVA.defaultBlockState());
            level.setBlock(new BlockPos(x + 15, GROUND, zh), Blocks.SAND.defaultBlockState(), 2);
            level.setBlock(new BlockPos(x + 15, FEET, zh), Blocks.CACTUS.defaultBlockState(), 2);
            fill(level, x + 19, GROUND, zh - 1, x + 22, GROUND, zh + 1, Blocks.MAGMA_BLOCK.defaultBlockState());
            fill(level, x + 25, FEET, zh - 1, x + 25, FEET, zh + 1,
                    Blocks.SWEET_BERRY_BUSH.defaultBlockState().setValue(SweetBerryBushBlock.AGE, 3));
        }, List.of(new Leg(0, at(x, FEET, zh), new BlockPos(x + 30, FEET, zh), 1))));

        int zg = next.getAsInt();
        list.add(new Course("fenceGap", 1000, level -> {
            fill(level, x + 12, FEET, zg - 9, x + 12, FEET, zg + 9, Blocks.OAK_FENCE.defaultBlockState());
            level.setBlock(new BlockPos(x + 12, FEET, zg + 6), Blocks.AIR.defaultBlockState(), 2);
        }, List.of(new Leg(0, at(x, FEET, zg), new BlockPos(x + 24, FEET, zg), 1))));

        int zl = next.getAsInt();
        list.add(new Course("long110", 2600, level -> {
            wall(level, x + 25, zl - 8, x + 25, zl + 8);
            wall(level, x + 55, zl - 3, x + 55, zl + 12);
            wall(level, x + 85, zl - 12, x + 85, zl + 3);
        }, List.of(new Leg(0, at(x, FEET, zl), new BlockPos(x + 110, FEET, zl), 1.35))));

        int zc = next.getAsInt() + 20;
        list.add(new Course("crowd4", 900, level -> {}, List.of(
                new Leg(0, at(x - 10, FEET, zc), new BlockPos(x + 10, FEET, zc), 1),
                new Leg(1, at(x + 10, FEET, zc), new BlockPos(x - 10, FEET, zc), 1),
                new Leg(2, at(x, FEET, zc - 10), new BlockPos(x, FEET, zc + 10), 1),
                new Leg(3, at(x, FEET, zc + 10), new BlockPos(x, FEET, zc - 10), 1))));

        int zk = next.getAsInt() + 20;
        list.add(new Course("corridor2", 1000, level -> {
            wall(level, x, zk - 2, x + 20, zk - 2);
            wall(level, x, zk + 2, x + 20, zk + 2);
        }, List.of(
                new Leg(0, at(x + 1, FEET, zk), new BlockPos(x + 19, FEET, zk), 1),
                new Leg(1, at(x + 19, FEET, zk), new BlockPos(x + 1, FEET, zk), 1))));

        // A one-wide descent. From the back of the top step the next tread's
        // centre is hidden by the lip, but its far edge is visible.
        int zr = next.getAsInt() + 20;
        list.add(new Course("recessed", 500, level -> {
            for (int dx = -1; dx < 4; dx++)
                fill(level, x + dx, FEET, zr, x + dx, FEET + 3 - Math.max(dx, 0), zr, Blocks.STONE.defaultBlockState());
            for (int side : new int[]{-1, 1})
                fill(level, x - 1, FEET, zr + side, x + 6, FEET + 5, zr + side, Blocks.STONE.defaultBlockState());
            fill(level, x - 2, FEET, zr, x - 2, FEET + 5, zr, Blocks.STONE.defaultBlockState());
        }, List.of(new Leg(0, at(x, FEET + 4, zr).add(-0.45, 0, 0), new BlockPos(x + 6, FEET, zr), 0.28))));

        // A new wall crosses the active route while the walker is already moving.
        int zm = next.getAsInt() + 20;
        list.add(new Course("newWall", 600, level -> {},
                List.of(new Leg(0, at(x, FEET, zm), new BlockPos(x + 19, FEET, zm), 0.28)),
                (level, tick) -> {
                    if (tick == 18) wall(level, x + 9, zm - 2, x + 9, zm + 2);
                }));

        int za = next.getAsInt() + 20;
        list.add(new Course("precise", 160, level -> {},
                List.of(new Leg(0, at(x, FEET, za).add(-0.14, 0, 0), new BlockPos(x, FEET, za), 0.12))));

        // Short ways with a place to stop on, as between two pieces of work, and the head turned away at the start.
        int ze = next.getAsInt() + 20;
        list.add(new Course("errands", 400, level -> {}, List.of(
                new Leg(0, at(x, FEET, ze - 12), new BlockPos(x + 4, FEET, ze - 12), 0.28, 180),
                new Leg(1, at(x, FEET, ze - 4), new BlockPos(x + 5, FEET, ze + 1), 0.28, 90),
                new Leg(2, at(x + 10, FEET, ze), new BlockPos(x + 19, FEET, ze), 0.28, -120),
                new Leg(3, at(x, FEET, ze + 8), new BlockPos(x + 12, FEET, ze + 15), 0.28, 45))));

        // The same round a shed, along a fence and up and down a kerb.
        int zt = next.getAsInt() + 20;
        list.add(new Course("corners", 500, level -> {
            wall(level, x + 3, zt - 14, x + 5, zt - 11);
            fill(level, x + 4, FEET, zt - 3, x + 4, FEET, zt + 1, Blocks.OAK_FENCE.defaultBlockState());
            fill(level, x + 18, FEET, zt - 3, x + 21, FEET, zt + 3, Blocks.STONE.defaultBlockState());
            wall(level, x + 4, zt + 9, x + 4, zt + 12);
            wall(level, x + 8, zt + 11, x + 8, zt + 14);
        }, List.of(
                new Leg(0, at(x, FEET, zt - 12), new BlockPos(x + 8, FEET, zt - 12), 0.28),
                new Leg(1, at(x + 1, FEET, zt - 1), new BlockPos(x + 7, FEET, zt - 1), 0.28, 90),
                new Leg(2, at(x + 13, FEET, zt), new BlockPos(x + 26, FEET, zt + 1), 0.28),
                new Leg(3, at(x, FEET, zt + 11), new BlockPos(x + 13, FEET, zt + 12), 0.28, 180))));

        int zy = next.getAsInt() + 20;
        list.add(new Course("rough", 1200, level -> NavCountry.rough(level, x, FEET, zy), List.of(
                new Leg(0, at(x, FEET, zy - 6), new BlockPos(x + 44, FEET, zy - 6), 1),
                new Leg(1, at(x + 44, FEET, zy + 6), new BlockPos(x, FEET, zy + 6), 1))));

        int zo = next.getAsInt() + 20;
        list.add(new Course("wood", 1200, level -> NavCountry.wood(level, x, FEET, zo), List.of(
                new Leg(0, at(x, FEET, zo - 5), new BlockPos(x + 40, FEET, zo - 5), 1),
                new Leg(1, at(x + 40, FEET, zo + 5), new BlockPos(x, FEET, zo + 5), 1))));

        int zi = next.getAsInt() + 20;
        list.add(new Course("village", 1200, level -> NavCountry.village(level, x, FEET, zi), List.of(
                new Leg(0, at(x, FEET, zi + 1), new BlockPos(x + 44, FEET, zi - 1), 1),
                new Leg(1, at(x + 40, FEET, zi + 12), new BlockPos(x + 2, FEET, zi - 12), 1),
                new Leg(2, at(x + 14, FEET, zi - 3), new BlockPos(x + 29, FEET, zi + 11), 0.28, 180),
                new Leg(3, at(x + 24, FEET, zi - 13), new BlockPos(x + 36, FEET, zi - 4), 0.28, -90))));

        grounds(list);
        house(list);
        rift(list);
        built(list);

        // Twenty-five at once, each with a way of their own across a field with trees and two sheds.
        int zField = next.getAsInt() + 40;
        next.getAsInt();
        var across = new ArrayList<Leg>();
        for (int i = 0; i < 25; i++) {
            int j = (i * 7 + 3) % 25;
            across.add(new Leg(i, at(x + 8 * (i / 5), FEET, zField + 8 * (i % 5)), new BlockPos(x + 8 * (j / 5), FEET, zField + 8 * (j % 5) + 2), 1));
        }
        list.add(new Course("field25", 900, level -> {
            for (int px = x - 2; px <= x + 34; px++) for (int pz = zField - 2; pz <= zField + 36; pz++)
                if (hash(px, pz) % 45 == 0 && Math.floorMod(px - x, 8) > 1 && Math.floorMod(pz - zField, 8) > 3) wall(level, px, pz, px, pz);
            wall(level, x + 11, zField + 11, x + 13, zField + 14);
            wall(level, x + 19, zField + 20, x + 22, zField + 22);
        }, across));

        // All of them through one door and along a path one block wide.
        int zDoor = next.getAsInt() + 40;
        next.getAsInt();
        var through = new ArrayList<Leg>();
        for (int i = 0; i < 25; i++)
            through.add(new Leg(i, at(x + 2 * (i / 5), FEET, zDoor - 4 + 2 * (i % 5)), new BlockPos(x + 24 + 2 * (i / 5), FEET, zDoor - 4 + 2 * (i % 5)), 0.5));
        list.add(new Course("door25", 1500, level -> {
            wall(level, x + 12, zDoor - 9, x + 12, zDoor + 9);
            for (int up = 0; up < 2; up++) level.setBlock(new BlockPos(x + 12, FEET + up, zDoor), Blocks.OAK_DOOR.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.DoorBlock.FACING, net.minecraft.core.Direction.EAST)
                    .setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true)
                    .setValue(net.minecraft.world.level.block.DoorBlock.HALF, up == 0 ? net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                            : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER), 18);
            for (int side : new int[]{-1, 1}) fill(level, x + 13, FEET, zDoor + side, x + 19, FEET, zDoor + side, Blocks.OAK_FENCE.defaultBlockState());
        }, through));

        // Two groups who meet on a path two blocks wide.
        int zMeet = next.getAsInt() + 40;
        next.getAsInt();
        var meeting = new ArrayList<Leg>();
        for (int i = 0; i < 24; i++) {
            boolean east = i % 2 == 0;
            int row = i / 2 % 4, rank = i / 8;
            meeting.add(new Leg(i, at(east ? x - 2 * rank : x + 26 + 2 * rank, FEET, zMeet - 3 + 2 * row),
                    new BlockPos(east ? x + 26 + 2 * rank : x - 2 * rank, FEET, zMeet - 3 + 2 * row), 1));
        }
        list.add(new Course("path24", 1500, level -> {
            for (int side : new int[]{-1, 2}) fill(level, x + 5, FEET, zMeet + side, x + 21, FEET, zMeet + side, Blocks.OAK_FENCE.defaultBlockState());
            wall(level, x + 5, zMeet - 9, x + 5, zMeet - 2);
            wall(level, x + 5, zMeet + 3, x + 5, zMeet + 9);
            wall(level, x + 21, zMeet - 9, x + 21, zMeet - 2);
            wall(level, x + 21, zMeet + 3, x + 21, zMeet + 9);
        }, meeting));
        doors(list);
        return list;
    }

    /**
     * Four small houses with an open door each, its leaf left or right, in a wall across x or across z. One resident in and one
     * out of each at an angle, and straight on in line with the edge of the leaf.
     */
    private static void doors(List<Course> list) {
        String[] names = {"doorin", "doorout", "doorleaf"};
        for (int kind = 0; kind < names.length; kind++) {
            int way = kind, z = -900 - 60 * kind;
            var legs = new ArrayList<Leg>();
            for (int i = 0; i < 4; i++) {
                // Along the way through the door and across it, from the middle of the threshold.
                boolean alongX = i < 2, right = i % 2 == 0;
                var door = new BlockPos(120 + 24 * (i % 2), FEET, z + 24 * (i / 2));
                int off = right ? 4 : -4, in = right ? -2 : 2;
                BlockPos out = door.offset(alongX ? -6 : off, 0, alongX ? off : -6), room = door.offset(alongX ? 4 : in, 0, alongX ? in : 4);
                if (way == 0) legs.add(new Leg(i, Vec3.atBottomCenterOf(out), room, 0.5));
                else if (way == 1) legs.add(new Leg(i, Vec3.atBottomCenterOf(room), out, 0.5));
                else {
                    // The middle of the body ten centimetres short of where the leaf lets it through.
                    double aside = right ? 0.39 : 0.61;
                    var front = door.offset(alongX ? -6 : 0, 0, alongX ? 0 : -6);
                    legs.add(new Leg(i, new Vec3(front.getX() + (alongX ? 0.5 : aside), FEET, front.getZ() + (alongX ? aside : 0.5)), door.offset(alongX ? 4 : 0, 0, alongX ? 0 : 4), 0.5));
                }
            }
            list.add(new Course(names[kind], 200, level -> {
                for (int i = 0; i < 4; i++) house(level, new BlockPos(120 + 24 * (i % 2), FEET, z + 24 * (i / 2)), i < 2, i % 2 == 0);
            }, legs));
        }
    }

    /** @param low whether the leaf of the open door stands on the side of the lower coordinate */
    private static void house(ServerLevel level, BlockPos door, boolean alongX, boolean low) {
        int x = door.getX() - (alongX ? 0 : 3), z = door.getZ() - (alongX ? 3 : 0);
        wall(level, x, z, x + 6, z);
        wall(level, x, z + 6, x + 6, z + 6);
        wall(level, x, z, x, z + 6);
        wall(level, x + 6, z, x + 6, z + 6);
        fill(level, x, FEET + 2, z, x + 6, FEET + 2, z + 6, Blocks.OAK_PLANKS.defaultBlockState());
        var state = Blocks.OAK_DOOR.defaultBlockState().setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true)
                .setValue(net.minecraft.world.level.block.DoorBlock.FACING, alongX ? net.minecraft.core.Direction.EAST : net.minecraft.core.Direction.SOUTH);
        for (var hinge : net.minecraft.world.level.block.state.properties.DoorHingeSide.values()) {
            state = state.setValue(net.minecraft.world.level.block.DoorBlock.HINGE, hinge);
            var box = state.getCollisionShape(level, door).bounds();
            if ((alongX ? box.minZ : box.minX) < 0.5 == low) break;
        }
        for (var half : net.minecraft.world.level.block.state.properties.DoubleBlockHalf.values())
            level.setBlock(half == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER ? door : door.above(), state.setValue(net.minecraft.world.level.block.DoorBlock.HALF, half), 18);
    }

    /** Ground that is not grass, north of all the other courses. */
    private static void grounds(List<Course> list) {
        var lanes = new BlockPos[5][4];
        for (int i = 0; i < 20; i++) lanes[i / 4][i % 4] = new BlockPos(120, FEET, -300 - 24 * i);
        var snow = lanes[0];
        list.add(new Course("snow", 900, level -> {
            NavGrounds.snow(level, snow[0], (dx, dz) -> dx == 0 && dz == 0 ? 1 : 1 + hash(dx, dz) % 5);
            NavGrounds.pit(level, snow[1]);
            // Deeper than this somebody has to dig, and no walk does that by itself. SnowWalkProbe has that ring.
            NavGrounds.snow(level, snow[2], (dx, dz) -> NavGrounds.ring(dx, dz) ? 5 : 1);
            NavGrounds.snow(level, snow[3], (dx, dz) -> dx != 0 && hash(dx, dz) % 5 == 0 ? 2 : 1);
        }, along(snow, NavGrounds.LENGTH)));
        // Powder snow on every side: no walk may try it, wherever it goes and wherever the head looks.
        var ring = lanes[1];
        list.add(new Course("powderRing", 900, level -> {
            for (var at : ring) NavGrounds.snow(level, at, (dx, dz) -> NavGrounds.ring(dx, dz) ? 9 : 1);
        }, List.of(new Leg(0, NavGrounds.on(ring[0]), ring[0].east(6), 0.6), new Leg(1, NavGrounds.on(ring[1]), ring[1].east(6), 0.6, 120),
                new Leg(2, NavGrounds.on(ring[2]), ring[2].east(20), 1), new Leg(3, NavGrounds.on(ring[3]), ring[3].offset(5, 0, 5), 0.6)),
                (level, tick) -> {}, true));
        var slow = lanes[2];
        list.add(new Course("slow", 900, level -> {
            NavGrounds.across(level, slow[0].below(), Blocks.ICE.defaultBlockState());
            NavGrounds.across(level, slow[1].below(), Blocks.SOUL_SAND.defaultBlockState());
            NavGrounds.across(level, slow[2].below(), Blocks.HONEY_BLOCK.defaultBlockState());
            NavGrounds.across(level, slow[3], Blocks.COBWEB.defaultBlockState());
        }, along(slow, NavGrounds.LENGTH)));
        var harm = lanes[3];
        list.add(new Course("harm", 900, level -> {
            NavGrounds.across(level, harm[0], NavGrounds.bushes());
            NavGrounds.across(level, harm[1].below(), Blocks.MAGMA_BLOCK.defaultBlockState());
            NavGrounds.across(level, harm[2], Blocks.CAMPFIRE.defaultBlockState());
            NavGrounds.cactus(level, harm[3]);
        }, along(harm, NavGrounds.LENGTH)));
        var home = lanes[4];
        list.add(new Course("home", 900, level -> {
            NavGrounds.across(level, home[0].below(), Blocks.FARMLAND.defaultBlockState());
            NavGrounds.across(level, home[1], Blocks.OAK_SLAB.defaultBlockState());
            NavGrounds.across(level, home[2], Blocks.MOSS_CARPET.defaultBlockState());
            NavGrounds.across(level, home[3].below(), Blocks.DIRT_PATH.defaultBlockState());
        }, along(home, NavGrounds.LENGTH)));
    }

    /** A house of 26 by 14 on a floor one block high, with a wide open doorway in front and no way out at the back. Whoever has to get
     * behind it sees the back wall through the doorway only from inside. */
    private static void house(List<Course> list) {
        int x = 120, z = -800;
        list.add(new Course("house", 900, level -> {
            fill(level, x, FEET, z, x + 25, FEET + 5, z + 13, Blocks.OAK_PLANKS.defaultBlockState());
            fill(level, x + 1, FEET + 1, z + 1, x + 24, FEET + 4, z + 12, Blocks.AIR.defaultBlockState());
            fill(level, x + 12, FEET + 1, z, x + 13, FEET + 3, z, Blocks.AIR.defaultBlockState());
        }, List.of(
                new Leg(0, at(x + 20, FEET, z - 5), new BlockPos(x + 3, FEET, z + 18), 1.2),
                new Leg(1, at(x + 23, FEET, z - 5), new BlockPos(x + 5, FEET, z + 20), 1.2),
                new Leg(2, at(x + 20, FEET, z - 2), new BlockPos(x + 8, FEET, z + 19), 1.2),
                new Leg(3, at(x + 12, FEET, z - 4), new BlockPos(x + 12, FEET, z + 18), 1.2))));
    }

    /** High flat ground with the ravine of {@link HillTripProbe} across the way: eight wide, twelve deep, a stair down its side,
     * and it ends at z 22. Ways home round that end, for walks that may look three blocks down and no more. One at a time, or
     * they would only wait for each other there. The last is the third again, by now over ground that has been walked. */
    private static void rift(List<Course> list) {
        // North of the houses of doors(), the last courses in a row that begins at -900.
        int x = 120, z = -1200, top = FEET + 12;
        Consumer<ServerLevel> build = level -> {
            fill(level, x - 12, FEET, z - 24, x + 60, top - 1, z + 44, Blocks.DIRT.defaultBlockState());
            fill(level, x + 16, FEET, z - 24, x + 23, top - 1, z + 22, Blocks.AIR.defaultBlockState());
            for (int step = 0; step < 7; step++) fill(level, x + 16 + step, FEET, z + 5, x + 16 + step, top - 2 - step, z + 9, Blocks.DIRT.defaultBlockState());
        };
        BlockPos[] from = {new BlockPos(x + 33, top, z + 20), new BlockPos(x + 25, top, z + 14), new BlockPos(x + 35, top, z + 7), new BlockPos(x + 24, top, z + 8), new BlockPos(x + 35, top, z + 7)},
                to = {new BlockPos(x + 14, top, z + 22), new BlockPos(x + 14, top, z + 22), new BlockPos(x, top, z + 7), new BlockPos(x + 8, top, z + 10), new BlockPos(x, top, z + 7)};
        for (int i = 0; i < from.length; i++) list.add(new Course("rift" + i, 700, build, List.of(new Leg(0, Vec3.atBottomCenterOf(from[i]), to[i], 2.5))));
    }

    /** Known ways over ground that has changed since. First the open field, there and back. Then an unfinished house stands across that
     * way with its open side to whoever comes, then a pit three deep lies across it, and at the end the field is as it was. */
    private static void built(List<Course> list) {
        int x = 120, z = -1320;
        BlockPos south = new BlockPos(x, FEET, z + 24), north = new BlockPos(x, FEET, z - 24);
        Consumer<ServerLevel> field = level -> {
            fill(level, x - 30, FEET, z - 30, x + 30, FEET + 5, z + 30, Blocks.AIR.defaultBlockState());
            fill(level, x - 30, FEET - 3, z - 30, x + 30, FEET - 1, z + 30, Blocks.DIRT.defaultBlockState());
        };
        Consumer<ServerLevel> house = field.andThen(level -> {
            fill(level, x - 14, FEET, z - 7, x + 11, FEET + 2, z + 7, Blocks.OAK_PLANKS.defaultBlockState());
            fill(level, x - 13, FEET, z - 6, x + 10, FEET + 2, z + 7, Blocks.AIR.defaultBlockState());
        });
        Consumer<ServerLevel> pit = field.andThen(level -> fill(level, x - 14, FEET - 3, z - 3, x + 11, FEET - 1, z + 3, Blocks.AIR.defaultBlockState()));
        var there = List.of(new Leg(0, Vec3.atBottomCenterOf(south), north, 2.5));
        list.add(new Course("built0", 500, field, there));
        list.add(new Course("built1", 500, field, List.of(new Leg(0, Vec3.atBottomCenterOf(north), south, 2.5))));
        list.add(new Course("built2", 900, house, there));
        list.add(new Course("built3", 900, pit, there));
        list.add(new Course("built4", 500, field, there));
    }

    private static List<Leg> along(BlockPos[] lanes, int length) {
        var legs = new ArrayList<Leg>();
        for (int i = 0; i < lanes.length; i++) legs.add(new Leg(i, NavGrounds.on(lanes[i]), lanes[i].east(length), 1));
        return legs;
    }
}
