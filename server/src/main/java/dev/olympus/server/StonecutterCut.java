package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * One load through a stonecutter: put the blocks in, choose the shape, take everything out with one shift-click.
 * The buttons are the server's own list for this input, and the pack is counted before and after.
 */
final class StonecutterCut implements Skill {
    private final Claims claims;
    private final SchematicMaterials.Recipe recipe;
    private final String input;
    private final int wanted;
    private final Navigator route = new Navigator();
    private final StepAround around = new StepAround();
    private Walk walk;
    private Stations.Spot shared;
    private StonecutterMenu menu;
    private BlockPos station;
    private int ticks, queued, load, before;
    private String detail;

    StonecutterCut(Claims claims, SchematicMaterials.Recipe recipe, String input, int batches) {
        if (recipe.kind() != SchematicMaterials.Kind.STONECUT || !recipe.slots().getFirst().contains(input))
            throw new IllegalArgumentException("Expected a stonecutter recipe");
        this.claims = claims;
        this.recipe = recipe;
        this.input = input;
        wanted = Math.clamp(batches, 1, 64);
        detail = "cutting " + recipe.output();
    }

    String output() { return recipe.output(); }
    int outputCount(String item) { return recipe.output().equals(item) ? wanted * recipe.count() : 0; }

    private Item product() { return BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(recipe.output())); }

    /** Blocks of the input whose product fits into the pack, once they have left it themselves. */
    private int fits(EntityPlayerMPFake p, int blocks) {
        var output = new ItemStack(product());
        int space = 0, left = blocks;
        for (var stack : p.getInventory().getNonEquipmentItems()) {
            boolean source = MenuActions.read(stack).id().equals(input);
            if (stack.isEmpty()) space += output.getMaxStackSize();
            else if (source && stack.getCount() <= left) {
                left -= stack.getCount();
                space += output.getMaxStackSize();
            } else if (ItemStack.isSameItemSameComponents(stack, output)) space += output.getMaxStackSize() - stack.getCount();
        }
        return Math.min(blocks, space / recipe.count());
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 2400 || !p.isAlive() || p.gameMode() != net.minecraft.world.level.GameType.SURVIVAL) return fail(p, "cutting interrupted");
        if (menu == null) return open(p);
        if (p.containerMenu != menu || !menu.stillValid(p) || !menu.getCarried().isEmpty()) return fail(p, "stonecutter closed");
        var in = menu.getSlot(StonecutterMenu.INPUT_SLOT);
        int inside = in.getItem().getCount();
        if (inside < load) {
            // The smallest stack first frees a slot. A whole stack goes in with one click and the rest one by one.
            net.minecraft.world.inventory.Slot source = null;
            for (int i = 0; i < 36; i++) {
                var index = menu.findSlot(p.getInventory(), i);
                if (index.isEmpty()) continue;
                var slot = menu.getSlot(index.getAsInt());
                if (MenuActions.read(slot.getItem()).id().equals(input)
                        && (source == null || slot.getItem().getCount() < source.getItem().getCount())) source = slot;
            }
            if (source == null) return fail(p, "missing " + input);
            int stack = source.getItem().getCount();
            if (!MenuActions.move(p, source, in, stack <= load - inside ? stack : 1)) return fail(p, "input rejected");
            detail = "loading " + input + " " + in.getItem().getCount() + "/" + load;
            return Outcome.RUNNING;
        }
        int button = button();
        if (button < 0) return fail(p, "no such cut");
        if (menu.getSelectedRecipeIndex() != button) {
            p.connection.handleContainerButtonClick(new ServerboundContainerButtonClickPacket(menu.containerId, button));
            return menu.getSelectedRecipeIndex() == button ? Outcome.RUNNING : fail(p, "shape rejected");
        }
        var result = menu.getSlot(StonecutterMenu.RESULT_SLOT);
        if (!MenuActions.read(result.getItem()).equals(new Stack(recipe.output(), recipe.count())) || !result.mayPickup(p))
            return fail(p, "unexpected cut");
        // Shift-click cuts until the input is used up, for a player as for a worker.
        MenuActions.click(p, result.index, 0, ContainerInput.QUICK_MOVE);
        int got = p.getInventory().countItem(product()) - before;
        if (p.containerMenu != menu || in.hasItem() || got < load * recipe.count()) return fail(p, "output not confirmed");
        detail = "cut " + recipe.output() + " " + got;
        close(p);
        return Outcome.SUCCESS;
    }

    private Outcome open(EntityPlayerMPFake p) {
        if (!MenuActions.canUseMenu(p) || p.containerMenu != p.inventoryMenu) return fail(p, "another menu is open");
        if (station == null) station = Workshop.visible(p, Blocks.STONECUTTER);
        if (station == null) return approach(p);
        if (!claims.acquire(p, station, this)) {
            detail = "waiting for the shared stonecutter";
            return ++queued > 160 ? fail(p, "stonecutter busy") : Outcome.RUNNING;
        }
        if (p.getEyePosition().distanceTo(Vec3.atCenterOf(station)) > 4.3) {
            var walk = route.tick(p, Vec3.atBottomCenterOf(station), 1.8);
            return walk == Navigator.Result.WALKING ? Outcome.RUNNING : fail(p, "cannot reach the stonecutter");
        }
        route.stop(p);
        if (!p.onGround() || around.tick(p, station)) return Outcome.RUNNING;
        if (!UseBlock.open(p, station, Blocks.STONECUTTER) || !(p.containerMenu instanceof StonecutterMenu open))
            return fail(p, "cannot open the stonecutter");
        menu = open;
        if (!claims.building(station)) Stations.share(p, Blocks.STONECUTTER, station);
        if (menu.hasInputItem()) return fail(p, "stonecutter in use");
        load = fits(p, Math.min(wanted, SchematicSupply.held(p).getOrDefault(input, 0)));
        before = p.getInventory().countItem(product());
        return load > 0 ? Outcome.RUNNING : fail(p, "needs space for the cuts");
    }

    /** The one the crew set down may be around a corner of the yard. */
    private Outcome approach(EntityPlayerMPFake p) {
        if (walk == null) {
            shared = Stations.shared(p, Blocks.STONECUTTER, Stonecutting.NEAR);
            if (shared == null) return fail(p, "needs a visible stonecutter");
            walk = new Walk(shared.stance(), 0.8).surfaceTrip(p.blockPosition());
        }
        var step = walk.tick(p);
        if (step == Outcome.RUNNING) {
            detail = "walking to the stonecutter";
            return step;
        }
        walk.stop(p);
        walk = null;
        // Somebody has packed it up, or there is no way there any more.
        if (Workshop.visible(p, Blocks.STONECUTTER) == null) {
            Stations.gone(Blocks.STONECUTTER, shared.pos());
            return fail(p, "the stonecutter is gone");
        }
        return Outcome.RUNNING;
    }

    /** The place of this recipe in the list that the menu shows for the block inside. */
    private int button() {
        var shown = menu.getVisibleRecipes().entries();
        for (int i = 0; i < shown.size() && i < 64; i++) {
            var holder = shown.get(i).recipe().recipe();
            if (holder.isPresent() && holder.get().id().identifier().toString().equals(recipe.id())) return i;
        }
        return -1;
    }

    /** Closing hands back whatever is still inside, as for any player. */
    private void close(EntityPlayerMPFake p) {
        if (menu != null && p.containerMenu == menu && !p.isRemoved()) p.closeContainer();
        claims.release(this);
        if (walk != null) walk.stop(p);
        walk = null;
        route.stop(p);
        around.stop(p);
    }

    private Outcome fail(EntityPlayerMPFake p, String reason) {
        detail = reason + " (" + recipe.output() + ")";
        close(p);
        return Outcome.FAILED;
    }

    @Override public String skillName() { return "craft"; }
    @Override public String detail() { return detail; }
    /** Nothing is ever half cut. The next look starts at the station again. */
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        close(p);
        menu = null;
        return true;
    }
    @Override public void stop(EntityPlayerMPFake p) { close(p); }
}
