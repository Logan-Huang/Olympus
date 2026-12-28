package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Eight build a hut with 44 panes and two doors and have everything but the sand. At a lodge on the default seed nobody found a grain in 15,000
 * ticks: nine trips for sand ended within 51 to 330 blocks, most of them on the same four lines, and the house stood open with its doors
 * missing and no word to the player about it.
 * {@code none}: flat ground without any sand. Everything but the panes and the last way in has to stand, and the status has to name the sand.
 * {@code down}: a valley runs down to a pond with a beach 150 blocks to the northwest, and all the rest is flat and dry.
 * {@code dusk}: the same pond for an order at sundown. Nobody may leave it until the morning before anybody looks for sand.
 * {@code poor}: the crew knows eight places on flat ground. The four near ones have three grains each, and the four behind them a load each. At an order on the second
 * seed nine of thirteen trips came home with six grains or fewer, and the last forty panes took 5,000 ticks with fifteen people standing by.
 * {@code wild}: the ground of that lodge, for {@code :server:smokeOrdinaryStudio}. The log says where the nearest shores are, the crew does not know.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class SandSearchProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "none;down").split(";"));
    private static final int SIDE = 9, HEIGHT = 6, PANES = 44, DOORS = 2;
    /** Blocks to the pond along the valley, its depth, half the width of the valley and of the beach. */
    private static final int POND = 150, DEPTH = 8, HALF = 14, BEACH = 16;
    /** Blocks to the near places and to those behind them, and grains in each row of a place. */
    private static final int CLOSE = 45, BEYOND = 80, ROW = 3, SQUARE = 4;
    private static final int QUIET = 4_000, SOON = 3_600, BUDGET = 6_000, WILD = 16_600;

    private final List<Agent> crew = java.util.stream.Stream.of("Atlas", "Hermes", "Ares", "Apollo", "Iris", "Hades", "Demeter", "Orion").map(name -> new Agent(name, name)).toList();
    private final List<String> late = new ArrayList<>();
    private final int[] again = new int[8];
    /** The farthest anybody has been on each of eight sides, in blocks. */
    private final Map<String, Integer> looked = new TreeMap<>();
    private SchematicBuild build;
    private Tasks tasks;
    private BlockPos origin;
    private int ticks, age, turn, settle, found, home, rest, out, most, deaths;
    private String told = "";

    @Override public int limit() { return CASES.stream().mapToInt(SandSearchProbe::budget).sum() + CASES.size() * 400 + 3000; }

    private static int budget(String scene) { return scene.equals("none") ? QUIET : pond(scene) || scene.equals("poor") ? BUDGET : WILD; }

    private static boolean pond(String scene) { return scene.equals("down") || scene.equals("dusk"); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            crew.forEach(agent -> command.accept("spawn " + agent.alias()));
        }
        if (build == null && crew.stream().anyMatch(agent -> player(server, agent) == null)) return false;
        if (++ticks == 1) server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 200));
        if (ticks == 40) crew.forEach(agent -> command.accept("mode " + agent.alias() + " manual"));
        if (ticks < 60) return false;
        String scene = CASES.get(turn);
        if (build == null) {
            if (settle++ == 0) stage(server, scene);
            if (settle < 40) return false;
            var recipes = SchematicRecipes.capture(server);
            build = new SchematicBuild(hut(recipes), origin, crew, tasks, new SchematicArchive(Path.of("sand-search-" + turn + ".json")), recipes, null);
            // Somebody waits for the house, as for every ordered one.
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            age = found = home = rest = out = most = deaths = 0;
            told = "";
            looked.clear();
            java.util.Arrays.fill(again, 0);
            for (int i = 0; i < crew.size(); i++) start(server, i);
            return false;
        }
        age++;
        int away = 0, sand = 0, near = 0;
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            if (p == null || !p.isAlive()) {
                deaths++;
                continue;
            }
            if (!scene.equals("wild")) p.getFoodData().setFoodLevel(20);
            if (tasks.state(crew.get(i)).contains("sand")) away++;
            int has = p.getInventory().countItem(Items.SAND), glass = p.getInventory().countItem(Items.GLASS);
            sand += has;
            if (away(p) <= 24) near += has + glass;
            if (age % 20 == 0 && away(p) > 32) looked.merge(side(p), away(p), Math::max);
            if (again[i] == age) {
                build.transfer(crew.get(i), crew.get(i));
                start(server, i);
            }
        }
        out += away;
        most = Math.max(most, away);
        if (found == 0 && sand > 0) found = age;
        if (home == 0 && near > 0) home = age;
        int left = build.total() - build.verified();
        if (rest == 0 && left <= PANES + 1) rest = age;
        boolean over = build.built() || age >= budget(scene);
        if (age % 400 == 0 || over) LOG.info("LAB_PROGRESS case={} age={} done={}/{} sand={} out={} looked={} status=\"{}\" {}", scene, age, build.verified(), build.total(), sand, away, looked, build.status(),
                crew.stream().map(a -> a.alias() + ":" + tasks.state(a).replace("building hut · ", "")).toList());
        // Nobody can know at the first tick. By then two scouts have been out for two minutes.
        if (scene.equals("none") && age == QUIET) told = build.status();
        if (!over) return false;
        int doors = 0;
        for (int z : new int[] {0, SIDE - 1}) if (server.overworld().getBlockState(origin.offset(SIDE / 2, 1, z)).is(Blocks.OAK_DOOR)) doors++;
        LOG.info("LAB_RESULT sand-search case={} found={} home={} rest={} doors={} built={} age={} done={}/{} out={} most={} deaths={} looked={} status=\"{}\"", scene, found, home, rest, doors, build.built(), age,
                build.verified(), build.total(), out, most, deaths, looked, build.status());
        if (scene.equals("none") && rest == 0) late.add("none: only " + build.verified() + " of " + build.total() + " with " + PANES + " panes missing");
        if (scene.equals("none") && !told.contains("sand")) late.add("none: the status does not name the sand, " + told);
        if (pond(scene) && (found == 0 || found > SOON)) late.add(scene + ": first sand at " + found);
        if ((pond(scene) || scene.equals("poor")) && !build.built()) late.add(scene + ": not built, " + build.status());
        for (var agent : crew) if (player(server, agent) != null) tasks.cancel(agent, player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        settle = 0;
        if (++turn < CASES.size()) return false;
        if (!REPORT && !late.isEmpty()) throw new AssertionError("Sand search: " + late);
        return true;
    }

    private void start(MinecraftServer server, int i) {
        var agent = crew.get(i);
        var site = build;
        if (player(server, agent) == null) return;
        tasks.start(agent, player(server, agent), UUID.randomUUID(), site.member(agent), result -> {
            site.finished(result);
            if (site != build || site.built() || !site.active()) return;
            // The town asks whoever is free again after a while.
            again[i] = age + (result.status().equals("succeeded") ? 200 : 60);
        });
    }

    private int away(EntityPlayerMPFake p) {
        int x = p.getBlockX() - origin.getX(), z = p.getBlockZ() - origin.getZ();
        return Math.max(Math.max(-x, x - SIDE + 1), Math.max(-z, z - SIDE + 1));
    }

    private String side(EntityPlayerMPFake p) {
        double angle = Math.toDegrees(Math.atan2(p.getX() - origin.getX(), origin.getZ() - p.getZ()));
        return List.of("n", "ne", "e", "se", "s", "sw", "w", "nw").get(Math.floorMod(Math.round(angle / 45), 8));
    }

    private void stage(MinecraftServer server, String scene) {
        var level = server.overworld();
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        for (var line : List.of("weather clear", scene.equals("dusk") ? "time set 12174" : "time set 1000"))
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), line);
        if (scene.equals("wild")) {
            level.getChunk(-25 >> 4, 40 >> 4);
            origin = new BlockPos(-25, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, -25, 40) - 1, 40);
            // The ground for the hut is level. How a crew does that is told elsewhere.
            for (int x = -3; x < SIDE + 3; x++) for (int z = -3; z < SIDE + 3; z++) {
                level.getChunk(origin.getX() + x >> 4, origin.getZ() + z >> 4);
                for (int y = -4; y < 12; y++) level.setBlock(origin.offset(x, y, z), y < -1 ? Blocks.DIRT.defaultBlockState() : y == -1 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
            }
            for (var shore : List.of(Biomes.BEACH, Biomes.RIVER, Biomes.DESERT, Biomes.OCEAN, Biomes.SNOWY_BEACH, Biomes.STONY_SHORE, Biomes.FROZEN_RIVER, Biomes.LUKEWARM_OCEAN, Biomes.SWAMP)) {
                var at = level.findClosestBiome3d(biome -> biome.is(shore), origin, 2048, 32, 64);
                LOG.info("LAB_SHORE {} {}", shore.identifier().getPath(), at == null ? "none within 2048" : at.getFirst().toShortString() + " blocks=" + (int) Math.sqrt(at.getFirst().distSqr(origin)));
            }
        } else {
            origin = new BlockPos(40 + 400 * turn, SiteStage.FLOOR, 40);
            if (pond(scene)) valley(level);
            if (scene.equals("poor")) for (int i = 0; i < 4; i++) {
                bed(server, i % 2 == 0 ? (i - 1) * CLOSE : 0, i % 2 == 0 ? 0 : (i - 2) * CLOSE, ROW, 1);
                bed(server, i < 2 ? -BEYOND * 7 / 10 : BEYOND * 7 / 10, i % 2 == 0 ? -BEYOND * 7 / 10 : BEYOND * 7 / 10, SQUARE, SQUARE);
            }
        }
        for (int i = 0; i < crew.size(); i++) {
            var p = player(server, crew.get(i));
            p.getInventory().clearContent();
            put(p, origin.offset(-2, 0, i));
            give(p, "stone_pickaxe", 1);
            give(p, "stone_axe", 1);
            give(p, "stone_shovel", 1);
            give(p, "stone_sword", 1);
            give(p, "bread", 12);
            give(p, "dirt", 32);
            // Enough for the walls when three are out for sand with theirs: nothing grows here.
            give(p, "oak_planks", 48);
            if (i < DOORS) give(p, "oak_door", 1);
            // The fire is no question of that scene.
            if (scene.equals("poor") && i > 3) give(p, "furnace", 2);
            if (i == 2) give(p, "furnace", 2);
            if (i == 3) give(p, "coal", 16);
        }
    }

    /** Sand in the grass, and somebody of the crew has seen all of it. */
    private void bed(MinecraftServer server, int x, int z, int wide, int deep) {
        for (int dx = 0; dx < wide; dx++) for (int dz = 0; dz < deep; dz++) {
            var at = origin.offset(SIDE / 2 + x + dx, -1, SIDE / 2 + z + dz);
            server.overworld().getChunk(at.getX() >> 4, at.getZ() >> 4);
            server.overworld().setBlock(at, Blocks.SAND.defaultBlockState(), 2);
            tasks.claims().vision.forage.remember("sand", at.getX(), at.getY(), at.getZ(), server.getTickCount());
        }
    }

    /** Down to the northwest, one block in twelve, between slopes that anybody walks up, with water and sand at its end. */
    private void valley(ServerLevel level) {
        double k = Math.sqrt(0.5);
        for (int x = -160; x <= 20; x++) for (int z = -160; z <= 20; z++) {
            int far = (int) Math.round(-(x + z) * k), off = (int) Math.abs(Math.round((x - z) * k));
            double pond = Math.hypot(far - POND, off);
            int valley = far > POND ? 0 : Math.min(Math.clamp((far - 24) / 12, 0, DEPTH), HALF + DEPTH - off);
            int deep = Math.max(valley, Math.min(DEPTH, (int) (BEACH + DEPTH - pond)));
            if (deep <= 0) continue;
            var top = origin.offset(x, -1, z);
            level.getChunk(top.getX() >> 4, top.getZ() >> 4);
            for (int y = 0; y < deep; y++) level.setBlock(top.below(y), Blocks.AIR.defaultBlockState(), 2);
            var floor = pond <= BEACH - 6 ? Blocks.WATER : pond <= BEACH ? Blocks.SAND : Blocks.GRASS_BLOCK;
            level.setBlock(top.below(deep), floor.defaultBlockState(), 2);
            if (floor == Blocks.SAND) level.setBlock(top.below(deep + 1), Blocks.SAND.defaultBlockState(), 2);
        }
    }

    /** Four walls round a floor, under a flat roof: a row of boards, two rows of panes, a row of boards, and a door in the front and the back. */
    private static SchematicPlan hut(List<SchematicMaterials.Recipe> recipes) {
        var cells = new short[SIDE * HEIGHT * SIDE];
        for (int y = 0; y < HEIGHT; y++) for (int z = 0; z < SIDE; z++) for (int x = 0; x < SIDE; x++) {
            boolean side = x == 0 || x == SIDE - 1, end = z == 0 || z == SIDE - 1;
            boolean corner = side && end, pane = y == 2 || y == 3;
            int id = y == 0 || y == HEIGHT - 1 ? 1 : !side && !end ? 0 : 1;
            if (id == 1 && pane && !corner && (side || x == 1 || x == 2 || x == SIDE - 3 || x == SIDE - 2)) id = 2;
            if (end && x == SIDE / 2 && (y == 1 || y == 2)) id = (z == 0 ? 3 : 5) + y - 1;
            cells[(y * SIDE + z) * SIDE + x] = (short) id;
        }
        String door = "minecraft:oak_door[facing=%s,half=%s,hinge=left,open=false,powered=false]";
        var palette = List.of("minecraft:air", "minecraft:oak_planks", "minecraft:glass", door.formatted("south", "lower"), door.formatted("south", "upper"),
                door.formatted("north", "lower"), door.formatted("north", "upper"));
        var model = new SchematicFile.Model("schem", SIDE, HEIGHT, SIDE, palette, cells, cells.length, 0, 0, SharedConstants.getCurrentVersion().dataVersion().version(), 1);
        return SchematicPlan.analyze("hut", model, recipes, Map.of());
    }

    private static EntityPlayerMPFake player(MinecraftServer server, Agent agent) { return (EntityPlayerMPFake) server.getPlayerList().getPlayer(agent.id()); }

    private static void put(EntityPlayerMPFake p, BlockPos feet) {
        p.level().getChunk(feet.getX() >> 4, feet.getZ() >> 4);
        p.snapTo(Vec3.atBottomCenterOf(feet));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
    }

    private static void give(EntityPlayerMPFake p, String id, int count) {
        if (!p.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(id)), count))) throw new AssertionError("Sand search: cannot carry " + id);
    }
}
