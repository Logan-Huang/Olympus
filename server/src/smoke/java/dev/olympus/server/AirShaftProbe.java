package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Up a flooded shaft with a roof over the water. A miner had cut into such a shaft on the way home, swam up 25 blocks and was held under the roof by the reflex
 * that swims up, until it drowned with a pickaxe and 167 stones in the pack. Shafts of 24 blocks with a roof two blocks thick, five of each kind: with a pickaxe
 * and stones, with a pickaxe alone, with nothing, under a roof of earth, and with an opening beside the roof. The first three have come up from a passage at the
 * foot, the others do not know where they came from. Everybody has to live. {@code -PlabReport=true} prints the numbers without judging them.
 */
public final class AirShaftProbe implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int HIGH = 24, TIME = 1_500;
    /** Whoever is set down in a far chunk is not in the water for the game until that chunk is loaded by its own ticket. */
    private static final int LOADING = 300;
    private static final List<String> KINDS = List.of("stones", "pickaxe", "nothing", "earth", "beside");

    private static final class Run {
        final Agent agent;
        final String kind;
        final BlockPos foot;
        int air = -1, out = -1, dead = -1, least = 300;
        float health = 20;
        Run(Agent agent, String kind, BlockPos foot) { this.agent = agent; this.kind = kind; this.foot = foot; }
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
            for (var slot : Roster.SLOTS) {
                command.accept("mode " + slot + " manual");
                command.accept("combat " + slot + " false");
                int i = runs.size();
                var run = new Run(new Agent(slot, slot), KINDS.get(i % KINDS.size()), new BlockPos(200 + 48 * i, SiteStage.FLOOR, 40));
                build(server.overworld(), run);
                var p = SiteStage.player(server, run.agent);
                SiteStage.kit(p, switch (run.kind) {
                    case "stones" -> Map.of("cobblestone", 32, "stone_pickaxe", 1);
                    case "pickaxe" -> Map.of("stone_pickaxe", 1);
                    default -> Map.of();
                });
                SiteStage.put(p, run.foot.west());
                runs.add(run);
            }
            return false;
        }
        // The fixture lifts them through the water a block a tick. From there on they are on their own.
        if (++age <= LOADING + HIGH - 1) {
            int up = Math.min(age - LOADING, HIGH - 1) - 1;
            for (var run : runs) {
                if (age < LOADING) SiteStage.put(SiteStage.player(server, run.agent), known(run) ? run.foot.west(9) : run.foot.offset(0, HIGH + 2, 0));
                else if (up >= 0 && (known(run) || up == HIGH - 2)) SiteStage.put(SiteStage.player(server, run.agent), run.foot.above(up));
                else if (known(run)) SiteStage.put(SiteStage.player(server, run.agent), run.foot.west());
            }
            return false;
        }
        int now = age - LOADING - HIGH + 1;
        for (var run : runs) watch(server, run, now);
        if (now < TIME && runs.stream().anyMatch(r -> r.dead < 0 && r.out < 0)) return false;
        int lost = 0;
        for (var run : runs) {
            if (run.dead >= 0 || run.air < 0) lost++;
            LOG.info("LAB_RESULT who={} kind={} air={} out={} dead={} leastAir={} health={}", run.agent.alias(), run.kind, run.air, run.out, run.dead, run.least, run.health);
        }
        LOG.info("LAB_RESULT all alive={}/{}", runs.size() - lost, runs.size());
        SiteStage.check(REPORT || lost == 0, lost + " of " + runs.size() + " drowned");
        return true;
    }

    private static boolean known(Run run) { return !run.kind.equals("earth") && !run.kind.equals("beside"); }

    private static void watch(MinecraftServer server, Run run, int now) {
        if (run.dead >= 0 || run.out >= 0) return;
        var p = SiteStage.player(server, run.agent);
        if (p == null || p.isDeadOrDying()) {
            run.dead = now;
            run.health = 0;
            return;
        }
        run.least = Math.min(run.least, p.getAirSupply());
        run.health = Math.min(run.health, p.getHealth());
        // One breath is not enough. Two seconds in the air are.
        if (p.isUnderWater()) run.air = -1;
        else if (run.air < 0) run.air = now;
        if (p.onGround() && !p.isInWater() && run.air >= 0 && now - run.air > 40) run.out = now;
    }

    private static void build(ServerLevel level, Run run) {
        var foot = run.foot;
        fill(level, foot.offset(-12, -1, -3), foot.offset(4, HIGH + 1, 3), Blocks.STONE);
        if (run.kind.equals("earth")) fill(level, foot.above(HIGH), foot.above(HIGH + 1), Blocks.DIRT);
        // Where it has come from. The water runs out into it, and its end is dry.
        if (known(run)) fill(level, foot.offset(-11, 0, 0), foot.offset(-1, 1, 0), Blocks.AIR);
        if (run.kind.equals("beside")) {
            fill(level, foot.offset(1, HIGH - 3, 0), foot.offset(2, HIGH - 1, 0), Blocks.WATER);
            fill(level, foot.offset(2, HIGH, 0), foot.offset(2, HIGH + 1, 0), Blocks.AIR);
        }
        fill(level, foot, foot.above(HIGH - 1), Blocks.WATER);
    }

    private static void fill(ServerLevel level, BlockPos from, BlockPos to, Block block) {
        for (var at : BlockPos.betweenClosed(from, to)) {
            level.getChunk(at.getX() >> 4, at.getZ() >> 4);
            level.setBlock(at.immutable(), block.defaultBlockState(), block == Blocks.WATER ? 3 : 2 | 16);
        }
    }
}
