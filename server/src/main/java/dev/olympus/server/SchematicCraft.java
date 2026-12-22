package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.AbstractCraftingMenu;
import net.minecraft.world.inventory.CraftingMenu;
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

    private int find(EntityPlayerMPFake p, String id) {
        for (int i = 0; i < expected.size(); i++) if (expected.get(i).id().equals(id)) return i;
        return -1;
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
                if (!claims.acquire(p, table, this)) return fail(p, "crafting table busy");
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
        int grid = menu.getGridWidth();
        while (cell < inputs.size() && inputs.get(cell).isEmpty()) cell++;
        if (cell < inputs.size()) {
            int from = find(p, inputs.get(cell));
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
        cell = 0;
        expected = MenuActions.inventory(p);
        detail = "crafted " + recipe.output() + " " + done + "/" + batches;
        if (done < batches && inputs.stream().filter(s -> !s.isEmpty()).allMatch(s -> find(p, s) >= 0)) return Outcome.RUNNING;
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
