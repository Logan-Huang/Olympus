package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One of two builders stands with empty hands in a pit three blocks deep, in the middle of the plot. The other has all the
 * boards and begins with the floor. The ground of {@code mate} among the hole cases, with a dozen different pairs at a time.
 * Asks how long the way up takes while the floor grows round it. Fails when that is more than {@code -PlabTicks=150} for
 * anybody. {@code -PlabCopies} repeats with other pairs.
 */
public final class PitMateProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LIMIT = Integer.getInteger("olympus.test.labTicks", 150), COPIES = Integer.getInteger("olympus.test.labCopies", 1);
    private static final int TIME = 600, W = 7, L = 7, PAIRS = Roster.SLOTS.size() / 2;

    private static final class Run {
        final BlockPos origin;
        final Agent below, above;
        final Map<Agent, Integer> again = new LinkedHashMap<>();
        SchematicBuild build;
        /** What the one below was doing, and since when. */
        String doing = "";
        int out = -1, height, blocks, climbs = -1;
        Run(BlockPos origin, Agent below, Agent above) { this.origin = origin; this.below = below; this.above = above; }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private final List<Integer> all = new ArrayList<>();
    private List<SchematicMaterials.Recipe> recipes;
    private SchematicArchive archive;
    private SchematicPlan plan;
    private Tasks tasks;
    private int ticks, round, age;

    @Override public int limit() { return 80_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            tasks = StockProbe.tasks();
            recipes = SchematicRecipes.capture(server);
            archive = new SchematicArchive(Path.of("pit-mate.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("pit-hut", W, 4, L, hut()));
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            if (round == 0) for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
            }
            for (int i = 0; i < PAIRS; i++) runs.add(new Run(new BlockPos(200 + 64 * i, SiteStage.FLOOR, 96 * round), agent(i + round), agent(i + round + PAIRS)));
            age = -80;
        }
        age++;
        for (var run : runs) advance(server, run);
        if (age < TIME) return false;
        for (var run : runs) {
            int took = run.out < 0 ? TIME : run.out;
            all.add(took);
            LOG.info("LAB_RESULT copy={} below={} above={} out={} climbs={} height={} blocks={} done={}/{}", round + 1, run.below.alias(), run.above.alias(), took,
                    run.climbs, run.height, run.blocks, run.build.verified(), run.build.total());
            if (took > LIMIT) late.add(run.below.alias() + " " + took);
            if (!run.build.built()) run.build.pause();
            for (var agent : List.of(run.below, run.above)) tasks.cancel(agent, SiteStage.player(server, agent));
            for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(24))) drop.discard();
        }
        runs.clear();
        if (++round < COPIES) return false;
        LOG.info("LAB_RESULT all out={} mean={}", all.stream().sorted().toList(), all.stream().mapToInt(i -> i).average().orElse(0));
        SiteStage.check(late.isEmpty(), "Took too long out of the pit: " + late);
        return true;
    }

    private static Agent agent(int i) {
        String slot = Roster.SLOTS.get(i % Roster.SLOTS.size());
        return new Agent(slot, slot);
    }

    private void advance(MinecraftServer server, Run run) {
        var p = SiteStage.player(server, run.below);
        var mate = SiteStage.player(server, run.above);
        SiteStage.check(p != null && p.isAlive() && mate != null && mate.isAlive(), "Lost " + run.below.alias() + " or " + run.above.alias());
        if (age == -79) {
            SiteStage.put(p, run.origin.offset(0, 0, -7));
            SiteStage.put(mate, run.origin.offset(1, 0, -4));
        }
        if (age == -40) {
            for (int x = 3; x <= 4; x++) for (int deep = 1; deep <= 3; deep++)
                server.overworld().setBlock(run.origin.offset(x, -deep, 3), Blocks.AIR.defaultBlockState(), 2);
            SiteStage.kit(p, Map.of());
            SiteStage.kit(mate, Map.of("oak_planks", 192, "dirt", 16));
            SiteStage.put(p, run.origin.offset(3, -3, 3));
        }
        if (age < 0) return;
        p.getFoodData().setFoodLevel(20);
        mate.getFoodData().setFoodLevel(20);
        if (age == 0) {
            run.build = new SchematicBuild(plan, run.origin, List.of(run.below, run.above), tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            start(server, run, run.below);
            start(server, run, run.above);
            return;
        }
        run.again.entrySet().removeIf(e -> {
            if (e.getValue() != age) return false;
            run.build.transfer(e.getKey(), e.getKey());
            start(server, run, e.getKey());
            return true;
        });
        if (run.out < 0) {
            String doing = run.build.actions().stream().filter(a -> a.startsWith(run.below.alias() + "@")).findFirst().orElse("-").replaceFirst("^[^\\[]*", "");
            if (!doing.equals(run.doing)) LOG.info("LAB_PACE copy={} who={} age={} at={} doing={}", round + 1, run.below.alias(), age,
                    p.blockPosition().subtract(run.origin).toShortString(), doing);
            run.doing = doing;
            if (run.climbs < 0 && doing.startsWith("[hole_exit]")) run.climbs = age;
        }
        // Out is who stands on the ground or on the floor. A step on the way up does not count.
        if (run.out < 0 && p.onGround() && p.getBlockY() >= run.origin.getY()) {
            run.out = age;
            run.height = p.getBlockY() - run.origin.getY();
            run.blocks = run.build.verified();
        }
    }

    private void start(MinecraftServer server, Run run, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), run.build.member(agent), result -> {
            run.build.finished(result);
            if (!result.status().equals("succeeded") && !run.build.built() && run.build.active()) run.again.put(agent, age + 60);
        });
    }

    /** A floor, walls two high with a doorway to the north, and a flat roof. */
    private static Map<BlockPos, String> hut() {
        var b = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) for (int y = 0; y < 4; y++) {
            boolean wall = x == 0 || z == 0 || x == W - 1 || z == L - 1;
            if (y % 3 == 0 || wall && (x != 3 || z != 0)) b.put(new BlockPos(x, y, z), "oak_planks");
        }
        return b;
    }
}
