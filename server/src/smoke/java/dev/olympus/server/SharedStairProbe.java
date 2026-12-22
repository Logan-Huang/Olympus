package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable phase 25. A second miner must walk a reported route, then notice a missing stair. */
final class SharedStairProbe {
    private static final BlockPos START = new BlockPos(24, 56, 12);
    private final MineTrail witness = new MineTrail();
    private final MineRoutes routes = new MineRoutes();
    private MineTrail trail = new MineTrail();
    private Skill walk;
    private Prospect iron;
    private int ticks, round, resume;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null) return false;
        if (ticks++ == 0) {
            command.accept("mode Hades manual");
            command.accept("spawn Orion");
            server.tickRateManager().setTickRate(160);
        }
        var guide = (EntityPlayerMPFake) server.getPlayerList().getPlayerByName("AI.Orion");
        if (guide == null) return false;
        var level = server.overworld();
        if (round == 0) {
            command.accept("mode Orion manual");
            for (int i = 0; i <= 42; i++) {
                var at = START.east(i).below(i);
                level.setBlock(at.below(), Blocks.STONE.defaultBlockState(), 2);
                for (int j = 0; j <= 3; j++) level.setBlock(at.above(j), Blocks.AIR.defaultBlockState(), 2);
                if (i <= 40) witness.record(at);
            }
            guide.snapTo(Vec3.atBottomCenterOf(START.east(40).below(40)), 0, 0);
            guide.connection.resetPosition();
            routes.report(guide, witness);
            guide.snapTo(Vec3.atBottomCenterOf(START.east(42).below(42)), 0, 0);
            guide.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.STONE_PICKAXE));
            round = 1;
        }
        if (ticks < resume) return false;
        if (iron != null) {
            var result = Solo.tick(iron, p);
            if (result == Skill.Outcome.RUNNING) return false;
            iron.stop(p);
            if (result != Skill.Outcome.FAILED || p.getBlockY() != 16 || !iron.detail().contains("deeper stair")
                    || !trail.avoidReturn(p.blockPosition(), net.minecraft.core.Direction.EAST))
                throw new AssertionError("Iron miner followed the deeper stair at " + p.blockPosition() + " " + iron.detail());
            iron = null;
            level.setBlock(START.east(7).below(8), Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(START.east(7).below(9), Blocks.AIR.defaultBlockState(), 2);
            trail = new MineTrail();
            resume = ticks + 420;
            round++;
            walk = null;
            return false;
        }
        if (round == 1 || round == 3) {
            p.snapTo(Vec3.atBottomCenterOf(START), 0, 0);
            p.connection.resetPosition();
            round++;
            return false;
        }
        if (walk == null) {
            if (!p.onGround()) return false;
            if (round == 2) {
                var bad = START.east(32).below(32);
                trail.blocked(bad, net.minecraft.core.Direction.EAST);
                if (routes.descend(p, StockProbe.tasks().claims(), trail, 16) != null)
                    throw new AssertionError("Shared descent reused an exhausted lower branch");
                if (routes.descend(p, StockProbe.tasks().claims(), trail, 28) == null)
                    throw new AssertionError("Rejection below the requested landing blocked a safe trip");
                trail.retry(bad, net.minecraft.core.Direction.EAST);
            }
            walk = routes.descend(p, StockProbe.tasks().claims(), trail, 16);
            if (walk == null) throw new AssertionError("No shared descent");
        }
        var result = Solo.tick(walk, p);
        if (result == Skill.Outcome.RUNNING) return false;
        walk.stop(p);
        if (p.getInventory().getItem(0).getDamageValue() != 0 || p.getHealth() < 20) throw new AssertionError("Damaged");
        if (round == 2) {
            if (result != Skill.Outcome.SUCCESS || trail.length() != 41 || p.getBlockY() != 16)
                throw new AssertionError("Descent stopped at " + p.blockPosition() + " " + walk.detail());
            iron = new Prospect(StockProbe.tasks(), net.minecraft.core.Direction.EAST, false, trail, Prospect.Goal.IRON);
            return false;
        }
        if (result != Skill.Outcome.FAILED || trail.length() != 7 || p.getBlockY() != 50)
            throw new AssertionError("Missed the gap at " + p.blockPosition() + " " + walk.detail());
        Olympus.LOG.info("SHARED_STAIRS ticks={} success=40 stoppedAtGap=7 cuts=0", ticks);
        return true;
    }
}
