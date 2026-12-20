package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

/**
 * Phase 227, test-only setup. Hades stands on a sealed stone block with a stone pickaxe, so Civilization
 * sends him along an eastward working face. A lava source is hidden at foot level two blocks ahead of the
 * third stance, so an ordinary cut opens it beside the miner, as before the live Poseidon death.
 * The miner must never touch the lava, never burn and still be alive and healthy well after it is open.
 */
public final class LavaFaceProbe {
    private int ticks, opened = -1;
    private BlockPos start, lava;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        if (++ticks == 1) {
            start = new BlockPos(p.getBlockX(), -41, p.getBlockZ());
            for (int x = -6; x <= 14; x++) for (int z = -6; z <= 6; z++) for (int y = -10; y <= 4; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), (x == 0 && z == 0 && (y == 0 || y == 1)
                        ? Blocks.AIR : Blocks.STONE).defaultBlockState());
            // A stone pick works level at this depth. From (3, 0) the foot-level cut at (4, 0) opens this
            // hidden source one block beyond the new opening, as Poseidon's last cut did in the live run.
            lava = start.offset(5, 0, 0);
            level.setBlockAndUpdate(lava, Blocks.LAVA.defaultBlockState());
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().add(new ItemStack(Items.OAK_PLANKS, 16));
            p.getInventory().add(new ItemStack(Items.BREAD, 8));
            p.snapTo(Vec3.atBottomCenterOf(start), -90, 0);
            p.connection.resetPosition();
            server.tickRateManager().setTickRate(60);
        }
        if (ticks == 15) command.accept("mode Hades civilization");
        require(p.isAlive(), "Miner died near the lava pocket");
        require(!p.isInLava(), "Miner touched lava at " + p.blockPosition().toShortString());
        require(!p.isOnFire(), "Miner caught fire at " + p.blockPosition().toShortString());
        if (opened < 0) {
            for (var side : net.minecraft.core.Direction.values()) {
                var near = lava.relative(side);
                if (!level.getBlockState(near).isAir() && !level.getBlockState(near).is(Blocks.LAVA)) continue;
                opened = ticks;
                LoggerFactory.getLogger("olympus-test").info("LAVAFACE opened tick={} miner={} health={}", ticks,
                        p.blockPosition().subtract(start).toShortString(), p.getHealth());
                break;
            }
            require(ticks < 4000, "Miner never reached the hidden lava pocket");
            return false;
        }
        if (ticks - opened < 600) return false;
        require(p.getHealth() >= 14, "Miner was hurt: " + p.getHealth());
        LoggerFactory.getLogger("olympus-test").info("LAVAFACE passed tick={} openedAt={} miner={} health={}", ticks,
                opened, p.blockPosition().subtract(start).toShortString(), p.getHealth());
        return true;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
