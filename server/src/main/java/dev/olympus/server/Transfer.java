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
import java.util.List;

import static dev.olympus.server.MenuActions.*;

/** Exchange an exact amount with one explicitly designated, reserved single chest. */
final class Transfer implements Skill {
    private final String item;
    private final int count;
    private final boolean deposit;
    private final BlockPos chest;
    private ChestMenu menu;
    private List<Slot> source;
    private List<Slot> target;
    private List<Stack> expectedSource;
    private List<Stack> expectedTarget;
    private List<TransferPlan> plan;
    private Outcome outcome = Outcome.RUNNING;
    private int moved;
    private String detail;

    Transfer(String item, int count, boolean deposit, BlockPos chest) {
        if (!items().contains(item)) throw new IllegalArgumentException("Unsupported transfer item");
        if (count < 1 || count > 64) throw new IllegalArgumentException("Transfer count must be 1 to 64");
        this.item = item;
        this.count = count;
        this.deposit = deposit;
        this.chest = chest.immutable();
        detail = progress();
    }

    static List<String> items() { return TransferPlan.ITEMS; }

    @Override public String detail() { return detail; }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (!canUseMenu(player) || !singleChest(player)) return fail("Chest unavailable");
        if (menu == null) return open(player);
        if (player.containerMenu != menu || !unchanged()) return fail("Chest or inventory changed");

        var step = plan.get(moved);
        if (!moveOne(player, source.get(step.source()), target.get(step.target()))) return fail("Transfer rejected");
        expectedSource.set(step.source(), expectedSource.get(step.source()).minusOne());
        expectedTarget.set(step.target(), new Stack(item, expectedTarget.get(step.target()).count() + 1));
        if (!unchanged()) return fail("Transfer unconfirmed");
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
        int limit = source.stream().filter(slot -> item.equals(read(slot.getItem()).id()))
                .mapToInt(slot -> slot.getItem().getMaxStackSize()).findFirst().orElse(0);
        var batch = TransferPlan.prepare(item, count, limit, expectedSource, expectedTarget);
        if (batch.isEmpty()) return fail("Insufficient items or space");
        plan = batch.get();
        return outcome;
    }

    private static List<Stack> snapshot(List<Slot> slots) {
        var stacks = new ArrayList<Stack>(slots.size());
        for (Slot slot : slots) stacks.add(read(slot.getItem()));
        return stacks;
    }

    private boolean unchanged() {
        return expectedSource.equals(snapshot(source)) && expectedTarget.equals(snapshot(target));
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
