package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.phys.Vec3;

/**
 * Presses the keys of {@link Gait} for a body on footing the crew has looked at. The feet start at once, whichever way the
 * eyes still look: sideways or backwards while the head comes round, and at a run as soon as it has.
 */
final class YardPace {
    /** Closer than this nobody breaks into a run. */
    private static final double RUN_FROM = 1.2;
    /** A jump from here comes down on the step, and does not begin under the ceiling of the cell before. */
    private static final double JUMP_FROM = 1.15;

    private YardPace() {}

    /** Only on ground that neither slides nor holds the feet. */
    static boolean plain(EntityPlayerMPFake p) {
        if (!p.onGround()) return true;
        var under = p.level().getBlockState(p.getBlockPosBelowThatAffectsMyMovement()).getBlock();
        return under.getFriction() == 0.6f && under.getSpeedFactor() == 1 && p.level().getBlockState(p.blockPosition()).getBlock().getSpeedFactor() == 1;
    }

    /**
     * Whether snow lies unevenly around the feet, two layers or more beside less. Every cell is another small step there, and a
     * line over many of them is none. Looks at the nine cells the body stands on or beside.
     */
    static boolean drifts(EntityPlayerMPFake p) {
        var level = p.level();
        var feet = p.blockPosition();
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        boolean snow = false;
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            var pos = feet.offset(dx, 0, dz);
            var state = level.getBlockState(pos);
            if (state.isAir()) {
                pos = pos.below();
                state = level.getBlockState(pos);
                if (!state.is(Blocks.SNOW)) {
                    // Whole ground at the height of the feet, or an edge that is no matter of snow.
                    if (state.isCollisionShapeFullBlock(level, pos)) {
                        low = Math.min(low, feet.getY());
                        high = Math.max(high, feet.getY());
                    }
                    continue;
                }
            }
            if (!state.is(Blocks.SNOW)) continue;
            int layers = state.getValue(SnowLayerBlock.LAYERS);
            double top = pos.getY() + (layers - 1) / 8.0;
            snow |= layers > 1;
            low = Math.min(low, top);
            high = Math.max(high, top);
        }
        return snow && high - low > 1.0 / 16;
    }

    /** @param stop whether the walk ends there */
    static void level(EntityPlayerMPFake p, Vec3 goal, boolean stop) {
        var gap = goal.subtract(p.position());
        var motion = p.getDeltaMovement();
        boolean run = gap.horizontalDistance() > RUN_FROM && mayRun(p);
        boolean sprints = run && p.isSprinting();
        press(p, gap, stop ? Gait.rest(gap.x, gap.z, motion.x, motion.z, sprints) : Gait.level(gap.x, gap.z, motion.x, motion.z, false, sprints), run);
    }

    /** Up one block. The jump waits until nothing carries the body to the side. */
    static void up(EntityPlayerMPFake p, Vec3 goal) {
        var gap = goal.subtract(p.position());
        var motion = p.getDeltaMovement();
        double far = gap.horizontalDistance();
        press(p, gap, Gait.level(gap.x, gap.z, motion.x, motion.z, false, false), false);
        double skew = far < 1e-6 ? 0 : Math.abs(motion.x * gap.z - motion.z * gap.x) / far;
        if (p.onGround() && far < JUMP_FROM && skew < Gait.SKEW) Survival.inputs(p).start(ActionType.JUMP, Action.once());
    }

    /**
     * Down to a landing, or through the air to one.
     *
     * @param ax the direction from the step before, {@code az} the other half of it, of length one together
     * @param room how far behind the middle of the landing the body may touch down
     */
    static void down(EntityPlayerMPFake p, Vec3 goal, double ax, double az, double room) {
        var gap = goal.subtract(p.position());
        var motion = p.getDeltaMovement();
        double along = gap.x * ax + gap.z * az, across = gap.z * ax - gap.x * az;
        double edge = p.onGround() ? Math.max(0.01, along - 0.5 + Gait.HEEL) : 0;
        var push = Gait.down(along, across, motion.x * ax + motion.z * az, motion.z * ax - motion.x * az, edge, motion.y, -gap.y, room);
        press(p, gap, new Gait.Push(push.x() * ax - push.z() * az, push.x() * az + push.z() * ax), false);
    }

    /** The limits of the ordinary walk: neither hungry nor hurt, and not against a wall. */
    static boolean mayRun(EntityPlayerMPFake p) {
        return p.onGround() && p.getFoodData().getFoodLevel() >= 10 && p.getHealth() >= 12 && !p.isUsingItem() && !p.horizontalCollision
                && !p.isInLiquid();
    }

    /** What the feet of a {@link Course} are to do. */
    static void follow(EntityPlayerMPFake p, Course.Order order) {
        press(p, new Vec3(order.dx(), order.dy(), order.dz()), order.push(), order.run());
        if (order.jump()) Survival.inputs(p).start(ActionType.JUMP, Action.once());
    }

    /**
     * @param gap where the eyes go, {@code push} where the feet go
     * @return whether the body runs now
     */
    static boolean press(EntityPlayerMPFake p, Vec3 gap, Gait.Push push, boolean run) {
        var view = Heading.walking(p.getYRot(), p.getXRot(), gap.x, gap.y, gap.z, !p.onGround());
        double a = Math.toRadians(view.yaw()), sin = Math.sin(a), cos = Math.cos(a);
        var keys = new SideView.Keys((float) (push.z() * cos - push.x() * sin), (float) (push.x() * cos + push.z() * sin));
        var inputs = Survival.inputs(p);
        inputs.setSneaking(false).look(view.yaw(), view.pitch()).setForward(keys.forward()).setStrafing(keys.strafe());
        inputs.start(ActionType.JUMP, null);
        p.setYHeadRot(view.yaw());
        // In the air a run goes on. It changes nothing there.
        boolean runs = p.onGround() ? run && keys.runs() : p.isSprinting() && keys.runs();
        if (runs != p.isSprinting()) inputs.setSprinting(runs);
        return runs;
    }
}
