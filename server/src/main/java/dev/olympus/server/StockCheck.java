package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

/** Refresh the contents through an ordinary player open and close, without taking anything. */
final class StockCheck implements Skill {
    private final StorageLedger ledger;
    private final BlockPos pos;
    private ChestMenu menu;
    private boolean storeGear;

    StockCheck stowTools() { storeGear = true; return this; }

    StockCheck(StorageLedger ledger, BlockPos pos) {
        this.ledger = ledger;
        this.pos = pos;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!MenuActions.canUseMenu(p) || !ledger.owns(p, pos)) return Outcome.FAILED;
        if (menu == null) {
            if (p.containerMenu != p.inventoryMenu || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                    || !UseBlock.open(p, pos, p.level().getBlockState(pos).getBlock())
                    || !(p.containerMenu instanceof ChestMenu opened)) return Outcome.FAILED;
            menu = opened;
            return Outcome.RUNNING;
        }
        var box = menu != p.containerMenu ? null : BoxSlots.of(p, pos, menu);
        if (box == null) return Outcome.FAILED;
        var slots = BoxSlots.read(box.own());
        if (!ledger.observe(p, pos, menu, slots, "", 0)) return Outcome.FAILED;
        if (storeGear) {
            int spare = FieldTools.spare(p);
            int free = slots.indexOf(CraftPlan.Stack.EMPTY);
            if (spare >= 0 && free >= 0) {
                int from = menu.findSlot(p.getInventory(), spare).orElse(-1);
                var target = box.own().get(free);
                if (from < 0 || !menu.getSlot(from).mayPickup(p) || !target.mayPlace(p.getInventory().getItem(spare)))
                    return Outcome.FAILED;
                var tool = p.getInventory().getItem(spare).copy();
                var before = ledger.remembered(p, pos);
                // Two plain clicks keep the wear of a recovered tool. A shift click could put it into the other half
                // of a double chest.
                MenuActions.click(p, from, 0, ContainerInput.PICKUP);
                MenuActions.click(p, target.index, 0, ContainerInput.PICKUP);
                if (p.containerMenu == menu && !menu.getCarried().isEmpty()) MenuActions.click(p, from, 0, ContainerInput.PICKUP);
                if (p.containerMenu != menu || !menu.getCarried().isEmpty() || menu.getSlot(from).hasItem()
                        || !net.minecraft.world.item.ItemStack.matches(tool, target.getItem())
                        || !StorageProof.stowed(ledger, p, pos, menu, slots, before, free)) return Outcome.FAILED;
                Olympus.LOG.info("event=tool_stowed agent={} tool={} chest={}", p.getScoreboardName(),
                        FieldTools.id(tool), pos.toShortString());
                return Outcome.RUNNING;
            }
        }
        return Outcome.SUCCESS;
    }

    @Override public String detail() { return "checking stored supplies at " + pos.toShortString(); }
    @Override public void stop(EntityPlayerMPFake p) {
        if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
    }
}
