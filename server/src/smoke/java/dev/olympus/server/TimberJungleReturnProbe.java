package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static dev.olympus.server.SiteStage.check;
import static dev.olympus.server.TwinSitesProbe.field;

/** Disposable SiteLab. Isolate the first return walk after a stalled search at a dry jungle landing.
 * A vine in the occupied column is a hypothesis. Keep the trunk and the way out identical. */
public final class TimberJungleReturnProbe implements SiteLab {
    private enum Cover { CLEAR, FEET, HEAD }
    private static final String LOG = "mangrove_log";
    private static final int LIMIT = 1_200;
    private final List<Lane> lanes = List.of(new Lane("Atlas", 200, Cover.CLEAR),
            new Lane("Hermes", 264, Cover.FEET), new Lane("Ares", 328, Cover.HEAD));
    private int ticks;

    @Override public int limit() { return LIMIT + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var lane : lanes) command.accept("spawn " + lane.agent.alias());
            return false;
        }
        if (lanes.getFirst().trip == null) {
            if (!SiteStage.here(server, lanes.stream().map(l -> l.agent).toList())) return false;
            for (var lane : lanes) {
                command.accept("mode " + lane.agent.alias() + " manual");
                command.accept("combat " + lane.agent.alias() + " false");
                lane.start(SiteStage.player(server, lane.agent));
            }
            return false;
        }
        for (var lane : lanes) if (!lane.done) lane.tick(SiteStage.player(server, lane.agent));
        if (lanes.stream().anyMatch(l -> !l.done)) return false;
        // Preserve all three measurements even if one scout failed on its first step.
        for (var lane : lanes) check(lane.passed, "Failed empty jungle return with cover " + lane.cover);
        return true;
    }

    private static final class Lane {
        final Agent agent;
        final Cover cover;
        final BlockPos landing, waypoint, home;
        MaterialTrip trip;
        Walk first;
        int age = -10, damage, turn, firstMove, firstEnd, firstMisses = -1;
        boolean firstReached, done, passed;

        Lane(String name, int x, Cover cover) {
            agent = new Agent(name, name);
            this.cover = cover;
            landing = new BlockPos(x, SiteStage.FLOOR + 1, 136);
            // Earlier observed descent, used here as a plausible breadcrumb. Shorten the rest of the trail.
            waypoint = landing.offset(12, -1, 13);
            home = landing.offset(-12, -1, 29);
        }

        void build(ServerLevel level) {
            for (int x = -2; x <= 2; x++) for (int z = -2; z <= 3; z++)
                level.setBlock(landing.offset(x, -1, z), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(landing.north(), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(landing.north().above(), Blocks.JUNGLE_LOG.defaultBlockState(), 2);
            if (cover != Cover.CLEAR) level.setBlock(cover == Cover.FEET ? landing : landing.above(),
                    SiteStage.state("vine[north=true]"), 2);
        }

        void start(EntityPlayerMPFake p) {
            build(p.level());
            SiteStage.kit(p, Map.of());
            SiteStage.put(p, home);
            // Use separate search histories so all three wide trips leave on the same sweep.
            var claims = new Claims(field(Claims.class, StockProbe.tasks().claims(), "buildings"));
            int north = Direction.NORTH.get2DDataValue();
            for (int i = 0; i < 2; i++) claims.vision.forage.departed(LOG, north);
            trip = MaterialTrip.expedition(claims, p, LOG, 1, home.offset(-2, 0, -2), home.offset(2, 3, 2),
                    15 ^ (1 << north));
            float yaw = field(MaterialTrip.class, trip, "yaw");
            check(!trip.homebound() && trip.heading() == Direction.NORTH && yaw == 202.5f, "Wrong departure");
            List<BlockPos> trail = field(MaterialTrip.class, trip, "path");
            trail.add(waypoint);
            try {
                var stalls = MaterialTrip.class.getDeclaredField("stalls");
                stalls.setAccessible(true);
                stalls.setInt(trip, 6);
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
            SiteStage.put(p, landing);
            damage = p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN);
        }

        void tick(EntityPlayerMPFake p) {
            check(p != null && p.isAlive() && !p.isInLiquid()
                    && p.getStats().getValue(Stats.CUSTOM, Stats.DAMAGE_TAKEN) == damage, "Unsafe return " + cover);
            check(p.getInventory().isEmpty() && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.VINE) == 0
                    && p.getStats().getValue(Stats.BLOCK_MINED, Blocks.JUNGLE_LOG) == 0, "Unexpected harvest " + cover);
            if (++age <= 0) return;
            var feet = p.blockPosition();
            if (turn == 0) check(!trip.homebound() && feet.equals(landing) && p.onGround(), "Lost start " + cover);
            if (age == 1) Olympus.LOG.info("LAB_START scene=timberJungle cover={} agent={} heading={} home={} feet={} returning={} detail={}",
                    cover, agent.alias(), trip.heading(), home, feet, trip.homebound(), trip.detail());
            var result = Solo.tick(trip, p);
            if (turn == 0 && trip.homebound()) {
                turn = age;
                check(p.level().getBlockState(feet).is(Blocks.VINE) == (cover == Cover.FEET)
                        && p.level().getBlockState(feet.above()).is(Blocks.VINE) == (cover == Cover.HEAD),
                        "Wrong cover at turn " + cover);
                var terrain = new NavigationTerrain(p, false).onFoot().surfaceTrip();
                var here = terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ()));
                var south = terrain.at(new NavigationRoute.Cell(feet.getX(), feet.getZ() + 1));
                check(south.level(feet.getY()), "Missing dry exit " + cover);
                Enum<?> step = field(MaterialTrip.class, trip, "step");
                first = field(MaterialTrip.class, trip, "child");
                int misses = field(MaterialTrip.class, trip, "stalls");
                Vec3 goal = field(Walk.class, first, "goal");
                check(step.name().equals("BACK") && misses == 0 && goal.equals(Vec3.atBottomCenterOf(waypoint)),
                        "Wrong first return leg " + cover);
                Olympus.LOG.info("LAB_TURN scene=timberJungle cover={} tick={} here={} south={} step={} misses={} goal={}",
                        cover, turn, here, south, step, misses, goal);
            }
            if (first != null && firstEnd == 0) {
                if (firstMove == 0 && (feet.getX() != landing.getX() || feet.getZ() != landing.getZ())) firstMove = age - turn;
                if (first != field(MaterialTrip.class, trip, "child")) {
                    firstEnd = age - turn;
                    firstMisses = field(MaterialTrip.class, trip, "stalls");
                    firstReached = p.onGround() && Walk.arrived(p.position(), Vec3.atBottomCenterOf(waypoint), 2.5);
                }
            }
            if (result == Skill.Outcome.RUNNING && age < LIMIT) return;
            trip.stop(p);
            boolean arrived = p.onGround() && feet.distSqr(home) <= 9;
            passed = firstMove > 0 && firstReached && firstMisses == 0 && arrived && trip.homebound()
                    && result == Skill.Outcome.FAILED && trip.detail().startsWith("returned without mangrove_log from north");
            Olympus.LOG.info("LAB_RESULT scene=timberJungle cover={} turn={} firstMove={} firstEnd={} firstMisses={} firstReached={} firstDetail={} ticks={} arrived={} end={} feet={} passed={} detail={}",
                    cover, turn, firstMove, firstEnd, firstMisses, firstReached, first == null ? null : first.detail(),
                    age, arrived, result, feet, passed, trip.detail());
            done = true;
        }
    }
}
