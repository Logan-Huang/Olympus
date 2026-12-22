package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Craft one batch of any plain vanilla recipe from the server's own recipe data. Each ingredient is a
 * real click from the worker's inventory into the grid. The result must match the recipe's own output.
 */
final class SchematicCraft implements Skill {
    private final Claims claims;
    private final SchematicMaterials.Recipe recipe;
    private final List<String> inputs;
    private final int batches;
    private final Navigator route = new Navigator();
    private final StepAround around = new StepAround();
    private AbstractCraftingMenu menu;
    private BlockPos table;
    private List<Stack> expected;
    private int cell, done, ticks;
    private String detail;

    SchematicCraft(Claims claims, SchematicMaterials.Recipe recipe, List<String> inputs, int batches) {
        if (recipe.kind() != SchematicMaterials.Kind.CRAFT || inputs.size() != recipe.slots().size())
            throw new IllegalArgumentException("Expected a crafting recipe");
        this.claims = claims;
        this.recipe = recipe;
        this.inputs = List.copyOf(inputs);
        this.batches = Math.clamp(batches, 1, 16);
        detail = "crafting " + recipe.output();
    }

    /** Grid cell for slot i when the pattern sits in the top-left corner of a square grid. */
    private int cell(int i, int grid) {
        if (!recipe.shaped()) return i;
        return i / recipe.width() * grid + i % recipe.width();
    }

    private static boolean empty(AbstractCraftingMenu menu) {
        return !menu.getResultSlot().hasItem() && menu.getInputGridSlots().stream().noneMatch(s -> s.hasItem());
    }

    private int find(String id) {
        // Consume a partial stack first. This can free the only slot available for the result.
        int best = -1;
        for (int i = 0; i < expected.size(); i++) if (expected.get(i).id().equals(id)
                && (best < 0 || expected.get(i).count() < expected.get(best).count())) best = i;
        return best;
    }

    /** A full pack can still polish an entire stack. Drag the source evenly over the four
     * crafting slots, then shift-click the result back into the freed inventory space. */
    private static int wholeStack(SchematicMaterials.Recipe recipe, List<String> inputs, int remaining, List<Stack> expected) {
        if (recipe.table() || recipe.count() != 4 || inputs.size() != 4 || inputs.getFirst().isEmpty()
                || inputs.stream().anyMatch(id -> !id.equals(inputs.getFirst()))) return -1;
        for (int i = 0; i < expected.size(); i++) {
            var stack = expected.get(i);
            if (stack.id().equals(inputs.getFirst()) && stack.count() > 4 && stack.count() % 4 == 0
                    && stack.count() / 4 <= remaining) return i;
        }
        return -1;
    }

