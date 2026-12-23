package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Trial 15's packed return after two failed walks. Rebuild only the
 * tight landing and a new rock band. No stack can take its first drop. */
final class SlippedReturnProbe {
    private static final BlockPos START = new BlockPos(-47, 81, 19);
    private int ticks;
    private boolean invited;
    private Skill ascent;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) {
            invited = true;
            command.accept("spawn Hades");
        }
        if (!(server.getPlayerList().getPlayerByName("AI.Hades") instanceof EntityPlayerMPFake p)) return false;
        var inv = p.getInventory();
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            // Keep all eight bank sight lines loaded in the fixture.
            for (int x = -4; x <= -3; x++) for (int z = 0; z <= 1; z++)
                level.setChunkForced(x, z, true);
            level.getChunkAt(START);
            for (var cell : BlockPos.betweenClosed(START.offset(-1, -1, -1), START.offset(1, 5, 1)))
                level.setBlockAndUpdate(cell, Blocks.ANDESITE.defaultBlockState());
            for (int i = 0; i < 3; i++) level.setBlockAndUpdate(START.above(i), Blocks.AIR.defaultBlockState());
            // His previous north tread remained one block higher.
            for (int i = 1; i <= 3; i++)
                level.setBlockAndUpdate(START.north().above(i), Blocks.AIR.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(START));
            p.connection.resetPosition();
            inv.setItem(0, new ItemStack(Items.DIAMOND_PICKAXE));
            inv.setItem(1, new ItemStack(Items.DIAMOND, 5));
            inv.setItem(2, new ItemStack(Items.CRAFTING_TABLE));
            inv.setItem(3, new ItemStack(Items.STICK, 6));
            inv.setItem(4, new ItemStack(Items.DIRT, 61));
            inv.setItem(5, new ItemStack(Items.RAW_IRON, 14));
            for (int i = 6; i < 36; i++) inv.setItem(i, new ItemStack(i < 12 ? Items.COBBLESTONE : Items.GRAVEL, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
        }
        if (ticks < 40) return false;
        if (p.getHealth() < 20 || ticks > 500 || !p.getOffhandItem().is(Items.SHIELD)
                || inv.countItem(Items.DIAMOND) != 5 || inv.countItem(Items.RAW_IRON) != 14)
            throw new AssertionError("Lost cargo or stalled at " + p.position());
        if (p.onGround() && p.getBlockY() > START.getY()) {
            ascent.stop(p);
            if (p.getStats().getValue(Stats.BLOCK_MINED, Blocks.ANDESITE) == 0
                    || inv.countItem(Items.DIRT) != 60 || inv.countItem(Items.COBBLESTONE) != 384
                    || !p.level().getBlockState(START).is(Blocks.DIRT))
                throw new AssertionError("Unpaid lift or lost inventory");
            Olympus.LOG.info("SLIPPED_RETURN tick={} pos={} diamonds={}", ticks, p.position(), inv.countItem(Items.DIAMOND));
            return true;
        }
        if (ascent == null) {
            Olympus.LOG.info("SLIP view={}", CaveAscent.landingView(p));
            ascent = CaveAscent.slipped(p, StockProbe.tasks(), 0, new BlockPos(-10, 108, -55));
        }
        if (ascent == null || Solo.tick(ascent, p) != Skill.Outcome.RUNNING)
            throw new AssertionError("No route at " + p.position() + " " + (ascent == null ? "-" : ascent.detail()));
        return false;
    }
}
