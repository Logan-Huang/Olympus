package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstruct the ascent from (51,-14,147) before Hermes opened a stream. */
final class MineStreamProbe {
    private final BlockPos lip = new BlockPos(42, -5, 147);
    private int ticks, wet, dry;
    private boolean invited;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) { invited = true; command.accept("spawn Hermes"); }
        if (!(server.getPlayerList().getPlayerByName("AI.Hermes") instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(100);
            level.getChunkAt(lip);
            for (int n = 9; n >= -1; n--) for (int y = 0; y < (n < 0 ? 2 : 3); y++) {
                var at = lip.east(n).above(y - n);
                if (level.getFluidState(at).isEmpty()) level.setBlockAndUpdate(at, Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(lip).add(0.68, 0, 0));
            p.connection.resetPosition();
            var inv = p.getInventory();
            var pick = new ItemStack(Items.IRON_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 3);
            inv.setItem(0, pick);
            var spare = new ItemStack(Items.STONE_PICKAXE);
            spare.setDamageValue(spare.getMaxDamage() - 57);
            inv.setItem(1, spare);
            inv.setItem(2, new ItemStack(Items.COBBLESTONE, 16));
            p.setHealth(19);
            p.getFoodData().setFoodLevel(9);
            p.getFoodData().setSaturation(0);
        }
        if (ticks == 40) level.setBlockAndUpdate(lip.west().above(3), Blocks.AIR.defaultBlockState());
        if (p.isInWater()) wet++;
        // Without a job he would leave the stair before the water comes. From then on the watch is there, and the seal must come first.
        if (wet == 0) HoleWatch.clear();
        if (wet >= 140 && !p.isInLiquid() && p.onGround() && p.getBlockY() >= lip.getY()) {
            if (++dry >= 50 && p.getHealth() >= 19) {
                int blocks = p.getInventory().countItem(Items.COBBLESTONE);
                if (blocks != 15 || !level.getBlockState(lip.east().below()).is(Blocks.COBBLESTONE)
                        || p.getInventory().countItem(Items.IRON_PICKAXE) != 1
                        || p.getInventory().countItem(Items.STONE_PICKAXE) != 1)
                    throw new AssertionError("Check stream seal and remaining tools");
                Olympus.LOG.info("STREAM_DRY wet={} at={} rock={}", wet, p.position(), blocks);
                return true;
            }
        } else dry = 0;
        if (ticks > 1450) throw new AssertionError("Wet ticks " + wet + " at " + p.position());
        return false;
    }
}
