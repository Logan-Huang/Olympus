package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A miner cuts a stair home, and over it lies the flat bottom of a lake in a cave. As bot23 at 143,29,139: four times the stair had met water at its side and shut
 * it out, then it opened the bottom of the lake, noticed nothing, went on and was under thirty blocks of water. Here the bottom lies four to seven blocks over the
 * first step, twice each, and to the other side there is dry rock. Nobody may come to have the head under water, and nobody may drown.
 */
public final class StairLakeProbe implements SiteLab {
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int TURNS = 8, BUDGET = 1200, WIDE = 24, HIGH = 14;
    private static final Agent WHO = new Agent("Atlas", "Atlas");

    private final Set<BlockPos> open = new HashSet<>();
    private int age = -400, turn, wet, up, drowned, flooded;

    @Override public int limit() { return 500 + TURNS * (BUDGET + 400); }

    private BlockPos cell() { return new BlockPos(200 + 96 * turn, SiteStage.FLOOR - 8, 200); }
    private int bottom() { return 4 + turn % 4; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        var level = server.overworld();
        age++;
        if (age == -399 && turn == 0) {
            level.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
            level.getGameRules().set(GameRules.ADVANCE_WEATHER, false, server);
            command.accept("spawn " + WHO.alias());
        }
        if (age == -300 && !SiteStage.here(server, java.util.List.of(WHO))) age--;
        if (age == -299) command.accept("mode " + WHO.alias() + " manual");
        if (age == -200) rock(level);
        var p = SiteStage.player(server, WHO);
        if (age < -40) return false;
        if (age < 0 && (p == null || !p.isAlive())) age = -41;
        var tasks = StockProbe.tasks();
        if (age == -40) {
            tasks.cancel(WHO, p);
            server.tickRateManager().setTickRate(Integer.getInteger("olympus.test.labRate", 100));
            SiteStage.kit(p, Map.of("cobblestone", 136, "iron_pickaxe", 1, "bread", 24));
            SiteStage.put(p, cell());
        }
        if (age < 0) return false;
        if (age == 0) {
            HoleWatch.clear();
            var stair = CaveAscent.haul(p, tasks, cell().offset(-60, 60, 0));
            SiteStage.check(stair != null, "No stair from " + p.blockPosition());
            tasks.start(WHO, p, UUID.randomUUID(), stair, done -> {});
            wet = up = 0;
            open.clear();
            cuts(level, p.blockPosition(), false);
            return false;
        }
        boolean gone = p == null || !p.isAlive();
        if (!gone) {
            if (p.isUnderWater()) wet++;
            up = Math.max(up, p.getBlockY() - cell().getY());
            cuts(level, p.blockPosition(), true);
        }
        if (!gone && age < BUDGET) return false;
        int in = in(level);
        Olympus.LOG.info("LAB_STAIRLAKE turn={} bottom={} drowned={} wet={} up={} in={} hp={} at={} job=\"{}\"", turn, bottom(), gone, wet, up, in, gone ? 0 : (int) p.getHealth(),
                gone ? "-" : p.blockPosition().subtract(cell()).toShortString(), tasks.report(WHO));
        if (gone) drowned++;
        if (wet > 0) flooded++;
        if (++turn < TURNS) {
            age = -298;
            return false;
        }
        Olympus.LOG.info("LAB_RESULT stairlake turns={} drowned={} flooded={}", TURNS, drowned, flooded);
        SiteStage.check(drowned == 0, "Drowned: " + drowned);
        if (!REPORT) SiteStage.check(flooded == 0, "Under water: " + flooded);
        return true;
    }

    /** Every block that has gone within reach, and what stands at its six sides in that tick. */
    private void cuts(ServerLevel level, BlockPos feet, boolean tell) {
        for (var at : BlockPos.betweenClosed(feet.offset(-3, -1, -3), feet.offset(3, 4, 3))) {
            var state = level.getBlockState(at);
            if (!state.isAir() && (state.getFluidState().isEmpty() || at.getY() >= cell().getY() + bottom())) {
                open.remove(at);
                continue;
            }
            if (!open.add(at.immutable()) || !tell) continue;
            var sides = new StringBuilder();
            for (var side : Direction.values()) {
                var next = level.getBlockState(at.relative(side));
                sides.append(' ').append(side.getName()).append('=').append(next.isAir() ? "air" : next.getFluidState().isEmpty() ? "rock" : "WATER");
            }
            Olympus.LOG.info("LAB_CUT turn={} t={} cell={} now={} feet={}{}", turn, age, at.subtract(cell()).toShortString(), state.isAir() ? "air" : "WATER",
                    feet.subtract(cell()).toShortString(), sides);
        }
    }

    /** Water under the bottom of the lake. */
    private int in(ServerLevel level) {
        int count = 0;
        for (var at : BlockPos.betweenClosed(cell().offset(-WIDE, -2, -WIDE), cell().offset(WIDE, bottom() - 1, WIDE))) if (!level.getFluidState(at).isEmpty()) count++;
        return count;
    }

    private void rock(ServerLevel level) {
        for (int x = -WIDE - 8; x <= WIDE + 8; x += 8) for (int z = -WIDE - 8; z <= WIDE + 8; z += 8) level.getChunkAt(cell().offset(x, 0, z));
        for (int x = -WIDE; x <= WIDE; x++) for (int z = -WIDE; z <= WIDE; z++) for (int y = -3; y <= HIGH; y++) {
            boolean lake = y >= bottom() && y < bottom() + 4 && x <= 2 && x > -WIDE && Math.abs(z) < WIDE;
            set(level, x, y, z, lake ? Blocks.WATER.defaultBlockState() : Blocks.STONE.defaultBlockState());
        }
        for (int x = 0; x <= 2; x++) for (int y = 0; y <= 1; y++) set(level, x, y, 0, Blocks.AIR.defaultBlockState());
    }

    private void set(ServerLevel level, int x, int y, int z, BlockState state) { level.setBlock(cell().offset(x, y, z), state, 2 | 16); }
}
