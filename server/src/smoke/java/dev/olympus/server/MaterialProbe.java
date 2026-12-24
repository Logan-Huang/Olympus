package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * One resident per bench, each on ground of its own, asks the shipped supply for one building material after another until
 * the pack holds it. {@code -PlabCase} picks benches by the beginning of their names, separated by dots, and without it all of them run side by side.
 * A line for each material tells the count, the ticks and the steps. Everything staged stands before play begins.
 */
public final class MaterialProbe implements SiteLab {
    private static final int BUDGET = Integer.getInteger("olympus.test.labTicks", 9000);
    private static final List<String> NAMES = Roster.SLOTS;

    /** Benches that only wait for hours once the work is done. A shorter run proves the laying out alone. */
    private static final Map<String, String> SLOW = Map.of("field", CrewFields.WHEAT, "patina", "copper_block");

    /** {@code asks} are "item count" pairs in order. {@code spends} is what the pack may have less of afterwards, to prove a saving. */
    private record Bench(String name, Map<String, Integer> kit, List<String> asks, BiConsumer<ServerLevel, BlockPos> stage) {}

    private static final List<Bench> BENCHES = List.of(
            new Bench("cutter", Map.of("stone_bricks", 64, "stone", 3, "iron_ingot", 1, "oak_planks", 8),
                    List.of("stone_brick_stairs 48", "stone_brick_wall 16"), (level, at) -> {}),
            new Bench("copper", Map.of("copper_block", 16, "stone", 3, "iron_ingot", 1, "oak_planks", 8),
                    List.of("cut_copper 32", "cut_copper_stairs 32"), (level, at) -> {}),
            new Bench("bench", Map.of("stone_bricks", 12, "oak_planks", 8), List.of("stone_brick_stairs 8"), (level, at) -> {}),
            new Bench("powder", Map.of("oak_planks", 8, "wooden_shovel", 1), List.of("red_concrete_powder 16"), (level, at) -> {
                fill(level, at.offset(3, -1, -2), at.offset(6, -1, 2), "sand");
                fill(level, at.offset(-6, -1, -2), at.offset(-3, -1, 2), "gravel");
                for (int i = -2; i <= 2; i += 2) put(level, at.offset(i, 0, 4), "poppy");
            }),
            new Bench("snow", Map.of("oak_planks", 12, "stick", 4), List.of("snow_block 6"), (level, at) ->
                    fill(level, at.offset(2, 0, -4), at.offset(6, 0, 4), "snow")),
            new Bench("bamboo", Map.of("oak_planks", 4), List.of("bamboo_planks 12"), (level, at) -> {
                for (int x = 3; x <= 6; x++) for (int z = -3; z <= 3; z += 2) for (int y = 0; y < 9; y++)
                    put(level, at.offset(x, y, z), "bamboo[age=1,leaves=" + (y > 6 ? "large" : "none") + "]");
            }),
            new Bench("garden", Map.of("oak_planks", 4, "shears", 1),
                    List.of("magenta_dye 2", "pink_petals 4", "leaf_litter 3", "brown_mushroom 1", "vine 1", "oak_sapling 1"), (level, at) -> {
                put(level, at.offset(3, 0, 0), "lilac[half=lower]");
                put(level, at.offset(3, 1, 0), "lilac[half=upper]");
                put(level, at.offset(-3, 0, 0), "pink_petals[flower_amount=4]");
                put(level, at.offset(-3, 0, 2), "leaf_litter[segment_amount=3]");
                put(level, at.offset(0, 0, 4), "brown_mushroom");
                fill(level, at.offset(3, 0, 4), at.offset(3, 2, 4), "stone");
                put(level, at.offset(3, 1, 3), "vine[south=true]");
                fill(level, at.offset(-6, 0, -6), at.offset(-3, 3, -3), "oak_leaves[distance=1]");
                fill(level, at.offset(-5, 0, -5), at.offset(-5, 2, -5), "oak_log");
            }),
            new Bench("flock", Map.of("oak_planks", 8, "iron_ingot", 2, "stick", 4), List.of("brown_wool 1", "gray_carpet 3"), (level, at) -> {
                sheep(level, at.offset(4, 0, 0), DyeColor.BROWN);
                sheep(level, at.offset(-4, 0, 0), DyeColor.GRAY);
                sheep(level, at.offset(0, 0, 4), DyeColor.WHITE);
            }),
            new Bench("kiln", Map.of("cactus", 2, "stone", 8, "basalt", 4, "coal", 4, "furnace", 1, "oak_planks", 4),
                    List.of("green_dye 2", "smooth_stone 8", "smooth_basalt 4"), (level, at) -> {}),
            new Bench("desert", Map.of("coal", 4, "furnace", 1, "oak_planks", 8), List.of("green_dye 3", "melon 1", "pumpkin 1"), (level, at) -> {
                fill(level, at.offset(-6, -1, -6), at.offset(6, -1, 6), "sand");
                for (int y = 0; y < 3; y++) {
                    put(level, at.offset(4, y, 0), "cactus");
                    put(level, at.offset(-4, y, 1), "cactus");
                }
                for (int i = -3; i <= 3; i += 2) put(level, at.offset(i, 0, 5), "melon");
                put(level, at.offset(0, 0, -5), "pumpkin");
            }),
            new Bench("joiner", Map.of("oak_planks", 8, "stick", 2, "wooden_axe", 1, "oak_log", 8, "shears", 1, "pumpkin", 2),
                    List.of("oak_shelf 6", "carved_pumpkin 2"), (level, at) -> {}),
            new Bench("bath", Map.of("oak_planks", 8, "wooden_pickaxe", 1, "water_bucket", 1, "red_concrete_powder", 12),
                    List.of("red_concrete 12"), (level, at) -> {}),
            new Bench("honey", Map.of("oak_planks", 12, "stick", 8, "oak_log", 6, "coal", 2, "shears", 1, "string", 1, "copper_block", 2),
                    List.of("honeycomb 3", "candle 1", "waxed_copper_block 2"), (level, at) -> {
                for (int side = -1; side <= 1; side += 2) {
                    var trunk = at.offset(4 * side, 0, 3);
                    fill(level, trunk.offset(-2, 4, -2), trunk.offset(2, 5, 2), "oak_leaves[distance=1]");
                    fill(level, trunk, trunk.above(4), "oak_log");
                    put(level, trunk.offset(0, 3, -1), "bee_nest[facing=north,honey_level=5]");
                }
            }),
            new Bench("pond", Map.of("stone_axe", 1, "white_wool", 1), List.of("black_dye 2"), (level, at) -> {
                fill(level, at.offset(3, -4, -7), at.offset(14, -1, 7), "water");
                for (int i = -4; i <= 4; i += 4) {
                    var squid = EntityTypes.SQUID.create(level, EntitySpawnReason.EVENT);
                    squid.snapTo(at.getX() + 7.5, at.getY() - 2.5, at.getZ() + .5 + i, 0, 0);
                    SiteStage.check(level.addFreshEntity(squid), "No squid");
                }
            }),
            new Bench("swamp", Map.of("oak_planks", 12, "wheat", 8), List.of("mud_bricks 4", "mossy_cobblestone 2"), (level, at) -> {
                fill(level, at.offset(3, -1, -3), at.offset(6, -1, 3), "mud");
                fill(level, at.offset(-5, -1, -3), at.offset(-3, -1, 3), "moss_block");
                fill(level, at.offset(-1, 0, 5), at.offset(1, 1, 5), "stone");
            }),
            new Bench("field", Map.of("oak_planks", 8, "stone_hoe", 1, "water_bucket", 1, "mud", 16), List.of("packed_mud 16"), (level, at) -> {
                for (int x = -14; x <= 14; x++) for (int z = -14; z <= 14; z++)
                    if ((x * 7 + z * 3) % 2 == 0 && (x != 0 || z != 0)) put(level, at.offset(x, 0, z), "short_grass");
            }),
            new Bench("patina", Map.of("oak_planks", 8, "stone_pickaxe", 1, "wooden_axe", 1, "copper_block", 21),
                    List.of("exposed_copper 6", "exposed_cut_copper_stairs 4"), (level, at) -> {}),
            // The second visit without the hours in between: ground that a crew has worked before, grown and green already.
            new Bench("field-ripe", Map.of("oak_planks", 8, "mud", 16), List.of("packed_mud 16"), (level, at) -> {
                var water = at.offset(8, -1, 2);
                put(level, water, "water");
                for (var tile : WheatRows.TILES) {
                    put(level, water.offset(tile.x(), 0, tile.z()), "farmland[moisture=7]");
                    if (tile.sown()) put(level, water.offset(tile.x(), 1, tile.z()), "wheat[age=7]");
                }
                CrewFields.of(level.getServer()).set(water, CrewFields.WHEAT, 0);
            }),
            new Bench("field-green", Map.of("oak_planks", 8, "stone_pickaxe", 1, "wooden_axe", 1, "honeycomb", 2),
                    List.of("exposed_copper 8", "exposed_cut_copper_stairs 4", "waxed_exposed_copper 2"), (level, at) -> {
                var middle = at.offset(4, 0, 10);
                for (int i = 0; i < CopperGrid.CELLS.size(); i++) put(level, middle.offset(CopperGrid.CELLS.get(i).x(), 0, CopperGrid.CELLS.get(i).z()),
                        i % 3 == 0 ? "copper_block" : i % 3 == 1 ? "exposed_copper" : "weathered_copper");
                CrewFields.of(level.getServer()).set(middle, "copper_block", 0);
            }));

