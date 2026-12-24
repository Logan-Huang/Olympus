package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Enchanting tables and brewing stands: find one by sight, remember the one a worker set up this
 * session, and move items through their menus with ordinary clicks, including customized stacks.
 */
final class Stations {
    private Stations() {}

    /** Where a worker put a station, and where it stood to use it. Session memory; every use rechecks by sight. */
    record Spot(String dimension, BlockPos pos, BlockPos stance) {}
    private static final Map<UUID, Map<Block, Spot>> placed = new HashMap<>();

    static void remember(EntityPlayerMPFake p, Block block, BlockPos pos, BlockPos stance) {
        placed.computeIfAbsent(p.getUUID(), id -> new HashMap<>())
                .put(block, new Spot(p.level().dimension().identifier().toString(), pos.immutable(), stance.immutable()));
    }

    /** The remembered station in this dimension within 48 blocks, or null. */
    static Spot remembered(EntityPlayerMPFake p, Block block) {
        var spot = placed.getOrDefault(p.getUUID(), Map.of()).get(block);
        if (spot == null || !spot.dimension().equals(p.level().dimension().identifier().toString())
                || spot.pos().distSqr(p.blockPosition()) > 48 * 48) return null;
        return spot;
    }

    static void forget(EntityPlayerMPFake p, Block block) {
        var spots = placed.get(p.getUUID());
        if (spots != null) spots.remove(block);
    }

    /** Stations that workers set down for the whole crew. A yard has one or two, and every use rechecks by sight. */
    private static final Map<Block, java.util.List<Spot>> common = new HashMap<>();

    static void share(EntityPlayerMPFake p, Block block, BlockPos pos) {
        var spots = common.computeIfAbsent(block, b -> new java.util.ArrayList<>());
        spots.removeIf(s -> s.pos().equals(pos));
        spots.add(new Spot(p.level().dimension().identifier().toString(), pos.immutable(), p.blockPosition().immutable()));
        if (spots.size() > 16) spots.removeFirst();
    }

    static Spot shared(EntityPlayerMPFake p, Block block, int range) {
        String here = p.level().dimension().identifier().toString();
        return common.getOrDefault(block, java.util.List.of()).stream()
                .filter(s -> s.dimension().equals(here) && s.pos().distSqr(p.blockPosition()) <= (double) range * range)
                .min(java.util.Comparator.comparingDouble(s -> s.pos().distSqr(p.blockPosition()))).orElse(null);
    }

    static void gone(Block block, BlockPos pos) {
        common.getOrDefault(block, new java.util.ArrayList<>()).removeIf(s -> s.pos().equals(pos));
    }

    private static final int[] PITCHES = {1, 10, 18, 30, 42};

    /** A station in plain sight: within reach first, then the first exposed block along rays out to nine blocks. */
    static BlockPos visible(EntityPlayerMPFake p, Block block) {
        var near = Workshop.visible(p, block);
        if (near != null) return near;
        var spot = remembered(p, block);
        if (spot != null && Sight.sees(p, spot.pos()) && p.level().getBlockState(spot.pos()).is(block)
                && Protection.permits(p, spot.pos())) return spot.pos();
        var eye = p.getEyePosition();
        BlockPos best = null;
        double nearest = 9.5 * 9.5;
        for (int pitch : PITCHES) {
            for (int yaw = 0; yaw < 360; yaw += pitch >= 30 ? 12 : 6) {
                var hit = Sight.ray(p, eye.add(Vec3.directionFromRotation(pitch, yaw).scale(10)));
                if (hit == null || hit.getType() != HitResult.Type.BLOCK) continue;
                var pos = hit.getBlockPos();
                if (Math.abs(pos.getY() - p.getBlockY()) > 2 || !p.level().getBlockState(pos).is(block)) continue;
                double distance = eye.distanceToSqr(Vec3.atCenterOf(pos));
                if (distance < nearest && Protection.permits(p, pos)) {
                    best = pos.immutable();
                    nearest = distance;
                }
            }
        }
        return best;
    }

    /** Within reach, in sight and open to this worker. */
    static boolean usable(EntityPlayerMPFake p, BlockPos pos, Block block) {
        return Protection.permits(p, pos) && p.isWithinBlockInteractionRange(pos, 0) && Sight.sees(p, pos)
                && p.level().getBlockState(pos).is(block);
    }

    /**
     * Pick up a whole slot, put {@code amount} into an empty or matching slot (one right click per item
     * when splitting) and return the rest. Works for potions, damaged tools and armor. Confirms both sides.
     */
    static boolean carry(EntityPlayerMPFake p, Slot source, Slot target, int amount) {
        var menu = p.containerMenu;
        if (source == target || !menu.getCarried().isEmpty() || !source.hasItem() || !source.mayPickup(p)) return false;
        var original = source.getItem().copy();
        var prior = target.getItem().copy();
        if (amount < 1 || amount > original.getCount() || !target.mayPlace(original)
                || !prior.isEmpty() && !ItemStack.isSameItemSameComponents(prior, original)
                || prior.getCount() + amount > target.getMaxStackSize(original)) return false;
        MenuActions.click(p, source.index, 0, ContainerInput.PICKUP);
        if (menu != p.containerMenu || !ItemStack.matches(menu.getCarried(), original)) return false;
        if (amount == original.getCount()) MenuActions.click(p, target.index, 0, ContainerInput.PICKUP);
        else for (int i = 0; i < amount; i++) MenuActions.click(p, target.index, 1, ContainerInput.PICKUP);
        if (!menu.getCarried().isEmpty()) MenuActions.click(p, source.index, 0, ContainerInput.PICKUP);
        var placedStack = target.getItem();
        return menu == p.containerMenu && menu.getCarried().isEmpty()
                && ItemStack.isSameItemSameComponents(placedStack, original)
                && placedStack.getCount() == prior.getCount() + amount
                && (amount == original.getCount() ? !source.hasItem()
                : ItemStack.isSameItemSameComponents(source.getItem(), original)
                && source.getItem().getCount() == original.getCount() - amount);
    }

    /** Shift-click a slot into the pack and confirm the slot emptied and the cursor stayed clear. */
    static boolean quick(EntityPlayerMPFake p, Slot slot) {
        var menu = p.containerMenu;
        if (!slot.hasItem() || !slot.mayPickup(p) || !menu.getCarried().isEmpty()) return false;
        var item = slot.getItem().copy();
        int before = holding(p, item);
        MenuActions.click(p, slot.index, 0, ContainerInput.QUICK_MOVE);
        return menu == p.containerMenu && menu.getCarried().isEmpty() && !slot.hasItem()
                && holding(p, item) == before + item.getCount();
    }

    /** Items like this one, components included, in the pack, hotbar and worn slots. */
    static int holding(EntityPlayerMPFake p, ItemStack like) {
        int total = 0;
        var inventory = p.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) {
            var stack = inventory.getItem(i);
            if (ItemStack.isSameItemSameComponents(stack, like)) total += stack.getCount();
        }
        return total;
    }

    /** The inventory slot holding a plain stack of this item id, or -1. */
    static int plain(EntityPlayerMPFake p, String id) {
        for (int i = 0; i < net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE; i++)
            if (MenuActions.read(p.getInventory().getItem(i)).id().equals(id)) return i;
        return -1;
    }

    /** The menu slot showing this player inventory slot, or null. */
    static Slot menuSlot(EntityPlayerMPFake p, int inventorySlot) {
        var index = p.containerMenu.findSlot(p.getInventory(), inventorySlot);
        return index.isEmpty() ? null : p.containerMenu.getSlot(index.getAsInt());
    }
}
