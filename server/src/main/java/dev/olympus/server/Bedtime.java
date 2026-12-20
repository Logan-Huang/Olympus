package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.Vec3;

import java.util.SplittableRandom;

/**
 * Walk to a free spot beside a bed someone on the crew has seen, wait there until it is dark enough,
 * turn toward the bed and lie down through the vanilla bed. Ends when vanilla wakes the player.
 * Reserves the bed for the whole trip.
 */
final class Bedtime implements Skill {
    private final Claims claims;
    private final BlockPos bed;
    private final SplittableRandom random;
    private final Gaze.Axis yaw = new Gaze.Axis(), pitch = new Gaze.Axis();
    private BlockPos stand;
    private Walk walk;
    private AtBlock rest;
    private int waiting, facing, glance, approached;
    private float look;
    private String detail = "heading to bed";

    Bedtime(Claims claims, BlockPos bed, long seed) {
        this.claims = claims;
        this.bed = bed.immutable();
        this.random = new SplittableRandom(seed);
    }

    @Override
    public Outcome tick(EntityPlayerMPFake player) {
        if (!claims.acquire(player, bed, this)) return fail("bed taken");
        if (rest != null) return rest.tick(player);
        if (stand == null && walk == null && player.getEyePosition().distanceTo(Vec3.atCenterOf(bed)) <= 8
                && Sight.sees(player, bed) && (stand = beside(player)) == null) return fail("no room beside the bed");
        // Head for the bed itself until it is in plain view, then for a free spot beside it.
        var spot = stand == null ? Vec3.atCenterOf(bed) : Vec3.atBottomCenterOf(stand);
        if (walk != null || stand == null || Math.hypot(player.getX() - spot.x, player.getZ() - spot.z) > 0.8) {
            if (walk == null && stand == null && approached++ > 0) return fail("can't see the bed");
            if (walk == null) walk = stand == null ? new Walk(bed, 3.0) : new Walk(stand, 0.5);
            var outcome = walk.tick(player);
            if (outcome == Outcome.RUNNING) return outcome;
            walk.stop(player);
            walk = null;
            if (outcome == Outcome.FAILED) return fail("couldn't reach the bed");
            return Outcome.RUNNING;
        }
        if (!player.onGround()) return Outcome.RUNNING;
        if (!BedRule.CAN_SLEEP_WHEN_DARK.canSleep(player.level())) {
            if (++waiting > 900) return fail("night didn't come");
            detail = "waiting for dark by the bed";
            lookAround(player);
            return Outcome.RUNNING;
        }
        // Turn toward the bed at an easy pace before reaching for it.
        var delta = Vec3.atCenterOf(bed).subtract(player.getEyePosition());
        float wantYaw = Gaze.yaw(delta.x, delta.z), wantPitch = Gaze.pitch(delta.x, delta.y, delta.z);
        if (++facing < 40 && (Math.abs(Gaze.wrap(wantYaw - player.getYRot())) > 5 || Math.abs(wantPitch - player.getXRot()) > 5)) {
            turn(player, wantYaw, wantPitch, 9f);
            return Outcome.RUNNING;
        }
        rest = new AtBlock(claims, bed, new Sleep(bed), this);
        return rest.tick(player);
    }

    /** The nearest open, dry floor cell next to either half of the bed. */
    private BlockPos beside(EntityPlayerMPFake player) {
        var level = player.level();
        var state = level.getBlockState(bed);
        if (!(state.getBlock() instanceof BedBlock)) return null;
        var head = state.getValue(BedBlock.PART) == BedPart.HEAD ? bed : bed.relative(state.getValue(BedBlock.FACING));
        var foot = head.relative(state.getValue(BedBlock.FACING).getOpposite());
        BlockPos best = null;
        for (var part : new BlockPos[]{foot, head}) for (var side : Direction.Plane.HORIZONTAL) {
            var cell = part.relative(side);
            if (cell.equals(head) || cell.equals(foot) || !Protection.permits(player, cell)) continue;
            var floor = cell.below();
            if (!level.getBlockState(floor).isFaceSturdy(level, floor, Direction.UP)) continue;
            boolean open = true;
            for (var space : new BlockPos[]{cell, cell.above()}) {
                var block = level.getBlockState(space);
                open &= block.getCollisionShape(level, space).isEmpty() && block.getFluidState().isEmpty();
            }
            if (open && (best == null || cell.distSqr(player.blockPosition()) < best.distSqr(player.blockPosition()))) best = cell;
        }
        return best == null ? null : best.immutable();
    }

    private void lookAround(EntityPlayerMPFake player) {
        if (--glance <= 0) {
            look = Gaze.wrap(player.getYRot() + (random.nextFloat() * 2 - 1) * 60);
            glance = 40 + random.nextInt(60);
        }
        turn(player, look, 5f, 7f);
    }

    private void turn(EntityPlayerMPFake player, float wantYaw, float wantPitch, float speed) {
        float y = yaw.step(player.getYRot(), wantYaw, speed, true);
        float p = pitch.step(player.getXRot(), wantPitch, speed * 0.7f, false);
        if (y == player.getYRot() && p == player.getXRot()) return;
        Survival.inputs(player).look(y, p);
        player.setYHeadRot(player.getYRot());
    }

    private Outcome fail(String reason) {
        detail = reason;
        return Outcome.FAILED;
    }

    @Override public String detail() { return rest != null ? rest.detail() : detail; }
    @Override public String skillName() { return "sleep"; }

    @Override
    public void stop(EntityPlayerMPFake player) {
        if (walk != null) walk.stop(player);
        if (rest != null) rest.stop(player);
        claims.release(this);
    }
}
