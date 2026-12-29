package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * An order for a house 50 blocks from the storehouse that holds all of its blocks, with ten people 5 to 95 blocks from the store. They are asked to come as at an order in
 * the live game, those nearest to the site first. Who brings the bricks, and when does the first one lie? In {@code near} three stand in front of the store, in {@code away}
 * nobody is closer to it than 40 blocks. {@code -PlabCase=mended} is {@code near} while somebody mends three planks of the storehouse and never gets to them,
 * and {@code closed} is the same with a crew that builds there anew. Nobody goes in then.
 * {@code -PlabReport=true} only prints the lines.
 */
public final class StoreWayProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "near,away").split(","));
    private static final int CREW = 10, W = 16, H = 4, L = 12, AWAY = 61, HOME = 60, SETTLE = 120, BUDGET = 5_000, BLOCKS = 300;
    /** Ticks until the first brick lies with somebody in front of the store. The way alone takes 200. */
    private static final int BRICK = 420;
    /** Where they stand, from the corner of the storehouse. Its door is in the east, and the site lies east of it. */
    private static final int[][] NEAR = {{16, 1}, {17, 5}, {23, 10}, {36, 30}, {48, -38}, {62, 44}, {77, 36}, {86, -20}, {95, 30}, {105, 8}},
            FAR = {{36, 30}, {40, -28}, {48, -38}, {52, 40}, {62, 44}, {70, -34}, {77, 36}, {86, -20}, {95, 30}, {105, 8}};

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private final Map<Agent, Vec3> last = new HashMap<>();
    private final Map<Agent, Double> walked = new LinkedHashMap<>();
    private final Map<Agent, Integer> arrived = new LinkedHashMap<>(), out = new LinkedHashMap<>();
    private Tasks tasks;
    private SchematicBuild build;
    private YardHole mending;
    private int ticks, turn, age, box, brick, hundred;

    @Override public int limit() { return CASES.size() * (BUDGET + 1_000) + 6_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            server.overworld().getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            return false;
        }
        if (age == 0 && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(server, command);
        int now = age - SETTLE;
        if (age < HOME) for (var agent : crew) see(SiteStage.player(server, agent));
        if (age == HOME) for (int i = 0; i < CREW; i++) SiteStage.put(SiteStage.player(server, crew.get(i)), corner().offset(spots()[i][0], 1, spots()[i][1]));
        if (now < 0) return false;
        if (now < CREW / 2) for (int i = 2 * now; i < 2 * now + 2; i++) come(server, crew.get(CREW - 1 - i));
        for (var agent : crew) look(server, agent, now);
        if (box < 0 && crew.stream().anyMatch(agent -> HomeStores.count(SiteStage.player(server, agent), "stone_bricks") > 0)) box = now;
        if (brick < 0 && bricks(server) > 0) brick = now;
        if (hundred < 0 && build.verified() >= 100) hundred = now;
        if (now % 200 == 0) LOG.info("LAB_PROGRESS case={} ticks={} done={}/{} bricks={} {}", CASES.get(turn), now, build.verified(), build.total(), bricks(server), build.actions());
        if (build.verified() < BLOCKS && now < BUDGET) return false;
        // The straight way from everybody to the site is 480 blocks in near and 420 in away.
        LOG.info("LAB_RESULT store-way case={} box={} brick={} hundred={} three_hundred={} visitors={} visits={} walked={} arrived={}", CASES.get(turn), box, brick, hundred,
                build.verified() < BLOCKS ? -1 : now, out.size(), out, Math.round(walked.values().stream().mapToDouble(way -> way).sum()), arrived);
        if (build.verified() < BLOCKS) late.add(CASES.get(turn) + " at " + build.verified() + " blocks");
        if (!CASES.get(turn).equals("away") && (brick < 0 || brick > BRICK)) late.add("first brick at " + brick);
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        tasks.claims().releaseYard(mending);
        age = 0;
        if (++turn < CASES.size()) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Loads on the way: " + late);
        return true;
    }

    /** They live there, and know the door and the boxes. */
    private void see(EntityPlayerMPFake p) {
        for (var shelves : tasks.homes.shelves(p)) if (shelves.house().covers(corner().offset(1, 1, 1))) tasks.homes.sight(shelves.house()).look(p);
    }

    /** Ticks and blocks until each of them is at the site for the first time, and ticks of their visits to the store. */
    private void look(MinecraftServer server, Agent agent, int now) {
        var at = SiteStage.player(server, agent).position();
        if (tasks.busy(agent) && tasks.job(agent).detail().contains("Fetching blocks")) out.merge(agent, 1, Integer::sum);
        if (arrived.containsKey(agent)) return;
        walked.merge(agent, last.getOrDefault(agent, at).multiply(1, 0, 1).distanceTo(at.multiply(1, 0, 1)), Double::sum);
        last.put(agent, at);
        if (build.away(BlockPos.containing(at)) <= 4) arrived.put(agent, now);
    }

    /** As the manager does it for a house that somebody waits for: one has the job, and it calls the others. */
    private void come(MinecraftServer server, Agent agent) {
        var p = SiteStage.player(server, agent);
        var site = build;
        var work = agent == crew.getLast() ? site.member(agent) : site.volunteer(agent, p);
        SiteStage.check(work != null, agent.alias() + " is not taken");
        tasks.start(agent, p, UUID.randomUUID(), work, result -> LOG.info("LAB_PACE who={} result={}", agent.alias(), result));
    }

    private int[][] spots() { return CASES.get(turn).equals("away") ? FAR : NEAR; }

    private int bricks(MinecraftServer server) {
        int bricks = 0;
        for (var at : BlockPos.betweenClosed(corner().offset(AWAY, 0, 0), corner().offset(AWAY + W - 1, H, L - 1))) if (server.overworld().getBlockState(at).is(Blocks.STONE_BRICKS)) bricks++;
        return bricks;
    }

    /** A meadow in the air for each case. Nobody uses a store under the ground, and the flat world lies deep. */
    private BlockPos corner() { return new BlockPos(200 + 400 * turn, 71, 0); }

    private void stage(MinecraftServer server, Consumer<String> command) {
        SiteStage.forget(tasks);
        box = brick = hundred = -1;
        List.of(last, walked, arrived, out).forEach(Map::clear);
        var level = server.overworld();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "time set 200");
        for (var at : BlockPos.betweenClosed(corner().offset(-16, -3, -56), corner().offset(124, 0, 60))) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at, (at.getY() < corner().getY() ? Blocks.STONE : Blocks.GRASS_BLOCK).defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        MegabaseProbe.depot(server, level, Map.of("oak_planks", 320, "stone_bricks", 202, "glass", 64, "oak_log", 64), depth -> corner());
        for (int i = 0; i < CREW; i++) {
            command.accept("mode " + crew.get(i).alias() + " manual");
            var p = SiteStage.player(server, crew.get(i));
            SiteStage.kit(p, Map.of("bread", 16, "iron_axe", 1, "iron_pickaxe", 1, "iron_shovel", 1, "dirt", 16));
            SiteStage.put(p, i < 2 ? corner().offset(4 + i, 1, 1) : corner().offset(12 + i % 4, 1, i / 4));
        }
        // The bottom layer takes the place of the turf.
        build = new SchematicBuild(SiteStage.plan(server, new SchematicProbe.Spec("Store-way-" + turn, W, H + turn, L, house())), corner().offset(AWAY, 0, 0), List.of(crew.getLast()), tasks,
                HomeStoreProbe.archive(), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        mending = new YardHole(null, corner()) {
            @Override boolean mends() { return !CASES.get(turn).equals("closed"); }
        };
        if (!CASES.get(turn).equals("near") && !CASES.get(turn).equals("away")) tasks.claims().reserveYard(mending, mending.area());
    }

    /** A floor of boards, three courses of bricks with twelve panes in them, and a way in. A layer of boards more in the second case, so that it is a drawing of its own. */
    private Map<BlockPos, String> house() {
        var blocks = new HashMap<BlockPos, String>();
        for (int y = 0; y < H + turn; y++) for (int z = 0; z < L; z++) for (int x = 0; x < W; x++) {
            boolean edge = x == 0 || x == W - 1 || z == 0 || z == L - 1;
            if (y > 0 && (!edge || x == 0 && z == L / 2 && y < 3)) continue;
            boolean pane = y == 2 && (z == 0 || z == L - 1) && x > 2 && x < 9;
            blocks.put(new BlockPos(x, y, z), "minecraft:" + (pane ? "glass" : y == 0 || y >= H ? "oak_planks" : "stone_bricks"));
        }
        return blocks;
    }
}
