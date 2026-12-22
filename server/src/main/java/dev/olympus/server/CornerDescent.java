package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

/** Walk round a solid corner onto a visible ledge. Only for a solitary
 * protected spawn shelf where there is no walkable cardinal exit. */
final class CornerDescent implements Skill {
    private final BlockPos start, landing;
    private final Direction side, wall;
    private int ticks;
    private boolean falling;

    private CornerDescent(BlockPos start, Direction side, Direction wall) {
        this.start = start;
        this.side = side;
        this.wall = wall;
        landing = start.relative(side).relative(wall).below(2);
    }

    static CornerDescent find(EntityPlayerMPFake p, NavigationTerrain view) {
        var here = p.blockPosition().immutable();
        // No damage budget is needed for a witnessed step within safe fall
        // distance. Keep the ordinary readiness and active injury checks.
        if (!p.onGround() || !Farm.ready(p) || p.isUsingItem() || p.isCrouching() || p.hurtTime > 0
                || p.getAttributeValue(Attributes.SAFE_FALL_DISTANCE) < 2
                || Math.abs(p.getAttributeValue(Attributes.MOVEMENT_SPEED) - .1) > .001
                || p.getDeltaMovement().horizontalDistance() > .025
                || p.position().distanceToSqr(Vec3.atBottomCenterOf(here)) > .16
                || p.level() != p.level().getServer().overworld()
                || !p.level().getServer().isUnderSpawnProtection(p.level(), here, p)) return null;
        var cell = new NavigationRoute.Cell(here.getX(), here.getZ());
        var floor = view.at(cell);
        if (!floor.level(here.getY()) || view.leaves(cell)) return null;
        for (var direction : Direction.Plane.HORIZONTAL) {
            var step = here.relative(direction);
            var top = view.at(new NavigationRoute.Cell(step.getX(), step.getZ()));
            if (top.reachableFrom(floor, top.y())) return null;
        }
        for (var side : Direction.Plane.HORIZONTAL) {
            for (var wall : new Direction[]{side.getClockWise(), side.getCounterClockWise()}) {
                var route = new CornerDescent(here, side, wall);
                if (route.clear(p, view)) return route;
            }
        }
        return null;
    }

    private boolean clear(EntityPlayerMPFake p, NavigationTerrain view) {
        if (!view.landing(landing, side)) return false;
        for (int i = 0; i < 2; ++i) {
            var bank = start.relative(wall).above(i);
            var face = Vec3.atCenterOf(bank).subtract(wall.getUnitVec3().scale(.48));
            if (!Protection.canWalk(p, bank) || !Sight.hits(Sight.ray(p, face), bank)
                    || !Excavate.soil(p.level().getBlockState(bank))) return false;
        }
        for (int i = -2; i <= 1; ++i) {
            var step = start.relative(side).above(i);
            var visible = Vec3.atCenterOf(step).add(side.getUnitVec3().scale(.4));
            if (!Protection.canWalk(p, step) || !view.clear(visible.x, visible.y, visible.z)
                    || Place.occupied(p, step)) return false;
        }
        return true;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks > 40 || !p.isAlive() || p.isInLiquid() || p.isOnFire()) return Outcome.FAILED;
        if (!p.onGround()) falling = true;
        if (falling && p.onGround()) return landing.equals(p.blockPosition()) ? Outcome.SUCCESS : Outcome.FAILED;
        var target = Vec3.atBottomCenterOf(landing);
        if (!falling && p.blockPosition().equals(start)) {
            if (p.isUsingItem() || p.isCrouching() || p.hurtTime > 0
                    || !clear(p, new NavigationTerrain(p, true))) return Outcome.FAILED;
            if (!Navigator.face(p, target.with(Direction.Axis.Y, p.getEyeY()), Heading.WALK_TURN))
                return Outcome.RUNNING;
        }
        // Walk against the bank until the player's body has cleared its
        // corner. Brake the sideways motion before touching the lower step.
        var delta = target.subtract(p.position());
        var steer = delta.subtract(p.getDeltaMovement().scale(falling ? 5 : 2)).horizontal();
        Survival.inputs(p).setSprinting(false);
        Navigator.steer(p, steer, steer.horizontalDistance() > .1);
        return Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
    @Override public String detail() { return "stepping around the bank"; }
}
