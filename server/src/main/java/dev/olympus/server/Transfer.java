package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static dev.olympus.server.MenuActions.*;

/** Exchange an exact amount with one explicitly designated chest or verified house container. */
final class Transfer implements Skill {
    /** Withdraw only from the slots credited to this deposit, preserving any pre-existing stock. */
    record Receipt(List<Stack> contents, List<Stack> credited) {
        Receipt {
            contents = List.copyOf(contents);
            credited = List.copyOf(credited);
        }
    }

    private final String item;
    private final int count;
    private final boolean deposit;
    private final BlockPos chest;
    private final StorageLedger ledger;
    private boolean shared;
    private DeliveryChest destination;

    static Transfer delivery(String item, int count, DeliveryChest target, StorageLedger ledger) {
        var action = new Transfer(item, count, true, target.at(), ledger);
        action.destination = target;
        return action;
    }

    int verified() { return moved; }
    private Receipt required;
    private ChestMenu menu;
    private List<Slot> source;
    private List<Slot> target;
    private List<Stack> expectedSource;
    private List<Stack> expectedTarget;
    private List<TransferPlan> plan;
    private Outcome outcome = Outcome.RUNNING;
    private int moved;
    private String detail;

    Transfer(String item, int count, boolean deposit, BlockPos chest, StorageLedger ledger) {
        this(item, count, deposit, chest, ledger, false);
    }

    static Transfer stow(String item, int count, BlockPos chest, StorageLedger ledger) {
        return new Transfer(item, count, true, chest, ledger, true);
    }

    /** Out of a box of the crew, no more than it has put in there itself. */
    static Transfer take(String item, int count, BlockPos chest, StorageLedger ledger) {
        return new Transfer(item, count, false, chest, ledger, true);
    }

    private Transfer(String item, int count, boolean deposit, BlockPos chest, StorageLedger ledger, boolean shared) {
        if (!(shared ? TransferPlan.crewCargo(item) : TransferPlan.allowed(item)))
            throw new IllegalArgumentException("Unsupported transfer item");
        this.shared = shared;
        if (count < 1 || count > 64) throw new IllegalArgumentException("Transfer count must be 1 to 64");
        this.item = item;
        this.count = count;
        this.deposit = deposit;
        this.chest = chest.immutable();
        this.ledger = ledger;
        detail = progress();
    }

    static List<String> items() { return TransferPlan.ITEMS; }

    Transfer shared() {
        shared = true;
        return this;
    }

    Receipt receipt() {
        if (!deposit || outcome != Outcome.SUCCESS) throw new IllegalStateException("Unconfirmed deposit");
        var credited = new ArrayList<>(Collections.nCopies(expectedTarget.size(), Stack.EMPTY));
        for (var step : plan) {
            int slot = step.target();
            credited.set(slot, new Stack(item, credited.get(slot).count() + 1));
        }
        return new Receipt(expectedTarget, credited);
    }

    void requireDeposit(Receipt receipt) {
        if (deposit || menu != null || required != null) throw new IllegalStateException("Unexpected receipt");
        required = receipt;
    }

    @Override public String detail() { return detail; }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (!canUseMenu(player) || !singleChest(player)) return fail("Chest unavailable");
        if (menu == null) return open(player);
        if (!unchanged(player, 0) || !authorized(player)) return fail("Chest or inventory changed");

