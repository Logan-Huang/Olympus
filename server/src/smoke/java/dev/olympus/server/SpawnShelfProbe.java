package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable replay of the empty-handed landing after Ares's death.
 * Only position the fresh player. Leave the generated hillside and spawn rules untouched. */
final class SpawnShelfProbe {
    private static final BlockPos START = new BlockPos(-11, 95, -9);
    private boolean invited;
    private int ticks;
    private float lowestHealth = 20;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Ares");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Ares") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            server.overworld().getChunkAt(START);
            if (!p.getInventory().isEmpty() || !p.level().getBlockState(START).isAir()
                    || !p.level().getBlockState(START.above()).isAir()
                    || !p.level().getBlockState(START.below()).isSolidRender())
                throw new AssertionError("Changed generated landing " + p.level().getBlockState(START.below())
                        + " feet=" + p.level().getBlockState(START) + " head=" + p.level().getBlockState(START.above()));
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
        }
        if (ticks == 25) {
            if (!p.onGround() || !START.equals(p.blockPosition()) || !p.getInventory().isEmpty()
                    || !server.isUnderSpawnProtection(p.level(), START, p) || !Protection.canWalk(p, START))
                throw new AssertionError("Expected empty pack and walking-only access at spawn");
            command.accept("mode Ares civilization");
        }
        lowestHealth = Math.min(lowestHealth, p.getHealth());
        if (ticks >= 1400 || !p.isAlive() || lowestHealth < 19 || p.isOnFire() || p.isInLava())
            throw new AssertionError("Ares stranded or injured at " + p.position() + " hp=" + p.getHealth());
        if (!p.onGround() || p.position().subtract(Vec3.atBottomCenterOf(START)).horizontalDistanceSqr() < 8 * 8)
            return false;
        Olympus.LOG.info("SPAWN_SHELF escaped={} ticks={} minHp={} hp={}", p.blockPosition(), ticks, lowestHealth, p.getHealth());
        return true;
    }
}
