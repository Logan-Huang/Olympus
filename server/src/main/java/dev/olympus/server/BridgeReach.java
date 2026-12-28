package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** One horizontal block, using the same slow crouch to expose the previous block face as a player. */
final class BridgeReach implements Skill {
    private final Direction along;
    private final BlockPos target;
    private final BlockPos anchor;
    private final Place place;
    private String detail = "crouching onto the edge";
    private int ticks;

    BridgeReach(Claims claims, BlockPos target, Direction along, String boards) {
        this.along = along;
        this.target = target;
        this.anchor = target.relative(along.getOpposite());
        this.place = new Place(claims, boards, target).toStepOn();
    }

    /** The footing is the last leaf of a tree crown. */
    BridgeReach offLeaf() {
        place.offLeaf(anchor);
        return this;
    }

    @Override public Outcome tick(EntityPlayerMPFake player) {
        if (!Farm.ready(player) || !player.onGround() || !Protection.permits(player, target)
                || !Protection.permits(player, anchor) || ++ticks > 36) return fail("unsafe footbridge approach");
        var delta = player.position().subtract(Vec3.atBottomCenterOf(anchor.above()));
        var direction = along.getUnitVec3();
        double progress = delta.dot(direction);
        if (Math.abs(delta.y) > 0.02 || progress < -0.26 || progress > 0.81
                || Math.abs(delta.dot(along.getClockWise().getUnitVec3())) > 0.29
                || !Sight.hits(Sight.ray(player, Vec3.atCenterOf(anchor)), anchor)
                // Standing in a portal, only the near edge of the sill is in view.
                && !Sight.hits(Sight.ray(player, Vec3.atCenterOf(anchor).add(direction.scale(0.45)).add(0, 0.499, 0)), anchor))
            return fail("lost footing");
        var input = Survival.inputs(player);
        input.setSneaking(true);
        if (progress < 0.60 || ticks == 1) {
            Navigator.steer(player, direction, ticks > 1);
            return Outcome.RUNNING;
        }
        input.stopMovement();
        input.setSneaking(true);
        if (player.getDeltaMovement().horizontalDistance() > 0.025) return Outcome.RUNNING;
        // Aim back at the exposed end face. Refuse substitute supports or occluded targets.
        var point = Vec3.atCenterOf(anchor).add(direction.scale(0.499));
        var hit = Sight.aim(player, anchor, point);
        if (hit == null || hit.getDirection() != along || !player.level().getBlockState(target).isAir()) {
            return fail("no clear span");
        }
        var result = place.tick(player);
        detail = place.detail();
        return result;
    }

    private Outcome fail(String reason) { detail = reason; return Outcome.FAILED; }
    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake player) {
        place.stop(player);
        var input = Survival.inputs(player);
        input.stopMovement();
        input.setSneaking(false);
    }
}