    static boolean fits(EntityPlayerMPFake p, SchematicMaterials.Recipe recipe, List<String> inputs,
                        int remaining, List<Stack> expected) {
        var result = BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(recipe.output()));
        if (MenuActions.hasRoom(p, new ItemStack(result, recipe.count()))
                || wholeStack(recipe, inputs, remaining, expected) >= 0) return true;
        for (var stack : expected)
            if (stack.count() > 0 && stack.count() <= java.util.Collections.frequency(inputs, stack.id())) return true;
        return false;
    }

    private boolean drag(EntityPlayerMPFake p, int from) {
        var index = menu.findSlot(p.getInventory(), from);
        if (index.isEmpty()) return false;
        var source = menu.getSlot(index.getAsInt());
        var original = expected.get(from);
        if (!original.equals(MenuActions.read(source.getItem())) || !source.mayPickup(p)) return false;
        touched = true;
        MenuActions.click(p, source.index, 0, ContainerInput.PICKUP);
        if (p.containerMenu != menu || !original.equals(MenuActions.read(menu.getCarried()))) return false;
        dragInput(p, source.index, AbstractContainerMenu.QUICKCRAFT_HEADER_START);
        for (var slot : menu.getInputGridSlots()) dragInput(p, slot.index, AbstractContainerMenu.QUICKCRAFT_HEADER_CONTINUE);
        dragInput(p, source.index, AbstractContainerMenu.QUICKCRAFT_HEADER_END);
        if (p.containerMenu != menu || !menu.getCarried().isEmpty() || source.hasItem()) return false;
        var each = new Stack(original.id(), original.count() / 4);
        for (var slot : menu.getInputGridSlots()) if (!each.equals(MenuActions.read(slot.getItem()))) return false;
        var result = menu.getResultSlot();
        if (!new Stack(recipe.output(), 4).equals(MenuActions.read(result.getItem())) || !result.mayPickup(p)
                || result.getItem().getMaxStackSize() < original.count()) return false;
        var output = result.getItem().getItem();
        int before = p.getInventory().countItem(output);
        MenuActions.click(p, result.index, 0, ContainerInput.QUICK_MOVE);
        return p.containerMenu == menu && menu.getCarried().isEmpty() && empty(menu)
                && p.getInventory().countItem(output) == before + original.count();
    }

    private void dragInput(EntityPlayerMPFake p, int index, int header) {
        if (p.containerMenu == menu) MenuActions.click(p, index,
                AbstractContainerMenu.getQuickcraftMask(header, AbstractContainerMenu.QUICKCRAFT_TYPE_CHARITABLE),
                ContainerInput.QUICK_CRAFT);
    }

    private boolean touched;

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 1200 || !MenuActions.canUseMenu(p)) return fail(p, "crafting interrupted");
        if (menu == null) {
            if (!recipe.table()) {
                if (p.containerMenu != p.inventoryMenu) return fail(p, "another menu is open");
                menu = p.inventoryMenu;
            } else {
                if (table == null) table = Workshop.visible(p, Blocks.CRAFTING_TABLE);
                if (table == null) return fail(p, "needs a visible crafting table");
                if (!claims.acquire(p, table, this)) {
                    detail = "waiting for the shared crafting table";
                    return ticks > 160 ? fail(p, "crafting table busy") : Outcome.RUNNING;
                }
                if (p.getEyePosition().distanceTo(Vec3.atCenterOf(table)) > 4.3) {
                    var walk = route.tick(p, Vec3.atBottomCenterOf(table), 1.8);
                    return walk == Navigator.Result.WALKING ? Outcome.RUNNING : fail(p, "cannot reach crafting table");
                }
                route.stop(p);
                if (!p.onGround() || around.tick(p, table)) return Outcome.RUNNING;
                if (!UseBlock.open(p, table, Blocks.CRAFTING_TABLE) || !(p.containerMenu instanceof CraftingMenu open))
                    return fail(p, "cannot open crafting table");
                menu = open;
            }
            if (!empty(menu)) return fail(p, "crafting grid in use");
            expected = MenuActions.inventory(p);
        }
        if (p.containerMenu != menu) return fail(p, "menu closed");
        if (cell == 0 && p.getInventory().getFreeSlot() < 0) {
            if (!fits(p, recipe, inputs, batches - done, expected)) {
                if (done == 0) return fail(p, "needs space for output");
                close(p);
                return Outcome.SUCCESS;
            }
            int from = wholeStack(recipe, inputs, batches - done, expected);
            if (from >= 0) {
                if (!drag(p, from)) return fail(p, "stack craft not confirmed");
                done += expected.get(from).count() / 4;
                return crafted(p);
            }
        }
        int grid = menu.getGridWidth();
        while (cell < inputs.size() && inputs.get(cell).isEmpty()) cell++;
        if (cell < inputs.size()) {
            int from = find(inputs.get(cell));
            if (from < 0) return fail(p, "missing " + inputs.get(cell));
            var slot = menu.getInputGridSlots().get(cell(cell, grid));
            touched = true;
            if (!MenuActions.placeOne(p, from, slot, expected)) return fail(p, "ingredient transfer rejected");
            cell++;
            detail = "crafting " + recipe.output() + " " + done + "/" + batches;
            return Outcome.RUNNING;
        }
        var result = menu.getResultSlot();
        var want = new Stack(recipe.output(), recipe.count());
        if (!MenuActions.read(result.getItem()).equals(want) || !result.mayPickup(p)) return fail(p, "unexpected recipe result");
        if (!MenuActions.take(p, result, want) || !empty(menu)) return fail(p, "output not confirmed");
        done++;
        return crafted(p);
    }

    private Outcome crafted(EntityPlayerMPFake p) {
        cell = 0;
        expected = MenuActions.inventory(p);
        detail = "crafted " + recipe.output() + " " + done + "/" + batches;
        if (done < batches && inputs.stream().filter(s -> !s.isEmpty()).allMatch(s -> find(s) >= 0)) return Outcome.RUNNING;
        close(p);
        return Outcome.SUCCESS;
    }

    private void close(EntityPlayerMPFake p) {
        // Closing also returns anything left in the inventory's own 2 x 2 grid, as vanilla does.
        if (menu != null && p.containerMenu == menu && (menu instanceof CraftingMenu || touched) && !p.isRemoved()) p.closeContainer();
        claims.release(this);
    }

    private Outcome fail(EntityPlayerMPFake p, String reason) {
        detail = reason + " (" + recipe.output() + ")";
        // Vanilla returns grid contents to the inventory when the menu closes, including the inventory's own grid.
        if (menu != null && p.containerMenu == menu && (menu instanceof CraftingMenu || touched) && !p.isRemoved()) p.closeContainer();
        claims.release(this);
        route.stop(p);
        around.stop(p);
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return cell == 0; }
    @Override public void stop(EntityPlayerMPFake p) {
        route.stop(p);
        around.stop(p);
        close(p);
    }
}
