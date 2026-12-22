package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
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
        if (menu != p.containerMenu || menu.getRowCount() != 3) return Outcome.FAILED;
        var slots = menu.slots.stream().filter(s -> s.container == menu.getContainer())
                .map(s -> MenuActions.read(s.getItem())).toList();
        if (slots.size() != 27 || !ledger.observe(p, pos, menu, slots, "", 0)) return Outcome.FAILED;
        if (storeGear) {
            int spare = FieldTools.spare(p);
            var empty = menu.slots.stream().filter(s -> s.container == menu.getContainer() && !s.hasItem()).findFirst();
            if (spare >= 0 && empty.isPresent()) {
                int from = menu.findSlot(p.getInventory(), spare).orElse(-1);
                if (from < 0 || !menu.getSlot(from).mayPickup(p)) return Outcome.FAILED;
                var tool = p.getInventory().getItem(spare).copy();
                var before = ledger.remembered(p, pos);
                // A shift click preserves durability, including on recovered tools.
                MenuActions.click(p, from, 0, net.minecraft.world.inventory.ContainerInput.QUICK_MOVE);
                if (p.containerMenu != menu || !menu.getCarried().isEmpty() || menu.getSlot(from).hasItem()
                        || !net.minecraft.world.item.ItemStack.matches(tool, empty.get().getItem())
                        || !StorageProof.stowed(ledger, p, pos, menu, slots, before, empty.get().index)) return Outcome.FAILED;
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
