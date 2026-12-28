package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Out of a plot that the crew has cut into a hill. Each resident has a hill of its own. It walks up over the place where the house
 * goes and down again, digs the plot, and then sets out for a place up behind the cut, as for wood. The only way is out to the
 * valley and up beside the plot. At two lodges of the 25th thirteen trips for wood went to and fro in the cut for 840 to 1,730 ticks each.
 * {@code -PlabCase=across} stays on level ground. The resident walks right over the place of the house and once round it, puts up the walls, and then
 * follows the remembered ground to the other side, as a walk does that comes no closer. At the lodge r2-fin1 Poseidon had stone bricks for the
 * last open cell, was led through the finished house and took 524 ticks for 21 blocks.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class CutWaysProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int SIZE = 7, HIGH = 8, FAR = 24, DIG = 6_000, TIME = 2_400;
    /** The way is about 60 blocks. Half of them take no longer than the first, and nine of ten no longer than the second. */
    private static final int MOST = 450, LAST = 900;
    /** The house across the way, and how far it is round it: 21 blocks through the walls or some 46 beside them. */
    private static final int WIDE = 15, SIDE = 7, WALL = 2, ROUND = 300;
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "").isBlank() ? new String[]{"cut"} : System.getProperty("olympus.test.labCase").split(","));

    private static final class Run {
        final BlockPos origin;
        final Agent agent;
        SchematicBuild build;
        Walk walk;
        TrailWalk trail;
        int over, legs, broken, set = -1, there = -1;
        Run(BlockPos origin, Agent agent) { this.origin = origin; this.agent = agent; }
        SiteRing ring() { return new SiteRing(origin, origin.offset(SIZE - 1, HIGH, SIZE - 1)); }
    }

    private final List<Run> runs = new ArrayList<>();
    private Tasks tasks;
    private int ticks, age, turn;

    private boolean across() { return CASES.get(turn).equals("across"); }

    @Override public int limit() { return CASES.size() * (DIG + TIME + 6_000); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                runs.add(new Run(new BlockPos(200 + 96 * runs.size(), SiteStage.FLOOR, 40 + 400 * turn), new Agent(slot, slot)));
            }
            age = -runs.size() - 60;
        }
        // One hill a tick.
        if (++age <= -60) {
            var run = runs.get(age + 60 + runs.size() - 1);
            if (!across()) hill(server, run.origin);
            var p = SiteStage.player(server, run.agent);
            SiteStage.kit(p, Map.of("diamond_shovel", 1, "oak_planks", across() ? 128 : 64));
            SiteStage.put(p, across() ? LAP.getFirst().offset(run.origin) : run.origin.offset(3, 0, SIZE + 8));
        }
        if (age < 0) return false;
        for (var run : runs) advance(server, run);
        if (age < DIG + TIME && runs.stream().anyMatch(r -> r.there < 0)) return false;
        for (var run : runs) LOG.info("LAB_RESULT who={} set={} ticks={} legs={} broken={}", run.agent.alias(), run.set, run.there < 0 ? -1 : run.there - run.set, run.legs, run.broken);
        var all = runs.stream().filter(r -> r.set >= 0).map(r -> r.there < 0 ? TIME : r.there - r.set).sorted().toList();
        LOG.info("LAB_RESULT all case={} out={}/{} ticks={}", CASES.get(turn), runs.stream().filter(r -> r.there >= 0).count(), runs.size(), all);
        SiteStage.check(REPORT || all.size() == runs.size() && all.get(all.size() / 2) <= (across() ? ROUND : MOST) && all.get(all.size() * 9 / 10) <= (across() ? 2 * ROUND : LAST),
                "Too long, " + CASES.get(turn) + ": " + all);
        for (var run : runs) if (run.build != null) tasks.claims().releaseYard(run.build);
        runs.clear();
        return ++turn == CASES.size();
    }

    private void advance(MinecraftServer server, Run run) {
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        p.getFoodData().setFoodLevel(20);
        if (run.there >= 0) return;
        if (across()) {
            across(server, run, p);
            return;
        }
        if (run.over < 2) {
            // Up over the place of the house and back to the valley.
            if (run.walk == null) run.walk = new Walk(run.over == 0 ? run.origin.offset(3, HIGH, -6) : run.origin.offset(3, 0, SIZE + 8), 1.5);
            var result = run.walk.tick(p);
            if (result == Skill.Outcome.RUNNING) return;
            run.walk.stop(p);
            run.walk = null;
            run.over++;
            return;
        }
        if (run.build == null) {
            run.build = new SchematicBuild(floor(server), run.origin, List.of(run.agent), tasks, new SchematicArchive(Path.of("cut-ways-" + run.agent.id() + ".json")),
                    SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(run.build, run.build.area());
            tasks.start(run.agent, p, UUID.randomUUID(), run.build.member(run.agent), run.build::finished);
            return;
        }
        if (run.set < 0) {
            if (age % 400 == 0) LOG.info("LAB_PACE who={} age={} at={} ground={} doing={}", run.agent.alias(), age, p.blockPosition().subtract(run.origin).toShortString(),
                    run.build.groundwork(), tasks.state(run.agent));
            if (run.build.groundwork() > 0 && age < DIG) return;
            tasks.cancel(run.agent, p);
            // Its floor may lie already.
            SiteStage.put(p, run.origin.offset(3, server.overworld().getBlockState(run.origin.offset(3, 0, 1)).isAir() ? 0 : 1, 1));
            run.set = age;
            return;
        }
        var goal = run.origin.offset(3, 0, -FAR);
        var feet = p.blockPosition();
        if (run.walk == null) {
            if (feet.atY(goal.getY()).distSqr(goal) <= 25) {
                run.there = age;
                return;
            }
            // As a trip does it: one stretch towards the goal, or to the corner of the site that comes first.
            var corner = run.ring().next(feet, goal.getX(), goal.getZ());
            var to = corner == null ? goal : corner;
            double scale = Math.min(1, 24 / Math.hypot(to.getX() - feet.getX(), to.getZ() - feet.getZ()));
            run.walk = new Walk(feet.offset((int) Math.round((to.getX() - feet.getX()) * scale), 0, (int) Math.round((to.getZ() - feet.getZ()) * scale)), 3)
                    .timberTrip(feet, tasks.claims()).overland(new Downhill(), run.ring());
            run.legs++;
        }
        if (age % 100 == 0) LOG.info("LAB_PACE who={} out={} at={} legs={}", run.agent.alias(), age - run.set, feet.subtract(run.origin).toShortString(), run.legs);
        if (run.walk.tick(p) == Skill.Outcome.RUNNING) return;
        run.walk.stop(p);
        run.walk = null;
    }

    /** Right over the place of the house, back beside it, and over it again. */
    private static final List<BlockPos> LAP = List.of(new BlockPos(7, 0, -7), new BlockPos(7, 0, SIDE + 7), new BlockPos(WIDE + 5, 0, SIDE + 7), new BlockPos(WIDE + 5, 0, -7),
            new BlockPos(7, 0, -7), new BlockPos(7, 0, SIDE + 7));

    private void across(MinecraftServer server, Run run, EntityPlayerMPFake p) {
        if (run.over < LAP.size() - 1) {
            if (run.walk == null) run.walk = new Walk(LAP.get(run.over + 1).offset(run.origin), 1.5);
            if (run.walk.tick(p) == Skill.Outcome.RUNNING) return;
            run.walk.stop(p);
            run.walk = null;
            run.over++;
            return;
        }
        if (run.build == null) {
            run.build = new SchematicBuild(walls(server), run.origin, List.of(run.agent), tasks, new SchematicArchive(Path.of("across-ways-" + run.agent.id() + ".json")),
                    SchematicRecipes.capture(server), null);
            tasks.claims().reserveYard(run.build, run.build.area());
            tasks.start(run.agent, p, UUID.randomUUID(), run.build.member(run.agent), run.build::finished);
            return;
        }
        var goal = LAP.get(1).offset(run.origin);
        if (run.set < 0) {
            if (age % 400 == 0) LOG.info("LAB_PACE who={} age={} at={} laid={}/{} doing={}", run.agent.alias(), age, p.blockPosition().subtract(run.origin).toShortString(),
                    run.build.verified(), run.build.total(), tasks.state(run.agent));
            if (run.build.verified() < run.build.total() && age < DIG) return;
            tasks.cancel(run.agent, p);
            SiteStage.put(p, LAP.getFirst().offset(run.origin));
            run.trail = TrailWalk.toward(p, net.minecraft.world.phys.Vec3.atBottomCenterOf(goal), 1.5);
            run.set = age;
            return;
        }
        if (p.blockPosition().distSqr(goal) <= 6) {
            run.there = age;
            LOG.info("LAB_PACE who={} there after {} ticks", run.agent.alias(), age - run.set);
            return;
        }
        if (age % 100 == 0) LOG.info("LAB_PACE who={} on={} at={} trail={}", run.agent.alias(), age - run.set, p.blockPosition().subtract(run.origin).toShortString(), run.trail != null);
        var step = run.trail != null ? run.trail : run.walk;
        // Without the remembered ground the ordinary walk goes on from here.
        if (step == null) step = run.walk = new Walk(goal, 1.5);
        if (step.tick(p) == Skill.Outcome.RUNNING) return;
        step.stop(p);
        if (step == run.trail) run.broken++;
        run.trail = null;
        run.walk = null;
        run.legs++;
    }

    /** Four walls without a door. */
    private static SchematicPlan walls(MinecraftServer server) {
        var cells = new short[WIDE * SIDE * WALL];
        int count = 0;
        for (int y = 0; y < WALL; y++) for (int z = 0; z < SIDE; z++) for (int x = 0; x < WIDE; x++) if (x == 0 || z == 0 || x == WIDE - 1 || z == SIDE - 1) {
            cells[(y * SIDE + z) * WIDE + x] = 1;
            count++;
        }
        var model = new SchematicFile.Model("schem", WIDE, WALL, SIDE, List.of("minecraft:air", "minecraft:oak_planks"),
                cells, count, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("across", model, SchematicRecipes.capture(server), Map.of());
    }

    /** One block up for each block to the north, from the front of the house on. */
    private static int height(int z) { return Math.clamp(SIZE - z, 0, HIGH); }

    private static void hill(MinecraftServer server, BlockPos origin) {
        var level = server.overworld();
        for (int x = -24; x < SIZE + 24; x++) for (int z = -FAR - 12; z < SIZE; z++) for (int y = 0; y < height(z); y++) {
            var at = origin.offset(x, y, z);
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (y == height(z) - 1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState(), 2 | 16);
        }
    }

    private static SchematicPlan floor(MinecraftServer server) {
        var cells = new short[SIZE * SIZE * (HIGH + 1)];
        Arrays.fill(cells, 0, SIZE * SIZE, (short) 1);
        var model = new SchematicFile.Model("schem", SIZE, HIGH + 1, SIZE, List.of("minecraft:air", "minecraft:oak_planks"),
                cells, SIZE * SIZE, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("cut", model, SchematicRecipes.capture(server), Map.of());
    }
}
