package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;

/** Eat one ready ration from the pack with an ordinary use action. Success needs the item gone and hunger restored. */
final class Meal implements Skill {
    private Item food;
    private int count, hunger, ticks;
    private boolean using;
    private String detail = "eating";

    /** The ration a hungry player reaches for first: the most filling cooked food. */
    static int slot(EntityPlayerMPFake p) {
        int best = -1, value = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            var stack = p.getInventory().getItem(i);
            if (!Reflexes.edible(stack)) continue;
            var food = stack.get(net.minecraft.core.component.DataComponents.FOOD);
            int points = food == null ? 1 : food.nutrition();
            if (points > value) {
                value = points;
                best = i;
            }
        }
        return best;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 60 || !p.isAlive() || p.containerMenu != p.inventoryMenu) return fail("meal interrupted");
        if (food == null) {
            if (p.getFoodData().getFoodLevel() >= 20) return fail("not hungry");
            int slot = slot(p);
            if (slot < 0) return fail("no ready food");
            food = p.getInventory().getItem(slot).getItem();
            if (!Craft.select(p, slot) || !p.getMainHandItem().is(food)) return fail("cannot hold food");
            count = p.getInventory().countItem(food);
            hunger = p.getFoodData().getFoodLevel();
            Survival.inputs(p).stopMovement();
            p.connection.handleUseItem(new ServerboundUseItemPacket(InteractionHand.MAIN_HAND, 0, p.getYRot(), p.getXRot()));
            using = p.isUsingItem();
            if (!using) return fail("could not start eating");
            detail = "eating " + LiveSnapshot.item(p.getMainHandItem()).replace('_', ' ');
            return Outcome.RUNNING;
        }
        if (p.isUsingItem() && p.getUseItem().is(food)) return Outcome.RUNNING;
        using = false;
        if (p.getInventory().countItem(food) < count && p.getFoodData().getFoodLevel() > hunger) {
            detail = "ate " + LiveSnapshot.item(new net.minecraft.world.item.ItemStack(food)).replace('_', ' ');
            return Outcome.SUCCESS;
        }
        return fail("meal not confirmed");
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    int restoredFrom() { return hunger; }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        if (using && p.isUsingItem() && !p.isRemoved())
            p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                    ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM, BlockPos.ZERO, Direction.DOWN));
        using = false;
    }
}
