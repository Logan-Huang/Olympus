package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.SmeltPlan.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

import static dev.olympus.server.MenuActions.*;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.FUEL_SLOT;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.INGREDIENT_SLOT;

/** Open a reserved, observed furnace, feed one input at a time and collect the confirmed output. */
final class Smelt implements Skill {
    private final String recipe;
    private final int times;
    private final BlockPos furnace;
    private final String wood;
    private FurnaceMenu menu;
    private SmeltPlan plan;
    private List<Stack> expected;
    private Stack input = Stack.EMPTY;
    private Stack fuel = Stack.EMPTY;
    private int fuelUsed;
    /** The last job left the fire burning. It cooks the first of this batch, and whatever fuel it saves goes back in the pack. */
    private boolean warm;
    private int completed;
    private int waiting;
    private Outcome outcome = Outcome.RUNNING;
    private String detail;

    Smelt(String recipe, int times, BlockPos furnace) {
        this(recipe, times, furnace, null);
    }

    Smelt(String recipe, int times, BlockPos furnace, String wood) {
        if (!recipes().contains(recipe)) throw new IllegalArgumentException("Unsupported smelting recipe");
        if (times < 1 || times > 64) throw new IllegalArgumentException("Smelt count must be 1 to 64");
        this.recipe = recipe;
        this.times = times;
        this.furnace = furnace.immutable();
        this.wood = wood;
        detail = "Preparing " + recipe;
    }

    static List<String> recipes() { return SmeltPlan.RECIPES; }

    @Override public String detail() { return detail; }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (menu == null) return open(player);
        if (!accessible(player)) return fail("Lost access to furnace");
        // A block from digging the furnace alcove can arrive after opening
        // the menu. Accept ordinary pickups only, retaining the same planned
        // source slots and the exact container and per-click checks.
        var observed = inventory(player);
        if (!observe() || !CraftPlan.unchangedOrAdded(expected, observed)) return fail("Furnace or inventory changed");
        expected = observed;
        if (++waiting > SmeltPlan.COOK_TICKS + 60) return fail("Furnace stalled");
        if (completed == times) {
            if (warm && fuel.count() > 0) {
                if (!take(player, menu.getSlot(FUEL_SLOT), fuel)) return fail("Spare fuel not returned");
                fuel = Stack.EMPTY;
                expected = inventory(player);
            }
            if (!fuel.equals(Stack.EMPTY) || !warm && fuelUsed != plan.fuels().size()
                    || !take(player, menu.getResultSlot(), new Stack(recipe, times))) {
                return fail("Smelting output not confirmed");
            }
            outcome = Outcome.SUCCESS;
            detail = "Smelted " + recipe + " " + completed + "/" + times;
            player.closeContainer();
            return outcome;
        }

