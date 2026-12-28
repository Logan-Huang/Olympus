package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/** One case of {@link CrewStockProbe} on ground of its own. */
final class CrewStockScene {
    private static final List<String> CREW = List.of("Atlas", "Hermes", "Athena", "Ares");
    // Layers from the ground up. X runs to the right, Z down the page.
    private static final String[][] COTTAGE = {
            {"LSSSSSL", ".SSSSS.", ".SPPPS.", ".SPPPS.", ".SPPPS.", ".SSSSS.", "......."},
            {"L.....L", ".LS.SL.", ".SP..S.", ".S..PS.", ".SC.PS.", ".LSSSL.", "......."},
            {"L.....L", ".LS.SL.", ".S...S.", ".......", ".S...S.", ".LS.SL.", "......."},
            {"PPPPPPP", "PLSPSLP", "PS...SP", "PS...SP", "PS...SP", "PLSSSLP", "P.....P"},
            {".S...S.", ".SS.SS.", ".S...S.", ".S...S.", ".S...S.", ".SSSSS.", ".S...S."},
            {"..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS..", "..SSS.."}};

    private final BlockPos CORNER;
    private final int BUDGET;
    private final String scene;
    private final boolean death, bricks, chests;
    /** Open blocks at the start. */
    private final int due;
    private final List<Agent> crew;
    private final Map<Agent, Integer> again = new HashMap<>();
    private final Set<Agent> gone = new HashSet<>();
    private final Map<String, Integer> start = new TreeMap<>();
    private SchematicBuild build;
    private Tasks tasks;
    private int age = -100, failures, builtAt = -1, farthest;

    CrewStockScene(String name, BlockPos corner, int budget) {
        CORNER = corner;
        BUDGET = budget;
        death = name.equals("death");
        scene = death ? "courier" : name;
        bricks = scene.equals("rock") || scene.equals("ledge") || scene.equals("flat");
        chests = scene.equals("spare") || scene.equals("yard");
        due = chests ? 2 : scene.equals("roof") || scene.equals("perch") || scene.equals("huddle") ? 1 : 12;
        crew = CREW.stream().limit(scene.equals("roof") ? 3 : 4).map(who -> new Agent(who, who)).toList();
    }

