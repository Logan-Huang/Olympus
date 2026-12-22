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
    private Gather harvest;
    private final Set<BlockPos> attempted = new HashSet<>();
    private BlockPos target;
    private BlockState expected;
    private Direction face;
    private Vec3 aim;
    private Direction opening;
    private BlockPos from;
    private float progress;

    CanopyStep(Claims claims) { this.claims = claims; }

    boolean active() { return target != null; }

    boolean begin(EntityPlayerMPFake player, NavigationTerrain terrain, Vec3 bearing) {
        if (attempted.size() >= 8 || !ready(player)) return false;
        var here = player.blockPosition();
        var origin = new NavigationRoute.Cell(here.getX(), here.getZ());
        if (!terrain.leaves(origin) || Math.abs(terrain.at(origin).y() - here.getY()) > 0.01
                || !natural(player.level().getBlockState(here.below()))) return false;
        // Start on the lip facing the reported harvest. Never cut the natural
        // support under our feet, even if our body is partly over the next one.
        var directions = new java.util.ArrayList<Direction>();
        Direction.Plane.HORIZONTAL.forEach(directions::add);
        directions.sort(java.util.Comparator.comparingDouble(dir -> -bearing.dot(dir.getUnitVec3())));
        for (Direction dir : directions) {
            if (open(player, dir, -1)) return true;
        }
        // A low pocket can have a one- or two-high leaf rim. Open a single
        // column through the rim instead of climbing straight back onto it.
        for (var dir : directions) {
            if (open(player, dir, 1) || open(player, dir, 0)) return true;
        }
        return false;
    }

    /** The gap may reveal another layer of leaves, a dangerous fall or an
     * occupied landing. Step only onto the freshly witnessed, dry surface. */
    NavigationRoute.Step landing(EntityPlayerMPFake player, NavigationTerrain terrain) {
        if (!ready(player) || !player.blockPosition().equals(from)) return null;
        var here = new NavigationRoute.Cell(from.getX(), from.getZ());
        var floor = terrain.at(here);
        if (!floor.level(player.getY()) || !terrain.leaves(here)) return null;
        var next = BlockPos.containing(aim);
        var cell = new NavigationRoute.Cell(next.getX(), next.getZ());
        var landing = terrain.at(cell);
        if (!landing.reachableFrom(floor, landing.y()) || landing.y() > floor.y()) return null;
        return new NavigationRoute.Step(cell, landing.y());
    }

    /** A wall beside the worker hides the floor and any tree beyond. Open only a two-cell
     * viewing gap, then survey again before committing any movement into it. */
    boolean openSide(EntityPlayerMPFake player, NavigationTerrain terrain) {
        return openSide(player, terrain, Set.of());
    }

    boolean openSide(EntityPlayerMPFake player, NavigationTerrain terrain, Set<NavigationRoute.Cell> blocked) {
        if (attempted.size() >= 6 || !ready(player) || player.level() != player.level().getServer().overworld())
            return false;
        var here = player.blockPosition();
        var floor = terrain.at(new NavigationRoute.Cell(here.getX(), here.getZ()));
        if (!floor.usable() || floor.y() != here.getY() || !Protection.permits(player, here)
                || claims.inYard(here) || claims.building(here)) return false;
        for (var dir : Direction.Plane.HORIZONTAL) {
            var next = here.relative(dir);
            var cell = new NavigationRoute.Cell(next.getX(), next.getZ());
            if (blocked.contains(cell)) continue;
            var surface = terrain.at(cell);
            if (surface.reachableFrom(floor, surface.y())) return false;
        }
        // A three-high gap is enough to stand, but a jumping head can
        // still catch the underside of a leaf at the start or end of a hop.
        if (!floor.jumpClear() && overhead(player, 3)) return true;
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (open(player, dir, 1) || open(player, dir, 0) || open(player, dir, 2) || open(player, dir, 3)) return true;
        }
        return false;
    }

    boolean finishOpening(EntityPlayerMPFake player, boolean descending) {
        // Cut top down. Removing the bottom first can cause the leaf above
        // to start decaying, changing its state halfway through the swing.
        if (opening == null || opening == Direction.UP || !player.blockPosition().equals(from)) return false;
        return open(player, opening, 1) || open(player, opening, 0)
                || descending && open(player, opening, -1);
    }

    /** A confirmed cut can be hidden behind a single natural leaf. Open only
     * the witnessed obstacle between this worker and the missing stump or drop. */
    boolean uncover(EntityPlayerMPFake player, BlockPos wanted, Gather owner) {
        if (attempted.size() >= 4 || !ready(player)) return false;
        var hit = Sight.ray(player, Vec3.atCenterOf(wanted), Sight.RANGE, ClipContext.Fluid.ANY);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return false;
        var pos = hit.getBlockPos();
        var here = player.blockPosition();
        int rise = pos.getY() - here.getY();
        if (rise < 0 || rise > 2 || pos.atY(here.getY()).distManhattan(here) != 1
                || wanted.distManhattan(pos) > 2) return false;
        harvest = owner;
        for (var side : Direction.Plane.HORIZONTAL) if (here.relative(side).above(rise).equals(pos))
            return open(player, side, rise);
        return false;
    }

    private boolean claim(EntityPlayerMPFake p, BlockPos pos) {
        return claims.tree(p, pos, harvest == null ? this : harvest);
    }

    boolean overhead(EntityPlayerMPFake p, int rise) {
        return (rise == 2 || rise == 3) && open(p, Direction.UP, rise - 1);
    }

    // A leaf ceiling can leave several walkable cells, all in the same
    // dead end. Open only toward the destination after a witnessed loop.
    boolean leavePocket(EntityPlayerMPFake p, Vec3 bearing) {
        if (attempted.size() >= 6 || !ready(p) || p.level() != p.level().getServer().overworld()
                || !Protection.permits(p, p.blockPosition()) || claims.inYard(p.blockPosition())
                || claims.building(p.blockPosition()) || bearing.horizontalDistance() < 1) return false;
        if (overhead(p, 2) || overhead(p, 3)) return true;
        for (var dir : Direction.Plane.HORIZONTAL) {
            if (bearing.dot(dir.getUnitVec3()) <= 0) continue;
            if (open(p, dir, 1) || open(p, dir, 0) || open(p, dir, 2) || open(p, dir, 3)) return true;
        }
        return false;
    }

    private static boolean readyHand(EntityPlayerMPFake p, Direction side) {
        var held = p.getMainHandItem();
        // A full pack may still punch with the unmodified block used to climb.
        return held.isEmpty() || (side == Direction.UP || p.getInventory().getFreeSlot() < 0) && held.getComponentsPatch().isEmpty()
                && (held.is(net.minecraft.world.item.Items.DIRT) || held.is(net.minecraft.world.item.Items.COBBLESTONE)
                || held.is(net.minecraft.world.item.Items.COBBLED_DEEPSLATE));
    }

    private boolean open(EntityPlayerMPFake player, Direction side, int height) {
        var pos = player.blockPosition().relative(side).above(height);
        if (attempted.size() >= 8 || attempted.contains(pos) || !ready(player)
                || !Protection.permits(player, pos) || !permitted(player, pos)) return false;
        // Aim just inside the near face. A second leaf often hides the centre of the lower one.
        var point = Vec3.atCenterOf(pos);
        if (height >= 0) point = point.subtract(side.getUnitVec3().scale(0.46));
        if (height <= -2) point = point.add(side.getUnitVec3().scale(.4)).add(0, .45, 0);
        if (!Sight.hits(Sight.ray(player, point, Sight.RANGE, ClipContext.Fluid.ANY), pos)) return false;
        var state = player.level().getBlockState(pos);
        if (!natural(state) || !safe(player, pos, height >= 0) || !claim(player, pos)) return false;
        int slot = player.getInventory().getFreeSlot();
        if (slot < 0) slot = Farm.slot(player, net.minecraft.world.item.Items.COBBLESTONE);
        if (!readyHand(player, side) && (!Craft.select(player, slot) || !readyHand(player, side))) {
            claims.release(this);
            return false;
        }
        attempted.add(pos);
        from = player.blockPosition().immutable();
        opening = height < 0 ? null : side;
        target = pos;
        expected = state;
        aim = point;
        progress = 0;
        return true;
    }

    private boolean starter;

    boolean starterStep(EntityPlayerMPFake p, Direction dir, int height) {
        starter = true;
        return height >= -3 && height <= 1 && open(p, dir, height);
    }

    private boolean permitted(EntityPlayerMPFake p, BlockPos pos) {
        if (claims.building(pos)) return false;
        if (!claims.inYard(pos)) return true;
        // Only the next column on a visible natural crown. Never touch
        // the supporting block, the roof, buildings or planted leaves.
        var floor = p.blockPosition().below();
        int rise = pos.getY() - floor.getY();
        return starter && claims.aboveStarter(pos) && claims.aboveStarter(floor) && rise >= -2 && rise <= 2
                && floor.distManhattan(pos.atY(floor.getY())) == 1 && Sight.sees(p, floor)
                && natural(p.level().getBlockState(floor));
    }

    static boolean natural(BlockState state) {
        return state.is(BlockTags.LEAVES) && !state.getOptionalValue(BlockStateProperties.PERSISTENT).orElse(true)
                && state.getOptionalValue(BlockStateProperties.DISTANCE).orElse(7) <= 6
                && state.getFluidState().isEmpty();
    }

    private static boolean ready(EntityPlayerMPFake player) {
        return player.onGround() && !player.isInLiquid() && !player.isOnFire() && !player.isPassenger()
                && player.containerMenu == player.inventoryMenu && MenuActions.canUseMenu(player);
    }

    private static boolean safe(EntityPlayerMPFake player, BlockPos pos, boolean wall) {
        var level = player.level();
        var column = new AABB(pos).expandTowards(0, 3, 0);
        if (player.getBoundingBox().intersects(column)) return false;
        // Require a visible, empty column. Never remove another player's floor or support for a falling block.
        for (int i = 1; !wall && i <= 3; i++) {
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
        if (!ready(player) || !readyHand(player, opening) || !Protection.permits(player, target)
                || !player.blockPosition().equals(from)
                || !permitted(player, target)
                || !claim(player, target)) return Outcome.FAILED;
        var hit = Sight.aim(player, target, aim);
        if (hit == null || player.level().getBlockState(target) != expected || !safe(player, target, opening != null))
            return Outcome.FAILED;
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

    @Override public String detail() {
        return opening == null ? "finding a step down through natural leaves" : "opening a gap through natural leaves";
    }
}
