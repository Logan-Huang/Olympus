package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * In the middle of a lake, 30 blocks from the shore. In three owner's cases of the 26th somebody had cut a stair up into a lake, swam up with full health and
 * then went round in its middle for 1,700 to 2,500 ticks, until the house was built without them. Four lakes of 61 by 61 blocks with six or seven people each:
 * {@code known} has a flush shore on which they have stood before, {@code open} the same shore and nobody has been there, {@code steep} has rock three blocks
 * high on three sides and a flush shore in the east, {@code both} the same and they have stood in the east. Everybody has to stand on dry ground in the end.
 * {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class OpenWaterProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int HALF = 30, DEEP = 3, WALL = 3, TIME = 2_400;
    /** Whoever is set down in a far chunk is not in the water for the game until that chunk is loaded by its own ticket. */
    private static final int LOADING = 300;
    private static final List<String> KINDS = List.of("known", "open", "steep", "both");

    private static final class Run {
        final Agent agent;
        final String kind;
        final BlockPos middle;
        int out = -1;
        Run(Agent agent, String kind, BlockPos middle) { this.agent = agent; this.kind = kind; this.middle = middle; }
        boolean known() { return kind.equals("known") || kind.equals("both"); }
    }

    private final List<Run> runs = new ArrayList<>();
    private int ticks, age;

    @Override public int limit() { return TIME + LOADING + 1_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (var slot : Roster.SLOTS) command.accept("spawn " + slot);
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < Roster.SLOTS.size()) return false;
        if (runs.isEmpty()) {
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            // Far enough apart that nobody remembers the shore of another lake as a near one.
            for (int i = 0; i < KINDS.size(); i++) lake(server.overworld(), middle(i), KINDS.get(i).equals("steep") || KINDS.get(i).equals("both"));
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                int i = runs.size() % KINDS.size(), n = runs.size() / KINDS.size();
                var run = new Run(new Agent(slot, slot), KINDS.get(i), middle(i).offset(n % 3 * 3 - 3, 0, n / 3 * 4 - 2));
                SiteStage.kit(SiteStage.player(server, run.agent), Map.of("stone_pickaxe", 1));
                runs.add(run);
            }
            return false;
        }
        if (++age <= LOADING) {
            // They stand on the shore first, or fall over the lake where nobody knows it.
            for (var run : runs) {
                var p = SiteStage.player(server, run.agent);
                if (age == LOADING) SiteStage.put(p, run.middle.below());
                else if (run.known()) SiteStage.put(p, new BlockPos(lakeX(run) + HALF + 3, run.middle.getY(), run.middle.getZ()));
                else SiteStage.put(p, run.middle.above(20));
            }
            return false;
        }
        int now = age - LOADING;
        for (var run : runs) {
            var p = SiteStage.player(server, run.agent);
            if (run.out < 0 && p != null && p.onGround() && !p.isInWater() && now > 20) run.out = now;
            if (now % 200 == 0 && run.out < 0 && p != null) LOG.info("LAB_PACE who={} kind={} age={} at={} hp={}", run.agent.alias(), run.kind, now, p.blockPosition().toShortString(), p.getHealth());
        }
        if (now < TIME && runs.stream().anyMatch(r -> r.out < 0)) return false;
        int left = 0;
        for (var kind : KINDS) {
            var of = runs.stream().filter(r -> r.kind.equals(kind)).toList();
            left += (int) of.stream().filter(r -> r.out < 0).count();
            LOG.info("LAB_RESULT kind={} ashore={}/{} ticks={} mean={}", kind, of.stream().filter(r -> r.out >= 0).count(), of.size(), of.stream().map(r -> r.out).toList(),
                    of.stream().mapToInt(r -> r.out < 0 ? TIME : r.out).sum() / of.size());
        }
        LOG.info("LAB_RESULT all ashore={}/{}", runs.size() - left, runs.size());
        SiteStage.check(REPORT || left == 0, left + " of " + runs.size() + " still swim");
        return true;
    }

    private static BlockPos middle(int i) { return new BlockPos(300 + 260 * i, SiteStage.FLOOR, 300); }

    private static int lakeX(Run run) { return middle(KINDS.indexOf(run.kind)).getX(); }

    private static void lake(ServerLevel level, BlockPos middle, boolean steep) {
        if (steep) {
            fill(level, middle.offset(-HALF - 2, 0, -HALF - 2), middle.offset(HALF, WALL - 1, HALF + 2), Blocks.STONE);
            fill(level, middle.offset(-HALF, 0, -HALF), middle.offset(HALF, WALL - 1, HALF), Blocks.AIR);
        }
        fill(level, middle.offset(-HALF, -DEEP, -HALF), middle.offset(HALF, -1, HALF), Blocks.WATER);
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, Block block) {
        for (var at : BlockPos.betweenClosed(from, to)) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at.immutable(), block.defaultBlockState(), 2 | 16);
        }
    }
}
