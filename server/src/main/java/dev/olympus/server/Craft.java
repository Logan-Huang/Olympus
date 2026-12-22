package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static dev.olympus.server.MenuActions.*;

/** Moves one ingredient per tick. Every click goes through the vanilla server packet listener. */
final class Craft implements Skill {
    private final String recipe;
    private final int times;
    private AbstractCraftingMenu menu;
    private List<CraftPlan> plans;
    private List<Stack> expectedInventory;
    private List<Stack> expectedGrid;
    private Outcome outcome = Outcome.RUNNING;
    private String detail;
    private int completed;
    private int placed;
    private boolean touched;
    private FrameKit.Batch frame;
    /** Requests: one tool made to hand to a player, so the crafter's own equal tool does not block it. */
    private boolean gift;
    private boolean rockPick;

    static Craft rockPick() {
        var craft = new Craft("stone_pickaxe", 1);
        craft.rockPick = true;
        return craft;
    }

    static Craft gift(String recipe) {
        var craft = new Craft(recipe, 1);
        craft.gift = true;
        return craft;
    }

    Craft(String recipe, int times) {
        if (!recipes().contains(recipe) && !CraftPlan.kitRecipe(recipe)) throw new IllegalArgumentException("Unsupported craft recipe");
        if (times < 1 || times > 64) throw new IllegalArgumentException("Craft count must be 1 to 64");
        this.recipe = recipe;
        this.times = times;
        detail = "Preparing " + recipe;
    }

    Craft(FrameKit.Batch batch) {
        this(batch.recipe(), batch.times());
        frame = batch;
    }

    /** The private assembly menu can request only a typed, preflighted component. */
    Craft(MachineParts.Batch batch) {
        recipe = batch.part().recipe();
        times = batch.times();
        detail = "Preparing " + recipe;
    }

    static List<String> recipes() {
        return CraftPlan.recipes();
    }

    static boolean needsTable(String recipe) {
        if (!recipes().contains(recipe) && !CraftPlan.kitRecipe(recipe)) throw new IllegalArgumentException("Unsupported craft recipe");
        return !CraftPlan.fits(recipe, 2);
    }

    @Override
    public String detail() {
        return detail;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (!ready(player)) return fail(player, "No valid crafting menu");
        if (menu == null) {
            if (rockPick && (!FieldKit.advancedPick(player)
                    || player.getInventory().countItem(net.minecraft.world.item.Items.STONE_PICKAXE) != 0))
                return fail(player, "Mining loadout changed");
            if (FieldTools.tier(recipe) > 0 && (times != 1 || !gift && !rockPick && FieldTools.redundant(player, recipe)))
                return fail(player, "Already equipped or more than one tool requested");
            menu = (AbstractCraftingMenu) player.containerMenu;
            if (!empty(menu)) return fail(player, "Crafting grid in use");
            if (!CraftPlan.fits(recipe, menu.getGridWidth())) return fail(player, "Open a crafting table");
            expectedGrid = new ArrayList<>(Collections.nCopies(menu.getInputGridSlots().size(), Stack.EMPTY));
            expectedInventory = inventory(player);
            var available = frame == null ? expectedInventory : frame.inputs(expectedInventory);
            var batch = CraftPlan.prepare(recipe, times, menu.getGridWidth(), available);
            if (batch.isEmpty()) return fail(player, "Insufficient ingredients");
            plans = batch.get();
            if (frame != null && plans.stream().anyMatch(plan -> !plan.output().equals(frame.output())))
                return fail(player, "Wrong material for imported plan");
        }
        var observed = inventory(player);
        if (player.containerMenu != menu || !CraftPlan.unchangedOrAdded(expectedInventory, observed) || !gridMatches()) {
            return fail(player, "Menu or ingredients changed");
        }
        // Keep the original transfers. Each individual click still checks the full synchronous inventory delta.
        expectedInventory = observed;

        var plan = plans.get(completed);
        if (placed < plan.transfers().size()) {
            var next = plan.transfers().get(placed);
            if (!placeOne(player, next)) return fail(player, "Ingredient transfer rejected");
            placed++;
            detail = recipe + " " + completed + "/" + times + ", grid " + placed + "/" + plan.transfers().size();
            return Outcome.RUNNING;
        }

        Slot slot = menu.getResultSlot();
        if (!read(slot.getItem()).equals(new Stack(plan.output(), plan.amount())) || !slot.mayPickup(player)) {
            return fail(player, "Unexpected or unavailable recipe result");
        }
        if (!hasRoom(player, slot.getItem())) return fail(player, "No room for output");
        if (!take(player, slot, new Stack(plan.output(), plan.amount())) || !empty(menu)) {
            return fail(player, "Output not confirmed");
        }
        touched = false;
        placed = 0;
        completed++;
        detail = "Crafted " + recipe + " " + completed + "/" + times;
        if (completed == times) {
            outcome = Outcome.SUCCESS;
        } else {
            expectedInventory = inventory(player);
            Collections.fill(expectedGrid, Stack.EMPTY);
        }
        return outcome;
    }

