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

/** Exchange an exact amount with one explicitly designated, reserved single chest. */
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
        if (!items().contains(item)) throw new IllegalArgumentException("Unsupported transfer item");
        if (count < 1 || count > 64) throw new IllegalArgumentException("Transfer count must be 1 to 64");
        this.item = item;
        this.count = count;
        this.deposit = deposit;
        this.chest = chest.immutable();
        this.ledger = ledger;
        detail = progress();
    }

    static List<String> items() { return TransferPlan.ITEMS; }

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
        if (!unchanged(player)) return fail("Chest or inventory changed");

        var step = plan.get(moved);
        if (!moveOne(player, source.get(step.source()), target.get(step.target()))) return fail("Transfer rejected");
        expectedSource.set(step.source(), expectedSource.get(step.source()).minusOne());
        expectedTarget.set(step.target(), new Stack(item, expectedTarget.get(step.target()).count() + 1));
        if (!unchanged(player)) return fail("Transfer unconfirmed");
        moved++;
        detail = progress();
        if (moved == count) {
            outcome = Outcome.SUCCESS;
            player.closeContainer();
        }
        return outcome;
    }

    private boolean singleChest(EntityPlayerMPFake player) {
        if (!Protection.permits(player, chest) || !player.isWithinBlockInteractionRange(chest, 0)
                || !Sight.sees(player, chest)) return false;
        var state = player.level().getBlockState(chest);
        return state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE;
    }

    private Outcome open(EntityPlayerMPFake player) {
        if (player.containerMenu != player.inventoryMenu
                || player.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)
                || !UseBlock.open(player, chest, Blocks.CHEST)
                || !(player.containerMenu instanceof ChestMenu opened)) return fail("Cannot open chest");
        menu = opened;
        if (menu.getRowCount() != 3) return fail("Expected single chest");
        // Only inspect the two inventories exposed through the active menu.
        var storage = menu.slots.stream().filter(slot -> slot.container == menu.getContainer()).toList();
        var inventory = menu.slots.stream().filter(slot -> slot.container == player.getInventory()).toList();
        if (storage.size() != 27 || inventory.size() != 36) return fail("Unexpected chest menu");
        source = deposit ? inventory : storage;
        target = deposit ? storage : inventory;
        expectedSource = snapshot(source);
        expectedTarget = snapshot(target);
        remember(player, deposit ? expectedTarget : expectedSource);
        if (required != null && !expectedSource.equals(required.contents())) return fail("Chest changed after deposit");
        int limit = source.stream().filter(slot -> item.equals(read(slot.getItem()).id()))
                .mapToInt(slot -> slot.getItem().getMaxStackSize()).findFirst().orElse(0);
        var batch = TransferPlan.prepare(item, count, limit,
                required == null ? expectedSource : required.credited(), expectedTarget);
        if (batch.isEmpty()) return fail("Insufficient items or space");
        plan = batch.get();
        return outcome;
    }

    private static List<Stack> snapshot(List<Slot> slots) {
        var stacks = new ArrayList<Stack>(slots.size());
        for (Slot slot : slots) stacks.add(read(slot.getItem()));
        return stacks;
    }

    private void remember(EntityPlayerMPFake player, List<Stack> storage) {
        ledger.observe(player.level().dimension().identifier().toString(), chest.getX(), chest.getY(), chest.getZ(), storage);
    }

    private boolean unchanged(EntityPlayerMPFake player) {
        if (menu != player.containerMenu || !menu.stillValid(player)) return false;
        var from = snapshot(source);
        var to = snapshot(target);
        remember(player, deposit ? to : from);
        return expectedSource.equals(from) && expectedTarget.equals(to);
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
