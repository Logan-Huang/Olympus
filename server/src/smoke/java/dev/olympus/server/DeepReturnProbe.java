package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.function.Consumer;

/** The surface is within the timber radius, but the diagonal home is over 128.
 * Two blind bends and a last flight away from home cross the 64-step limit. */
final class DeepReturnProbe {
    private static final BlockPos START = new BlockPos(80, 1, 0);
    private static final BlockPos HOME = new BlockPos(-10, 94, 20);
    private static final BlockPos GAP = START.west(6).above(5);
    private static final boolean BROKEN = Boolean.getBoolean("olympus.test.brokenStair");
    private static final boolean UPPER = Boolean.getBoolean("olympus.test.upperStair");
    private static final boolean GEM = Boolean.getBoolean("olympus.test.gemReturn");
    private static final String NAME = GEM ? "Hades" : "Apollo";
    private static final BlockPos LANDING = new BlockPos(21, 76, 17);
    private int ticks, peak, settled;
    private boolean invited, turn;

    private static void mine(ServerLevel level) {
        if (START.distSqr(HOME) <= 128 * 128) throw new AssertionError("Need a diagonal beyond 128 blocks");
        for (int x = -16; x <= 83; x++) for (int z = -3; z <= 27; z++)
            level.setBlock(new BlockPos(x, LoadedReturnProbe.surface(x) - 1, z), Blocks.STONE.defaultBlockState(), 2);
        var stairs = new ArrayList<BlockPos>();
        for (int i = 0; i <= 58; i++) stairs.add(START.west(i).above(i));
        for (int z = 0; z <= 20; z++) stairs.add(new BlockPos(21, 59 + z, z));
        for (int i = 0; i <= 20; i++) stairs.add(new BlockPos(21 + i, 79 + i, 21));
        LoadedReturnProbe.carve(level, stairs);
        if (BROKEN) level.setBlock(GAP, Blocks.AIR.defaultBlockState(), 2);
        if (UPPER) level.setBlock(LANDING.south(), Blocks.AIR.defaultBlockState(), 2);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn " + NAME);
        }
        var player = server.getPlayerList().getPlayerByName("AI." + NAME);
        if (player == null) return false;
        var bag = player.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(80);
            mine(server.overworld());
            player.snapTo(Vec3.atBottomCenterOf(UPPER && !BROKEN ? LANDING : START));
            player.connection.resetPosition();
            player.setHealth(10.5f);
            player.getFoodData().setFoodLevel(10);
            player.getFoodData().setSaturation(0);
            bag.setItem(0, new ItemStack(Items.BIRCH_LOG, 6));
            bag.setItem(1, new ItemStack(Items.OAK_LOG, 4));
            bag.setItem(2, new ItemStack(Items.BIRCH_PLANKS, 4));
            bag.setItem(3, new ItemStack(Items.OAK_PLANKS, 53));
            bag.setItem(4, new ItemStack(Items.DIRT, 33));
            bag.setItem(5, new ItemStack(GEM ? Items.IRON_PICKAXE : Items.WOODEN_PICKAXE));
            if (GEM) {
                bag.setItem(6, new ItemStack(Items.DIAMOND));
                for (int i = 7; i < 12; i++) bag.setItem(i, new ItemStack(Items.COBBLESTONE,64));
                for (int i = 12; i < 32; i++) bag.setItem(i, new ItemStack(Items.COBBLED_DEEPSLATE,64));
            }
        }
        if (ticks == 20) command.accept("mode " + NAME + " civilization");
        if (ticks % 200 == 0) command.accept("inspect " + NAME);
        if (ticks > 2600 || !player.isAlive() || player.getHealth() < 10.5f
                || bag.countItem(Items.OAK_LOG) != 4 || bag.countItem(Items.BIRCH_LOG) != 6
                || bag.countItem(Items.OAK_PLANKS) != 53 || bag.countItem(Items.BIRCH_PLANKS) != 4
                || bag.countItem(Items.DIRT) != 33 - (BROKEN && server.overworld().getBlockState(GAP).is(Blocks.DIRT) ? 1 : 0)
                        - (UPPER && server.overworld().getBlockState(LANDING.south()).is(Blocks.DIRT) ? 1 : 0)
                || GEM && bag.countItem(Items.DIAMOND) != 1
                || !bag.getItem(5).is(GEM ? Items.IRON_PICKAXE : Items.WOODEN_PICKAXE)
                || bag.getItem(5).getDamageValue() != 0)
            throw new AssertionError("Lost the deep return route or its stock at " + player.position());
        if (!player.onGround()) return false;
        if (player.getBlockY() < (peak < 99 ? peak - 1 : HOME.getY() - 1))
            throw new AssertionError("Walked back underground at " + player.position());
        peak = Math.max(peak, player.getBlockY());
        turn |= player.blockPosition().equals(new BlockPos(21, 79, 21));
        if (player.position().distanceToSqr(Vec3.atBottomCenterOf(HOME)) > 64
                || player.getDeltaMovement().horizontalDistance() > 0.025) {
            settled = 0;
            return false;
        }
        if (++settled < 8) return false;
        if (!turn || peak < 99) throw new AssertionError("Missed the final flight");
        if (BROKEN && !server.overworld().getBlockState(GAP).is(Blocks.DIRT)) throw new AssertionError("Missing repair");
        if (UPPER && !server.overworld().getBlockState(LANDING.south()).is(Blocks.DIRT)) throw new AssertionError("Missing upper repair");
        Olympus.LOG.info("DEEP_RETURN ticks={} start={} peak={} at={} logs=10 boards=57 support={} hp={} food={}",
                ticks, UPPER && !BROKEN ? LANDING.getY() : START.getY(), peak, player.blockPosition(),
                (BROKEN ? 1 : 0) + (UPPER ? 1 : 0), player.getHealth(), player.getFoodData().getFoodLevel());
        return true;
    }
}
