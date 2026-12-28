package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * One jump on the spot, for a block that only shows from up there. The top of a block one above the feet is a hand higher than the eyes, so whoever
 * stands before a post or a wall of two takes a step of earth for the third block, or leaves it. A player jumps and clicks from the top of the jump. At
 * nine lodges of the 26th builders with the piece in the pack left 55 to 84 such cells each, and those came 840 ticks later on the average.
 * The jump is the ordinary key. The click is the one that a builder makes on the way anywhere, from where the eyes really are.
 */
final class JumpLay implements Skill {
    /** From the feet to the cell that a jump is for. What lies lower shows from the ground, and what lies higher needs a step all the same. */
    static final int UP = 2;
    /** How far the eyes come up for a search beforehand. The feet are higher than that for six ticks of the twelve. */
    static final double TOP = 1.0;
    /** From this height on the click is tried, a hand's breadth over the face. */
    static final double HIGH = 0.9;
    /** The body needs this much room over it. A jump goes a little higher, and under a ceiling three blocks up the head just touches it. */
    static final double PEAK = 1.15;
    /** Blocks under the feet beside the place where something has to hold. A fall from there takes no health. */
    static final int DEEP = 3;
    /** Ticks to come to rest, jump and land. */
    static final int LIMIT = 40;
    /** Ticks until this builder jumps for the same cell again, after one that laid nothing. */
    static final int AGAIN = 200;

    /** Where such a cell may lie from the feet, the nearest first. A click from the corner of that square just reaches. */
    static final java.util.List<BlockPos> CELLS = BlockPos.betweenClosedStream(-3, UP, -3, 3, UP, 3).filter(at -> at.getX() != 0 || at.getZ() != 0).map(BlockPos::immutable)
            .sorted(java.util.Comparator.comparingInt(at -> at.getX() * at.getX() + at.getZ() * at.getZ())).toList();

    final int target;
    private int ticks;
    private double floor;
    private boolean left;

    JumpLay(int target) { this.target = target; }

    /** Whether one goes up from here and comes down again where it stood. */
    static boolean fits(EntityPlayerMPFake p) {
        return p.onGround() && !p.isInLiquid() && p.getFoodData().getFoodLevel() > 6
                && p.level().noCollision(p, p.getBoundingBox().expandTowards(0, PEAK, 0));
    }

    /**
     * Nobody jumps with a deep drop right beside. A shove by a mate in the air would do. Up to sixteen cells.
     * @param closed a cell that is known and holds something up
     */
    static boolean edge(java.util.function.Predicate<BlockPos> closed, BlockPos feet) {
        for (var side : Direction.Plane.HORIZONTAL) {
            int down = 0;
            while (down <= DEEP && !closed.test(feet.relative(side).below(down))) down++;
            if (down > DEEP) return true;
        }
        return false;
    }

    /** Whether the eyes are over the top of the block that the click is for. */
    static boolean high(double feet, double floor) { return feet - floor >= HIGH; }

    boolean high(EntityPlayerMPFake p) { return left && high(p.getY(), floor); }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        var inputs = Survival.inputs(p);
        inputs.stopMovement().setSneaking(false).setSprinting(false);
        if (++ticks > LIMIT) return Outcome.FAILED;
        if (!p.onGround()) left = true;
        else if (left) return Outcome.SUCCESS;
        else if (p.getDeltaMovement().horizontalDistance() < 0.03) {
            floor = p.getY();
            inputs.start(ActionType.JUMP, Action.once());
        }
        return Outcome.RUNNING;
    }

    @Override public String detail() { return "laying a block from a jump"; }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return p.onGround(); }
    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
}