    private final class Run {
        final Bench bench;
        final Agent agent;
        final BlockPos home;
        int ask, steps, since, rest;
        boolean over;
        Skill skill;
        Tasks.Completion end;
        String last = "";

        Run(Bench bench, int index) {
            this.bench = bench;
            agent = new Agent(NAMES.get(index), NAMES.get(index));
            home = new BlockPos(600 + index % 4 * 160, SiteStage.FLOOR, index / 4 * 160);
        }
    }

    private final String picked = System.getProperty("olympus.test.labCase", "");
    private final List<Run> runs = new ArrayList<>();
    /** The whole builder with three hands, next to the benches or alone as case {@code site}. */
    private MaterialSite site;
    private List<SchematicMaterials.Recipe> recipes;
    private int age = -200, missing;

    public MaterialProbe() {
        for (var bench : BENCHES) if (Arrays.stream(picked.split("\\.")).anyMatch(bench.name()::startsWith)) runs.add(new Run(bench, runs.size()));
        if (picked.isEmpty() || Arrays.asList(picked.split("\\.")).contains("site")) site = new MaterialSite(new BlockPos(600, SiteStage.FLOOR, -400),
                List.of("bot20", "bot21", "bot22").stream().map(name -> new Agent(name, name)).toList());
    }

    private static void put(ServerLevel level, BlockPos at, String state) {
        level.setBlock(at, SiteStage.state(state), 2 | 16);
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, String state) {
        for (var at : BlockPos.betweenClosed(from, to)) put(level, at.immutable(), state);
    }

