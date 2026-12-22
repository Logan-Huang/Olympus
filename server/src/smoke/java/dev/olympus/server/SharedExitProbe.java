package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** A reported staircase is behind the miner, away from the settlement.
 * The route must traverse the blind bend without a pick or any new cuts. */
final class SharedExitProbe {
    private int tick;
    private Skill route;
    boolean selected() { return "sharedExit".equals(System.getProperty("olympus.test.shaftReturn")); }

    private static void verifyReports(BlockPos here) {
        var first = new Agent("Iris", "Iris");
        var second = new Agent("Atlas", "Atlas");
        var map = new StairMemory();
        var bend = here.east();
        var steps = java.util.List.of(bend, bend.north().above(), bend.north(2).above(2), bend.north(3).above(3));
        var none = java.util.Set.<BlockPos>of();
        map.observe(first, here, 1);
        for (int i = 3; i >= 0; i--) map.observe(second, steps.get(i), 40 - i * 6);
        map.observe(first, bend, 50);
        if (!map.climb(here, none).isEmpty()) throw new AssertionError("Unwitnessed connection");
        map.observe(first, here, 56);
        if (!java.util.List.copyOf(map.climb(here, none)).equals(steps)
                || !map.climb(here, java.util.Set.of(bend)).isEmpty()) throw new AssertionError("Stair route");
        map.blocked(bend, steps.get(1));
        if (!map.climb(here, none).isEmpty()) throw new AssertionError("Blocked turn reused");
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (tick == 0) { command.accept("spawn Hades"); tick++; }
        if (!(server.getPlayerList().getPlayerByName("AI.Hades") instanceof EntityPlayerMPFake p)) return false;
        // The independent protected ceiling fixture is at Y -55.
        var start = new BlockPos(45, -48, 45);
        var turn = start.west(12);
        var tasks = StockProbe.tasks();
        if (++tick == 2) {
            verifyReports(start);
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            for (int x = 1; x <= 4; x++) for (int z = 2; z <= 3; z++) level.setChunkForced(x, z, true);
            for (var at : BlockPos.betweenClosed(turn.offset(-1, -1, -1), start.offset(8, 7, 5)))
                level.setBlock(at, Blocks.DEEPSLATE.defaultBlockState(), 2);
            var witness = new Agent("Iris", "Iris");
            for (int i = -7; i <= 16; i++) {
                var feet = i <= 12 ? start.west(i) : turn.south(i - 12).above(i - 12);
                for (int dy = 0; dy < 3; dy++) level.setBlock(feet.above(dy), Blocks.AIR.defaultBlockState(), 2);
                if (i >= 0) tasks.stairs.observe(witness, feet, 5 * i);
            }
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
        }
        if (tick < 30) return false;
        if (route == null) route = LoadedReturn.passage(tasks, start.east(32).atY(103), true);
        if (p.onGround() && p.getBlockY() >= start.getY() + 3) {
            route.stop(p);
            if (!p.getInventory().isEmpty()) throw new AssertionError("Unexpected drops on the shared flight");
            Olympus.LOG.info("SHARED_EXIT tick={} at={}", tick, p.position());
            return true;
        }
        if (p.getBlockX() > start.getX() || tick > 550 || Solo.tick(route, p) != Skill.Outcome.RUNNING)
            throw new AssertionError("Missed reported turn at " + p.position() + " " + route.detail());
        return false;
    }
}
