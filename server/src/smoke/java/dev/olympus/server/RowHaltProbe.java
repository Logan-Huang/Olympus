package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A beam of eleven bricks between two towers, and boards over it. A builder stands on each tower, both have all the pieces, and one of them lays the beam from on top,
 * walking backwards along it. At a lodge of the 26th six blocks of such a row stood when its builder had gone one step, one of the next course lay in the way behind its
 * back, and it pushed against that for 521 ticks, while nobody else could have the other five and up to 39 cells for bricks were free.
 * In {@code free} nothing comes in the way. In {@code ahead} the hand of the scene lays the next five of the row after the first step, like mates do, and nothing over
 * them. In {@code shut} it lays the board over the second as well. In {@code late} it lays that board alone, so that the row ends right behind it.
 * {@code halt} counts from there until that walk has ended, {@code free} until nothing of the row belongs to its builder any more, {@code next} until a crew member has laid one more brick, and {@code row} until all eleven stand.
 * Each case twice. {@code -PlabReport=true} only prints the lines.
 */
public final class RowHaltProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int LONG = 11, TOP = 2, AHEAD = 6, SETTLE = 40, BUDGET = 1_200;
    /** From the hand of the scene until the walk is over when it is shut, and until the whole beam stands. */
    private static final int HALT = 60, ROW = 400;
    private static final List<String> CASES = List.of(System.getProperty("olympus.test.labCase", "free,ahead,shut,late,free,ahead,shut,late").split(","));
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");

    private final List<Agent> crew = new ArrayList<>();
    private final List<Skill> shifts = new ArrayList<>();
    private final List<String> late = new ArrayList<>();
    private Tasks tasks;
    private SchematicBuild build;
    private BlockPos origin;
    private BeamWalk walk;
    private final Set<BeamWalk> walks = Collections.newSetFromMap(new IdentityHashMap<>());
    private int ticks, age, played, walker, stood, hand, halt, free, next, row;
    private int[] cells = {};

    @Override public int limit() { return CASES.size() * (BUDGET + 200) + 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS.subList(0, 2)) {
                command.accept("spawn " + slot);
                crew.add(new Agent(slot, slot));
            }
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            return false;
        }
        if (build == null && !SiteStage.here(server, crew)) return false;
        if (age++ == 0) stage(command, server);
        if (age < SETTLE) return false;
        int now = age - SETTLE;
        if (now == 0) order(server);
        look(server, now);
        if (row < 0 && now < BUDGET) return false;
        LOG.info("LAB_RESULT row-halt case={} walker={} hand={} halt={} free={} next={} row={} walks={} bricks={} status=\"{}\"", scene(), crew.get(walker).alias(), hand,
                halt < 0 ? -1 : halt - hand, free < 0 ? -1 : free - hand, next < 0 ? -1 : next - hand, row < 0 ? -1 : row - Math.max(0, hand), walks.size(), bricks(server), build.status());
        if (hand < 0 && !scene().equals("free")) late.add(scene() + ": nobody walked along the beam");
        if (!scene().equals("free") && !scene().equals("ahead") && (halt < 0 || halt - hand > HALT)) late.add(scene() + ": the walk went on for " + (halt < 0 ? BUDGET : halt - hand));
        // With the whole beam there at the end of the walk nothing is left to be free.
        if (hand >= 0 && halt >= 0 && halt != row && free != halt) late.add(scene() + ": the rest of the row was not free at once");
        if (row < 0 || row - Math.max(0, hand) > ROW) late.add(scene() + ": the beam took " + (row < 0 ? BUDGET : row - Math.max(0, hand)));
        for (var agent : crew) tasks.cancel(agent, SiteStage.player(server, agent));
        build = null;
        age = 0;
        if (++played < CASES.size()) return false;
        SiteStage.check(REPORT || late.isEmpty(), "Rows: " + late);
        return true;
    }

    private String scene() { return CASES.get(played); }

    /** The one that walks along the beam, the blocks that the scene puts there, and what becomes of both. */
    private void look(MinecraftServer server, int now) {
        boolean goes = false;
        for (int i = 0; i < crew.size(); i++) if (TwinSitesProbe.<Skill>field(shifts.get(i).getClass(), shifts.get(i), "child") instanceof BeamWalk found) {
            walks.add(found);
            // The mate may walk along the other end at the same time. What counts is the first walk.
            if (walk == null) {
                walk = found;
                walker = i;
                cells = TwinSitesProbe.<int[]>field(shifts.get(i).getClass(), shifts.get(i), "section").clone();
            }
            goes |= walk == found;
        }
        int bricks = bricks(server);
        if (hand >= 0 && halt < 0 && !goes) halt = now;
        if (halt >= 0 && free < 0 && !keeps(now(server))) free = now;
        if (hand >= 0 && next < 0 && bricks > stood) next = now;
        if (row < 0 && bricks == LONG) row = now;
        if (hand >= 0 || !goes || walk.laid() < 1) return;
        BlockPos feet = TwinSitesProbe.field(BeamWalk.class, walk, "feet");
        int dx = TwinSitesProbe.<Integer>field(BeamWalk.class, walk, "dx");
        var p = SiteStage.player(server, crew.get(walker));
        double along = (p.getX() - feet.getX() - 0.5) * dx;
        // On the first block, and not yet over the edge of the next cell.
        if (along < 0.6 || along > 1.15) return;
        hand = now;
        if (scene().equals("ahead") || scene().equals("shut"))
            for (int i = 2; i <= AHEAD; i++) server.overworld().setBlock(feet.offset(i * dx, -1, 0), SiteStage.state("minecraft:stone_bricks"), 3);
        if (scene().equals("shut") || scene().equals("late")) server.overworld().setBlock(feet.offset(2 * dx, 0, 0), SiteStage.state("minecraft:oak_planks"), 3);
        stood = bricks(server);
    }

    private static int now(MinecraftServer server) { return server.getTickCount(); }

    /** Whether one of the bricks that the first walker has not laid still belongs to that one. */
    private boolean keeps(int now) {
        SiteStations stations = TwinSitesProbe.field(SchematicBuild.class, build, "stations");
        int[] owner = TwinSitesProbe.field(SiteStations.class, stations, "owner"), until = TwinSitesProbe.field(SiteStations.class, stations, "until");
        int who = TwinSitesProbe.<Integer>field(shifts.get(walker).getClass(), shifts.get(walker), "claimant");
        BitSet done = TwinSitesProbe.field(SchematicBuild.class, build, "done");
        // Whoever stands beside it afterwards may take some of them again like anybody else.
        int[] section = TwinSitesProbe.field(shifts.get(walker).getClass(), shifts.get(walker), "section");
        return Arrays.stream(cells).anyMatch(t -> !done.get(t) && owner[t] == who && until[t] > now) && Arrays.equals(section, cells);
    }

    private int bricks(MinecraftServer server) {
        int count = 0;
        for (int x = 1; x <= LONG; x++) if (!server.overworld().getBlockState(origin.offset(x, TOP, 1)).isAir()) count++;
        return count;
    }

    private void stage(Consumer<String> command, MinecraftServer server) {
        tasks = StockProbe.tasks();
        SiteStage.forget(tasks);
        origin = new BlockPos(64 * played, SiteStage.FLOOR, SiteStage.shift);
        walk = null;
        walks.clear();
        walker = stood = 0;
        hand = halt = free = next = row = -1;
        var standing = new LinkedHashMap<>(house());
        standing.keySet().removeIf(at -> at.getY() >= TOP && at.getX() > 0 && at.getX() <= LONG);
        SiteStage.stand(server.overworld(), origin, standing);
        for (int i = 0; i < crew.size(); i++) {
            var p = SiteStage.player(server, crew.get(i));
            command.accept("mode " + crew.get(i).alias() + " manual");
            SiteStage.kit(p, Map.of("stone_pickaxe", 1, "stone_axe", 1, "bread", 8, "dirt", 32, "stone_bricks", 16, "oak_planks", 16));
            SiteStage.put(p, origin.offset(i == 0 ? 0 : LONG + 1, TOP + 1, 1));
        }
    }

    private void order(MinecraftServer server) {
        var plan = SiteStage.plan(server, new SchematicProbe.Spec("row-halt", LONG + 2, TOP + 2, 3, house()));
        build = new SchematicBuild(plan, origin, crew, tasks, new SchematicArchive(Path.of("row-halt-" + played + ".json")), SchematicRecipes.capture(server), null);
        build.awaited = true;
        tasks.claims().reserveYard(build, build.area());
        shifts.clear();
        for (var agent : crew) {
            var shift = build.member(agent);
            shifts.add(shift);
            tasks.start(agent, SiteStage.player(server, agent), UUID.randomUUID(), shift, build::finished);
        }
    }

    /**
     * A floor, a tower on each end of it, the beam between their tops and the boards over that. The towers are one block wide, since in the middle of wider ones
     * stood stones that nobody had seen, and the mate went round them for up to 440 ticks to look. They are three high, since nobody got down from six.
     */
    private static Map<BlockPos, String> house() {
        var blocks = new LinkedHashMap<BlockPos, String>();
        for (int x = 0; x < LONG + 2; x++) for (int z = 0; z < 3; z++) blocks.put(new BlockPos(x, 0, z), "minecraft:stone_bricks");
        for (int y = 1; y <= TOP; y++) for (int x : new int[]{0, LONG + 1}) blocks.put(new BlockPos(x, y, 1), "minecraft:stone_bricks");
        for (int x = 1; x <= LONG; x++) {
            blocks.put(new BlockPos(x, TOP, 1), "minecraft:stone_bricks");
            blocks.put(new BlockPos(x, TOP + 1, 1), "minecraft:oak_planks");
        }
        return blocks;
    }
}
