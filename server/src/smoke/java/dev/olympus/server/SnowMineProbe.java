package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Six stand on a snow plain and want iron, each with a stone pickaxe and nobody near. Does the stair down begin? On seed 4 "obstructed by snow" ended it before the
 * first cut in about 150 jobs a run (29th December). {@code :server:smokeOrdinaryStudio -PsiteLab=SnowMineProbe -PwildernessSeed=4}, with {@code -PlabCase=x,z} for
 * another place. At least five of six have to stand six blocks lower within {@code -PlabTicks=1500}. {@code -PlabReport=true} only prints the lines.
 */
public final class SnowMineProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-smoke");
    private static final int HANDS = 6, DOWN = 6, TIME = Integer.getInteger("olympus.test.labTicks", 1_500);

    private static final class Hand {
        final Agent agent;
        BlockPos from;
        Procure job;
        Tasks.Completion end;
        int below = -1, jobs;
        String last = "";
        Hand(String slot) { agent = new Agent(slot, slot); }
    }

    private final List<Hand> hands = Roster.SLOTS.subList(0, HANDS).stream().map(Hand::new).toList();
    private int waited, clock;

    @Override public int limit() { return TIME + 8_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        if (waited == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            for (var hand : hands) command.accept("spawn " + hand.agent.alias());
        }
        if (waited >= 0) {
            SiteStage.check(++waited < 3_000, "The residents did not join");
            if (!SiteStage.here(server, hands.stream().map(h -> h.agent).toList())) return false;
            waited = -1;
            var spots = spots(level);
            for (int i = 0; i < HANDS; i++) {
                var hand = hands.get(i);
                command.accept("mode " + hand.agent.alias() + " manual");
                command.accept("combat " + hand.agent.alias() + " false");
                hand.from = spots.get(i);
                SiteStage.kit(SiteStage.player(server, hand.agent), Map.of("bread", 16, "stone_pickaxe", 2, "torch", 16, "crafting_table", 1, "stick", 8));
                SiteStage.put(SiteStage.player(server, hand.agent), hand.from);
            }
            server.tickRateManager().setTickRate(200);
            return false;
        }
        if (clock++ < 40) return false;
        var tasks = StockProbe.tasks();
        for (var hand : hands) {
            var p = SiteStage.player(server, hand.agent);
            SiteStage.check(p != null && p.isAlive(), hand.agent.alias() + " did not come back");
            if (hand.below < 0 && p.getBlockY() <= hand.from.getY() - DOWN && !level.canSeeSky(p.blockPosition())) hand.below = clock;
            if (hand.job != null && hand.end == null) continue;
            if (hand.end != null) hand.last = hand.end.detail();
            hand.end = null;
            hand.jobs++;
            var job = hand.job = new Procure(tasks, hand.agent, "raw_iron", 3, new MineTrail(), null);
            tasks.start(hand.agent, p, UUID.randomUUID(), job, done -> { if (hand.job == job) hand.end = done; });
        }
        if (clock % 200 == 0) for (var hand : hands) {
            var p = SiteStage.player(server, hand.agent);
            LOG.info("LAB_NOW agent={} tick={} at={} from={} jobs={} {}", hand.agent.alias(), clock, p.blockPosition().toShortString(), hand.from.toShortString(), hand.jobs, hand.job.detail());
        }
        if (clock < TIME) return false;
        for (var hand : hands) {
            var p = SiteStage.player(server, hand.agent);
            LOG.info("LAB_RESULT scene=snow-mine agent={} from={} below={} at={} jobs={} last=\"{}\" now=\"{}\"", hand.agent.alias(), hand.from.toShortString(), hand.below, p.blockPosition().toShortString(),
                    hand.jobs, hand.last, hand.job.detail());
            tasks.cancel(hand.agent, p);
        }
        long down = hands.stream().filter(hand -> hand.below >= 0).count();
        LOG.info("LAB_RESULT scene=snow-mine down={} of={} ticks={}", down, HANDS, TIME);
        SiteStage.check(Boolean.getBoolean("olympus.test.labReport") || down >= HANDS - 1, "Only " + down + " of " + HANDS + " got under the snow");
        return true;
    }

    /** Dry snow with snow all round it, 40 blocks from one another. */
    private static List<BlockPos> spots(ServerLevel level) {
        var at = System.getProperty("olympus.test.labCase", "-128,36").split(",");
        int x0 = Integer.parseInt(at[0].trim()), z0 = Integer.parseInt(at[1].trim());
        var spots = new ArrayList<BlockPos>();
        for (int far = 0; far <= 160 && spots.size() < HANDS; far += 8) for (int dx = -far; dx <= far; dx += 8) for (int dz = -far; dz <= far; dz += 8) {
            if (Math.max(Math.abs(dx), Math.abs(dz)) != far || spots.size() >= HANDS) continue;
            var spot = snow(level, x0 + dx, z0 + dz);
            if (spot == null || spots.stream().anyMatch(other -> other.atY(0).distSqr(spot.atY(0)) < 40 * 40)) continue;
            boolean all = true;
            for (int sx = -2; sx <= 2 && all; sx++) for (int sz = -2; sz <= 2 && all; sz++) {
                var near = snow(level, spot.getX() + sx, spot.getZ() + sz);
                all = near != null && Math.abs(near.getY() - spot.getY()) <= 1;
            }
            if (all) spots.add(spot);
        }
        SiteStage.check(spots.size() == HANDS, "Only " + spots.size() + " places with snow");
        return spots;
    }

    private static BlockPos snow(ServerLevel level, int x, int z) {
        level.getChunk(x >> 4, z >> 4);
        var pos = new BlockPos(x, level.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z), z);
        for (int i = 0; i < 2; i++) if (level.getBlockState(pos.below(i)).is(Blocks.SNOW)) return pos.below(i);
        return null;
    }
}