    private static void sheep(ServerLevel level, BlockPos at, DyeColor color) {
        var sheep = EntityTypes.SHEEP.create(level, EntitySpawnReason.EVENT);
        sheep.setNoAi(true);
        sheep.setColor(color);
        sheep.snapTo(at.getX() + .5, at.getY(), at.getZ() + .5, 0, 0);
        SiteStage.check(level.addFreshEntity(sheep), "No sheep");
    }

    @Override public int limit() { return BUDGET + 800; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        age++;
        var everybody = new ArrayList<Agent>(runs.stream().map(r -> r.agent).toList());
        if (site != null) everybody.addAll(site.crew());
        if (age == -199) for (var agent : everybody) command.accept("spawn " + agent.alias());
        if (age == -100 && everybody.stream().anyMatch(agent -> SiteStage.player(server, agent) == null)) age--;
        if (age == -99) for (var agent : everybody) {
            command.accept("mode " + agent.alias() + " manual");
            command.accept("combat " + agent.alias() + " false");
        }
        if (age == -60) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            recipes = SchematicPlan.executable(SchematicRecipes.capture(server));
            for (var run : runs) {
                for (int x = -32; x <= 32; x += 16) for (int z = -32; z <= 32; z += 16) level.getChunkAt(run.home.offset(x, 0, z));
                run.bench.stage().accept(level, run.home);
                var p = SiteStage.player(server, run.agent);
                SiteStage.put(p, run.home);
                SiteStage.kit(p, run.bench.kit());
            }
            classify();
            if (site != null) site.stage(server);
        }
        if (age < 0 || age == 0 && !SiteStage.here(server, everybody) && age-- == 0) return false;
        if (site != null && age == 0) site.start(server);
        boolean building = site != null && !site.built() && !site.tick(server, age);
        for (var run : runs) if (!run.over) step(server, run);
        if (age % 200 == 0) for (var run : runs) if (!run.over) Olympus.LOG.info("LAB_STEP age={} bench={} ask={} at={} doing={}", age, run.bench.name(),
                run.bench.asks().get(run.ask), SiteStage.player(server, run.agent).blockPosition().subtract(run.home).toShortString(),
                run.skill == null ? "nothing" : run.skill.detail());
        boolean busy = building || runs.stream().anyMatch(r -> !r.over && (BUDGET >= WheatRows.GROWTH || !waits(server, r)));
        if (age < BUDGET && busy) return false;
        for (var run : runs) if (!run.over) {
            boolean waits = BUDGET < WheatRows.GROWTH && waits(server, run);
            result(server, run, waits ? "laid out, and this run is too short for the rest" : "timeout");
            if (waits) missing--;
        }
        if (site != null) site.result(server, age);
        if (building) missing++;
        Olympus.LOG.info("LAB_RESULT benches={} missing={} age={}", runs.size(), missing, age);
        if (missing > 0) throw new AssertionError(missing + " materials missing");
        return true;
    }

    private static boolean waits(MinecraftServer server, Run run) {
        return SLOW.containsKey(run.bench.name()) && (run.skill == null || run.end != null)
                && !CrewFields.of(server).near(run.home, SLOW.get(run.bench.name())).isEmpty();
    }

    private void step(MinecraftServer server, Run run) {
        var p = SiteStage.player(server, run.agent);
        var ask = run.bench.asks().get(run.ask).split(" ");
        int wanted = Integer.parseInt(ask[1]);
        if (run.skill != null && run.end == null) return;
        if (run.end != null) run.last = run.end.status() + " " + run.skill.detail();
        run.end = null;
        run.skill = null;
        int have = SchematicSupply.held(p).getOrDefault(ask[0], 0);
        if (have >= wanted || run.steps > 40) {
            result(server, run, have >= wanted ? "obtained" : "gave up after " + run.last);
            return;
        }
        if (!p.onGround() || age < run.rest) return;
        // In play the relief scout looks out for animals. Here nobody else does.
        HerdSight.observe(p, StockProbe.tasks().claims(), StockProbe.tasks().settlement);
        run.skill = SchematicSupply.next(StockProbe.tasks(), run.agent, p, ask[0], wanted - have, Math.min(3, run.steps), recipes, null, null);
        if (run.skill == null && SLOW.containsKey(run.bench.name())) {
            run.rest = age + 200;
            return;
        }
        run.steps++;
        if (run.skill == null) {
            result(server, run, "no way after " + run.last);
            return;
        }
        Olympus.LOG.info("LAB_TRY bench={} item={} by={} {}", run.bench.name(), ask[0], run.skill.getClass().getSimpleName(), run.skill.detail());
        StockProbe.tasks().start(run.agent, p, UUID.randomUUID(), run.skill, done -> run.end = done);
    }

    private void result(MinecraftServer server, Run run, String how) {
        var ask = run.bench.asks().get(run.ask).split(" ");
        var held = SchematicSupply.held(SiteStage.player(server, run.agent));
        int have = held.getOrDefault(ask[0], 0);
        if (have < Integer.parseInt(ask[1])) missing++;
        Olympus.LOG.info("LAB_RESULT bench={} item={} wanted={} got={} ticks={} steps={} how=\"{}\" pack={}", run.bench.name(), ask[0], ask[1], have,
                age - run.since, run.steps, how, held);
        run.since = age;
        run.steps = 0;
        run.over = ++run.ask >= run.bench.asks().size();
    }

    /** How much of the shared block table the crews can get by themselves, from the server's own recipes. */
    private void classify() {
        var own = SchematicMaterials.sourcing(recipes, SchematicPlan.SOURCES, SchematicPlan.SKILLS);
        int items = 0, had = 0;
        for (var family : BlockFamilies.all()) {
            var wanted = new java.util.TreeSet<String>();
            for (var block : BlockFamilies.blocks(family.id())) wanted.add(BlockFamilies.row(block).item());
            var lacking = wanted.stream().filter(item -> !own.test(item)).toList();
            items += wanted.size();
            had += wanted.size() - lacking.size();
            Olympus.LOG.info("LAB_FAMILY {} {}/{} lacking={}", family.id(), wanted.size() - lacking.size(), wanted.size(), lacking);
        }
        Olympus.LOG.info("LAB_RESULT table items={} obtainable={}", items, had);
    }
}