        if (input.equals(Stack.EMPTY)) {
            int slot = plan.inputs().get(completed);
            String id = expected.get(slot).id();
            if (!placeOne(player, slot, menu.getSlot(INGREDIENT_SLOT), expected)) return fail("Input rejected");
            input = new Stack(id, 1);
        } else if (fuel.equals(Stack.EMPTY) && fuelUsed < plan.fuels().size()) {
            // Keep at most one spare in the fuel slot so different plank species can be combined.
            int slot = plan.fuels().get(fuelUsed);
            String id = expected.get(slot).id();
            if (!placeOne(player, slot, menu.getSlot(FUEL_SLOT), expected)) return fail("Fuel rejected");
            fuel = new Stack(id, 1);
            fuelUsed++;
        }
        detail = "Smelting " + recipe + " " + completed + "/" + times;
        return outcome;
    }

    private Outcome open(EntityPlayerMPFake player) {
        if (player.containerMenu != player.inventoryMenu || !canUseMenu(player)
                || player.inventoryMenu.getInputGridSlots().stream().anyMatch(Slot::hasItem)) {
            return fail("Inventory menu in use");
        }
        expected = inventory(player);
        var stock = player.getInventory().getNonEquipmentItems().stream()
                .map(stack -> {
                    var use = material(stack);
                    if ((use == Material.LOG || use == Material.PLANK) && !StudioTimber.accepts(read(stack).id(), wood))
                        use = Material.OTHER;
                    return new SmeltPlan.Stock(use, stack.getCount());
                }).toList();
        var batch = SmeltPlan.prepare(recipe, times, stock);
        if (batch.isEmpty()) return fail("Insufficient ingredients or fuel");
        if (!batch.get().fits(recipe, stock)) return fail("No room for smelting output");
        if (!UseBlock.open(player, furnace, Blocks.FURNACE)
                || !(player.containerMenu instanceof FurnaceMenu opened)) return fail("Cannot open furnace");
        menu = opened;
        if (menu.getBurnProgress() != 0 || menu.getSlot(INGREDIENT_SLOT).hasItem()
                || menu.getSlot(FUEL_SLOT).hasItem() || menu.getResultSlot().hasItem()) {
            return fail("Furnace in use");
        }
        warm = menu.isLit();
        plan = batch.get();
        return outcome;
    }

    private Material material(ItemStack stack) {
        String id = read(stack).id();
        if (stack.isEmpty() || id.startsWith("reserved:")) return Material.OTHER;
        if (FieldMaterials.GLAZED.contains(recipe)) {
            if (id.equals(FieldMaterials.input(recipe))) return Material.COLORED;
            if (id.equals(recipe)) return Material.GLAZED;
        }
        if (stack.is(ItemTags.LOGS_THAT_BURN)) return Material.LOG;
        if (stack.is(ItemTags.PLANKS) && stack.has(DataComponents.COOKING_FUEL)) return Material.PLANK;
        return switch (id) {
            case "beef" -> Material.BEEF;
            case "cooked_beef" -> Material.COOKED_BEEF;
            case "porkchop" -> Material.PORKCHOP;
            case "cooked_porkchop" -> Material.COOKED_PORKCHOP;
            case "mutton" -> Material.MUTTON;
            case "cooked_mutton" -> Material.COOKED_MUTTON;
            case "chicken" -> Material.CHICKEN;
            case "cooked_chicken" -> Material.COOKED_CHICKEN;
            case "rabbit" -> Material.RABBIT;
            case "cooked_rabbit" -> Material.COOKED_RABBIT;
            case "cod" -> Material.COD;
            case "cooked_cod" -> Material.COOKED_COD;
            case "salmon" -> Material.SALMON;
            case "cooked_salmon" -> Material.COOKED_SALMON;
            case "raw_iron" -> Material.RAW_IRON;
            case "iron_ingot" -> Material.IRON_INGOT;
            case "raw_gold" -> Material.RAW_GOLD;
            case "gold_ingot" -> Material.GOLD_INGOT;
            case "ancient_debris" -> Material.ANCIENT_DEBRIS;
            case "netherite_scrap" -> Material.NETHERITE_SCRAP;
            case "raw_copper" -> Material.RAW_COPPER;
            case "copper_ingot" -> Material.COPPER_INGOT;
            case "sand", "red_sand" -> Material.SAND;
            case "glass" -> Material.GLASS;
            case "cobblestone" -> Material.COBBLESTONE;
            case "stone" -> Material.STONE;
            case "clay_ball" -> Material.CLAY_BALL;
            case "clay" -> Material.CLAY;
            case "brick" -> Material.BRICK;
            case "terracotta" -> Material.TERRACOTTA;
            case "quartz_block" -> Material.QUARTZ_BLOCK;
            case "smooth_quartz" -> Material.SMOOTH_QUARTZ;
            case "coal" -> Material.COAL;
            case "charcoal" -> Material.CHARCOAL;
            default -> Material.OTHER;
        };
    }

    private boolean accessible(EntityPlayerMPFake player) {
        return player.containerMenu == menu && canUseMenu(player) && Protection.permits(player, furnace)
                && !Protection.blocked(player.level(), player.blockPosition())
                && player.isWithinBlockInteractionRange(furnace, 0)
                && (Sight.sees(player, furnace) || UseBlock.seesFurnaceTop(player, furnace));
    }

    /** Only the paired loss of an input and gain of its exact output counts as completion. */
    private boolean observe() {
        var actualInput = read(menu.getSlot(INGREDIENT_SLOT).getItem());
        var actualFuel = read(menu.getSlot(FUEL_SLOT).getItem());
        var actualOutput = read(menu.getResultSlot().getItem());
        boolean cooked = !input.equals(Stack.EMPTY) && actualInput.equals(Stack.EMPTY);
        int count = completed + (cooked ? 1 : 0);
        if (fuelUsed == 0 && menu.isLit() && !warm) return false;
        if (cooked && (!menu.isLit() || menu.getBurnProgress() != 0)) return false;
        if (!cooked && !actualInput.equals(input)) return false;
        if (!actualOutput.equals(count == 0 ? Stack.EMPTY : new Stack(recipe, count))) return false;
        if (!actualFuel.equals(fuel) && (!actualFuel.equals(Stack.EMPTY) || !menu.isLit()
                || menu.getLitProgress() < 0.99f)) return false;
        if (cooked) waiting = 0;
        completed = count;
        input = actualInput;
        fuel = actualFuel;
        return true;
    }

    private Outcome fail(String reason) {
        detail = reason + " (" + recipe + " " + completed + "/" + times + ")";
        outcome = Outcome.FAILED;
        return outcome;
    }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail("Cancelled");
        if (menu == null || player.containerMenu != menu || player.isRemoved()) return;
        try {
            // Closing a furnace leaves its contents inside. Reclaim only confirmed items if still permitted.
            if (plan != null && accessible(player) && observe()) {
                if (input.count() > 0 && !take(player, menu.getSlot(INGREDIENT_SLOT), input)) return;
                if (fuel.count() > 0 && !take(player, menu.getSlot(FUEL_SLOT), fuel)) return;
                if (completed > 0) take(player, menu.getResultSlot(), new Stack(recipe, completed));
            }
        } finally {
            if (player.containerMenu == menu) player.closeContainer();
        }
    }
}
