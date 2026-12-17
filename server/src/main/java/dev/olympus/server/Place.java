package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class Place implements Skill {
    private final Claims claims;
    private final BlockPos target;
    private final String item;
    private String detail;
    private int jumpTicks;
    private BlockPos alternative;
    private Walk walk;
    private boolean moved;

    /** Only project work may supply a surveyed adjacent vantage. Never retry after clicking. */
    Place approachFrom(BlockPos pos) {
        if (pos.getY() != target.getY() || pos.distManhattan(target) != 1) {
            throw new IllegalArgumentException("Expected adjacent work space");
        }
        alternative = pos;
        return this;
    }

    boolean moved() { return moved; }

    Place(Claims claims, String item, BlockPos target) {
        if (!item.matches("[a-z_]{1,48}")) throw new IllegalArgumentException("Invalid block name");
        this.claims = claims;
        this.item = item;
        this.target = target;
        this.detail = "place " + item;
    }

    static boolean permittedItem(ItemStack stack) {
        if (stack.isEmpty() || !stack.getComponentsPatch().isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
            return false;
        }
        var block = blockItem.getBlock();
        var state = block.defaultBlockState();
        return state.is(BlockTags.PLANKS) || state.is(BlockTags.WOODEN_DOORS)
                || block == Blocks.CRAFTING_TABLE || block == Blocks.FURNACE || block == Blocks.CHEST
                || block == Blocks.COBBLESTONE || block == Blocks.TORCH || block == Blocks.DIRT;
    }

    private int slot(EntityPlayerMPFake player) {
        for (int i = 0; i < 36; i++) {
            var stack = player.getInventory().getItem(i);
            if (permittedItem(stack) && BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("minecraft:" + item)) {
                return i;
            }
        }
        return -1;
    }

    static BlockHitResult support(EntityPlayerMPFake player, BlockPos target, boolean floorOnly) {
        if (!Protection.permits(player, target) || !player.isWithinBlockInteractionRange(target, 0)) return null;
        // A tuft can occupy just one quadrant. Aim at its visible outline or the exposed ground beneath it.
        // A hit on the ground is also valid when a replaceable plant occupies the cell above.
        var center = Vec3.atBottomCenterOf(target).add(0, 0.02, 0);
        var tuft = Sight.aim(player, target, center);
        if (tuft != null && plant(player, target)) return tuft;
        for (var offset : Direction.values()) {
            if (floorOnly && offset != Direction.DOWN) continue;
            var support = target.relative(offset);
            var point = Vec3.atCenterOf(target).add(offset.getUnitVec3().scale(0.501));
            var hit = face(player, support, point, offset);
            if (hit == null) continue;
            var state = player.level().getBlockState(support);
            if (state.canBeReplaced() || !state.isFaceSturdy(player.level(), support, hit.getDirection())) continue;
            // The ray touched the visible face bordering the exact placement cell.
            if (player.level().getBlockState(target).isAir() || plant(player, target)) return hit;
            return null;
        }
        if (target.getY() == player.getBlockY()) {
            for (int dx : new int[]{-1, 1}) {
                for (int dz : new int[]{-1, 1}) {
                    tuft = Sight.aim(player, target, center.add(0.25 * dx, 0, 0.25 * dz));
                    if (tuft != null && plant(player, target)) return tuft;
                }
            }
        }
        return null;
    }

    private static boolean plant(EntityPlayerMPFake player, BlockPos pos) {
        if (!Protection.permits(player, pos.below())) return false;
        var state = player.level().getBlockState(pos);
        if (!state.canBeReplaced()) return false;
        if (state.is(Blocks.SHORT_GRASS) || state.is(Blocks.LEAF_LITTER)) return true;
        // Both halves will change if a double plant is replaced.
        return state.is(Blocks.TALL_GRASS) && state.getValue(net.minecraft.world.level.block.DoublePlantBlock.HALF)
                == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER
                && Protection.permits(player, pos.above());
    }

    /** A neighboring door can occlude the center without obscuring the rest of a solid face. */
    private static BlockHitResult face(EntityPlayerMPFake player, BlockPos support, Vec3 center, Direction toward) {
        var visible = toward.getOpposite();
        var hit = Sight.aim(player, support, center);
        if (hit != null && hit.getDirection() == visible) return hit;
        for (var side : Direction.values()) {
            if (side.getAxis() == toward.getAxis()) continue;
            hit = Sight.aim(player, support, center.add(side.getUnitVec3().scale(0.32)));
            if (hit != null && hit.getDirection() == visible) return hit;
        }
        return null;
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (walk != null) {
            var result = walk.tick(player);
            if (result == Outcome.RUNNING) return result;
            walk.stop(player);
            walk = null;
            if (result == Outcome.FAILED) return fail("cannot reach adjacent work space");
            return Outcome.RUNNING;
        }
        if ((!player.onGround() && jumpTicks == 0) || player.isUsingItem() || player.isPassenger() || player.isSleeping()
                || player.containerMenu != player.inventoryMenu || player.isOnFire()) return fail("unsafe or busy");
        int slot = slot(player);
        if (slot < 0) return fail("material unavailable");
        Block block = ((BlockItem) player.getInventory().getItem(slot).getItem()).getBlock();
        boolean door = block.defaultBlockState().is(BlockTags.WOODEN_DOORS);
        var hit = support(player, target, door || block == Blocks.TORCH);
        if (!claims.acquire(player, target, this)) return fail("target claimed");
        if (hit == null && jumpTicks > 0 && jumpTicks++ < 10) return Outcome.RUNNING;
        if (hit == null && jumpTicks == 0 && player.onGround() && !door && block != Blocks.TORCH
                && target.getY() == player.getBlockY() + 2 && Protection.permits(player, target)
                && player.isWithinBlockInteractionRange(target, 0) && Sight.sees(player, target.below())) {
            // A wall top above eye level requires a real jump and a new crosshair check in midair.
            var here = new NavigationRoute.Cell(player.getBlockX(), player.getBlockZ());
            if (!new NavigationTerrain(player).at(here).jumpClear()) return fail("no headroom for jump");
            jumpTicks = 1;
            Survival.inputs(player).start(ActionType.JUMP, Action.once());
            return Outcome.RUNNING;
        }
        if (hit == null && alternative != null && !moved && player.getBlockY() == target.getY()
                && Protection.permits(player, target) && Protection.permits(player, alternative)
                && player.isWithinBlockInteractionRange(target, 0) && !player.blockPosition().equals(alternative)) {
            moved = true;
            walk = new Walk(alternative, 0.25);
            detail = "moving closer to place " + item;
            return Outcome.RUNNING;
        }
        if (hit == null) return fail("no accessible support");
        if (door && (!Protection.permits(player, target.above()) || !claims.acquire(player, target.above(), this))) {
            return fail("upper door cell protected or claimed");
        }
        if (!Craft.select(player, slot) || !player.mayUseItemAt(target, hit.getDirection(), player.getMainHandItem())) {
            return fail("cannot select or use material");
        }
        int before = player.getInventory().countItem(block.asItem());
        var input = Survival.inputs(player);
        input.setSneaking(true);
        try {
            UseBlock.click(player, hit);
        } finally {
            input.setSneaking(false);
        }
        var level = player.level();
        if (!level.getBlockState(target).is(block) || (door && !level.getBlockState(target.above()).is(block))
                || player.getInventory().countItem(block.asItem()) != before - 1) return fail("placement unconfirmed");
        detail = "placed " + item + " at " + target.toShortString();
        return Outcome.SUCCESS;
    }

    private Outcome fail(String cause) {
        detail = "place " + item + " " + cause;
        return Outcome.FAILED;
    }

    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake player) {
        if (walk != null) walk.stop(player);
        claims.release(this);
        if (jumpTicks > 0) Survival.inputs(player).start(ActionType.JUMP, null);
    }
}
