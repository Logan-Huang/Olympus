package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.Map;
import java.util.function.Consumer;

/** Two disposable full packs. The first has a shield and a chest in
 * sight, the second only a witnessed loaf and a free offhand. */
final class PackedMealProbe {
    private final BlockPos box = new BlockPos(12, 72, 12);
    private Transfer supply;
    private int ticks, stage, firstMeal;
    private boolean carried;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!(server.getPlayerList().getPlayerByName("AI.Hades") instanceof EntityPlayerMPFake p)) return false;
        var level = server.overworld();
        var tasks = StockProbe.tasks();
        var bag = p.getInventory();
        if (++ticks == 1) {
            command.accept("mode Hades manual");
            server.tickRateManager().setTickRate(120);
            for (var cell : BlockPos.betweenClosed(box.offset(-9,-1,-5), box.offset(26,-1,5)))
                level.setBlock(cell, Blocks.GRASS_BLOCK.defaultBlockState(), 2);
            p.snapTo(Vec3.atBottomCenterOf(box.east(2)), 0, 0);
            p.connection.resetPosition();
            level.setBlockAndUpdate(box, Blocks.CHEST.defaultBlockState());
            bag.setItem(0, new ItemStack(Items.BREAD));
            return false;
        }
        if (ticks > 600) throw new AssertionError("No meal stage=" + stage + " at=" + p.position()
                + " held=" + p.getOffhandItem() + " pack=" + MenuActions.inventory(p));
        if (ticks < 8) return false;
        if (stage == 0) {
            if (supply == null) {
                if (!tasks.storage().placed(p, box)) throw new AssertionError("No crew receipt");
                supply = Transfer.stow("bread", 1, box, tasks.storage());
            }
            var result = Solo.tick(supply, p);
            if (result == Skill.Outcome.RUNNING) return false;
            supply.stop(p);
            if (result == Skill.Outcome.FAILED) throw new AssertionError(supply.detail());
            for (int slot = 0; slot < 36; slot++) bag.setItem(slot, new ItemStack(Items.DIORITE, 64));
            bag.setItem(0, new ItemStack(Items.RAW_IRON, 15));
            bag.setItem(9, new ItemStack(Items.COBBLESTONE, 22));
            for (int slot = 10; slot <= 15; slot++) bag.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, new ItemStack(Items.SHIELD));
            patient(p, box.east(9));
            command.accept("mode Hades civilization");
            stage++;
            return false;
        }
        if (stage == 2 && p.getOffhandItem().is(Items.COBBLESTONE)) carried = true;
        if (p.getFoodData().getFoodLevel() < 9) return false;
        var entry = tasks.storage().entries().getFirst();
        if (!entry.credited().equals(Map.of("cobblestone", 22)) || bag.countItem(Items.DIORITE) != 28 * 64
                || bag.countItem(Items.RAW_IRON) != 15 || bag.countItem(Items.BREAD) != 0)
            throw new AssertionError("Food payment or protected cargo " + entry + " " + MenuActions.inventory(p));
        if (stage == 1) {
            // Let the survival handler observe consumption before setting
            // up the second incident and resetting hunger.
            if (++firstMeal <= 2) return false;
            if (!p.getOffhandItem().is(Items.SHIELD) || bag.countItem(Items.COBBLESTONE) != 384)
                throw new AssertionError("Lost shield or surplus");
            if (bag.getFreeSlot() < 0) throw new AssertionError("No room after eating");
            bag.setItem(bag.getFreeSlot(), new ItemStack(Items.COBBLESTONE, 64));
            p.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
            patient(p, box.east(21));
            var bread = new ItemEntity(level, p.getX() + 2, p.getY(), p.getZ(), new ItemStack(Items.BREAD));
            bread.setDeltaMovement(Vec3.ZERO);
            level.addFreshEntity(bread);
            stage++;
            return false;
        }
        if (!p.getOffhandItem().isEmpty()) return false;
        if (!carried || bag.countItem(Items.COBBLESTONE) != 448) throw new AssertionError("Lost hand reserve");
        Olympus.LOG.info("PACKED_MEAL ticks={} stored=22 held=448 eaten=2", ticks);
        return true;
    }

    private void patient(EntityPlayerMPFake p, BlockPos at) {
        p.snapTo(Vec3.atBottomCenterOf(at), 0, 0);
        p.connection.resetPosition();
        p.setHealth(5);
        p.getFoodData().setFoodLevel(4);
        p.getFoodData().setSaturation(0);
    }
}
