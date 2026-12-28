package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Two crews of four build a wall of smooth sandstone with some panes in it: sand, four of it a sandstone, and that through the fire. {@code packs} has all the
 * sand it takes in the packs. {@code beach} has none, and has seen a beach 48 blocks away. At the first design of the Studio on seed 791 twelve trips for
 * sandstone brought 280 sand, 78 of it became glass, nobody made a sandstone out of the rest, and none of the 105 smooth ones was laid in 20,000 ticks.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class SandstoneProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int RATE = Integer.getInteger("olympus.test.labRate", 200);
    private static final int SIDE = 7, APART = 200, AWAY = 48, SETTLE = 20, BUDGET = 6_000;

    private static final class Site {
        final String name;
        final List<Agent> crew;
        final BlockPos origin;
        final boolean beach;
        SchematicBuild build;
        int smooth, panes, first = -1, done = -1;
        Site(String name, int row, String... crew) {
            this.name = name;
            this.crew = java.util.Arrays.stream(crew).map(alias -> new Agent(alias, alias)).toList();
            origin = new BlockPos(100, SiteStage.FLOOR, SiteStage.shift + row * APART);
            beach = name.equals("beach");
        }
    }

    private List<Site> sites;
    private Map<BlockPos, String> house;
    private Tasks tasks;
    private SchematicPlan plan;
    private int age;

    @Override public int limit() { return BUDGET + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tasks == null) {
            tasks = StockProbe.tasks();
            sites = List.of(new Site("packs", 0, "Atlas", "Hermes", "Athena", "Apollo"), new Site("beach", 1, "Hestia", "Iris", "Hades", "Demeter"));
            for (var site : sites) for (var agent : site.crew) command.accept("spawn " + agent.alias());
            house = house();
            plan = SiteStage.plan(server, new SchematicProbe.Spec("sandstone", SIDE, 2, SIDE, house));
            server.tickRateManager().setTickRate(RATE);
            return false;
        }
        if (sites.getFirst().build == null && !sites.stream().allMatch(site -> SiteStage.here(server, site.crew))) return false;
        if (age++ == 0) sites.forEach(site -> stage(command, server, site));
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        int smooth = count("smooth_sandstone"), panes = count("glass");
        for (var site : sites) {
            if (now == 0) {
                site.build = new SchematicBuild(plan, site.origin, site.crew, tasks, new SchematicArchive(Path.of("sandstone-" + site.name + ".json")), SchematicRecipes.capture(server), null);
                tasks.claims().reserveYard(site.build, site.build.area());
                for (var agent : site.crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), site.build.member(agent), site.build::finished);
            }
            for (var agent : site.crew) SiteStage.player(server, agent).getFoodData().setFoodLevel(20);
            site.smooth = laid(server.overworld(), site, "smooth_sandstone");
            site.panes = laid(server.overworld(), site, "glass");
            if (site.smooth > 0 && site.first < 0) site.first = now;
            if (site.smooth >= smooth && site.panes >= panes && site.done < 0) site.done = now;
            if (now % 200 == 0) LOG.info("LAB_PROGRESS case={} age={} smooth={}/{} panes={}/{} sand={} {}", site.name, now, site.smooth, smooth, site.panes, panes, held(server, site, "sand"),
                    site.crew.stream().map(tasks::state).toList());
        }
        if (sites.stream().anyMatch(site -> site.done < 0) && now < BUDGET) return false;
        for (var site : sites) {
            int made = site.crew.stream().mapToInt(agent -> SiteStage.player(server, agent).getStats().getValue(Stats.ITEM_CRAFTED.get(Items.SANDSTONE))).sum();
            LOG.info("LAB_RESULT sandstone case={} smooth={} of={} first={} panes={} of={} done={} ticks={} made={} sand={} sandstone={} glass={}", site.name, site.smooth, smooth, site.first, site.panes, panes, site.done, now,
                    made, held(server, site, "sand"), held(server, site, "sandstone"), held(server, site, "glass"));
            site.build.pause();
            for (var agent : site.crew) tasks.cancel(agent, SiteStage.player(server, agent));
        }
        for (var site : sites) SiteStage.check(REPORT || site.done >= 0, "Sandstone " + site.name + ": " + site.smooth + " smooth ones of " + smooth + " and " + site.panes + " panes of " + panes + " in " + now + " ticks");
        return true;
    }

    private int count(String block) { return (int) house.values().stream().filter(text -> text.equals("minecraft:" + block)).count(); }

    private int laid(ServerLevel level, Site site, String block) {
        var state = SiteStage.state("minecraft:" + block);
        return (int) house.entrySet().stream().filter(e -> e.getValue().equals("minecraft:" + block) && level.getBlockState(site.origin.offset(e.getKey())).equals(state)).count();
    }

    private static int held(MinecraftServer server, Site site, String item) {
        return site.crew.stream().mapToInt(agent -> SchematicSupply.held(SiteStage.player(server, agent)).getOrDefault(item, 0)).sum();
    }

    private void stage(Consumer<String> command, MinecraftServer server, Site site) {
        for (int i = 0; i < site.crew.size(); i++) {
            String alias = site.crew.get(i).alias();
            command.accept("mode " + alias + " manual");
            command.accept("combat " + alias + " false");
            var p = SiteStage.player(server, site.crew.get(i));
            var pack = new java.util.HashMap<>(Map.of("bread", 8, "furnace", 1, "stone_pickaxe", 1, "stone_shovel", 1, "coal", 8, "oak_planks", 8));
            if (!site.beach) pack.put("sand", 40);
            SiteStage.kit(p, pack);
            SiteStage.put(p, site.origin.offset(-2, 0, 2 * i));
        }
        if (!site.beach) return;
        var sand = site.origin.offset(AWAY, -1, 0);
        for (var at : BlockPos.betweenClosed(sand.offset(0, -2, 0), sand.offset(9, 0, 11))) server.overworld().setBlock(at, Blocks.SAND.defaultBlockState(), 2);
        // What another resident would have told.
        tasks.claims().vision.forage.remember("sand", sand.getX() + 2, sand.getY(), sand.getZ() + 5, server.getTickCount());
    }

    /** A floor of boards in a ring of smooth sandstone, and a second ring on top of it with a pane in every other place and a doorway. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || z == 0 || x == SIDE - 1 || z == SIDE - 1;
            blocks.put(new BlockPos(x, 0, z), wall ? "minecraft:smooth_sandstone" : "minecraft:oak_planks");
            if (wall && !(z == 0 && x == 3)) blocks.put(new BlockPos(x, 1, z), (x + z) % 2 == 0 ? "minecraft:smooth_sandstone" : "minecraft:glass");
        }
        return blocks;
    }
}
