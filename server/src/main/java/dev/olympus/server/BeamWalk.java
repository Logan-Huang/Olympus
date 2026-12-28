package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.function.Predicate;

/**
 * Backwards along a row that this builder lays itself. It looks back at the end of the last block, crouches at the edge until the
 * hand has set the next one there, and steps on. Only the feet are here. The blocks come from the hand that lays in passing.
 */
final class BeamWalk implements Skill {
    /** How far past the end the middle of the body leans, and from where on that end can be clicked. The feet hold until 0.3. */
    private static final double HANG = 0.12, SEES = 0.05;
    /** Nobody walks upright nearer to the end than this. One step upright is 0.22 blocks at the most. */
    private static final double BRINK = -0.05;
    /**
     * Ticks in which the body gets no farther and no new block comes at the edge, wherever in the row that is, and for all of it for each block. At a lodge of the
     * 26th only the wait at the edge counted. Six blocks of a row of eleven stood, one of the next course lay in the way behind the back, and its builder pushed against
     * that for 521 ticks, while nobody else could have the other five.
     */
    static final int PATIENCE = 40;
    private static final int EACH = 40;
    /** So much farther is farther. Crouched it is 0.06 blocks in a tick. */
    private static final double STEP = 0.25;
    private static final float TILT = 72;

    private final BlockPos feet;
    private final int dx, dz;
    private final List<BlockPos> row;
    private final Predicate<BlockPos> stands;
    private int laid, waited, ticks;
    private boolean back;
    /** Before the first look the body still stands on the block that the row begins at. */
    private boolean home = true;
    private double lean = -1;
    /** Blocks from the middle of the first cell to the middle of the body, and the farthest that it has come. */
    private double along, farthest;
    private String detail = "laying along the row", end = "nothing more to lay along the row";

    /** @param feet on the block before the first of the row, @param stands whether a whole block is in that cell by now */
    BeamWalk(BlockPos feet, int dx, int dz, List<BlockPos> row, Predicate<BlockPos> stands) {
        this.feet = feet.immutable();
        this.dx = dx;
        this.dz = dz;
        this.row = List.copyOf(row);
        this.stands = stands;
    }

    /** Whether the end of the last block is in view now. Before that every ray for the next one is in vain. */
    boolean leans() { return !back && lean >= SEES; }

    /** The body is over the edge or close to it. Whoever is called away then steps back in first. */
    boolean hangs() { return !home && lean >= -0.3; }

    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) {
        if (hangs()) back = true;
        return !hangs();
    }

    /** Blocks of the row that stand by now. */
    int laid() { return laid; }

    /** Since the first look back, for the log. */
    int ticks() { return ticks; }

    /** The body still has to go through this cell. */
    boolean crosses(BlockPos cell) {
        int up = cell.getY() - feet.getY();
        if (up < 0 || up > 1) return false;
        int far = (cell.getX() - feet.getX()) * dx + (cell.getZ() - feet.getZ()) * dz;
        int beside = (cell.getX() - feet.getX()) * dz + (cell.getZ() - feet.getZ()) * dx;
        return beside == 0 && far >= from(along, laid) && far <= row.size();
    }

    /** The first cell that has to stay open. Mates may have laid the next blocks already, while the body is still far behind the last one. */
    static int from(double along, int laid) { return Math.min((int) Math.round(along), laid - 1); }

    /** Nobody who has got farther, or had a new block at the edge, in the last {@link #PATIENCE} ticks gives up. */
    private boolean halted(boolean fresh) {
        if (fresh || along > farthest + STEP) {
            farthest = Math.max(farthest, along);
            waited = 0;
            return false;
        }
        return ++waited > PATIENCE;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        // A block far ahead of a body that does not come on is no headway.
        boolean edge = lean >= BRINK, fresh = false;
        while (laid < row.size() && stands.test(row.get(laid))) { laid++; fresh = edge; }
        var middle = Vec3.atBottomCenterOf(feet);
        double x = p.getX() - middle.x, z = p.getZ() - middle.z, beside = x * -dz + z * dx;
        along = x * dx + z * dz;
        lean = along - 0.5 - laid;
        home = false;
        var input = Survival.inputs(p);
        if (!fit(p) || p.getY() < feet.getY() - 0.1 || p.getY() > feet.getY() + 0.6 || Math.abs(beside) > 0.75) {
            input.stopMovement().setSneaking(p.onGround());
            detail = "off the row";
            return Outcome.FAILED;
        }
        if (laid == row.size() && lean < -0.3) return Outcome.SUCCESS;
        if (!back && halted(fresh)) {
            back = true;
            if (lean < BRINK) end = "no way on along the row";
        }
        if (++ticks > EACH * (row.size() + 2)) back = true;
        // Looks at the end of the last block, and the keys go the other way.
        float yaw = (float) Math.toDegrees(Math.atan2(dx, -dz));
        look(p, yaw, TILT);
        // Upright only with a whole step left, in the middle of the row, and with nobody close enough to push.
        input.stopMovement().setSprinting(false).setSneaking(back || lean >= BRINK || Math.abs(beside) > 0.2 || crowded(p));
        if (back) {
            // The next walk begins on the row and not over the edge of it.
            if (lean < -0.3) {
                detail = end;
                return laid > 0 ? Outcome.SUCCESS : Outcome.FAILED;
            }
            input.setForward(1);
            return Outcome.RUNNING;
        }
        if (lean < HANG) input.setForward(-1);
        // To the middle of the row. Left is where that side grows.
        if (Math.abs(beside) > 0.08) input.setStrafing(beside > 0 ? -0.4f : 0.4f);
        return Outcome.RUNNING;
    }

    private static boolean fit(EntityPlayerMPFake p) {
        return p.isAlive() && !p.isPassenger() && !p.isOnFire() && !p.isInWater() && !p.isInLava() && p.getHealth() > 6 && p.getFoodData().getFoodLevel() > 0;
    }

    /** Somebody else within a block and a half. */
    private static boolean crowded(EntityPlayerMPFake p) {
        for (var other : p.level().players()) if (other != p && !other.isSpectator() && other.distanceToSqr(p) < 2.25) return true;
        return false;
    }

    private static void look(EntityPlayerMPFake p, float yaw, float pitch) {
        p.setYRot(yaw);
        p.setYHeadRot(yaw);
        p.setXRot(pitch);
    }

    @Override public String detail() { return detail; }

    @Override public void stop(EntityPlayerMPFake p) {
        var input = Survival.inputs(p);
        input.stopMovement();
        input.setSneaking(false);
    }
}
