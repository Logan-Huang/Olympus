package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

import static dev.olympus.server.MenuActions.*;

/** Merge and order ordinary stacks using normal pickup clicks. Never move a custom item. */
final class SortItems implements Skill {
    private final DeliveryStore store;
    private final BlockPos chest;
    private final StorageLedger ledger;
    private final boolean household;
    private List<Slot> slots;
    private List<Stack> expected;
    private AbstractContainerMenu menu;
    private int moves;
    private String detail = "Grouping stacks";

    SortItems(DeliveryStore store, BlockPos chest, StorageLedger ledger) {
        this.store = store;
        this.chest = chest;
        this.ledger = ledger;
        this.household = chest != null && store == null;
    }

    static SortItems household(BlockPos pos, StorageLedger ledger) { return new SortItems(null, pos, ledger); }

    private List<Stack> snapshot() { return slots.stream().map(slot -> read(slot.getItem())).toList(); }

    private boolean open(EntityPlayerMPFake p) {
        if (p.containerMenu != p.inventoryMenu || p.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)) return false;
        if (chest == null) {
            menu = p.inventoryMenu;
            slots = new ArrayList<>();
            for (int i = 0; i < 36; i++) {
                var index = menu.findSlot(p.getInventory(), i);
                if (index.isEmpty()) return false;
                slots.add(menu.getSlot(index.getAsInt()));
            }
        } else {
            if (!UseBlock.open(p, chest, household ? p.level().getBlockState(chest).getBlock() : Blocks.CHEST)
                    || !(p.containerMenu instanceof ChestMenu box)) return false;
            menu = box;
            var shown = household ? BoxSlots.of(p, chest, box) : null;
            slots = shown != null ? shown.own() : box.slots.stream().filter(s -> s.container == box.getContainer()).toList();
            if (slots.size() != 27 || household && !ledger.observe(p, chest, box, snapshot(), "", 0)) return false;
        }
        expected = new ArrayList<>(snapshot());
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.onGround() || !canUseMenu(p) || chest != null && (!(household ? ledger.owns(p, chest) : store.owns(p, chest))
                || !p.isWithinBlockInteractionRange(chest, 0))) return fail("Storage unavailable");
        if (menu == null && !open(p)) return fail("Cannot open storage");
        if (p.containerMenu != menu || !expected.equals(snapshot())) return fail("Inventory changed while sorting");
        var receipt = household ? ledger.remembered(p, chest) : null;
        if (household && (receipt == null || !ledger.fresh(receipt))) return fail("Storage changed while sorting");
        var limits = slots.stream().map(s -> s.getMaxStackSize(s.getItem())).toList();
        var move = household ? SortPlan.household(expected, limits, receipt) : SortPlan.next(expected, limits);
        if (move == null) {
            detail = "Sorted " + (chest == null ? "inventory" : "chest at " + chest.toShortString()) + " in " + moves + " moves";
            if (chest != null && !household && !ledger.observe(p, chest, (ChestMenu) menu, expected, "", 0))
                return fail("Cannot verify storage");
            if (household && moves > 0)
                Olympus.LOG.info("event=home_sorted agent={} chest={} moves={}", p.getScoreboardName(), chest.toShortString(), moves);
            return Outcome.SUCCESS;
        }
        if (++moves > 108) return fail("Sort exceeded move limit");
        var from = slots.get(move.from());
        var to = slots.get(move.to());
        var a = expected.get(move.from());
        var b = expected.get(move.to());
        if (!from.mayPickup(p) || !to.mayPickup(p) || !to.mayPlace(from.getItem())
                || to.hasItem() && !from.mayPlace(to.getItem())) return fail("Locked slot");
        Stack back = move.merge() == 0 ? b : a.count() == move.merge() ? Stack.EMPTY
                : new Stack(a.id(), a.count() - move.merge());
        Stack placed = move.merge() == 0 ? a : new Stack(b.id(), b.count() + move.merge());
        click(p, from.index, 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !a.equals(read(menu.getCarried())) || from.hasItem()) return fail("Pickup refused");
        click(p, to.index, 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !back.equals(read(menu.getCarried())) || !placed.equals(read(to.getItem())))
            return fail("Move refused");
        if (!menu.getCarried().isEmpty()) click(p, from.index, 0, ContainerInput.PICKUP);
        expected.set(move.from(), back);
        expected.set(move.to(), placed);
        if (p.containerMenu != menu || !menu.getCarried().isEmpty() || !expected.equals(snapshot()))
            return fail("Unconfirmed move");
        if (household && !StorageProof.reordered(ledger, p, chest, (ChestMenu) menu, expected, receipt))
            return fail("Cannot verify rearranged storage");
        detail = "Sorting " + moves + " moves";
        return Outcome.RUNNING;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public int step() { return moves > 0 ? 1 : 0; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) {
        if (!p.isRemoved() && menu != null && p.containerMenu == menu && (chest != null || !menu.getCarried().isEmpty())) p.closeContainer();
    }
}
