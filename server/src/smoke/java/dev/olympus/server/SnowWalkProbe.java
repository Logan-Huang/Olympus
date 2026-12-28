package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * Walks over thin snow on level ground, as a builder starts them beside a site: {@code dirt} is the short walk to dig earth
 * and {@code site} the way back to the yard. The scene lays the snow and puts the resident on its mark, the shipped walk does
 * the rest. {@code powder} shuts the resident in and must stay refused. Nearly a block of snow, {@code deep}, takes a jump that no
 * walk makes. The watch for holes cuts a way out of it, and the walk goes on. Every walk has ground of its own: where the crew has
 * walked out before the snow came, {@code trodden}, the watch lets a walk have its time first. There the resident walks once over
 * the bare ground, and what is refused in the snow afterwards is begun again as an errand does. {@code -PlabReport=true} only
 * counts everywhere.
 */
public final class SnowWalkProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int FEET = -51, REPEATS = 3, LIMIT = 2_500, FRESH = 48, AGAIN = 600;
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Apollo");

    /** Snow layers at a distance from the mark. 9 stands for powder snow. */
    private interface Snow { int layers(int dx, int dz, Random random); }
    private enum Way { OPEN, SHUT, TRODDEN }
    private record Case(String name, Way way, Snow snow) {}

    private static boolean ring(int dx, int dz) { return Math.max(Math.abs(dx), Math.abs(dz)) == 1; }

    private static final List<Case> CASES = List.of(
            new Case("bare", Way.OPEN, (x, z, r) -> 0),
            new Case("thin", Way.OPEN, (x, z, r) -> 1),
            new Case("start2", Way.OPEN, (x, z, r) -> x == 0 && z == 0 ? 2 : 1),
            new Case("start2bare", Way.OPEN, (x, z, r) -> x == 0 && z == 0 ? 2 : 0),
            new Case("ring2", Way.OPEN, (x, z, r) -> ring(x, z) ? 2 : 1),
            new Case("mixed", Way.OPEN, (x, z, r) -> r.nextDouble() < 0.2 ? 2 : 1),
            new Case("all2", Way.OPEN, (x, z, r) -> 2),
            new Case("drift", Way.OPEN, (x, z, r) -> 1 + r.nextInt(5)),
            new Case("deep", Way.OPEN, (x, z, r) -> ring(x, z) ? 8 : 1),
            new Case("trodden", Way.TRODDEN, (x, z, r) -> ring(x, z) ? 8 : 1),
            new Case("powder", Way.SHUT, (x, z, r) -> ring(x, z) ? 9 : 1));

    private record Trip(Case scene, boolean site, int turn) {
        /** Beyond the five blocks that decide whether the walk plans again, and inside the 32 of one plan. */
        int length() { return site ? 20 : 6; }
        String name() { return scene.name + "-" + (site ? "site" : "dirt"); }
    }

    private static final class Lane {
        final String alias;
        BlockPos mark;
        Trip trip;
        /** The walk over the ground before the snow comes. */
        boolean bare;
        Walk walk;
        int settle, ticks;
        Lane(String alias, BlockPos mark) { this.alias = alias; this.mark = mark; }
    }

    private final List<Trip> trips = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final TreeMap<String, List<String>> ends = new TreeMap<>();
    private final TreeMap<String, Integer> refusals = new TreeMap<>();
    private final List<String> wrong = new ArrayList<>();
    private boolean called;
    private int waited, next, over;

    @Override public int limit() { return 90_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            for (var scene : CASES) for (boolean site : new boolean[]{false, true})
                for (int turn = 0; turn < REPEATS; turn++) trips.add(new Trip(scene, site, turn));
            for (var alias : CREW) command.accept("spawn " + alias);
            return false;
        }
        if (lanes.isEmpty()) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (list.getPlayerCount() < CREW.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            for (int i = 0; i < CREW.size(); i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
                lanes.add(new Lane(CREW.get(i), new BlockPos(-30 + 20 * i, FEET, -20)));
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) step(server, lane);
        if (over < trips.size()) return false;
        ends.forEach((name, seen) -> LOG.info("LAB_RESULT scene=snowwalk case={} {}", name, seen));
        LOG.info("LAB_RESULT scene=snowwalk refusals={} wrong={}", refusals, wrong.size());
        TwinStage.check(REPORT || wrong.isEmpty(), "Walks ended the wrong way: " + wrong);
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
        TwinStage.check(p != null, lane.alias + " has left");
        if (lane.trip == null) {
            if (next == trips.size()) return;
            lane.trip = trips.get(next++);
            lane.mark = lane.mark.offset(0, 0, FRESH);
            lane.bare = lane.trip.scene.way == Way.TRODDEN;
            lane.ticks = 0;
            stage(p.level(), lane, p);
            lane.settle = 10;
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        if (lane.walk == null) {
            var goal = lane.mark.offset(0, 0, lane.trip.length());
            // The same two calls as SchematicSupply.away and the way back to the yard in SchematicBuild.
            lane.walk = lane.trip.site ? new Walk(goal, 4).timberReturn(p.blockPosition(), StockProbe.tasks().claims())
                    : new Walk(goal, 0.6).surfaceTrip(p.blockPosition());
        }
        var outcome = lane.walk.tick(p);
        if (outcome == Skill.Outcome.RUNNING && ++lane.ticks < LIMIT) return;
        boolean arrived = outcome == Skill.Outcome.SUCCESS;
        if (lane.bare) {
            TwinStage.check(arrived, "The bare ground could not be walked: " + lane.walk.detail());
            lane.bare = false;
            lane.walk.stop(p);
            lane.walk = null;
            lane.ticks = 0;
            stage(p.level(), lane, p);
            lane.settle = 10;
            return;
        }
        if (!arrived && lane.trip.scene.way == Way.TRODDEN && lane.ticks++ < AGAIN) {
            lane.walk.stop(p);
            lane.walk = null;
            return;
        }
        String end = arrived ? "arrived@" + lane.ticks : WalkTrouble.check(p, lane.walk) + "@" + lane.ticks;
        if (!arrived) refusals.merge(WalkTrouble.check(p, lane.walk), 1, Integer::sum);
        lane.walk.stop(p);
        ends.computeIfAbsent(lane.trip.name(), n -> new ArrayList<>()).add(end);
        if (arrived == (lane.trip.scene.way == Way.SHUT)) wrong.add(lane.trip.name() + "#" + lane.trip.turn + " " + end);
        lane.trip = null;
        lane.walk = null;
        over++;
    }

    /** Test staging only: a fresh strip of level ground with this case's snow, and the resident on its mark. */
    private static void stage(ServerLevel level, Lane lane, EntityPlayerMPFake p) {
        var random = new Random(lane.trip.turn * 31L + lane.trip.scene.name.hashCode());
        for (int x = -8; x <= 8; x++) for (int z = -6; z <= 28; z++) {
            int layers = lane.bare ? 0 : lane.trip.scene.snow.layers(x, z, random);
            var at = lane.mark.offset(x, 0, z);
            level.setBlock(at.above(), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(at, state(layers), 2);
        }
        var start = Vec3.atBottomCenterOf(lane.mark);
        double top = p.level().getBlockState(lane.mark).getCollisionShape(level, lane.mark).isEmpty() ? 0
                : p.level().getBlockState(lane.mark).getCollisionShape(level, lane.mark).max(net.minecraft.core.Direction.Axis.Y);
        p.snapTo(start.add(0, top, 0), 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setHealth(20);
        p.getFoodData().setFoodLevel(20);
    }

    private static BlockState state(int layers) {
        return layers == 0 ? Blocks.AIR.defaultBlockState() : layers == 9 ? Blocks.POWDER_SNOW.defaultBlockState()
                : Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers);
    }
}
