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
    private static final int FEET = -60;
    private static final int GROUND = FEET - 1;
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Apollo");

    private record Leg(int actor, Vec3 start, BlockPos goal, double radius) {}
    private record Course(String name, int timeout, Consumer<ServerLevel> build, List<Leg> legs,
                          java.util.function.BiConsumer<ServerLevel, Integer> change) {
        Course(String name, int timeout, Consumer<ServerLevel> build, List<Leg> legs) {
            this(name, timeout, build, legs, (level, tick) -> {});
        }
    }

    private static final class Run {
        final Leg leg;
        final Walk walk;
        Skill.Outcome outcome = Skill.Outcome.RUNNING;
        String detail = "";
        int ticks, idle, starts, sprint;
        double travelled, turn, peakTurn, lowest = Double.POSITIVE_INFINITY;
        long nanos, maxNanos;
        Vec3 last;
        float yaw;
        boolean moving = true;

        Run(Leg leg) {
            this.leg = leg;
            this.walk = new Walk(leg.goal, leg.radius);
        }
    }

    private static final List<String> ONLY = java.util.Arrays.stream(
            System.getProperty("olympus.test.navCourses", "").split(",")).filter(n -> !n.isBlank()).toList();
    private final List<Course> courses = courses().stream().filter(c -> ONLY.isEmpty() || ONLY.contains(c.name)).toList();
    private final List<String> lines = new ArrayList<>();
    private boolean invited;
    private int course = -1, wait, ticks;
    private List<Run> runs = List.of();
    private int arrived, failed, legs, totalTicks, totalIdle, totalSprint, totalStarts, totalRelays;
    private long totalNanos, peakNanos, walkTicks;
    private double totalDamage;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            server.tickRateManager().setTickRate(100);
            for (var alias : CREW.subList(1, CREW.size())) command.accept("spawn " + alias);
        }
        var crew = CREW.stream().map(a -> server.getPlayerList().getPlayerByName("AI." + a)).toList();
        if (crew.stream().anyMatch(java.util.Objects::isNull)) return false;
        var level = server.overworld();
        if (course < 0 || (runs.isEmpty() && wait == 0)) {
            if (++course >= courses.size()) return finish();
            var next = courses.get(course);
            next.build.accept(level);
            for (var leg : next.legs) {
                var p = crew.get(leg.actor);
                var delta = Vec3.atBottomCenterOf(leg.goal).subtract(leg.start);
                p.snapTo(leg.start, (float) Math.toDegrees(Math.atan2(-delta.x, delta.z)), 0);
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
            runs = next.legs.stream().map(Run::new).toList();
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
        for (var run : runs) {
            if (run.outcome != Skill.Outcome.RUNNING) continue;
            var p = (EntityPlayerMPFake) crew.get(run.leg.actor);
            long begin = System.nanoTime();
            run.outcome = run.walk.tick(p);
            long spent = System.nanoTime() - begin;
            run.nanos += spent;
            run.maxNanos = Math.max(run.maxNanos, spent);
            run.ticks++;
            observe(run, p);
            if (run.outcome == Skill.Outcome.RUNNING && ticks >= current.timeout) {
                run.outcome = Skill.Outcome.FAILED;
                run.detail = "probe timeout";
            }
            if (run.outcome != Skill.Outcome.RUNNING) {
                if (run.detail.isEmpty()) run.detail = run.walk.detail();
                run.walk.stop(p);
            } else active = true;
        }
        if (active) return false;
        for (var run : runs) report(current, run, crew.get(run.leg.actor));
        runs = List.of();
        return false;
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
        if (p.isSprinting()) run.sprint++;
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

    private void report(Course course, Run run, ServerPlayer p) {
        boolean ok = run.outcome == Skill.Outcome.SUCCESS;
        double straight = Vec3.atBottomCenterOf(run.leg.goal).subtract(run.leg.start).horizontalDistance();
        double damage = p.getMaxHealth() - run.lowest;
        legs++;
        if (ok) {
            arrived++;
            totalTicks += run.ticks;
        } else failed++;
        totalIdle += run.idle;
        totalSprint += run.sprint;
        totalStarts += run.starts;
        totalRelays += run.walk.relayed();
        totalNanos += run.nanos;
        walkTicks += run.ticks;
        peakNanos = Math.max(peakNanos, run.maxNanos);
        totalDamage += damage;
        var line = String.format(java.util.Locale.ROOT,
                "NAVBENCH course=%s agent=%s result=%s ticks=%d straight=%.1f travelled=%.1f idle=%d restarts=%d sprint=%d"
                        + " relays=%d turn=%.0f peakTurn=%.1f damage=%.1f meanMicros=%.1f maxMicros=%.1f detail=\"%s\"",
                course.name, p.getScoreboardName(), ok ? "ARRIVED" : "FAILED", run.ticks, straight, run.travelled,
                run.idle, run.starts, run.sprint, run.walk.relayed(), run.turn, run.peakTurn, damage,
                run.ticks == 0 ? 0 : run.nanos / 1000.0 / run.ticks, run.maxNanos / 1000.0, run.detail);
        lines.add(line);
        LoggerFactory.getLogger("olympus-test").info(line);
    }

    private boolean finish() {
        var summary = String.format(java.util.Locale.ROOT,
                "NAVBENCH_SUMMARY legs=%d arrived=%d failed=%d arrivedTicks=%d idle=%d restarts=%d sprint=%d relays=%d"
                        + " damage=%.1f meanMicros=%.1f maxMicros=%.1f",
                legs, arrived, failed, totalTicks, totalIdle, totalStarts, totalSprint, totalRelays, totalDamage,
                walkTicks == 0 ? 0 : totalNanos / 1000.0 / walkTicks, peakNanos / 1000.0);
        LoggerFactory.getLogger("olympus-test").info(summary);
        if (legs == 0 || ONLY.stream().anyMatch(name -> courses.stream().noneMatch(c -> c.name.equals(name))))
            throw new AssertionError("Unknown navigation course in " + ONLY);
        if (totalDamage > 0) throw new AssertionError("A course caused damage");
        if (Boolean.getBoolean("olympus.test.navStrict") && failed > 0)
            throw new AssertionError(failed + " benchmark legs failed");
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
        return list;
    }
}
