package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** A starving miner cannot pick up a ration with 36 occupied slots. Only
 * put down common surplus when a helper is in position for the handoff. */
final class RationSpace {
    private RationSpace() {}

    /** This stack stays in the owner's hand. It need not be disposable surplus. */
    static CraftPlan.Stack carry(java.util.List<CraftPlan.Stack> pack) {
        if (pack.size() != 36 || pack.contains(CraftPlan.Stack.EMPTY)) return CraftPlan.Stack.EMPTY;
        var cargo = BuildCargo.next(pack, BuildCargo.RESERVED);
        if (cargo != null) return new CraftPlan.Stack(cargo.item(), cargo.count());
        for (var stack : pack) {
            switch (stack.id()) {
                case "cobblestone", "cobbled_deepslate", "dirt" -> { return stack; }
            }
        }
        return CraftPlan.Stack.EMPTY;
    }

    static boolean clear(EntityPlayerMPFake p, EntityPlayerMPFake donor) {
        var bag = p.getInventory();
        if (bag.getFreeSlot() >= 0 || !MealPolicy.critical(p.getFoodData().getFoodLevel(), p.getHealth()) || !p.onGround()
                || !Protection.permits(p, p.blockPosition()) || p.containerMenu != p.inventoryMenu
                || !MenuActions.canUseMenu(p) || MealRun.portions(p) > 0 || Provisions.lastChicken(p) >= 0
                || bag.countItem(Items.ROTTEN_FLESH) > 0 || p.distanceToSqr(donor) > 3 * 3
                || !p.hasLineOfSight(donor) || !donor.onGround()
                || MealRun.portions(donor) == 0 && !MealRun.lastResort(donor,p)) return false;
        int slot = MealPolicy.surplus(MenuActions.inventory(p));
        if (slot < 0) return false;
        var stack = bag.getItem(slot).copy();
        var away = p.position().subtract(donor.position()).multiply(1, 0, 1).normalize();
        if (away.lengthSqr() < .5) return false;
        var point = p.getEyePosition().add(away.scale(1.6)).add(0,-.5,0);
        if (!Sight.clearToss(p, point) || !Protection.permits(p, BlockPos.containing(point))
                || !Craft.select(p,slot) || !ItemStack.matches(p.getMainHandItem(),stack)) return false;
        int before = bag.countItem(stack.getItem());
        Survival.inputs(p).lookAt(point);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS, BlockPos.ZERO, Direction.DOWN, 0));
        if (bag.getFreeSlot() < 0 || bag.countItem(stack.getItem()) != before - stack.getCount()) return false;
        Olympus.LOG.info("event=ration_space agent={} put_down={} count={} at={}",
                p.getScoreboardName(), LiveSnapshot.item(stack), stack.getCount(), p.blockPosition().toShortString());
        return true;
    }
}
