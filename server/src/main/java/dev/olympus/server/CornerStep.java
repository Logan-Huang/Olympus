package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/**
 * Half a step to the corner of the block a builder stands on. A stair turns with whoever lays it, and from the middle of the block
 * beside it the view goes along the row and not across. From the corner it does not, so a row of the eaves can be laid from the
 * roof. The feet stay over their own block, and crouched, so nobody falls. It never fails: the click after it looks for itself.
 */
final class CornerStep implements Skill {
    /** From the middle of the block, on both axes. On a stair that is laid already the heels are still on its upper half. */
    static final double OFF = 0.24, NEAR = 0.04;
    private static final double STILL = 0.03;
    /** How far a speed still carries on the ground, and how far one tick of crouched walking does. */
    private static final double SLIDE = 2.2, PUSH = 0.065;
    private static final int LONGEST = 24;

    private final Vec3 to;
    private int ticks;

    CornerStep(Vec3 to) { this.to = to; }

    /**
     * Toward the open cell, and back from the side the builder has to look at.
     * @param look see {@link ClickSpots#look}
     * @return how far from the middle, or null where the cell is not right beside this one, across that view
     */
    static Vec3 off(BlockPos stance, BlockPos cell, int look) {
        if (look < 2) return null;
        var ahead = Direction.values()[look];
        int dx = cell.getX() - stance.getX(), dz = cell.getZ() - stance.getZ();
        if (Math.abs(dx) + Math.abs(dz) != 1 || dx * ahead.getStepX() + dz * ahead.getStepZ() != 0) return null;
        return new Vec3((dx - ahead.getStepX()) * OFF, 0, (dz - ahead.getStepZ()) * OFF);
    }

    /** Whether the feet are there already. */
    static boolean there(EntityPlayerMPFake p, Vec3 to) { return to.subtract(p.position()).horizontalDistance() < NEAR; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        input.stopMovement().setSprinting(false).setSneaking(true);
        if (++ticks > LONGEST || !p.onGround()) return Outcome.SUCCESS;
        var gap = to.subtract(p.position().add(p.getDeltaMovement().scale(SLIDE)));
        double far = gap.horizontalDistance();
        // Standing still before the crouch ends. So near the edge one step of leftover speed is enough for a fall.
        if (far < NEAR / 2) return p.getDeltaMovement().horizontalDistance() < STILL && there(p, to) ? Outcome.SUCCESS : Outcome.RUNNING;
        double yaw = Math.toRadians(p.getYRot()), pace = Math.min(1, far / PUSH) / far;
        input.setForward((float) ((gap.z * Math.cos(yaw) - gap.x * Math.sin(yaw)) * pace)).setStrafing((float) ((gap.x * Math.cos(yaw) + gap.z * Math.sin(yaw)) * pace));
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "stepping to the corner for a click"; }

    @Override public void stop(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        input.stopMovement();
        input.setSneaking(false);
    }
}
