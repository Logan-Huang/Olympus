package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Harvest only exposed stone ledges. Each stone has its own normal Gather claim, break and pickup. */
final class Quarry implements Skill {
    private final Claims claims;
    private final int count;
    private int initial;
    private int recovered;
    private int ticks;
    private BlockPos origin;
    private QuarryScan scan;
    private Gather gather;
    private BlockPos target;
    private Outcome outcome = Outcome.RUNNING;
    private String reason;
    private boolean exhausted;

    boolean exhausted() { return exhausted; }

    Quarry(Claims claims, int count) {
        if (count < 1 || count > 64) throw new IllegalArgumentException("Expected 1 to 64 cobblestone");
        this.claims = claims;
        this.count = count;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (outcome != Outcome.RUNNING) return outcome;
        if (++ticks > 120 + 500 * count) return fail(player, "timeout");
        if (!MenuActions.canUseMenu(player) || player.containerMenu != player.inventoryMenu || player.isPassenger()
                || player.isInWater() || player.isInLava() || player.isOnFire() || player.getHealth() <= 6
                || player.getFoodData().getFoodLevel() <= 0) return fail(player, "unsafe or busy");
        var inventory = player.getInventory();
        if (gather == null) {
            if (!player.onGround()) return Outcome.RUNNING;
            if (scan == null) {
                if (recovered == 0) initial = inventory.countItem(Items.COBBLESTONE);
                if (!supplied(player, count - recovered)) return fail(player, "need pickaxe durability and storage");
                origin = player.blockPosition().immutable();
                scan = new QuarryScan();
            }
            if (inventory.countItem(Items.COBBLESTONE) != initial + recovered) return fail(player, "inventory changed");
            if (!choose(player)) {
                exhausted = scan.exhausted();
                return exhausted ? fail(player, "no exposed unclaimed stone") : Outcome.RUNNING;
            }
        }
        // While the block is still present, abort if another player steps onto it or adds a support load.
        if (Sight.sees(player, target) && (!player.level().getBlockState(target).is(Blocks.STONE)
                || !clearTop(player, target))) return fail(player, "ledge changed or occupied");
        var result = gather.tick(player);
        if (result == Outcome.FAILED) return fail(player, gather.detail());
        if (result == Outcome.RUNNING) return result;
        release(player);
        if (inventory.countItem(Items.COBBLESTONE) != initial + recovered + 1) {
            return fail(player, "pickup count changed");
        }
        recovered++;
        if (recovered == count) outcome = Outcome.SUCCESS;
        scan = null;
        return outcome;
    }

    private boolean choose(EntityPlayerMPFake player) {
        for (int i = 0; i < QuarryScan.PER_TICK && !scan.exhausted(); i++) {
            var offset = scan.next();
            var pos = origin.offset(offset.x(), 0, offset.z());
            if (pos.getY() != player.getBlockY() || !Sight.sees(player, pos) || !Protection.permits(player, pos)
                    || !player.level().getBlockState(pos).is(Blocks.STONE)) continue;
            // At most one detailed approach inspection per tick.
            if (!clearTop(player, pos) || !safeApproach(player, pos)) return false;
            var child = new Gather(claims, 1, pos);
            if (!claims.acquire(player, pos, child)) return false;
            target = pos;
            gather = child;
            return true;
        }
        return false;
    }

    private static boolean clearTop(EntityPlayerMPFake player, BlockPos pos) {
        var above = pos.above();
        var ray = Sight.ray(player, Vec3.atCenterOf(above));
        if (ray == null || ray.getType() != HitResult.Type.MISS || !Protection.permits(player, above)
                || !player.level().getBlockState(above).isAir()) return false;
        var space = new AABB(above);
        return !player.getBoundingBox().intersects(space) && player.level().getEntities(player, space,
                e -> e.isAlive() && e.isPickable() && !e.isInvisibleTo(player) && player.hasLineOfSight(e)).isEmpty();
    }

    private static boolean safeApproach(EntityPlayerMPFake player, BlockPos pos) {
        var terrain = new NavigationTerrain(player);
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var adjacent = pos.relative(side);
            var surface = terrain.at(new NavigationRoute.Cell(adjacent.getX(), adjacent.getZ()));
            if (surface.usable() && Math.abs(surface.y() - pos.getY()) < 0.01) return true;
        }
        return false;
    }

    private static boolean supplied(EntityPlayerMPFake player, int needed) {
        var stone = Blocks.STONE.defaultBlockState();
        var drop = new ItemStack(Items.COBBLESTONE);
        int capacity = 0;
        int durability = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) capacity += drop.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(stack, drop)) capacity += stack.getMaxStackSize() - stack.getCount();
            if (!stack.is(ItemTags.PICKAXES) || !stack.isCorrectToolForDrops(stone)) continue;
            // Gather selects the fastest pickaxe, so reject a loadout that could silently mine stone instead.
            if (stack.getEnchantments().keySet().stream().anyMatch(key -> key.is(Enchantments.SILK_TOUCH))) return false;
            if (stack.isDamageableItem()) durability += stack.getMaxDamage() - stack.getDamageValue();
        }
        return capacity >= needed && durability >= needed;
    }

    private Outcome fail(EntityPlayerMPFake player, String message) {
        reason = message;
        outcome = Outcome.FAILED;
        release(player);
        return outcome;
    }

    private void release(EntityPlayerMPFake player) {
        if (gather != null) {
            gather.stop(player);
            gather = null;
        }
    }

    @Override public void stop(EntityPlayerMPFake player) {
        if (outcome == Outcome.RUNNING) fail(player, "cancelled");
    }

    @Override public String detail() {
        String suffix = reason != null ? reason : gather != null ? gather.detail() : recovered == count ? "done" : "scan";
        return "quarry " + recovered + "/" + count + " " + suffix;
    }
}
