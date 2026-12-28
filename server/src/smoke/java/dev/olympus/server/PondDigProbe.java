package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The ground of a lodge with a pond in front of its west side, {@code :server:smokeOrdinaryStudio -PsiteLab=PondDigProbe -PwildernessSeed=1}. Ten people with iron tools
 * and the boards of the floor come one after the other from a home 70 blocks away, dig some 650 blocks and lay the floor. Between the pond, a hollow and the plot lies
 * a bank three blocks wide. In a lodge of 26 December the ways along it took 120 to 600 ticks for ten blocks. Counts for each of them the ticks on that side outside of
 * the plot, the longest spell of them, and when the ground is out. {@code -PlabCase=x,y,z} for the north-west corner of another plot.
 */
public final class PondDigProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final BlockPos HOME = new BlockPos(140, 72, 136);
    private static final int PEOPLE = Integer.getInteger("olympus.test.labCrew", 10), APART = 20, W = 26, H = 8, L = 14, BUDGET = Integer.getInteger("olympus.test.labTicks", 4_000), LONG = 300;

    private final List<Agent> crew = Roster.SLOTS.subList(0, PEOPLE).stream().map(s -> new Agent(s, s)).toList();
    private final Map<Agent, int[]> bank = new LinkedHashMap<>();
    private final Map<Integer, Integer> left = new LinkedHashMap<>();
    private final BlockPos origin;
    private SchematicBuild build;
    private int waited = -1, clock = -1, dug = -1, ground = -1;

    public PondDigProbe() {
        var at = java.util.Arrays.stream(System.getProperty("olympus.test.labCase", "148,63,203").split(",")).mapToInt(Integer::parseInt).toArray();
        origin = new BlockPos(at[0], at[1], at[2]);
    }

    @Override public int limit() { return 6_000 + BUDGET; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var tasks = StockProbe.tasks();
        if (waited < 0) {
            for (var agent : crew) command.accept("spawn " + agent.alias());
            waited = 0;
            return false;
        }
        if (clock < 0) {
            TwinStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, crew)) return false;
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            server.overworld().getGameRules().set(GameRules.ADVANCE_TIME, false, server);
            for (int i = 0; i < crew.size(); i++) {
                var p = SiteStage.player(server, crew.get(i));
                command.accept("mode " + crew.get(i).alias() + " manual");
                command.accept("combat " + crew.get(i).alias() + " false");
                SiteStage.kit(p, Map.of("bread", 16, "iron_pickaxe", 1, "iron_shovel", 1, "oak_planks", 40));
                SiteStage.put(p, HOME.offset(i % 5, 0, i / 5));
                bank.put(crew.get(i), new int[4]);
            }
            server.tickRateManager().setTickRate(200);
            var floor = new HashMap<BlockPos, String>();
            for (int x = 0; x < W; x++) for (int z = 0; z < L; z++) floor.put(new BlockPos(x, 0, z), "minecraft:oak_planks");
            floor.put(new BlockPos(0, H - 1, 0), "minecraft:oak_planks");
            build = new SchematicBuild(SiteStage.plan(server, new SchematicProbe.Spec("pond-dig", W, H, L, floor)), origin, crew, tasks,
                    new SchematicArchive(Path.of("pond-dig.json")), SchematicRecipes.capture(server), null);
            // As in a real order. Without it nobody leaves the ground for a load.
            build.awaited = true;
            tasks.claims().reserveYard(build, build.area());
            clock = 0;
            return false;
        }
        for (int i = 0; i < crew.size(); i++) {
            var agent = crew.get(i);
            var p = SiteStage.player(server, agent);
            TwinStage.check(p != null && p.isAlive(), agent.alias() + " is gone");
            if (clock == i * APART) tasks.start(agent, p, UUID.randomUUID(), build.member(agent), build::finished);
            p.getFoodData().setFoodLevel(20);
            var spent = bank.get(agent);
            if (shore(p.blockPosition())) {
                spent[0]++;
                spent[1] = Math.max(spent[1], ++spent[2]);
            } else spent[2] = 0;
            if (p.isInWater()) spent[3]++;
        }
        clock++;
        int open = build.groundwork();
        if (dug < 0) dug = open;
        if (open == 0 && ground < 0) ground = clock;
        if (clock % 200 == 0) {
            left.put(clock, open);
            LOG.info("LAB_PROGRESS tick={} ground={} boards={}/{} {}", clock, open, build.verified(), build.total(),
                    crew.stream().map(a -> SiteStage.player(server, a).blockPosition().subtract(origin).toShortString() + "=" + tasks.state(a)).toList());
        }
        if (build.verified() < W * L && clock < BUDGET) return false;
        int sum = bank.values().stream().mapToInt(t -> t[0]).sum(), worst = bank.values().stream().mapToInt(t -> t[1]).max().orElse(0), wet = bank.values().stream().mapToInt(t -> t[3]).sum();
        LOG.info("LAB_RESULT scene=ponddig ticks={} ground={} of {} boards={} left={} shore={} worst={} wet={} each={} {}", clock, ground, dug, build.verified(), left, sum, worst, wet,
                bank.entrySet().stream().map(e -> e.getKey().alias() + "=" + e.getValue()[0] + "/" + e.getValue()[1]).toList(), build.stats().line(origin));
        build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        if (!REPORT) {
            TwinStage.check(ground >= 0, "Not all of the ground is out");
            TwinStage.check(worst <= LONG, "Somebody spent " + worst + " ticks in one go on the bank beside the plot");
        }
        return true;
    }

    /** West of the plot, with the hollow and the pond. */
    private boolean shore(BlockPos p) {
        return p.getX() < origin.getX() && p.getX() >= origin.getX() - 16 && p.getZ() >= origin.getZ() - 14 && p.getZ() <= origin.getZ() + L;
    }
}
