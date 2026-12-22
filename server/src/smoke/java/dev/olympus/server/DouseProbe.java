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
 * Phase 183, test-only setup. Hades is set alight for fifteen seconds on dry stone with a bucket of water in the pack.
 * He must put himself out within two seconds, take the water back and lose no more than four health. Then gravel comes
 * down beside his head, and he must step out of it. Last he
 * stands in a shaft that a lake runs into, and has to stop the leak with a stone or two.
 */
public final class DouseProbe {
    private int ticks, out = -1, settle, free = -1, flood;
    private boolean wet;
    private BlockPos start;
    private float lowest = 20;

    public boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Hades");
        if (p == null || ticks == 0 && !p.onGround()) return false;
        var level = p.level();
        if (++ticks == 1) {
            start = p.blockPosition();
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) for (int y = -1; y <= 3; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), (y < 0 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.WATER_BUCKET));
            p.getInventory().add(new ItemStack(Items.BREAD, 8));
            p.snapTo(Vec3.atBottomCenterOf(start), -90, 0);
            p.connection.resetPosition();
        }
        if (ticks == 20) p.igniteForSeconds(15);
        lowest = Math.min(lowest, p.getHealth());
        require(p.isAlive(), "Burned to death with water in the pack");
        if (ticks < 25) return false;
        if (out < 0 && !p.isOnFire()) out = ticks;
        require(out >= 0 || ticks < 60, "Still burning after two seconds");
        if (ticks < 140) return false;
        if (flood > 0) return flooded(level, p);
        if (settle > 0) return buried(level, p);
        int bucket = p.getInventory().countItem(Items.WATER_BUCKET);
        LoggerFactory.getLogger("olympus-test").info("DOUSE out={} lowest={} buckets={}", out - 20, lowest, bucket);
        require(bucket == 1, "The water stayed behind");
        require(lowest >= 16, "Lost " + (20 - lowest) + " health");
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++)
            require(level.getBlockState(start.offset(x, 0, z)).isAir(), "Something is left at " + x + ", " + z);
        return buried(level, p);
    }

    /** Gravel lands in the next cell while the head leans over the edge of it: neither the eyes nor the feet are inside. */
    private boolean buried(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (settle++ == 0) {
            p.setHealth(20);
            p.snapTo(start.getX() + 0.5, start.getY(), start.getZ() + 0.97, 0, 0);
            p.connection.resetPosition();
            for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(start.offset(0, y, 1), Blocks.GRAVEL.defaultBlockState());
            require(p.isInWall(), "The head is not against the gravel");
            return false;
        }
        if (free < 0 && !p.isInWall()) free = settle;
        if (settle < 40) return false;
        LoggerFactory.getLogger("olympus-test").info("BURIED free={} health={}", free, p.getHealth());
        require(free > 0 && p.getHealth() >= 17, "Still stuck in the gravel, health " + p.getHealth());
        return flooded(level, p);
    }

    /** A shaft in solid rock. A wall at head height has just been cut, and there is a lake behind it. */
    private boolean flooded(net.minecraft.server.level.ServerLevel level, net.minecraft.server.level.ServerPlayer p) {
        if (flood++ == 0) {
            for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = -1; y <= 6; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.STONE.defaultBlockState());
            for (int y = 0; y <= 2; y++) level.setBlockAndUpdate(start.offset(0, y, 0), Blocks.AIR.defaultBlockState());
            for (int x = -4; x <= -2; x++) for (int z = -2; z <= 2; z++) for (int y = 1; y <= 2; y++)
                level.setBlockAndUpdate(start.offset(x, y, z), Blocks.WATER.defaultBlockState());
            p.setHealth(20);
            p.getInventory().add(new ItemStack(Items.COBBLESTONE, 16));
            p.snapTo(Vec3.atBottomCenterOf(start), 90, 0);
            p.connection.resetPosition();
            level.setBlockAndUpdate(start.offset(-1, 1, 0), Blocks.AIR.defaultBlockState());
            return false;
        }
        wet |= p.isInWater();
        if (flood < 400) return false;
        int stones = 16 - p.getInventory().countItem(Items.COBBLESTONE);
        LoggerFactory.getLogger("olympus-test").info("FLOODED wet={} still={} stones={} health={}", wet, p.isInWater(), stones, p.getHealth());
        require(wet, "The water never reached the shaft");
        require(!p.isInWater() && level.getFluidState(start).isEmpty(), "The shaft is still flooded");
        require(stones >= 1 && stones <= 4 && p.getHealth() >= 19, "Used " + stones + " stones, health " + p.getHealth());
        return true;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
