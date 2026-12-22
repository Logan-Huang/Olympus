package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Reconstructed tunnel from trial 15. The ore cap comes from the seed. */
final class CopperCapProbe {
    private static final BlockPos START = new BlockPos(-18, 35, -9);
    private int ticks;
    private boolean invited;
    private CaveAscent ascent;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Persephone");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Persephone") instanceof EntityPlayerMPFake p)) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            level.getChunkAt(START);
            if (!level.getBlockState(START.above(2)).is(Blocks.COPPER_ORE))
                throw new AssertionError("Expected natural copper ceiling");
            for (var cell : new BlockPos[]{START, START.east(), START.east().south()}) {
                level.setBlockAndUpdate(cell, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(cell.above(), Blocks.AIR.defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.WOODEN_PICKAXE));
            inv.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(2, new ItemStack(Items.STICK, 12));
            inv.setItem(3, new ItemStack(Items.COBBLESTONE, 54));
            inv.setItem(4, new ItemStack(Items.RAW_COPPER, 16));
            for (int i = 5; i < 9; i++) inv.setItem(i, new ItemStack(Items.COBBLESTONE, 64));
        }
        if (ticks < 40) return false;
        if (p.getHealth() < 20 || p.isInLiquid() || ticks > 700)
            throw new AssertionError("Lost ascent at " + p.position());
        if (p.onGround() && p.getBlockY() >= START.getY() + 2) {
            ascent.stop(p);
            if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.COPPER_ORE) == 0
                    || p.getStats().getValue(Stats.ITEM_CRAFTED, Items.STONE_PICKAXE) != 1
                    || inv.countItem(Items.RAW_COPPER) <= 16 || inv.countItem(Items.STICK) != 10
                    || inv.countItem(Items.CRAFTING_TABLE) != 1 || inv.countItem(Items.WOODEN_PICKAXE) != 1)
                throw new AssertionError("Missing upgrade or lost cargo " + StorageLedger.totals(MenuActions.inventory(p)));
            Olympus.LOG.info("COPPER_CAP tick={} pos={} copper={}", ticks, p.position(), inv.countItem(Items.RAW_COPPER));
            return true;
        }
        if (ascent == null) ascent = CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
        if (ascent == null || Solo.tick(ascent, p) != Skill.Outcome.RUNNING)
            throw new AssertionError("No route at " + p.position() + " " + (ascent == null ? "-" : ascent.detail()));
        return false;
    }
}