    private boolean placeOne(EntityPlayerMPFake player, CraftPlan.Transfer transfer) {
        var cell = menu.getInputGridSlots().get(transfer.cell());
        var stack = expectedInventory.get(transfer.inventorySlot());
        touched = true;
        if (!MenuActions.placeOne(player, transfer.inventorySlot(), cell, expectedInventory)) return false;
        expectedGrid.set(transfer.cell(), new Stack(stack.id(), 1));
        return gridMatches();
    }

    private boolean gridMatches() {
        var grid = menu.getInputGridSlots();
        for (int i = 0; i < grid.size(); i++) {
            if (!expectedGrid.get(i).equals(read(grid.get(i).getItem()))) return false;
        }
        return true;
    }

    private static boolean ready(EntityPlayerMPFake player) {
        return canUseMenu(player)
                && (player.containerMenu == player.inventoryMenu || player.containerMenu instanceof CraftingMenu);
    }

    private static boolean empty(AbstractCraftingMenu menu) {
        return !menu.getResultSlot().hasItem() && menu.getInputGridSlots().stream().noneMatch(Slot::hasItem);
    }

    /** Use a hotbar key or a number-key swap from the player's own storage. */
    static boolean select(EntityPlayerMPFake player, int inventorySlot) {
        if (inventorySlot < 0 || inventorySlot >= Inventory.INVENTORY_SIZE || !ready(player)
                || !empty((AbstractCraftingMenu) player.containerMenu)) return false;
        var inventory = player.getInventory();
        var expected = inventory.getItem(inventorySlot).copy();
        if (Inventory.isHotbarSlot(inventorySlot)) {
            player.connection.handleSetCarriedItem(new ServerboundSetCarriedItemPacket(inventorySlot));
            if (inventory.getSelectedSlot() != inventorySlot) return false;
        } else {
            var source = player.containerMenu.findSlot(inventory, inventorySlot);
            if (source.isEmpty()) return false;
            var previous = player.getMainHandItem().copy();
            click(player, source.getAsInt(), inventory.getSelectedSlot(), ContainerInput.SWAP);
            if (!ItemStack.matches(previous, inventory.getItem(inventorySlot))) return false;
        }
        return ItemStack.matches(expected, player.getMainHandItem());
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail(player, "Cancelled");
    }

    private Outcome fail(EntityPlayerMPFake player, String reason) {
        detail = reason + " (" + recipe + " " + completed + "/" + times + ")";
        outcome = Outcome.FAILED;
        // Vanilla returns the cursor and grid to inventory on close. Do not touch a replacement menu.
        if (touched && player.containerMenu == menu && !player.isRemoved()) player.closeContainer();
        return outcome;
    }
}
