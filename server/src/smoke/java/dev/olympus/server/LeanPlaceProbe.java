package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * An order for a house whose lowest course is of smooth sandstone, and packs with all the rest. {@code -PlabCase=lean}: three small lumps of four sandstones stand
 * 60 blocks away, thirty blocks from each other, and a bed with enough for the whole course lies 190 blocks away on another side. {@code -PlabCase=ledge}: the
 * nearest ones lie all along the edge of a rock that nobody can climb. In a house of the 26th December (seed 791) one resident came home from such a beach with nine
 * of 105 stones, went out again with them in the pack for eleven and for one, and none had been in a fire 11,000 ticks later. Another went to and fro on a mountain for
 * 13,000 ticks to get to one sand that somebody had seen. When is the first piece in the wall, and when does the house stand?
 * {@code -PlabReport=true} only prints the lines.
 */
public final class LeanPlaceProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int CREW = Integer.getInteger("olympus.test.labCrew", 10), COPIES = Integer.getInteger("olympus.test.labCopies", 2),
            BUDGET = Integer.getInteger("olympus.test.labTicks", 9000), SIDE = 9, SETTLE = 40, NEAR = 60, BED = 190, ROCK = 24, HEIGHT = 9;
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport"), LEDGE = "ledge".equals(System.getProperty("olympus.test.labCase"));

    private final List<Agent> crew = new ArrayList<>();
    private final List<String> results = new ArrayList<>();
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private int ticks, copy, age, first, out, late, told;

    @Override public int limit() { return COPIES * (BUDGET + 200) + 3_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, CREW)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            tasks = StockProbe.tasks();
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (copy == COPIES) {
            results.forEach(line -> LOG.info("LAB_RESULT lean-place {}", line));
            SiteStage.check(REPORT || late == 0, "Lean place: houses that did not stand in time: " + late);
            return true;
        }
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        look(server, now);
        if (now % 400 == 0) LOG.info("LAB_PROGRESS copy={} age={} done={}/{} raw={} {}", copy + 1, now, build.verified(), build.total(), raw(server), crew.stream().map(tasks::state).toList());
        if (!build.built() && now < BUDGET) return false;
        if (!build.built()) late++;
        results.add(String.format(Locale.ROOT, "case=%s copy=%d built=%s done=%d/%d first=%d away=%d raw=%d told=%d", LEDGE ? "ledge" : "lean", copy + 1,
                build.built() ? now : "never", build.verified(), build.total(), first, out, raw(server), told));
        LOG.info("LAB_PROGRESS {}", results.getLast());
        if (!build.built()) build.pause();
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        tasks.claims().releaseYard(build);
        build = null;
        copy++;
        age = 0;
        return false;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        SiteStage.forget(tasks);
        first = told = -1;
        out = 0;
        origin = new BlockPos(1800 * copy, SiteStage.FLOOR, SiteStage.shift);
        var level = server.overworld();
        var near = copy % 2 == 0 ? Direction.EAST : Direction.WEST;
        var side = near.getClockWise();
        if (LEDGE) {
            var middle = origin.relative(near, NEAR + ROCK);
            for (int x = -ROCK; x <= ROCK; x++) for (int z = -ROCK; z <= ROCK; z++) {
                boolean edge = Math.abs(x) == ROCK || Math.abs(z) == ROCK;
                for (int y = 0; y < HEIGHT; y++) set(level, middle.offset(x, y, z), y == HEIGHT - 1 && edge && (x + z) % 3 != 0 ? "sandstone" : "stone");
            }
        } else for (int i = -1; i <= 1; i++) for (int n = 0; n < 4; n++) set(level, origin.relative(near, NEAR).relative(side, 30 * i + n / 2).above(n % 2), "sandstone");
        for (int x = 0; x < 8; x++) for (int z = 0; z < 8; z++) set(level, origin.relative(side, BED + x).relative(near, z - 4), "sandstone");
        int boards = Math.ceilDiv((int) house().values().stream().filter("minecraft:oak_planks"::equals).count(), CREW) + 6;
        for (int i = 0; i < CREW; i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            command.accept("combat " + crew.get(i).alias() + " false");
            var pack = new LinkedHashMap<>(Map.of("bread", 8, "stone_axe", 1, "stone_pickaxe", 1, "stone_shovel", 1, "dirt", 16, "oak_planks", boards, "coal", 4));
            if (i < 4) pack.put("furnace", 1);
            SiteStage.kit(p, pack);
            SiteStage.put(p, origin.offset(-4, 0, i));
        }
    }

    private static void set(ServerLevel level, BlockPos at, String block) {
        level.getChunk(at.getX() >> 4, at.getZ() >> 4);
        level.setBlock(at, SiteStage.state("minecraft:" + block), 2 | 16);
    }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("lean-place", SIDE, 6, SIDE, house()));
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("lean-place-" + copy + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        for (var agent : crew) tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), build.member(agent), build::finished);
    }

    /** When the first piece stands, how many ticks the crew has spent more than forty blocks away, and when the owner heard that nobody gets there. */
    private void look(MinecraftServer server, int now) {
        // As the manager of the crew does it.
        if (now % 20 == 0 && build.news() != null) told = now;
        for (var agent : crew) if (!SiteStage.player(server, agent).blockPosition().closerThan(origin, 40)) out++;
        if (first < 0 && now % 10 == 0 && house().entrySet().stream().anyMatch(e -> e.getValue().contains("sandstone")
                && server.overworld().getBlockState(origin.offset(e.getKey())).equals(SiteStage.state(e.getValue())))) first = now;
    }

    private int raw(MinecraftServer server) {
        return crew.stream().mapToInt(agent -> SchematicSupply.held(SiteStage.player(server, agent)).getOrDefault("sandstone", 0)).sum();
    }

    /** A floor and walls of oak boards with a doorway, and the lowest course of the walls of smooth sandstone. Everything above waits for it. */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int y = 0; y < 6; y++) for (int x = 0; x < SIDE; x++) for (int z = 0; z < SIDE; z++) {
            boolean wall = x == 0 || x == SIDE - 1 || z == 0 || z == SIDE - 1;
            if (y > 0 && y < 5 && !wall || z == 0 && x == 4 && (y == 1 || y == 2)) continue;
            blocks.put(new BlockPos(x, y, z), y == 1 ? "minecraft:smooth_sandstone" : "minecraft:oak_planks");
        }
        return blocks;
    }
}
