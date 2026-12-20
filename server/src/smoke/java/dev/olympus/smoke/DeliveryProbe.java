package dev.olympus.smoke;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

import java.util.function.Consumer;

import static dev.olympus.smoke.ServerScenario.check;

/** Only this disposable fixture supplies iron, fuel, timber and a pool. */
final class DeliveryProbe {
    private BlockPos start;
    private BlockPos source;
    private ChestBlockEntity box;
    private int ticks;
    private int stage;

    boolean tick(MinecraftServer server, Consumer<String> command) {
        var p = server.getPlayerList().getPlayerByName("AI.Atlas");
        var inv = p.getInventory();
        var world = p.level();
        check(++ticks < 3200, "Delivery timed out at step " + stage);
        if (start == null) {
            server.tickRateManager().setTickRate(80);
            start = p.blockPosition().immutable();
            source = start.east(6).below();
            world.setBlockAndUpdate(source, Blocks.WATER.defaultBlockState());
            world.setBlockAndUpdate(start.west(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            world.setBlockAndUpdate(start.north(2), Blocks.FURNACE.defaultBlockState());
            inv.setItem(0, new ItemStack(Items.RAW_IRON, 3));
            inv.setItem(2, new ItemStack(Items.OAK_PLANKS, 10));
            command.accept("work Atlas water_chest");
            return false;
        }
        if (stage == 0) {
            for (var pos : BlockPos.betweenClosed(start.offset(-4, 0, -4), start.offset(4, 0, 4))) {
                if (world.getBlockEntity(pos) instanceof ChestBlockEntity placed
                        && placed.countItem(Items.WATER_BUCKET) == 1) {
                    box = placed;
                    break;
                }
            }
            if (box == null) return false;
            check(!world.getBlockState(source).is(Blocks.WATER) && inv.countItem(Items.RAW_IRON) == 0
                    && inv.countItem(Items.IRON_INGOT) == 0 && inv.countItem(Items.BUCKET) == 0
                    && inv.countItem(Items.WATER_BUCKET) == 0 && inv.countItem(Items.OAK_PLANKS) == 0,
                    "Unconfirmed supply chain");
            box.setItem(8, new ItemStack(Items.DIRT, 47));
            box.setItem(16, new ItemStack(Items.DIRT, 28));
            box.setItem(24, new ItemStack(Items.APPLE, 3));
            stage = 1;
            ticks = 0;
        } else if (stage == 1 && ticks == 5) {
            command.accept("work Atlas sort_chest");
            stage = 2;
        } else if (stage == 2 && ticks > 30) {
            check(p.containerMenu == p.inventoryMenu && box.getItem(0).is(Items.APPLE)
                    && box.getItem(1).getCount() == 64 && box.getItem(2).getCount() == 11
                    && box.getItem(3).is(Items.WATER_BUCKET) && box.countItem(Items.DIRT) == 75
                    && box.countItem(Items.APPLE) == 3, "Incorrect chest sort");
            inv.setItem(0, new ItemStack(Items.STONE, 4));
            inv.setItem(8, new ItemStack(Items.APPLE, 2));
            inv.setItem(30, new ItemStack(Items.STONE, 7));
            command.accept("work Atlas sort");
            stage = 3;
            ticks = 0;
        } else if (stage == 3 && ticks > 20) {
            check(p.containerMenu == p.inventoryMenu && p.containerMenu.getCarried().isEmpty()
                    && inv.getItem(0).is(Items.APPLE) && inv.getItem(0).getCount() == 2
                    && inv.getItem(1).is(Items.STONE) && inv.getItem(1).getCount() == 11
                    && inv.countItem(Items.STONE) == 11 && inv.countItem(Items.APPLE) == 2, "Incorrect pack sort");
            inv.setItem(10, new ItemStack(Items.COD, 2));
            inv.setItem(11, new ItemStack(Items.OAK_PLANKS, 2));
            var oven = start.north(2);
            command.accept("group combat true");
            command.accept("group combat false");
            command.accept("smelt Atlas cooked_cod 2 " + oven.getX() + " " + oven.getY() + " " + oven.getZ());
            stage = 4;
            ticks = 0;
        } else if (stage == 4 && inv.countItem(Items.COOKED_COD) == 2 && p.containerMenu == p.inventoryMenu) {
            check(inv.countItem(Items.COD) == 0 && inv.countItem(Items.OAK_PLANKS) == 0, "Unconfirmed fish cooking");
            return true;
        }
        return false;
    }
}
