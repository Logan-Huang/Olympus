package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Three residents build one pavilion out of nine kinds of material that the crews could not make before, with the shipped
 * builder. They carry raw material or find it beside the site. {@link MaterialProbe} runs it beside its benches.
 */
final class MaterialSite {
    private static final int SIDE = 7;
    private final BlockPos origin;
    private final List<Agent> crew;
    private final Tasks tasks = StockProbe.tasks();
    private final Map<Agent, Integer> again = new HashMap<>();
    private SchematicBuild build;
    private int failures, now;

    MaterialSite(BlockPos origin, List<Agent> crew) {
        this.origin = origin;
        this.crew = crew;
    }

    List<Agent> crew() { return crew; }

    private static SchematicProbe.Spec pavilion() {
        var blocks = new HashMap<BlockPos, String>();
        for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean corner = (x == 0 || x == 6) && (z == 0 || z == 6), edge = x == 0 || x == 6 || z == 0 || z == 6;
            blocks.put(new BlockPos(x, 0, z), edge ? "minecraft:stone_bricks" : (x + z) % 2 == 0 ? "minecraft:red_concrete" : "minecraft:smooth_stone");
            for (int y = 1; y < 4 && corner; y++) blocks.put(new BlockPos(x, y, z), "minecraft:stripped_oak_log[axis=y]");
            if (edge && !corner && x != 3) blocks.put(new BlockPos(x, 1, z), "minecraft:stone_brick_wall");
            if (edge) blocks.put(new BlockPos(x, 4, z), corner ? "minecraft:snow_block"
                    : "minecraft:cut_copper_stairs[facing=" + (z == 0 ? "south" : z == 6 ? "north" : x == 0 ? "east" : "west") + "]");
        }
        blocks.put(new BlockPos(2, 1, 2), "minecraft:brown_wool");
        blocks.put(new BlockPos(4, 1, 4), "minecraft:carved_pumpkin[facing=north]");
        blocks.put(new BlockPos(2, 1, 4), "minecraft:mossy_cobblestone");
        blocks.put(new BlockPos(4, 1, 2), "minecraft:red_stained_glass");
        return new SchematicProbe.Spec("many-materials", SIDE, 5, SIDE, blocks);
    }

    void stage(MinecraftServer server) {
        var level = server.overworld();
        // Nobody digs or picks within twelve blocks of a yard, so everything lies well outside.
        for (int x = -48; x <= 48; x += 16) for (int z = -48; z <= 48; z += 16) level.getChunkAt(origin.offset(x, 0, z));
        for (var at : BlockPos.betweenClosed(origin.offset(-40, 0, 22), origin.offset(-32, 0, 30)))
            level.setBlock(at.immutable(), SiteStage.state("snow"), 2 | 16);
        for (int i = 0; i < 5; i++) level.setBlock(origin.offset(-8 + 3 * i, 0, 34), SiteStage.state(i == 4 ? "pumpkin" : "poppy"), 2 | 16);
        for (var at : BlockPos.betweenClosed(origin.offset(32, -1, 12), origin.offset(36, -1, 16)))
            level.setBlock(at.immutable(), SiteStage.state("moss_block"), 2 | 16);
        // A rock face, because every load of bricks may begin with one.
        for (var at : BlockPos.betweenClosed(origin.offset(30, 0, -30), origin.offset(37, 1, -26)))
            level.setBlock(at.immutable(), SiteStage.state("stone"), 2 | 16);
        var plan = SiteStage.plan(server, pavilion());
        var recipes = SchematicRecipes.capture(server);
        Olympus.LOG.info("LAB_SITE bill={} report={}", new TreeMap<>(plan.bill), plan.report);
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("material-site.json")), recipes, null);
        var kits = List.of(Map.of("stone", 64, "iron_ingot", 6, "oak_planks", 32, "dirt", 32, "iron_pickaxe", 1, "coal", 16, "bread", 8, "sand", 16),
                Map.of("oak_log", 32, "iron_axe", 1, "dirt", 32, "shears", 1, "bread", 8, "cobblestone", 32, "stone_pickaxe", 1, "wooden_shovel", 1),
                Map.of("copper_block", 12, "dirt", 32, "bucket", 1, "red_concrete_powder", 16, "stone_pickaxe", 1, "bread", 8, "brown_wool", 1, "water_bucket", 1));
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.put(p, origin.offset(2 * i, 0, -5));
            SiteStage.kit(p, kits.get(i));
        }
    }

    void start(MinecraftServer server) {
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) begin(server, agent);
    }

    /** True once the last block stands and is checked. */
    boolean tick(MinecraftServer server, int age) {
        now = age;
        for (var agent : crew) if (again.getOrDefault(agent, -1) == age) {
            build.transfer(agent, agent);
            begin(server, agent);
        }
        if (age % 200 == 0) Olympus.LOG.info("LAB_SITE age={} built={}/{} failures={} doing={}", age, build.verified(), build.total(), failures, build.actions());
        return build.built();
    }

    void result(MinecraftServer server, int age) {
        var packs = new TreeMap<String, Integer>();
        for (var agent : crew) SchematicSupply.held(SiteStage.player(server, agent)).forEach((id, n) -> packs.merge(id, n, Integer::sum));
        Olympus.LOG.info("LAB_RESULT site built={}/{} finished={} age={} failures={} open={} packs={}", build.verified(), build.total(), build.built(), age, failures,
                build.open(16), packs);
    }

    boolean built() { return build != null && build.built(); }

    private void begin(MinecraftServer server, Agent agent) {
        tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), result -> {
            build.finished(result);
            if (result.status().equals("succeeded") || !build.active()) return;
            failures++;
            Olympus.LOG.info("LAB_SITE agent={} stopped: {}", agent.alias(), result);
            again.put(agent, now + 60);
        });
    }
}
