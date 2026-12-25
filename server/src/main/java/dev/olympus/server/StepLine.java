package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * The way of one step from where the body set out to the middle of the next cell. A body that has left it was pushed, by
 * somebody, a piston or water, and what was seen of the ground before the step does not hold for where it is now.
 *
 * <p>For whoever holds the keys towards a place for more than a tick: take {@link #to} when the step begins and ask
 * {@link #holds(EntityPlayerMPFake)} in every tick after that. Once it says no, forget the step and call {@link #rest} in that
 * same tick and in those after it until the body is at rest, then look at the ground again. A step begun again needs a new line.
 *
 * @param low the lowest height of the feet that belongs to the step, {@code high} the highest
 */
record StepLine(double x, double z, double dx, double dz, int low, int high) {
    /** Farther beside the way than this nobody gets by their own feet. */
    static final double OFF = 0.6;
    private static final double SWAY = 0.1;

    /** From where the body is now to the middle of that cell, straight and at any height between the two. */
    static StepLine to(EntityPlayerMPFake p, BlockPos cell) {
        int feet = HoleSight.feet(p).getY();
        return new StepLine(p.getX(), p.getZ(), cell.getX() + 0.5 - p.getX(), cell.getZ() + 0.5 - p.getZ(),
                Math.min(feet, cell.getY()), Math.max(feet, cell.getY()));
    }

    boolean holds(EntityPlayerMPFake p) { return holds(p.getX(), p.getZ(), HoleSight.feet(p).getY(), p.onGround()); }

    /**
     * One tick after a push. The body crouches, so that it does not slide over an edge. With its middle over anything but firm
     * ground it can lose its hold at once: then it makes for the nearest cell of the eight around it that is seen to be firm,
     * looked for anew in every tick from where the body is by then.
     *
     * @return whether the body is at rest
     */
    static boolean rest(EntityPlayerMPFake p, HoleSight sight) {
        Survival.inputs(p).stopMovement().setSprinting(false).setSneaking(p.onGround());
        if (!p.onGround()) return false;
        var motion = p.getDeltaMovement().horizontal();
        var feet = HoleSight.feet(p);
        if (sight.kind(feet.below()) != HolePlan.Kind.FIRM) {
            var slid = p.position().add(motion);
            Vec3 firm = null;
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                var cell = feet.offset(dx, 0, dz);
                if (sight.kind(cell.below()) != HolePlan.Kind.FIRM || sight.kind(cell) != HolePlan.Kind.OPEN) continue;
                var gap = Vec3.atBottomCenterOf(cell).subtract(slid).horizontal();
                if (firm == null || gap.lengthSqr() < firm.lengthSqr()) firm = gap;
            }
            if (firm != null) {
                Navigator.steer(p, firm, true);
                return false;
            }
        }
        return motion.length() <= 0.03;
    }

    /** @param feet height of the cell the feet are in, which counts only on the ground */
    boolean holds(double px, double pz, int feet, boolean ground) {
        double length = dx * dx + dz * dz, part = length < 1e-9 ? 0 : Math.clamp(((px - x) * dx + (pz - z) * dz) / length, 0, 1);
        if (Math.hypot(px - x - part * dx, pz - z - part * dz) > OFF) return false;
        if (ground && (feet < low || feet > high)) return false;
        double cx = Math.floor(px), cz = Math.floor(pz);
        return Sweep.touches(x, z, dx, dz, cx - SWAY, cz - SWAY, cx + 1 + SWAY, cz + 1 + SWAY);
    }
}
