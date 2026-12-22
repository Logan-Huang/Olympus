package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;

/** Full shielded surface packs before the first house, with no chest,
 * food drop, helper or ration. A wild pig is in plain sight. */
final class PackedForageProbe {
    private final boolean atlas = "atlasMeal".equals(System.getProperty("olympus.test.mineBay"));
    private final BlockPos here = new BlockPos(12, 72, 12);
    private Animal pig;
    private int ticks;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!(server.getPlayerList().getPlayerByName("AI.Hades") instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        var bag = p.getInventory();
        if (++ticks == 1) {
            if (!tasks.settlement.completed().isEmpty() || !tasks.storage().entries().isEmpty())
                throw new AssertionError("Expected bare site");
            server.tickRateManager().setTickRate(100);
            for (var cell : BlockPos.betweenClosed(here.offset(-12,-1,-12), here.offset(16,-1,12)))
                level.setBlock(cell, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(here), 0, 0);
            p.connection.resetPosition();
            for (int i = 0; i < 36; i++) bag.setItem(i, new ItemStack(Items.DIORITE, 64));
            bag.setItem(0, new ItemStack(Items.LEAF_LITTER, atlas ? 50 : 7));
            bag.setItem(1, new ItemStack(Items.RAW_IRON, 15));
            bag.setItem(2, new ItemStack(Items.CRAFTING_TABLE, atlas ? 2 : 1));
            bag.setItem(3, new ItemStack(Items.OAK_PLANKS, atlas ? 44 : 8));
            bag.setItem(4, new ItemStack(Items.STONE_AXE));
            bag.setItem(5, new ItemStack(Items.STONE_SWORD));
            bag.setItem(6, new ItemStack(Items.STONE_PICKAXE));
            for (int slot = 9; slot <= (atlas ? 14 : 19); slot++) bag.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            bag.setItem(20, new ItemStack(Items.COBBLESTONE, atlas ? 22 : 25));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            p.setHealth(atlas ? 4 : 17);
            p.getFoodData().setFoodLevel(atlas ? 2 : 4);
            p.getFoodData().setSaturation(0);
            pig = EntityTypes.PIG.create(level, EntitySpawnReason.EVENT);
            pig.setNoAi(true);
            pig.snapTo(Vec3.atBottomCenterOf(here.east(9)), 0, 0);
            if (!level.addFreshEntity(pig)) throw new AssertionError("No game");
            command.accept("mode Hades civilization");
            command.accept("combat Hades true");
            return false;
        }
        if (ticks > 1400 || !p.isAlive()) throw new AssertionError("No meal at " + p.position()
                + " food=" + p.getFoodData().getFoodLevel() + " pig=" + pig.getHealth()
                + " stock=" + tasks.storage().entries() + " pack=" + MenuActions.inventory(p));
        if (p.getFoodData().getFoodLevel() <= (atlas ? 2 : 4)) return false;
        var entry = tasks.storage().entries().getFirst();
        if (pig.isAlive() || !p.getOffhandItem().is(Items.SHIELD)
                || bag.countItem(Items.CRAFTING_TABLE) != (atlas ? 2 : 1)
                || bag.countItem(Items.OAK_PLANKS) != (atlas ? 36 : 0)
                || bag.countItem(Items.LEAF_LITTER) != (atlas ? 50 : 7)
                || bag.countItem(Items.COBBLESTONE) + entry.credited().getOrDefault("cobblestone", 0) != (atlas ? 406 : 729)
                || bag.countItem(Items.RAW_IRON) != 15 || bag.countItem(Items.DIORITE) != (atlas ? 22 : 17) * 64)
            throw new AssertionError("Supply not conserved " + entry + " held=" + MenuActions.inventory(p));
        Olympus.LOG.info("PACKED_FORAGE atlas={} ticks={} food={} stock={}", atlas, ticks, p.getFoodData().getFoodLevel(), entry.credited());
        return true;
    }
}
