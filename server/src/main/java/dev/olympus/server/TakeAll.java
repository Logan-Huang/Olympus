package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;

import java.util.LinkedHashMap;
import java.util.Map;

/** Pack everything the crew itself has put into one of its boxes, a stack a tick, as far as the pack has room. */
final class TakeAll implements Skill {
    /** Free slots that stay free: one for the chest itself. */
    private static final int SPARE = 1;
    private final StorageLedger ledger;
    private final BlockPos pos;
    private final Map<String, Integer> taken = new LinkedHashMap<>();
    private ChestMenu menu;
    private boolean empty;
    private String detail;

    TakeAll(StorageLedger ledger, BlockPos pos) {
        this.ledger = ledger;
        this.pos = pos.immutable();
        detail = "emptying the chest at " + pos.toShortString();
    }

    Map<String, Integer> taken() { return taken; }
    /** Seen in the open menu after the last stack. */
    boolean empty() { return empty; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!MenuActions.canUseMenu(p) || !ledger.owns(p, pos)) return fail("chest unavailable");
        if (menu == null) {
            if (p.containerMenu != p.inventoryMenu || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                    || !UseBlock.open(p, pos, p.level().getBlockState(pos).getBlock())
                    || !(p.containerMenu instanceof ChestMenu opened)) return fail("cannot open the chest");
            menu = opened;
        }
        var box = menu == p.containerMenu ? BoxSlots.of(p, pos, menu) : null;
        if (box == null || !ledger.observe(p, pos, menu, BoxSlots.read(box.own()), "", 0)) return fail("chest changed");
        var entry = ledger.remembered(p, pos);
        if (p.getInventory().getNonEquipmentItems().stream().filter(s -> s.isEmpty()).count() > SPARE) for (var slot : box.own()) {
            var stack = MenuActions.read(slot.getItem());
            if (stack.count() == 0 || entry.credited().getOrDefault(stack.id(), 0) < stack.count()) continue;
            if (!MenuActions.take(p, slot, stack)) return fail("a stack did not come along");
            taken.merge(stack.id(), stack.count(), Integer::sum);
            if (!ledger.observe(p, pos, menu, BoxSlots.read(box.own()), stack.id(), -stack.count())) return fail("chest changed");
            return Outcome.RUNNING;
        }
        empty = box.own().stream().noneMatch(Slot::hasItem);
        p.closeContainer();
        return Outcome.SUCCESS;
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
    }
}
