package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable northbound expedition. Only the probe knows which side has a tread. */
public final class LedgeBearingProbe implements SiteLab {
    private static final BlockPos TOP = new BlockPos(200, SiteStage.FLOOR + 12, 200);
    private static final BlockPos TREAD = TOP.east().below(3);
    private final String scene = System.getProperty("olympus.test.labCase", "offset");
    private final double offset = switch (scene) {
        case "offset", "absent" -> -.10;
        case "center" -> 0;
        default -> throw new IllegalArgumentException("Use -PlabCase=offset, center or absent");
    };
    private final boolean absent = scene.equals("absent");
    private final Agent scout = new Agent("Atlas", "Atlas");
    private final UUID id = UUID.randomUUID();
    private Tasks tasks;
    private Tasks.Completion end;
    private MaterialTrip trip;
    private Walk previous;
    private int staged, started, walks, stalls, shelfTicks, rescueTicks;
    private int seen = -1, safe = -1, left = -1, landed = -1;

    @Override public int limit() { return 1200; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            command.accept("spawn Atlas");
            command.accept("mode Atlas manual");
            return false;
        }
        var p = SiteStage.player(server, scout);
        if (p == null && staged == 0) return false;
        check(p != null && p.isAlive() && Survival.allowed(scout, p), "Lost survival scout");
        int now = server.getTickCount();
        var start = Vec3.atBottomCenterOf(TOP).add(offset, 0, 0);
        if (staged == 0) {
            if (!p.onGround()) return false;
            check(server.overworld().getSeed() == 20261217L && tasks.activeCount() == 0
                    && tasks.claims().sites().isEmpty() && p.getInventory().isEmpty(), "Expected fresh SiteLab");
            // Setup only. The surrounding flat ground lies below even a long emergency drop.
            column(p.level(), TOP);
            if (!absent) column(p.level(), TREAD);
            for (int n = 1; n <= 16; n++) column(p.level(), TREAD.north(n));
            p.snapTo(start, 180, 0);
            p.setDeltaMovement(Vec3.ZERO);
            p.connection.resetPosition();
            staged = now;
            return false;
        }
        if (trip == null) {
            if (now - staged < 20 || !p.level().isPositionEntityTicking(TREAD.north(16))) return false;
            check(p.onGround() && start.distanceToSqr(p.position()) < 1e-6 && Protection.permits(p, TOP)
                    && p.getFoodData().getFoodLevel() == 20 && !tasks.busy(scout), "Bad departure " + p.position());
            observe(p, 0);
            int occupied = 15 ^ (1 << Direction.NORTH.get2DDataValue());
            trip = MaterialTrip.expedition(tasks.claims(), p, "spruce_log", 46, TOP, TOP.offset(1, 1, 1), occupied);
            check(trip.heading() == Direction.NORTH, "Expected north bearing");
            started = now;
            tasks.start(scout, p, id, trip, result -> end = result);
            return false;
        }
        int age = now - started;
        var feet = p.blockPosition();
        int damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        if (tasks.climbsOut(scout) && ++rescueTicks == 1)
            Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} age={} rescueAt={}", scene, age, p.position());
        stalls = Math.max(stalls, (int) field(MaterialTrip.class, trip, "stalls"));
        Skill child = field(MaterialTrip.class, trip, "child");
        if (!trip.homebound() && child instanceof Walk walk && walk != previous) {
            previous = walk;
            walks++;
            BlockPos goal = field(MaterialTrip.class, trip, "leg");
            Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} age={} walk={} feet={} goal={} stalls={}",
                    scene, age, walks, p.position(), goal, stalls);
            check(walks != 1 || TOP.north(44).equals(goal), "Missing first north compass leg");
        }
        if (child instanceof Walk walk && field(Walk.class, walk, "shelf") != null && ++shelfTicks == 1)
            Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} age={} shelfAt={} intent={}",
                    scene, age, p.position(), walk.detail());
        if (left < 0) {
            if (p.onGround() && p.getY() == TOP.getY()) {
                if (feet.equals(TOP)) observe(p, age);
            } else {
                left = age;
                Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} left={} feet={} seen={} safe={}",
                        scene, left, p.position(), seen, safe);
            }
        }
        if (left >= 0 && landed < 0 && p.onGround()) {
            landed = age;
            Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} landed={} feet={} damage={}",
                    scene, landed, p.position(), damage);
            check(TREAD.equals(feet), "Missed the only east tread at " + p.position());
        }
        double north = start.z - p.getZ();
        String trace = "case=" + scene + " age=" + age + " feet=" + p.position() + " north=" + north
                + " walks=" + walks + " stalls=" + stalls + " seen=" + seen + " safe=" + safe
                + " left=" + left + " landed=" + landed + " damage=" + damage
                + " shelfTicks=" + shelfTicks + " rescueTicks=" + rescueTicks
                + " homebound=" + trip.homebound() + " end=" + end;
        check(age <= 480 && damage == 0 && p.getHealth() == p.getMaxHealth() && p.getInventory().isEmpty()
                && !p.isInLiquid() && p.getY() >= TREAD.getY(), "Unsafe or overdue " + trace);
        if (end == null) check(tasks.current(scout, id) && tasks.assigned(scout, trip), "Lost job " + trace);
        if (absent) {
            check(left < 0 && seen < 0 && safe < 0, "Left without a tread " + trace);
            if (end == null) return false;
            check(walks >= 6 && stalls >= 6 && trip.homebound() && TOP.equals(feet) && end.status().equals("failed")
                    && end.detail().startsWith("returned without spruce_log from north"), "Missing refusal " + trace);
        } else {
            check(end == null && !trip.homebound(), "No northward progress " + trace);
            check(left < 0 || seen >= 0 && safe >= seen && safe < left, "Unwitnessed drop " + trace);
            if (north < 8 || !p.onGround()) return false;
            check(walks > 0 && left >= 0 && landed > left && feet.getX() == TREAD.getX()
                    && p.getY() == TREAD.getY(), "Missing dry descent evidence " + trace);
        }
        Olympus.LOG.info("LAB_RESULT ledgeBearing {}", trace);
        return true;
    }

    private static void column(ServerLevel level, BlockPos feet) {
        level.getChunkAt(feet);
        for (int y = SiteStage.FLOOR; y < feet.getY(); y++)
            level.setBlock(feet.atY(y), (y == feet.getY() - 1 ? Blocks.GRASS_BLOCK : Blocks.STONE).defaultBlockState(), 2);
    }

    /** Independent far-edge collider ray and fresh terrain view. Neither goes to the trip. */
    private void observe(EntityPlayerMPFake p, int age) {
        var hit = Sight.soil(p, Vec3.atBottomCenterOf(TREAD).add(.48, -.005, 0));
        check(hit != null, "Unloaded tread ray");
        boolean visible = Sight.hits(hit, TREAD.below()) && hit.getDirection() == Direction.UP;
        var view = new NavigationTerrain(p, true).onFoot().surfaceTrip();
        var floor = view.at(new NavigationRoute.Cell(TOP.getX(), TOP.getZ()));
        var east = view.at(new NavigationRoute.Cell(TREAD.getX(), TREAD.getZ()));
        boolean legal = east.level(TREAD.getY()) && east.dropClear() && east.reachableFrom(floor, east.y());
        if (visible && seen < 0) seen = age;
        if (legal && safe < 0) safe = age;
        if (age == 0 || seen == age || safe == age)
            Olympus.LOG.info("LAB_PROGRESS ledgeBearing case={} age={} feet={} eye={} ray={} first={} face={} east={} legal={}",
                    scene, age, p.position(), p.getEyePosition(), hit.getType(), hit.getBlockPos(), hit.getDirection(), east, legal);
        if (age == 0) check(floor.level(TOP.getY()) && (offset == 0 ? visible && legal
                : Sight.hits(hit, TOP.below()) && !visible && !legal), "Unexpected departure sight in " + scene);
    }
}
