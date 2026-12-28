package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * What the crew remembers of a stone it lays against a leak. Three people stand in shallow water in a hole in the rock: water alone comes in, water with lava
 * in view beside it, and lava. Only the first stone may ever come out again for a way, and lava gets none. The liquids are put back every tick, for water and
 * lava side by side would turn to stone at once.
 */
public final class DamReasonProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final int STILL = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
    private static final List<String> LEAKS = List.of("water", "beside", "lava");

    /** Somebody at work. For them the reflex of the crew lays the stone. */
    private static final class Work implements Skill {
        @Override public Outcome tick(carpet.patches.EntityPlayerMPFake p) { return Outcome.RUNNING; }
        @Override public String detail() { return "standing in a leak"; }
        @Override public boolean yieldForRetreat(carpet.patches.EntityPlayerMPFake p) { return true; }
        @Override public void stop(carpet.patches.EntityPlayerMPFake p) {}
    }

    private Tasks tasks;
    private int ticks, now;

    @Override public int limit() { return 2_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (++ticks == 1) {
            for (int i = 0; i < LEAKS.size(); i++) command.accept("spawn " + Roster.SLOTS.get(i));
            tasks = StockProbe.tasks();
            return false;
        }
        if (server.getPlayerList().getPlayerCount() < LEAKS.size()) return false;
        var level = server.overworld();
        for (int i = 0; i < LEAKS.size(); i++) {
            var slot = Roster.SLOTS.get(i);
            var at = new BlockPos(300 + 32 * i, SiteStage.FLOOR + 20, 40);
            var leak = at.north().above();
            var p = SiteStage.player(server, new Agent(slot, slot));
            if (now == 0) {
                command.accept("mode " + slot + " manual");
                for (var cell : BlockPos.betweenClosed(at.offset(-4, -3, -4), at.offset(4, 8, 4))) {
                    level.getChunk(cell.getX() >> 4, cell.getZ() >> 4);
                    level.setBlock(cell, Blocks.STONE.defaultBlockState(), STILL);
                }
                for (int up = 0; up <= 2; up++) for (var column : List.of(at, at.north())) level.setBlock(column.above(up), Blocks.AIR.defaultBlockState(), STILL);
                SiteStage.kit(p, Map.of("cobblestone", 16));
            }
            if (now < 20) {
                SiteStage.put(p, at);
                continue;
            }
            if (now == 20) tasks.start(new Agent(slot, slot), p, java.util.UUID.randomUUID(), new Work(), done -> {});
            if (tasks.claims().dams.has(leak)) continue;
            level.setBlock(at, Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 6), STILL);
            level.setBlock(leak, LEAKS.get(i).equals("lava") ? Blocks.LAVA.defaultBlockState() : Blocks.WATER.defaultBlockState().setValue(LiquidBlock.LEVEL, 1), STILL);
            if (LEAKS.get(i).equals("beside")) level.setBlock(leak.above().east(), Blocks.LAVA.defaultBlockState(), STILL);
            if (LEAKS.get(i).equals("lava")) {
                SiteStage.check(FacePlace.into(p, leak) == null, "a stone went into lava");
                SiteStage.check(!Dams.water(p, leak), "lava was taken for water");
            }
        }
        if (++now < 80) return false;
        int later = server.getTickCount() + 10 * Dams.DRAINED;
        for (int i = 0; i < LEAKS.size(); i++) {
            var leak = new BlockPos(300 + 32 * i, SiteStage.FLOOR + 21, 39);
            var p = SiteStage.player(server, new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i)));
            boolean laid = tasks.claims().dams.has(leak), opens = tasks.claims().dams.opens(leak, p.getUUID(), later);
            LOG.info("LAB_RESULT leak={} laid={} opens={} hp={}", LEAKS.get(i), laid, opens, p.getHealth());
            tasks.cancel(new Agent(Roster.SLOTS.get(i), Roster.SLOTS.get(i)), p);
            SiteStage.check(laid == (i < 2), LEAKS.get(i) + " laid=" + laid);
            SiteStage.check(opens == (i == 0), LEAKS.get(i) + " opens=" + opens);
        }
        return true;
    }
}
