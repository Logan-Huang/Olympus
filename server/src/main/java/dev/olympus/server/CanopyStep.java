package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.Set;

/** A stranded wood gatherer may open a few natural leaf cells beside its footing, one at a time. */
final class CanopyStep implements Skill {
    private final Claims claims;
    private final Set<BlockPos> attempted = new HashSet<>();
    private BlockPos target;
    private BlockState expected;
    private Direction face;
    private float progress;

    CanopyStep(Claims claims) { this.claims = claims; }

    boolean active() { return target != null; }

    boolean begin(EntityPlayerMPFake player, NavigationTerrain terrain) {
        if (attempted.size() >= 4 || !ready(player)) return false;
        var here = player.blockPosition();
        var origin = new NavigationRoute.Cell(here.getX(), here.getZ());
        if (!terrain.leaves(origin) || Math.abs(terrain.at(origin).y() - here.getY()) > 0.01
                || !natural(player.level().getBlockState(here.below()))) return false;
        for (Direction dir : Direction.Plane.HORIZONTAL) {
            var pos = here.below().relative(dir);
            if (attempted.contains(pos) || !Protection.permits(player, pos) || !Sight.sees(player, pos)) continue;
            var state = player.level().getBlockState(pos);
            if (!natural(state) || !safe(player, pos) || !claims.tree(player, pos, this)) continue;
            if (!player.getMainHandItem().isEmpty() && !Craft.select(player, player.getInventory().getFreeSlot())) {
                claims.release(this);
                return false;
            }
            attempted.add(pos);
            target = pos;
            expected = state;
            progress = 0;
            return true;
        }
        return false;
    }

    private static boolean natural(BlockState state) {
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && state.getOptionalValue(BlockStateProperties.DISTANCE).orElse(7) <= 6
                && state.getFluidState().isEmpty();
    }

    private static boolean ready(EntityPlayerMPFake player) {
        return player.onGround() && !player.isInLiquid() && !player.isOnFire() && !player.isPassenger()
                && player.containerMenu == player.inventoryMenu && MenuActions.canUseMenu(player);
    }

    private static boolean safe(EntityPlayerMPFake player, BlockPos pos) {
        var level = player.level();
        var column = new AABB(pos).expandTowards(0, 3, 0);
        if (player.getBoundingBox().intersects(column)) return false;
        // Require a visible, empty column. Never remove another player's floor or support for a falling block.
        for (int i = 1; i <= 3; i++) {
            var above = pos.above(i);
            var hit = Sight.ray(player, Vec3.atCenterOf(above));
            if (hit == null || hit.getType() != HitResult.Type.MISS || !level.getBlockState(above).isAir()) return false;
        }
        if (!level.getEntities(player, column, e -> e instanceof LivingEntity || e instanceof FallingBlockEntity).isEmpty()) {
            return false;
        }
        for (Direction side : Direction.values()) {
            var next = pos.relative(side);
            if (!NavigationTerrain.loaded(level, player.blockPosition(), next)) return false;
            var hit = level.clip(new ClipContext(player.getEyePosition(), Vec3.atCenterOf(next),
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.ANY, player));
            // A leaf may hide the cell below it. Only inspect the actual first hit or a reached endpoint.
            var seen = hit.getType() == HitResult.Type.MISS ? next : hit.getBlockPos();
            var state = level.getBlockState(seen);
            if (!state.getFluidState().isEmpty() || state.getBlock() instanceof FallingBlock) return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (!ready(player) || !player.getMainHandItem().isEmpty() || !Protection.permits(player, target)
                || player.blockPosition().below().distManhattan(target) != 1
                || !claims.tree(player, target, this)) return Outcome.FAILED;
        var hit = Sight.aim(player, target, Vec3.atCenterOf(target));
        if (hit == null || player.level().getBlockState(target) != expected || !safe(player, target)) return Outcome.FAILED;
        float rate = expected.getDestroyProgress(player, player.level(), target);
        if (!Float.isFinite(rate) || rate <= 0 || rate >= 1) return Outcome.FAILED;
        if (face == null) {
            face = hit.getDirection();
            send(player, Action.START_DESTROY_BLOCK);
        } else if (face != hit.getDirection()) return Outcome.FAILED;
        player.swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT, true);
        progress += rate;
        if (progress < 1) return Outcome.RUNNING;
        send(player, Action.STOP_DESTROY_BLOCK);
        face = null;
        return player.level().getBlockState(target).isAir() ? Outcome.SUCCESS : Outcome.FAILED;
    }

    private void send(EntityPlayerMPFake player, Action action) {
        player.connection.handlePlayerAction(new ServerboundPlayerActionPacket(action, target, face, 0));
    }

    @Override public void stop(EntityPlayerMPFake player) {
        claims.release(this);
        if (face != null) send(player, Action.ABORT_DESTROY_BLOCK);
        face = null;
        target = null;
    }

    @Override public String detail() { return "finding a step down through natural leaves"; }
}