        var step = plan.get(moved);
        var from = source.get(step.source());
        var to = target.get(step.target());
        int available = expectedSource.get(step.source()).count(), held = expectedTarget.get(step.target()).count();
        // One regular left click can carry the whole stack. Never move more
        // than the exact source / destination pair approved by the plan.
        int n = shared || destination != null ? Math.min(available, to.getMaxStackSize(from.getItem()) - held) : 1;
        if (n > count - moved || n < 1 || !step.equals(plan.get(moved+n-1))) n = 1;
        if (!MenuActions.move(player, from, to, n)) return fail("Transfer rejected");
        expectedSource.set(step.source(), available == n ? Stack.EMPTY : new Stack(item, available - n));
        expectedTarget.set(step.target(), new Stack(item, held + n));
        if (!unchanged(player, shared || destination != null ? deposit ? n : -n : 0)) return fail("Transfer unconfirmed");
        moved += n;
        detail = progress();
        if (moved == count) {
            outcome = Outcome.SUCCESS;
            player.closeContainer();
        }
        return outcome;
    }

    private boolean singleChest(EntityPlayerMPFake player) {
        if (destination != null) return destination.available(player);
        if (shared) return ledger.owns(player, chest);
        if (!Protection.permits(player, chest) || !player.isWithinBlockInteractionRange(chest, 0)
                || !Sight.sees(player, chest)) return false;
        var state = player.level().getBlockState(chest);
        return state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE;
    }

    private Outcome open(EntityPlayerMPFake player) {
        if (player.containerMenu != player.inventoryMenu
                || player.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                || !UseBlock.open(player, chest, shared ? player.level().getBlockState(chest).getBlock() : Blocks.CHEST)
                || !(player.containerMenu instanceof ChestMenu opened)) return fail("Cannot open chest");
        menu = opened;
        // Only inspect the two inventories exposed through the active menu.
        List<Slot> storage;
        if (shared) {
            var box = BoxSlots.of(player, chest, menu);
            if (box == null) return fail("Unexpected chest menu");
            storage = box.own();
        } else {
            int rows = destination != null && destination.paired() ? 6 : 3;
            if (menu.getRowCount() != rows) return fail("Unexpected chest size");
            storage = menu.slots.stream().filter(slot -> slot.container == menu.getContainer()).toList();
            if (storage.size() != rows*9) return fail("Unexpected chest menu");
        }
        var inventory = menu.slots.stream().filter(slot -> slot.container == player.getInventory()).toList();
        if (inventory.size() != 36) return fail("Unexpected chest menu");
        source = deposit ? inventory : storage;
        target = deposit ? storage : inventory;
        expectedSource = snapshot(source);
        expectedTarget = snapshot(target);
        if (!observe(player, deposit ? expectedTarget : expectedSource, 0)
                || !authorized(player)) return fail("Shared stock changed");
        if (required != null && !expectedSource.equals(required.contents())) return fail("Chest changed after deposit");
        int limit = source.stream().filter(slot -> item.equals(read(slot.getItem()).id()))
                .mapToInt(slot -> slot.getItem().getMaxStackSize()).findFirst().orElse(0);
        var batch = TransferPlan.prepare(item, count, limit,
                required == null ? expectedSource : required.credited(), expectedTarget, shared);
        if (batch.isEmpty()) return fail("Insufficient items or space");
        plan = batch.get();
        return outcome;
    }

    private static List<Stack> snapshot(List<Slot> slots) {
        var stacks = new ArrayList<Stack>(slots.size());
        for (Slot slot : slots) stacks.add(read(slot.getItem()));
        return stacks;
    }

    private boolean authorized(EntityPlayerMPFake player) {
        if (!shared || deposit) return true;
        var entry = ledger.remembered(player, chest);
        return entry != null && ledger.fresh(entry) && entry.credited().getOrDefault(item, 0) >= count - moved;
    }

    private boolean unchanged(EntityPlayerMPFake player, int delta) {
        if (menu != player.containerMenu || !menu.stillValid(player)) return false;
        var from = snapshot(source);
        var to = snapshot(target);
        boolean same = expectedSource.equals(from) && expectedTarget.equals(to);
        return observe(player, deposit ? to : from, same ? delta : 0) && same;
    }

    private boolean observe(EntityPlayerMPFake player, List<Stack> slots, int delta) {
        return destination == null ? ledger.observe(player, chest, menu, slots, item, delta)
                : destination.observe(player, ledger, menu, slots, item, delta);
    }

    private String progress() {
        return (deposit ? "deposit " : "withdraw ") + item + " " + moved + "/" + count;
    }

    private Outcome fail(String cause) {
        detail = cause + " (" + progress() + ")";
        outcome = Outcome.FAILED;
        return outcome;
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail("Cancelled");
        if (menu != null && player.containerMenu == menu && !player.isRemoved()) player.closeContainer();
    }
}
