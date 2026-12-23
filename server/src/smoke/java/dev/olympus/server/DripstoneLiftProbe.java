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

final class DripstoneLiftProbe {
    private static final BlockPos START = new BlockPos(64, 43, 123);
    private int ticks;
    private boolean invited;
    private Skill ascent;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Ares");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Ares") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            // This exact ceiling straddles a chunk boundary. Hold the
            // disposable neighbor so the guard can finish all six rays.
            level.setChunkForced(START.west().getX() >> 4, START.getZ() >> 4, true);
            level.getChunkAt(START);
            level.getChunkAt(START.west());
            // Rebuild just the dry footing on which the miner was stranded.
            if (!level.getBlockState(START.above(3)).is(Blocks.DRIPSTONE_BLOCK))
                throw new AssertionError("Expected a natural dripstone ceiling");
            level.setBlockAndUpdate(START.below(), Blocks.COBBLESTONE.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            var pick = new ItemStack(Items.STONE_PICKAXE);
            pick.setDamageValue(pick.getMaxDamage() - 34);
            var inv = p.getInventory();
            inv.setItem(0, pick);
            inv.setItem(1, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(2, new ItemStack(Items.STICK, 2));
            inv.setItem(3, new ItemStack(Items.OAK_PLANKS, 23));
            inv.setItem(4, new ItemStack(Items.RAW_IRON, 4));
            inv.setItem(5, new ItemStack(Items.DRIPSTONE_BLOCK, 10));
            inv.setItem(6, new ItemStack(Items.COBBLESTONE, 7));
            for (int i=7; i<11; i++) inv.setItem(i, new ItemStack(Items.COBBLESTONE,64));
        }
        if (ticks < 40) return false;
        if (p.getHealth() < 20 || p.isInLiquid() || ticks > 500)
            throw new AssertionError("Lost ascent at " + p.position());
        if (p.onGround() && p.getBlockY() >= START.getY() + 2) {
            ascent.stop(p);
            if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.POINTED_DRIPSTONE) != 0
                    || p.getStats().getValue(Stats.BLOCK_MINED, Blocks.DRIPSTONE_BLOCK) < 1
                    || p.getInventory().countItem(Items.RAW_IRON) != 4)
                throw new AssertionError("Damaged formation or lost iron");
            Olympus.LOG.info("DRIP_LIFT tick={} pos={}", ticks, p.position());
            return true;
        }
        if (ascent == null) ascent = CaveAscent.rescue(p, StockProbe.tasks(), 0, true);
        if (ascent == null || Solo.tick(ascent, p) != Skill.Outcome.RUNNING)
            throw new AssertionError("No route at " + p.position() + " " + (ascent == null ? "-" : ascent.detail()));
        return false;
    }
}
