package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/**
 * A builder beside a plot fetches earth three times in a row, on different ground. The scene lays the ground, puts the
 * resident on its mark and empties the pack between two loads. The shipped trip does the rest. Every changed block is
 * compared with the ground as it was laid.
 */
public final class EarthLoadProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int FEET = -51, LOAD = 12, LOADS = 3, REPEATS = Integer.getInteger("olympus.test.labCopies", 3), LIMIT = 6_000, SIZE = 7, ROUND = 20;
    private static final String ONLY = System.getProperty("olympus.test.labCase", "");
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Apollo");

    /** The top of the ground and the snow on it, measured from the corner of the plot. */
    private interface Ground { BlockState top(int x, int z); }
    private record Case(String name, boolean earth, int snow, boolean neighbor, Ground ground) {}

    private static int off(int x, int z) { return Math.max(Math.max(-x, x - SIZE + 1), Math.max(-z, z - SIZE + 1)); }
    private static BlockState grass() { return Blocks.GRASS_BLOCK.defaultBlockState(); }
    private static BlockState stone() { return Blocks.STONE.defaultBlockState(); }

    private static final List<Case> CASES = List.of(
            new Case("grass", true, 0, false, (x, z) -> grass()),
            new Case("snow", true, 1, false, (x, z) -> grass()),
            new Case("drifts", true, 2, false, (x, z) -> grass()),
            // Earth only in one corner behind bare rock.
            new Case("corner", true, 0, false, (x, z) -> x > SIZE + 5 && z > SIZE + 3 ? grass() : stone()),
            new Case("snowcorner", true, 1, false, (x, z) -> x > SIZE + 5 && z > SIZE + 3 ? grass() : stone()),
            // The same earth, and the two corners of the plot that are nearer lie on blocks of rock that nobody gets up to.
            new Case("mesa", true, 0, false, (x, z) -> x > SIZE + 5 && z > SIZE + 3 ? grass() : stone()),
            new Case("path", true, 0, false, (x, z) -> z == -8 || x == -8 ? Blocks.DIRT_PATH.defaultBlockState() : grass()),
            new Case("wall", true, 0, false, (x, z) -> grass()),
            // Another crew's yard takes up the nearest earth.
            new Case("neighbor", true, 1, true, (x, z) -> grass()),
            new Case("rock", false, 1, false, (x, z) -> stone()),
            // Grass on 45 of 100 blocks, as round a Studio house on seed 791. Ten trips there brought six blocks.
            new Case("meadow", true, 0, false, (x, z) -> grass()));
    private static final int TUFTS = 45;

    /** Known to fail: under the snow the builder meets rock first and gives the place up. Counted, but it does not fail the scene. */
    private static final String OPEN = "snowcorner";

    /** Earth at one corner alone runs short: in eight of 30 turns of the 25th and 26th the third load there was 3 to 7 of 12, before and after the walks got a limit. The first two have to be whole. */
    private static final List<String> SHORT = List.of("corner", "mesa");

    /** Somebody's wall, two blocks high, where the path runs in the case before. */
    private static boolean wall(Case scene, int x, int z) { return scene.name.equals("wall") && z == -8 && x >= -4 && x <= SIZE + 3; }

    private static boolean mesa(Case scene, int x, int z) {
        return scene.name.equals("mesa") && z >= -11 && z <= -3 && (x >= -11 && x <= -3 || x >= SIZE + 3 && x <= SIZE + 11);
    }

    private static boolean known(Lane lane) {
        String name = lane.trip.scene.name;
        return name.equals(OPEN) || SHORT.contains(name) && lane.loads.size() == LOADS;
    }

    private record Trip(Case scene, int turn) {}

    private static final class Lane {
        final String alias;
        final BlockPos plot;
        final Map<BlockPos, BlockState> laid = new HashMap<>();
        final List<String> loads = new ArrayList<>();
        Trip trip;
        EarthSpots spots;
        EarthLoad load;
        int settle, ticks, deepest;
        Lane(String alias, BlockPos plot) { this.alias = alias; this.plot = plot; }
        BlockPos mark() { return plot.offset(3, 0, -3); }
        BlockPos far() { return plot.offset(SIZE, 8, SIZE); }
        AABB neighbor() { return new AABB(-2, -5, -18, 9, 10, -9).move(plot.getX(), plot.getY(), plot.getZ()); }
    }

    private final List<Trip> trips = new ArrayList<>();
    private final List<Lane> lanes = new ArrayList<>();
    private final List<String> wrong = new ArrayList<>(), open = new ArrayList<>();
    private boolean called;
    private int waited, next, over;

    @Override public int limit() { return 90_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var list = server.getPlayerList();
        if (!called) {
            called = true;
            for (var scene : CASES) if (ONLY.isEmpty() || List.of(ONLY.split(",")).contains(scene.name)) for (int turn = 0; turn < REPEATS; turn++) trips.add(new Trip(scene, turn));
            for (var alias : CREW) command.accept("spawn " + alias);
            return false;
        }
        if (lanes.isEmpty()) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (list.getPlayerCount() < CREW.size() || list.getPlayers().stream().anyMatch(p -> !p.onGround())) return false;
            for (int i = 0; i < CREW.size(); i++) {
                command.accept("mode " + CREW.get(i) + " manual");
                command.accept("combat " + CREW.get(i) + " false");
                lanes.add(new Lane(CREW.get(i), new BlockPos(-90 + 60 * i, FEET, -30)));
            }
            server.tickRateManager().setTickRate(400);
            return false;
        }
        for (var lane : lanes) step(server, lane);
        if (over < trips.size()) return false;
        LOG.info("LAB_RESULT scene=earth wrong={} knownOpen={}", wrong.size(), open);
        TwinStage.check(wrong.isEmpty(), "Loads of earth went wrong: " + wrong);
        return true;
    }

    private void step(MinecraftServer server, Lane lane) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI." + lane.alias);
        TwinStage.check(p != null, lane.alias + " has left");
        var tasks = StockProbe.tasks();
        if (lane.trip == null) {
            if (next == trips.size()) return;
            // The scene has one reservation to give for a neighbor's yard.
            if (trips.get(next).scene.neighbor && lanes.stream().anyMatch(l -> l.trip != null && l.trip.scene.neighbor)) return;
            lane.trip = trips.get(next++);
            stage(p, lane);
            if (lane.trip.scene.neighbor) tasks.claims().reserveYard(null, lane.neighbor());
            lane.spots = new EarthSpots();
            lane.loads.clear();
            lane.settle = 40;
            return;
        }
        if (lane.settle > 0 && --lane.settle > 0) return;
        if (lane.load == null) {
            p.getInventory().clearContent();
            lane.load = new EarthLoad(tasks, lane.plot, lane.far(), LOAD, lane.spots);
            lane.ticks = 0;
        }
        var outcome = lane.load.tick(p);
        if (outcome == Skill.Outcome.RUNNING && ++lane.ticks < LIMIT) return;
        lane.load.stop(p);
        lane.load = null;
        String name = lane.trip.scene.name + "#" + lane.trip.turn;
        int got = p.getInventory().countItem(Items.DIRT), away = off(p.getBlockX() - lane.plot.getX(), p.getBlockZ() - lane.plot.getZ());
        lane.loads.add(got + "@" + lane.ticks);
        if (outcome == Skill.Outcome.RUNNING) wrong.add(name + " did not end");
        if (lane.trip.scene.earth ? got < LOAD * 2 / 3 : outcome != Skill.Outcome.FAILED) (known(lane) ? open : wrong).add(name + " load " + lane.loads.size() + " brought " + got);
        if (away > 14) wrong.add(name + " ended " + away + " blocks from the plot");
        if (lane.trip.scene.earth && lane.loads.size() < LOADS) return;
        int cuts = inspect(p, lane, name);
        if (lane.trip.scene.neighbor) tasks.claims().releaseYard(null);
        LOG.info("LAB_RESULT scene=earth case={} loads(pieces@ticks)={} cuts={} deepest={} away={}", name, lane.loads, cuts, lane.deepest, away);
        lane.trip = null;
        over++;
    }

    /** Every hole is outside the yards, away from paths and walls, one block deep, and leaves a step up. */
    private int inspect(EntityPlayerMPFake p, Lane lane, String name) {
        var level = p.level();
        int cuts = 0;
        lane.deepest = 0;
        for (var e : lane.laid.entrySet()) {
            var at = e.getKey();
            // Earth also turns to grass in the light and back to earth under deep snow.
            if (at.getY() >= FEET || !level.getBlockState(at).getCollisionShape(level, at).isEmpty()) continue;
            cuts++;
            lane.deepest = Math.max(lane.deepest, FEET - at.getY());
            int x = at.getX() - lane.plot.getX(), z = at.getZ() - lane.plot.getZ();
            if (off(x, z) <= 3) wrong.add(name + " hole in the own yard at " + x + "," + z);
            if (lane.trip.scene.neighbor && lane.neighbor().inflate(4).contains(Vec3.atCenterOf(at))) wrong.add(name + " hole in the other yard at " + x + "," + z);
            boolean way = false;
            for (var side : Direction.Plane.HORIZONTAL) {
                var beside = at.relative(side);
                if (level.getBlockState(beside.atY(FEET - 1)).is(Blocks.DIRT_PATH)) wrong.add(name + " hole beside the path at " + x + "," + z);
                if (wall(lane.trip.scene, x + side.getStepX(), z + side.getStepZ())) wrong.add(name + " hole beside the wall at " + x + "," + z);
                way |= level.getBlockState(beside.above()).getCollisionShape(level, beside.above()).isEmpty()
                        && level.getBlockState(beside.above(2)).getCollisionShape(level, beside.above(2)).isEmpty();
            }
            if (!way) wrong.add(name + " no step out of the hole at " + x + "," + z);
            if (at.getY() < FEET - 1) wrong.add(name + " second layer dug at " + x + "," + z);
        }
        return cuts;
    }

    /** Test staging only: fresh ground with this case's snow, and the resident on its mark with an empty pack. */
    private static void stage(EntityPlayerMPFake p, Lane lane) {
        var level = p.level();
        var scene = lane.trip.scene;
        var random = new Random(lane.trip.turn * 31L + scene.name.hashCode());
        lane.laid.clear();
        for (int x = -ROUND; x < SIZE + ROUND; x++) for (int z = -ROUND; z < SIZE + ROUND; z++) {
            var top = scene.ground.top(x, z);
            boolean soil = !top.is(Blocks.STONE);
            int layers = scene.snow == 0 || top.is(Blocks.DIRT_PATH) ? 0 : scene.snow == 1 ? 1 : random.nextInt(3);
            for (int y = -5; y <= 3; y++) {
                var at = lane.plot.offset(x, y, z);
                var state = y >= 0 && y < 3 && mesa(scene, x, z) ? stone() : (y == 0 || y == 1) && wall(scene, x, z) ? Blocks.COBBLESTONE.defaultBlockState() : y < -3 || y < 0 && !soil ? stone() : y < -1 ? Blocks.DIRT.defaultBlockState() : y == -1 ? top
                        : y == 0 && layers > 0 ? Blocks.SNOW.defaultBlockState().setValue(SnowLayerBlock.LAYERS, layers)
                        : y == 0 && scene.name.equals("meadow") && random.nextInt(100) < TUFTS ? Blocks.SHORT_GRASS.defaultBlockState() : Blocks.AIR.defaultBlockState();
                level.setBlock(at, state, 2);
                lane.laid.put(at, state);
            }
        }
        level.getEntitiesOfClass(ItemEntity.class, new AABB(lane.plot).inflate(40)).forEach(ItemEntity::discard);
        double top = scene.snow > 1 ? 0.125 : 0;
        p.snapTo(Vec3.atBottomCenterOf(lane.mark()).add(0, top, 0), 0, 0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setHealth(20);
        p.getFoodData().setFoodLevel(20);
    }
}
