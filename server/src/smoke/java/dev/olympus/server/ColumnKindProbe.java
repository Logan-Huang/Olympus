package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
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
 * One builder lays the top course of a wall that is too high to reach from the ground, and takes the column down again. What the column is laid of decides how long
 * that takes: with iron tools a block of earth is down in 10 ticks, cobblestone in 17 and cobbled deepslate in 25. At an owner's cottage of the 26th 117 of 585 blocks were of
 * deepslate. In {@code some} the pack has four blocks of earth, which are not enough for the whole column, and much deepslate. In {@code rocks} it has both kinds of rock
 * and no earth, and the house needs none of it. In {@code earth} it has enough earth, as a measure for the others. Each lane has a wall one block higher, three to a case.
 * {@code -PlabReport=true} only prints the lines.
 */
public final class ColumnKindProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LONG = 7, DEEP = 5, LOW = 7, SETTLE = 40, BUDGET = 1_000, AFTER = 10;
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "some,some,some,rocks,rocks,rocks,earth,earth,earth").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    /** Ticks that a block of the column may take to come down. */
    private static final Map<String, Integer> MOST = Map.of("some", 20, "rocks", 20, "earth", 13);

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> slow = new ArrayList<>();
    private Tasks tasks;
    private SchematicBuild build;
    private PillarWatch pillars;
    private BlockPos origin;
    private int ticks, age, lane, done;

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            var slot = Roster.SLOTS.getFirst();
            command.accept("spawn " + slot);
            crew.add(new Agent(slot, slot));
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        pillars.look(build, server.overworld(), now);
        if (!build.built() && now < BUDGET) return false;
        if (done == 0) done = now;
        if (now < done + AFTER && now < BUDGET) return false;
        String name = CASES.get(lane);
        int blocks = pillars.sum("height"), down = pillars.sum("downTicks");
        LOG.info("LAB_RESULT column case={} lane={} built={} ticks={} pillars={} blocks={} up={} down={} each={} status=\"{}\"", name, lane, build.built(), done,
                pillars.sum("pillars"), blocks, pillars.sum("up"), down, blocks == 0 ? "-" : Math.round(10.0 * down / blocks) / 10.0, build.status());
        if (!build.built()) slow.add(name + " " + lane + ": not built");
        else if (blocks == 0) slow.add(name + " " + lane + ": no column");
        else if (down > MOST.get(name) * blocks) slow.add(name + " " + lane + ": " + down + " ticks down for " + blocks + " blocks");
        tasks.cancel(crew.getFirst(), SiteStage.player(server, crew.getFirst()));
        build = null;
        age = done = 0;
        if (++lane < CASES.size()) return false;
        if (!REPORT) SiteStage.check(slow.isEmpty(), "Columns: " + slow);
        return true;
    }

    /** The floor and the wall up to the course that is still open. */
    private Map<BlockPos, String> stands() {
        var stands = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < LONG; x++) for (int z = 0; z < DEEP; z++) stands.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
        for (int y = 1; y < top(); y++) for (int x = 1; x < LONG - 1; x++) stands.put(new BlockPos(x, y, 2), "minecraft:oak_planks");
        return stands;
    }

    private int top() { return LOW + lane % 3; }

    private void stage(Consumer<String> command, MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        pillars = new PillarWatch(LOG);
        origin = new BlockPos(48 * lane, SiteStage.FLOOR, SiteStage.shift);
        SiteStage.stand(server.overworld(), origin, stands());
        command.accept("mode " + crew.getFirst().alias() + " manual");
        var pack = new LinkedHashMap<>(Map.of("iron_pickaxe", 1, "iron_shovel", 1, "iron_axe", 1, "bread", 8, "oak_planks", LONG - 2));
        switch (CASES.get(lane)) {
            case "some" -> pack.putAll(Map.of("dirt", 4, "cobbled_deepslate", 32));
            case "rocks" -> pack.putAll(Map.of("cobblestone", 32, "cobbled_deepslate", 32));
            case "earth" -> pack.put("dirt", 32);
            default -> throw new AssertionError("No such case: " + CASES.get(lane));
        }
        var p = SiteStage.player(server, crew.getFirst());
        SiteStage.kit(p, pack);
        SiteStage.put(p, origin.offset(3, 1, 0));
    }

    private void order(MinecraftServer server) {
        var blocks = new LinkedHashMap<>(stands());
        for (int x = 1; x < LONG - 1; x++) blocks.put(new BlockPos(x, top(), 2), "minecraft:oak_planks");
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("column", LONG, top() + 1, DEEP, blocks));
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("column-" + lane + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }
}
