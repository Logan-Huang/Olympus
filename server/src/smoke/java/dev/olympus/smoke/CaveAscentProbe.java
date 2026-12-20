package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

final class CaveAscentProbe {
    private final boolean sideExit = Boolean.getBoolean("olympus.test.sideExit");
    private BlockPos base;
    private int ticks;
    private int last;
    private boolean wood;
    private boolean deep;
    private boolean reused;

    boolean tick(ServerPlayer p, Consumer<String> command) {
        var level = p.level();
        var inv = p.getInventory();
        check(++ticks < 5200 && p.isAlive(), "Ascent stalled at " + p.blockPosition());
        if (ticks == 1) {
            level.getServer().tickRateManager().setTickRate(100);
            base = deep ? base.south(12).atY(27) : p.blockPosition().atY(44);
            int rise = 71 - base.getY();
            for (int x = deep ? -6 : -2; x <= rise + 2; x++) for (int z = -2; z <= 2; z++) for (int y = deep ? -7 : -1; y < rise; y++) {
                if (!deep && x < 1 && x >= -1 && Math.abs(z) <= 1 && y >= 0 && y < 3) continue;
                // A 17-tread existing mine entrance, with another six treads leading downhill.
                if (deep && x <= 17 && (z == 0 || x == 17 && Math.abs(z) == 1) && y >= x && y < x + 3) continue;
                level.setBlockAndUpdate(base.offset(x, y, z), Blocks.STONE.defaultBlockState());
            }
            if (sideExit) {
                // A three-block horizontal gallery leads sideways to a natural stair.
                // The wall toward home is solid, including at eye height.
                for (int x = -2; x <= 2; x++) for (int z = -2; z <= 9; z++) for (int y = -1; y <= 11; y++) {
                    int height = Math.max(0, z - 3);
                    boolean corridor = x == 0 && z >= 0 && y >= height && (y < height + 4 || z >= 6);
                    level.setBlockAndUpdate(base.offset(x, y, z), corridor ? Blocks.AIR.defaultBlockState() : Blocks.STONE.defaultBlockState());
                }
            }
            p.snapTo(Vec3.atBottomCenterOf(base.offset(deep ? 26 : 27, rise, 0)));
            p.connection.resetPosition();
        }
        if (ticks == 12) {
            command.accept("sethome Atlas");
            p.snapTo(Vec3.atBottomCenterOf(base));
            p.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.BIRCH_LOG, deep ? 11 : 12));
            inv.setItem(8, new ItemStack(Items.BIRCH_PLANKS, deep ? 18 : 16));
            if (deep) inv.setItem(7, new ItemStack(Items.STICK, 4));
            command.accept("mode Atlas civilization");
        }
        if (ticks < 20 || !p.onGround()) return false;
        if (sideExit) {
            check(ticks < 550 && inv.countItem(Items.COBBLESTONE) == 0 && inv.countItem(Items.BIRCH_PLANKS) == 16
                    && inv.countItem(Items.BIRCH_LOG) == 12 && inv.countItem(Items.WOODEN_PICKAXE) == 0
                    && level.getBlockState(base.east().above()).is(Blocks.STONE), "Walkable gallery bypassed at " + p.blockPosition());
            if (p.getBlockY() < base.getY() + 3) return false;
            check(p.getBlockZ() >= base.getZ() + 6 && p.getHealth() == 20, "lost the stair");
            LoggerFactory.getLogger("olympus-test").info("SIDE_EXIT rise=3 cuts=0 ticks={}", ticks);
            return true;
        }
        if (deep && !reused) {
            check(p.getBlockY() >= base.getY(), "Worker walked deeper into the mine");
            check(inv.countItem(Items.BIRCH_PLANKS) == 18 && inv.countItem(Items.COBBLESTONE) == 0
                    && inv.countItem(Items.WOODEN_PICKAXE) == 0, "Opened another stair before using existing treads");
            reused = p.getBlockY() == 44;
        }
        wood |= inv.countItem(Items.WOODEN_PICKAXE) == 1 && inv.countItem(Items.CRAFTING_TABLE) == 1;
        if (last != p.getBlockY() || ticks % 200 == 0) {
            last = p.getBlockY();
            LoggerFactory.getLogger("olympus-test").info("ASCENT tick={} at={} pick={} stone={}", ticks,
                    p.blockPosition(), wood, inv.countItem(Items.COBBLESTONE));
        }
        if (last < 71) return false;
        check(wood && p.getHealth() == p.getMaxHealth() && inv.countItem(Items.CRAFTING_TABLE) == 1
                && inv.countItem(Items.STONE_PICKAXE) == 1, "Lost bench or missing upgrade");
        int lane = p.getBlockZ() - base.getZ();
        int rise = 71 - base.getY();
        check(Math.abs(lane) <= 1 && p.getBlockX() == base.getX() + rise, "Escaped outside the staircase");
        for (int x = 1; x < rise; x++) {
            // The original flight is always centred. The two workbench alcoves at
            // the 17th tread allow the new flight to start one block to either side.
            int actual = deep && x <= 17 ? 0 : lane;
            check(level.getBlockState(base.offset(x, x - 1, actual)).is(Blocks.STONE), "Destroyed stair footing");
            check(level.getBlockState(base.offset(x, x, actual)).isAir(), "Missing stair");
            if (deep && x == 17) check(level.getBlockState(base.offset(x, x - 1, lane)).is(Blocks.STONE)
                    && level.getBlockState(base.offset(x, x, lane)).isAir(), "Blocked workshop landing");
        }
        LoggerFactory.getLogger("olympus-test").info("CAVE_ASCENT height={} reused={} wood=true stone=true packed=true ticks={}",
                rise, reused ? 17 : 0, ticks);
        if (deep) {
            check(reused, "Missed old staircase");
            return true;
        }
        command.accept("stop");
        command.accept("resume");
        command.accept("mode Atlas manual");
        inv.clearContent();
        last = ticks = 0;
        wood = false;
        deep = true;
        return false;
    }
}
