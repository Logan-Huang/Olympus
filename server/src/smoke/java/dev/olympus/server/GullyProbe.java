package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
 * A builder at the bottom of a gully beside the plot, five blocks below the floor, with steps out at its far end. The same
 * ground as {@code gully-boards} and {@code gully-bare} among the hole cases, once for every member of the crew: where a
 * builder looks first depends on who it is, and so does what is known when the first block turns out to be out of reach.
 * With boards nobody stays down for more than 100 ticks and everybody has laid a block after 250. Without any it takes up to 200.
 * {@code -PlabCase=boards,bare -PlabCopies=2}.
 */
public final class GullyProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final String CASES = System.getProperty("olympus.test.labCase", "boards");
    private static final int COPIES = Integer.getInteger("olympus.test.labCopies", 1);
    private static final int TIME = 1200, W = 7, L = 7, STAND = SiteStage.FLOOR;

    private static final class Run {
        final String pack;
        final BlockPos origin;
        final Agent agent;
        SchematicBuild build;
        int down, longest, out = -1, first = -1, again = -1;
        Run(String pack, BlockPos origin, Agent agent) { this.pack = pack; this.origin = origin; this.agent = agent; }
    }

    private final List<Run> runs = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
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
            archive = new SchematicArchive(Path.of("gully.json"));
            plan = SiteStage.plan(server, new SchematicProbe.Spec("gully-hut", W, 4, L, hut()));
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            if (round == 0) for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
            }
            String pack = CASES.split(",")[round / COPIES];
            for (int i = 0; i < Roster.SLOTS.size(); i++) runs.add(new Run(pack,
                    new BlockPos(200 + 64 * i, STAND, 96 * round), new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i))));
            age = -80;
        }
        age++;
        for (var run : runs) advance(server, server.overworld(), run);
        if (age < TIME) return false;
        for (var run : runs) {
            LOG.info("LAB_RESULT case={} copy={} who={} down={} longest={} first={} done={}/{}", run.pack, round % COPIES + 1, run.agent.alias(),
                    run.down, run.longest, run.first, run.build.verified(), run.build.total());
            boolean boards = run.pack.equals("boards");
            if (run.longest > (boards ? 100 : 200)) late.add(run.pack + " " + run.agent.alias() + " " + run.longest);
            // To be out is not enough. Two were out in time and then looked for earth for 500 ticks.
            if (boards && (run.first < 0 || run.first > 250)) late.add(run.pack + " " + run.agent.alias() + " begins at " + run.first);
            if (!run.build.built()) run.build.pause();
            tasks.cancel(run.agent, SiteStage.player(server, run.agent));
            for (var drop : server.overworld().getEntitiesOfClass(ItemEntity.class, new AABB(run.origin).inflate(24))) drop.discard();
        }
        LOG.info("LAB_RESULT round case={} copy={} longest={} blocks={}", runs.getFirst().pack, round % COPIES + 1,
                runs.stream().map(r -> r.longest).sorted().toList(), runs.stream().mapToInt(r -> r.build.verified()).sum());
        runs.clear();
        if (++round < COPIES * CASES.split(",").length) return false;
        SiteStage.check(late.isEmpty(), "Stayed down in the gully or began too late: " + late);
        return true;
    }

    private void advance(MinecraftServer server, ServerLevel level, Run run) {
        var p = SiteStage.player(server, run.agent);
        SiteStage.check(p != null && p.isAlive(), "Lost " + run.agent.alias());
        if (age == -79) SiteStage.put(p, run.origin.offset(0, 0, -7));
        if (age == -40) {
            for (int z = 2; z <= 7; z++) for (int deep = 1; deep <= Math.min(5, 8 - z); deep++)
                level.setBlock(run.origin.offset(-4, -deep, z), Blocks.AIR.defaultBlockState(), 2);
            SiteStage.kit(p, run.pack.equals("boards") ? Map.of("oak_planks", 192) : Map.of());
            SiteStage.put(p, run.origin.offset(-4, -5, 2));
        }
        if (age < 0) return;
        p.getFoodData().setFoodLevel(20);
        if (age == 0) {
            run.build = new SchematicBuild(plan, run.origin, List.of(run.agent), tasks, archive, recipes, null);
            tasks.claims().reserveYard(run.build, run.build.area());
            start(server, run);
            return;
        }
        if (run.again == age) {
            run.build.transfer(run.agent, run.agent);
            start(server, run);
        }
        if (run.first < 0 && run.build.stats().paid() > 0) run.first = age;
        if (p.getBlockY() < run.origin.getY() - 2) {
            run.down++;
            run.longest = Math.max(run.longest, age - Math.max(0, run.out));
        } else run.out = age;
        if (age % 200 == 0) LOG.info("LAB_PACE case={} who={} age={} at={} done={} doing={}", run.pack, run.agent.alias(), age,
                p.blockPosition().subtract(run.origin).toShortString(), run.build.verified(), run.build.actions());
    }

    private void start(MinecraftServer server, Run run) {
        tasks.start(run.agent, SiteStage.player(server, run.agent), UUID.randomUUID(), run.build.member(run.agent), result -> {
            run.build.finished(result);
            if (!result.status().equals("succeeded") && !run.build.built() && run.build.active()) run.again = age + 60;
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
