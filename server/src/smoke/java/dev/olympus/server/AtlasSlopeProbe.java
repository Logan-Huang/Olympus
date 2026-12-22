package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** An interrupted gatherer arrived here while the house was still unfinished. */
final class AtlasSlopeProbe {
    private final RecoverySearch search = new RecoverySearch();
    private final BlockPos start = new BlockPos(11, 110, -30);
    private int ticks;

    boolean tick(MinecraftServer server) {
        if (!(server.getPlayerList().getPlayerByName("AI.Atlas") instanceof EntityPlayerMPFake p)) return false;
        var tasks = StockProbe.tasks();
        var level = p.level();
        if (++ticks == 1) {
            if (!tasks.settlement.completed().isEmpty()) throw new AssertionError("Unexpected house");
            server.tickRateManager().setTickRate(120);
            level.getChunkAt(start);
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            var pack = p.getInventory();
            pack.setItem(0, new ItemStack(Items.OAK_PLANKS, 22));
            pack.setItem(1, new ItemStack(Items.STICK, 2));
            pack.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            p.setHealth(4.0464993F);
            p.getFoodData().setFoodLevel(17);
            if (!level.getBlockState(start.below()).is(Blocks.GRASS_BLOCK))
                throw new AssertionError("Expected the original grassy ridge");
        }
        if (!p.isAlive() || p.getHealth() < 4.0464993F) throw new AssertionError("Injury at " + p.position());
        if (ticks < 20) return false;
        search.tick(p, tasks, tasks.settlement, false, ticks, ticks + 1000);
        if (ticks % 100 == 0)
            Olympus.LOG.info("ATLAS_STEP {} {} {} {}", ticks, p.position(), level.getBlockState(p.blockPosition().below()), search.detail());
        if (p.onGround() && p.getBlockY() <= start.getY() - 4 && p.blockPosition().atY(start.getY()).distSqr(start) >= 36
                && level.getBlockState(p.blockPosition().below()).is(Blocks.GRASS_BLOCK)) {
            search.stop(p);
            Olympus.LOG.info("ATLAS_EXIT {} {} {}", ticks, p.position(), level.getBlockState(p.blockPosition().below()));
            return true;
        }
        if (ticks > 1400) throw new AssertionError("Stranded at " + p.position());
        return false;
    }
}
