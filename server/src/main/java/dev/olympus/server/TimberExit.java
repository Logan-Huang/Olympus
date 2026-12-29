package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;

/** The drawing suggests where to look. It cannot tell a scout whether the opening is usable. */
record TimberExit(BlockPos threshold, BlockPos porch, Direction down) {
    TimberExit(BlockPos threshold, BlockPos porch) { this(threshold, porch, null); }

    static TimberExit find(EntityPlayerMPFake p, SchematicBuild site, Vec3 heading) {
        var feet = p.blockPosition();
        // court() selects the front door from the targets. Skip large plans entirely.
        if (!site.active() || !site.atSiteFloor(feet) || site.total() > 4096
                || site.width() > 512 || site.depth() > 512 || p.getY() != feet.getY()) return null;
        var court = site.court();
        var out = outward(court, feet);
        if (out != null) return fromPorch(p, feet, out);
        var ahead = Sight.soil(p, p.getEyePosition().add(heading.scale(12)));
        if (ahead == null || ahead.getType() != HitResult.Type.BLOCK || ahead.isInside()) return null;
        return visible(court, feet, at -> Sight.sees(p, at)
                && !p.level().getBlockState(at).getCollisionShape(p.level(), at).isEmpty(), at -> clear(p, at));
    }

    static Direction outward(PortalCourt court, BlockPos feet) {
        var front = court.front();
        if (front == null) return null;
        int x = feet.getX() - court.doorX(), z = feet.getZ() - court.doorZ();
        int depth = x * front[0] + z * front[1];
        if (depth < 1 || depth > 4 || Math.abs(x * front[1] - z * front[0]) > 2) return null;
        return front[0] == 0 ? front[1] < 0 ? Direction.NORTH : Direction.SOUTH
                : front[0] < 0 ? Direction.WEST : Direction.EAST;
    }

    // Look straight out along the worker's own row. Moving back to the door axis
    // can put a scout in a missing plank. The lower path may still be hidden.
    static TimberExit fromPorch(EntityPlayerMPFake p, BlockPos feet, Direction out) {
        if (!p.onGround() || p.isInLiquid()) return null;
        var view = new NavigationTerrain(p, false).surfaceTrip();
        view.roofTrip();
        for (int i = 0; i <= 4; i++) {
            var at = feet.relative(out, i);
            var floor = view.at(new NavigationRoute.Cell(at.getX(), at.getZ()));
            if (!floor.level(feet.getY()) || !Protection.canWalk(p, at) || !Protection.canWalk(p, at.above())) return null;
            var support = at.below();
            var state = p.level().getBlockState(support);
            if (state.is(BlockTags.PLANKS)) continue;
            if (i == 0) return null;
            var next = at.relative(out);
            if (state.is(BlockTags.STAIRS)) {
                if (!downhill(state, out)) return null;
            } else if (!state.isCollisionShapeFullBlock(p.level(), support)
                    || view.at(new NavigationRoute.Cell(next.getX(), next.getZ())).level(at.getY())) return null;
            return new TimberExit(at, next.below(), out);
        }
        return null;
    }

    static boolean downhill(BlockState state, Direction out) {
        return state.is(BlockTags.STAIRS) && state.getFluidState().isEmpty()
                && state.getValue(StairBlock.HALF) == Half.BOTTOM
                && state.getValue(StairBlock.SHAPE) == StairsShape.STRAIGHT
                && state.getValue(StairBlock.FACING) == out.getOpposite();
    }

    Walk approach(BlockPos from) {
        var walk = new Walk(threshold, down == null ? .22 : .14).withoutTrail();
        return down == null ? walk : walk.roofTrip(from);
    }

    Skill beyond(EntityPlayerMPFake p) {
        if (down == null) return clear(p, porch) ? new Walk(porch, .22).withoutTrail() : null;
        return new Descent(this);
    }

    /** One controlled stride from the high tread. A dirt path sits 1/16 below
     * a full landing, so neither the block position nor a generic drop suffices. */
    private static final class Descent implements Skill {
        final TimberExit exit;
        int ticks;

        Descent(TimberExit exit) { this.exit = exit; }

        @Override public Outcome tick(EntityPlayerMPFake p) {
            stop(p);
            if (++ticks > 40 || !p.isAlive() || p.isInLiquid() || p.isOnFire() || p.hurtTime > 0
                    || p.isPassenger() || p.isUsingItem() || p.isCrouching() || p.getFoodData().getFoodLevel() <= 0)
                return Outcome.FAILED;
            var forward = exit.down.getUnitVec3();
            var offset = p.position().subtract(Vec3.atBottomCenterOf(exit.threshold));
            double along = offset.dot(forward);
            if (along < -.18 || along > 1.18 || Math.abs(offset.x * forward.z - offset.z * forward.x) > .18)
                return Outcome.FAILED;
            if (!p.onGround()) return Outcome.RUNNING;
            var terrain = new NavigationTerrain(p, false);
            double y = terrain.porchLanding(exit.porch, exit.down);
            if (!Double.isFinite(y) || exit.threshold.getY() - y > p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE))
                return Outcome.FAILED;
            double height = p.getY() - y;
            if (Math.abs(height) < .01 && along >= .82)
                return p.getDeltaMovement().horizontalDistance() < .025 ? Outcome.SUCCESS : Outcome.RUNNING;
            if (height < -.01 || height > .01 && !terrain.porchTread(exit.threshold, exit.down)) return Outcome.FAILED;
            var goal = Vec3.atBottomCenterOf(exit.porch).with(Direction.Axis.Y, p.getEyeY());
            if (Navigator.face(p, goal, Heading.WALK_TURN) && 1 - along > Math.max(.09, p.getDeltaMovement().dot(forward) * 2))
                Survival.inputs(p).setSprinting(false).setForward(.60f);
            return Outcome.RUNNING;
        }

        @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { stop(p); return true; }
        @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
        @Override public String detail() { return "stepping off the porch"; }
    }

    static TimberExit visible(PortalCourt court, BlockPos feet, Predicate<BlockPos> wall, Predicate<BlockPos> clear) {
        var front = court.front();
        if (front == null) return null;
        var door = new BlockPos(court.doorX(), feet.getY(), court.doorZ());
        int dx = front[0], dz = front[1];
        if ((feet.getX() - door.getX()) * dx + (feet.getZ() - door.getZ()) * dz >= 0
                || feet.distSqr(door) > 100) return null;
        // A gap in a wall at eye height, with a visible, level tread under it.
        if (!wall.test(door.offset(dz, 1, -dx)) || !wall.test(door.offset(-dz, 1, dx))
                || !clear.test(door)) return null;
        return new TimberExit(door, door.offset(dx, 0, dz));
    }

    static boolean clear(EntityPlayerMPFake p, BlockPos at) {
        return Protection.canWalk(p, at) && Protection.canWalk(p, at.above())
                && new NavigationTerrain(p).at(new NavigationRoute.Cell(at.getX(), at.getZ())).level(at.getY());
    }
}
