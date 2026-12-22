package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Disposable return over the last visible stone treads, a three-block
 * vertical bank and a long dry approach to the recorded settlement. */
final class ForestReturnProbe {
    private static final BlockPos START = new BlockPos(36, 75, 128);
    private static final BlockPos BANK = START.north(3).above(3);
    private static final BlockPos HOME = new BlockPos(-10, 94, 20);
    private static final boolean VALLEY = Boolean.getBoolean("olympus.test.forestValley");
    private boolean crossed;
    private int ticks, highest, settled;
    private boolean invited, onStairs;

    private static void hollow(ServerLevel level) {
        for (int z = 10; z <= 111; ++z)
            for (int x = -18; x <= 44; ++x)
                level.setBlock(new BlockPos(x, 93 - (VALLEY ? Math.max(0, 12 - Math.abs(z - 65) / 2) : 0), z),
                        Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        for (int i = -3; i <= 16; ++i) {
            int rise = i > 3 ? i + 2 : i;
            var top = START.north(i).above(rise);
            for (int j = -3; j < 0; ++j)
                level.setBlock(top.above(j), Blocks.STONE.defaultBlockState(), 2);
            for (int side : new int[]{-1, 1}) for (int j = -1; j <= 5; ++j)
                level.setBlock(top.offset(side, j, 0), Blocks.STONE.defaultBlockState(), 2);
            if (i < 2) level.setBlock(top.above(3), Blocks.STONE.defaultBlockState(), 2);
        }
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Athena");
        }
        var p = server.getPlayerList().getPlayerByName("AI.Athena");
        if (p == null) return false;
        var pack = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            hollow(server.overworld());
            if (!pack.isEmpty()) throw new AssertionError("Expected fresh worker");
            p.snapTo(Vec3.atBottomCenterOf(START).add(0, 0, 0.095));
            p.connection.resetPosition();
            pack.setItem(0, new ItemStack(Items.OAK_LOG, 16));
            pack.setItem(1, new ItemStack(Items.OAK_PLANKS, 36));
            pack.setItem(2, new ItemStack(Items.BIRCH_PLANKS, 13));
            pack.setItem(3, new ItemStack(Items.DIRT, 26));
            pack.setItem(4, new ItemStack(Items.COBBLESTONE, 20));
        }
        if (ticks == 20) command.accept("mode Athena civilization");
        if (ticks > 2050 || !p.isAlive() || p.getHealth() != 20)
            throw new AssertionError("Unfinished return " + p.position());
        if (ticks % 100 == 0) Olympus.LOG.info("FOREST_RETURN at={} ticks={} left={}",
                p.blockPosition().toShortString(), ticks, pack.countItem(Items.DIRT));
        if (p.onGround()) {
            if (VALLEY && p.getBlockZ() >= 64 && p.getBlockZ() <= 66 && p.getBlockY() == 82) crossed = true;
            if ((!VALLEY || p.getBlockZ() > 90) && p.getBlockY() < highest)
                throw new AssertionError("Descended from Y" + highest + " to " + p.position());
            highest = p.getBlockY();
            onStairs |= p.blockPosition().equals(START.above().north());
        }
        if (!p.onGround() || p.position().distanceToSqr(Vec3.atBottomCenterOf(HOME)) > 8 * 8
                || p.getDeltaMovement().horizontalDistance() > 0.025) {
            settled = 0;
            return false;
        }
        if (++settled < 8) return false;
        if (VALLEY && !crossed) throw new AssertionError("Did not cross the valley");
        if (!onStairs || highest != HOME.getY() || pack.countItem(Items.OAK_LOG) != 16
                || pack.countItem(Items.OAK_PLANKS) != 36 || pack.countItem(Items.BIRCH_PLANKS) != 13
                || pack.countItem(Items.COBBLESTONE) != 20 || pack.countItem(Items.DIRT) != 24
                || !server.overworld().getBlockState(BANK).is(Blocks.DIRT)
                || !server.overworld().getBlockState(BANK.above()).is(Blocks.DIRT))
            throw new AssertionError("Wrong support cost, lost timber or missed stairs");
        Olympus.LOG.info("FOREST_RETURN home={} paid=2 logs=16 boards=49 rise=19 ticks={}", p.position(), ticks);
        return true;
    }
}
