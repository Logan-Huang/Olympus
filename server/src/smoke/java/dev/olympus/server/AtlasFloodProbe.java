package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Recreate the last witnessed mine turn and its northward cut into a natural spring. */
final class AtlasFloodProbe {
    private static final BlockPos START = new BlockPos(-53, 34, 28);
    private static final BlockPos INLET = START.north().above();
    private static final Vec3 PIN = new Vec3(-52.7, 35.2, 28.7);
    private final Agent atlas = new Agent("Atlas", "Atlas");
    private int ticks, pinned, enabled;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!(server.getPlayerList().getPlayerByName("AI.Atlas") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            server.tickRateManager().setTickRate(120);
            var level = p.level();
            level.getChunkAt(START);
            for (var pos : new BlockPos[]{START.west().below(), START, START.east().above(), START.east().north().above(2),
                    START.east().north(2).above(3), START.east().north(3).above(4)})
                for (int height = 0; height <= 2; height++)
                    level.setBlockAndUpdate(pos.above(height), Blocks.AIR.defaultBlockState());
            p.snapTo(PIN);
            p.connection.resetPosition();
            var pack = p.getInventory();
            pack.setItem(0, new ItemStack(Items.STONE_PICKAXE));
            pack.setItem(1, new ItemStack(Items.IRON_PICKAXE));
            pack.setItem(2, new ItemStack(Items.RAW_COPPER, 24));
            pack.setItem(3, new ItemStack(Items.CRAFTING_TABLE, 2));
            pack.setItem(4, new ItemStack(Items.COBBLESTONE, 64));
            pack.setItem(5, new ItemStack(Items.COBBLESTONE));
            pack.setItem(6, new ItemStack(Items.COBBLESTONE, 64));
            pack.setItem(7, new ItemStack(Items.COBBLESTONE, 64));
            pack.setItem(8, new ItemStack(Items.DIRT, 34));
            pack.setItem(9, new ItemStack(Items.OAK_PLANKS, 44));
            p.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.COPPER_HELMET));
            p.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.IRON_CHESTPLATE));
            p.setItemSlot(EquipmentSlot.LEGS, new ItemStack(Items.COPPER_LEGGINGS));
            p.setItemSlot(EquipmentSlot.FEET, new ItemStack(Items.IRON_BOOTS));
        }
        if (ticks == 70) {
            p.level().setBlockAndUpdate(INLET, Blocks.AIR.defaultBlockState());
            var mouth = INLET.north();
            if (!p.level().getBlockState(mouth).is(Blocks.WATER)) throw new AssertionError("No spring");
            p.level().scheduleTick(mouth, net.minecraft.world.level.material.Fluids.WATER, 1);
        }
        if (!p.isAlive() || p.getHealth() < 20 || ticks > 900)
            throw new AssertionError("Stranded at " + p.position() + " HP " + p.getHealth() + " pinned=" + pinned);
        if (enabled == 0) {
            // No assignment at login. First leave him in manual mode so
            // swimming alone must reproduce the sustained trap.
            if (p.isInWater() && p.position().distanceTo(PIN) < .02) pinned++;
            if (pinned == 160) {
                if (StockProbe.tasks().busy(atlas) || Civilization.miner(atlas)
                        || !p.level().getBlockState(INLET).is(Blocks.WATER))
                    throw new AssertionError("Expected an unassigned resident in a flooded stair");
                enabled = ticks;
                command.accept("mode Atlas civilization");
            }
            return false;
        }
        if (p.isInWater() || !p.onGround()) return false;
        if (!p.level().getBlockState(INLET).is(Blocks.COBBLESTONE)
                || !p.level().getFluidState(INLET.north()).isSource() || p.getInventory().countItem(Items.COBBLESTONE) != 192
                || p.getInventory().countItem(Items.RAW_COPPER) != 24 || p.getInventory().countItem(Items.IRON_PICKAXE) != 1
                || !p.getItemBySlot(EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE))
            throw new AssertionError("Invalid seal cost, lost source or missing gear at " + p.position());
        Olympus.LOG.info("ATLAS_DRY tick={} pos={} active={} pinned={}", ticks, p.position(), ticks - enabled, pinned);
        return true;
    }
}