    /** Everybody stops, and the yard is free again. */
    void close(MinecraftServer server) {
        for (var agent : crew) if (server.getPlayerList().getPlayer(agent.id()) instanceof EntityPlayerMPFake p) tasks.cancel(agent, p);
        tasks.claims().releaseYard(build);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        age++;
        if (age == -99) for (var agent : crew) if (server.getPlayerList().getPlayer(agent.id()) == null) command.accept("spawn " + agent.alias());
        // A login can take its time on a busy machine.
        if (age == -51 && crew.stream().anyMatch(agent -> server.getPlayerList().getPlayer(agent.id()) == null)) age--;
        if (age == -50) for (var name : CREW) {
            command.accept("mode " + name + " manual");
            command.accept("combat " + name + " false");
        }
        if (age == -30) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 250));
            tasks = StockProbe.tasks();
            var recipes = SchematicRecipes.capture(server);
            var plan = plan(recipes, chests ? "sandstone" : ridge(), chests);
            // As after a restart: the crew's own receipts say what stands. Both ends of the roof ridge are missing.
            var laid = new BitSet();
            for (int t = 0; t < plan.targets.size(); t++) {
                var target = plan.targets.get(t);
                if (scene.equals("perch") ? target.y() != 2 || target.x() != 1 || target.z() != 2 : scene.equals("roof") || scene.equals("huddle") ? target.y() != 5 || target.x() != 4 || target.z() != 5 : chests ? !target.item().equals("chest") : target.y() != 5 || target.z() >= 2 && target.z() <= 4) laid.set(t);
            }
            var receipt = new SchematicArchive.Site(plan.fingerprint, plan.name, CORNER.getX(), CORNER.getY(), CORNER.getZ(),
                    plan.width(), plan.height(), plan.length(), plan.targets.size(), SchematicArchive.encode(laid), List.of(), false, true);
            build = new SchematicBuild(plan, CORNER, crew, tasks, new SchematicArchive(Path.of("crew-stock-" + CORNER.getX() + ".json")), recipes, receipt);
            for (int x = -24; x <= 30; x += 8) for (int z = -24; z <= 30; z += 8) level.getChunkAt(CORNER.offset(x, 0, z));
            for (int t = laid.nextSetBit(0); t >= 0; t = laid.nextSetBit(t + 1))
                level.setBlock(build.at(plan.targets.get(t)), plan.state(plan.targets.get(t)), 2);
            if (scene.equals("rock")) for (var at : BlockPos.betweenClosed(CORNER.offset(34, 0, -5), CORNER.offset(42, 2, 5)))
                level.setBlock(at.immutable(), Blocks.STONE.defaultBlockState(), 2);
            else if (scene.equals("grove")) {
                for (int i = 0; i < 20; i++) tree(level, CORNER.offset(-150 - i / 5 * 6, 0, -12 + i % 5 * 6));
            } else if (scene.equals("yard")) {
                for (int i = 0; i < 10; i++) tree(level, CORNER.offset(-28 - i / 5 * 5, 0, -8 + i % 5 * 5));
            } else if (scene.equals("ledge")) {
                for (var at : BlockPos.betweenClosed(CORNER.offset(-7, -1, -18), CORNER.offset(13, 0, -10)))
                    level.setBlock(at.immutable(), Blocks.STONE.defaultBlockState(), 2);
                var random = new java.util.Random(20);
                for (int x = -14; x <= 20; x++) for (int z = -20; z <= 20; z++) {
                    if (random.nextDouble() > 0.6 || x >= 0 && x < 7 && z >= 0 && z < 7) continue;
                    var at = CORNER.offset(x, 0, z);
                    while (!level.getBlockState(at).isAir()) at = at.above();
                    if (Blocks.SNOW.defaultBlockState().canSurvive(level, at)) level.setBlock(at, Blocks.SNOW.defaultBlockState(), 2);
                }
            } else if (scene.equals("flat")) {
                for (var at : BlockPos.betweenClosed(CORNER.offset(-24, -3, -24), CORNER.offset(30, -1, 30)))
                    level.setBlock(at.immutable(), Blocks.STONE.defaultBlockState(), 2);
                for (var at : BlockPos.betweenClosed(CORNER.offset(-24, 0, -24), CORNER.offset(30, 0, 30)))
                    if (level.getBlockState(at).isAir()) level.setBlock(at.immutable(), Blocks.SNOW.defaultBlockState(), 2);
            } else if (!scene.equals("scout")) for (var at : BlockPos.betweenClosed(CORNER.offset(-24, -1, -24), CORNER.offset(30, -1, 30)))
                if (level.getBlockState(at).is(Blocks.GRASS_BLOCK)) level.setBlock(at.immutable(), Blocks.STONE.defaultBlockState(), 2);
            if (scene.equals("roof")) for (var side : net.minecraft.core.Direction.Plane.HORIZONTAL) {
                var beach = CORNER.offset(3, -1, 3).relative(side, 42);
                for (var at : BlockPos.betweenClosed(beach.offset(-4, 0, -4), beach.offset(4, 0, 4))) level.setBlock(at.immutable(), Blocks.SAND.defaultBlockState(), 2);
            }
            for (int i = 0; i < crew.size(); i++) {
                var p = player(server, i);
                p.getInventory().clearContent();
                // Two on each side, as a crew stands that has just laid the other 130: both sides of the yard are seen.
                p.snapTo(Vec3.atBottomCenterOf(CORNER.offset(2 * i, 0, i % 2 == 0 ? -5 : 11)));
                if ((scene.equals("roof") || scene.equals("perch")) && i == 0) p.snapTo(Vec3.atBottomCenterOf(CORNER.offset(3, 6, 3)));
                // The first a little off the middle of its cell, and two diagonally beside it. That close they would pick up what is thrown to it.
                if (scene.equals("huddle")) p.snapTo(Vec3.atBottomCenterOf(CORNER.offset(new int[]{4, 4, 6, 2}[i], 0, new int[]{10, 15, 12, 12}[i])).add(0, 0, i == 0 ? 0.3 : 0));
                p.connection.resetPosition();
                p.getFoodData().setFoodLevel(20);
                p.setHealth(p.getMaxHealth());
            }
            kits(server);
            for (var agent : crew) SchematicSupply.held(player(server, crew.indexOf(agent))).forEach((id, n) -> start.merge(id, n, Integer::sum));
        }
        if (age < 0) return false;
        if (age == 0) {
            tasks.claims().reserveYard(build, build.area());
            for (var agent : crew) begin(server, agent);
        }
        if (scene.equals("courier") && age == 60) {
            var holder = crew.getFirst();
            gone.add(holder);
            if (death) {
                build.teammateLost(holder);
                player(server, 0).kill(level);
            } else tasks.start(holder, player(server, 0), UUID.randomUUID(), new Walk(CORNER.offset(90, 0, -40), 2), result -> {});
        }
        for (var agent : crew) if (again.getOrDefault(agent, -1) == age && !gone.contains(agent)) {
            build.transfer(agent, agent);
            begin(server, agent);
        }
        if (bricks && age % 1000 == 100) for (int i = 0; i < crew.size(); i++)
            Olympus.LOG.info("LAB_ROCK case={} age={} agent={} {}", scene, age, CREW.get(i), RockCensus.line(player(server, i), tasks.claims()));
        // One who died is not on the server any more.
        for (int i = 0; i < crew.size() && age % 20 == 0; i++) if (player(server, i) != null)
            farthest = Math.max(farthest, (int) Math.sqrt(player(server, i).blockPosition().distSqr(CORNER)));
        if (age % 200 == 0) Olympus.LOG.info("LAB_STOCK case={} age={} built={}/{} packs={} doing={}", scene, age, build.verified(),
                build.total(), packs(server), build.actions());
        if (build.verified() == build.total() && builtAt < 0) builtAt = age;
        // Nobody here fills the place of the lost courier, as the manager does. For that case the last block is the end.
        boolean done = build.built() || scene.equals("courier") && builtAt >= 0;
        if (!done && age < BUDGET) return false;
        var open = build.open(12);
        Olympus.LOG.info("LAB_RESULT case={} at={} placed={}/{} laidAt={} finished={} age={} longestGap={} farthest={} deferrals={} failures={} time=\"{}\" packs={} open={}",
                death ? "death" : scene, CORNER.getX(), build.verified() - build.total() + due, due, builtAt, build.built(), age, build.stats().longestGap(), farthest, build.stats().deferrals(),
                failures, build.stats().line(CORNER), packs(server), open);
        account(server);
        if (!done) throw new AssertionError("Open after " + age + " ticks: " + open);
        return true;
    }

    /** Nothing appears and nothing is lost: what is gone from the packs stands in the roof. */
    private void account(MinecraftServer server) {
        if (scene.equals("courier") || bricks || scene.equals("grove") || chests || scene.equals("roof") || scene.equals("perch") || scene.equals("huddle")) return;
        int stone = 0, sand = 0;
        for (int i = 0; i < crew.size(); i++) {
            var held = SchematicSupply.held(player(server, i));
            stone += held.getOrDefault("sandstone", 0);
            sand += held.getOrDefault("sand", 0);
        }
        int before = start.getOrDefault("sandstone", 0) * 4 + start.getOrDefault("sand", 0);
        int after = 4 * (stone + build.verified() - build.total() + 12) + sand;
        if (before != after) throw new AssertionError("Sandstone does not add up: " + before + " sand before, " + after + " after");
    }

    private void kits(MinecraftServer server) {
        switch (scene) {
            case "scout" -> {
                give(server, 1, "sand", 64);
                for (int i = 0; i < 4; i++) { give(server, i, "dirt", 16); give(server, i, "stone_pickaxe", 1); }
            }
            case "holder", "courier" -> {
                give(server, 0, "sandstone", 12);
                for (int i = 1; i < 4; i++) give(server, i, "dirt", 32);
                if (scene.equals("courier")) give(server, 1, "sand", 64);
            }
            case "split" -> {
                give(server, 0, "sandstone", 7);
                for (int i = 1; i < 4; i++) { give(server, i, "dirt", 32); give(server, i, "sand", 12); }
            }
            case "grove", "yard" -> {
                for (int i = 0; i < 4; i++) {
                    give(server, i, "dirt", 32);
                    give(server, i, "iron_axe", 1);
                }
            }
            case "roof" -> {
                for (int i = 1; i < 3; i++) give(server, i, "dirt", 32);
            }
            case "huddle" -> {
                give(server, 0, "sandstone", 1);
                give(server, 1, "dirt", 32);
            }
            case "perch" -> {
                give(server, 0, "sandstone", 1);
                for (int i = 1; i < 4; i++) { give(server, i, "dirt", 32); give(server, i, "sand", 8); }
            }
            case "spare" -> {
                for (int i = 0; i < 4; i++) {
                    give(server, i, "dirt", 32);
                    give(server, i, "spruce_planks", 64);
                }
            }
            case "rock", "ledge", "flat" -> {
                for (int i = 0; i < 4; i++) {
                    give(server, i, "dirt", 32);
                    give(server, i, "iron_pickaxe", 1);
                    give(server, i, "coal", 8);
                    give(server, i, "crafting_table", 1);
                }
            }
            default -> throw new IllegalArgumentException("No such case: " + scene);
        }
        for (int i = 0; i < crew.size(); i++) give(server, i, "bread", 8);
    }

    private void begin(MinecraftServer server, Agent agent) {
        tasks.start(agent, player(server, crew.indexOf(agent)), UUID.randomUUID(), build.member(agent), result -> {
            build.finished(result);
            if (result.status().equals("succeeded") || !build.active()) return;
            // The manager sends a builder again after a failed shift.
            failures++;
            again.put(agent, age + 60);
        });
    }

    /** What the twelve open blocks are made of. */
    private String ridge() { return bricks ? "stone_bricks" : scene.equals("grove") ? "spruce_log" : chests ? "chest" : "sandstone"; }

    private static void tree(net.minecraft.server.level.ServerLevel level, BlockPos foot) {
        for (int y = 0; y < 6; y++) level.setBlock(foot.above(y), Blocks.SPRUCE_LOG.defaultBlockState(), 2);
        for (var at : BlockPos.betweenClosed(foot.offset(-1, 4, -1), foot.offset(1, 6, 1))) if (level.getBlockState(at).isAir())
            level.setBlock(at.immutable(), Blocks.SPRUCE_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.DISTANCE, 1), 2);
    }

    private String packs(MinecraftServer server) {
        var line = new ArrayList<String>();
        for (int i = 0; i < crew.size(); i++) {
            if (player(server, i) == null) continue;
            var held = SchematicSupply.held(player(server, i));
            line.add(CREW.get(i) + ":" + held.getOrDefault(ridge(), 0) + "/" + held.getOrDefault(bricks ? "cobblestone" : scene.equals("grove") ? "stick" : "sand", 0) + "/" + held.getOrDefault("dirt", 0));
        }
        return String.join(",", line);
    }

    private static SchematicPlan plan(List<SchematicMaterials.Recipe> recipes, String ridge, boolean chests) {
        int w = 7, h = COTTAGE.length, l = 7;
        var palette = List.of("minecraft:air", "minecraft:spruce_log[axis=y]", "minecraft:sandstone", "minecraft:spruce_planks", "minecraft:crafting_table",
                "minecraft:" + ridge, "minecraft:chest[facing=north,type=left,waterlogged=false]",
                "minecraft:chest[facing=north,type=right,waterlogged=false]");
        var cells = new short[w * h * l];
        int blocks = 0;
        for (int y = 0; y < h; y++) for (int z = 0; z < l; z++) for (int x = 0; x < w; x++) {
            char c = COTTAGE[y][z].charAt(x);
            if (chests && y == 1 && z == 3 && (x == 2 || x == 3)) {
                cells[(y * l + z) * w + x] = (short) (4 + x);
                blocks++;
                continue;
            }
            if (c == '.') continue;
            cells[(y * l + z) * w + x] = (short) (y == 5 && (z < 2 || z > 4) && !ridge.equals("sandstone") ? 5 : 1 + "LSPC".indexOf(c));
            blocks++;
        }
        if (blocks != (chests ? 144 : 142)) throw new AssertionError("Cottage has " + blocks + " blocks");
        var model = new SchematicFile.Model("schem", w, h, l, palette, cells, blocks, 0, 0,
                SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("lab-cottage", model, recipes, Map.of());
    }

    private EntityPlayerMPFake player(MinecraftServer server, int i) {
        return (EntityPlayerMPFake) server.getPlayerList().getPlayer(crew.get(i).id());
    }

    private void give(MinecraftServer server, int i, String id, int count) {
        var item = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id));
        if (!player(server, i).getInventory().add(new ItemStack(item, count))) throw new AssertionError("Cannot carry " + id);
    }
}
