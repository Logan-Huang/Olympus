package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Up or down the stair of a {@link StonePit}, straight on from tread to tread with the ordinary keys. The crew has cut each of
 * them itself, so nobody has to look for a way, and nobody ends up on the grass above the stone. One tread is looked at in a tick.
 */
final class StairWalk implements Skill {
    /** Ticks for one tread, to wait for somebody who stands on the next one, and to push past them after that. */
    private static final int TREAD = 30, WAIT = 20, PUSH = 120;
    private final StonePit pit;
    private final int goal;
    private int at = -1, ticks, waited;
    private BlockPos broken;
    private boolean gap, inside;
    /** Through the room to the stair, cell by cell. */
    private final List<BlockPos> lead;
    private int led;
    private String detail;

    /** @param goal the step to get to, 0 for the grass. Whoever starts stands on this stair already, see {@link StonePit#onStair} */
    StairWalk(StonePit pit, int goal) { this(pit, goal, List.of()); }

    /** @param lead open cells of the room from beside this worker to the stair, see {@link StonePit#way} */
    StairWalk(StonePit pit, int goal, List<BlockPos> lead) {
        this.lead = lead;
        this.pit = pit;
        this.goal = goal;
        detail = "on the stair of the stone pit";
    }

    /** To another place in the room, through cells that the crew has opened and not by a search for a way. */
    static StairWalk inside(StonePit pit, List<BlockPos> lead) {
        var walk = new StairWalk(pit, 0, lead);
        walk.inside = true;
        return walk;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (!p.isAlive() || p.isInLiquid() || p.isOnFire() || p.isPassenger()) return end(p, "unsafe on the stair");
        var here = p.blockPosition();
        if (led < lead.size()) {
            var next = lead.get(led);
            var way = Vec3.atBottomCenterOf(next).subtract(p.position());
            if (p.onGround() && way.horizontalDistance() < 0.3) {
                led++;
                ticks = 0;
            } else if (++ticks > TREAD) return end(p, "stuck in the stone pit at " + here.toShortString());
            else if (!p.level().getBlockState(next).getCollisionShape(p.level(), next).isEmpty()) {
                broken = next;
                return end(p, "the stone pit is blocked at " + next.toShortString());
            }
            // Nobody waits for a colleague at work here. Two squeeze past each other.
            else Navigator.steer(p, way, true);
            return Outcome.RUNNING;
        }
        if (inside) {
            Survival.inputs(p).stopMovement();
            return Outcome.SUCCESS;
        }
        // At the edge of a tread the middle of the body is over the next one already, one block above it.
        if (p.onGround() && !pit.onStair(here) && !pit.onStair(here.below())) return end(p, "off the stair at " + here.toShortString());
        int step = pit.step(here);
        if (step != at) {
            at = step;
            ticks = 0;
        }
        if (++ticks > TREAD + waited) return end(p, "stuck on the stair at " + here.toShortString());
        var next = pit.tread(step + Integer.signum(goal - step), 0);
        var way = Vec3.atBottomCenterOf(next).subtract(p.position());
        if (step == goal && p.onGround() && Math.abs(way.y) < 0.1 && way.horizontalDistance() < 0.35) {
            Survival.inputs(p).stopMovement();
            return Outcome.SUCCESS;
        }
        if (step != goal) {
            var level = p.level();
            if (!level.getFluidState(next).isEmpty() || !level.getBlockState(next).getCollisionShape(level, next).isEmpty()
                    || level.getBlockState(next.below()).getCollisionShape(level, next.below()).isEmpty()) {
                broken = next;
                gap = level.getFluidState(next).isEmpty() && level.getBlockState(next).getCollisionShape(level, next).isEmpty();
                return end(p, "the stair is broken at " + next.toShortString());
            }
            // On level ground and downwards two squeeze past each other, as players do. Up it takes a push, so they get a moment to go.
            if (next.getY() > here.getY() && waited <= WAIT + PUSH && Place.occupied(p, next) && ++waited <= WAIT) {
                Survival.inputs(p).stopMovement();
                return Outcome.RUNNING;
            }
        }
        Navigator.steer(p, way, true);
        if (p.onGround() && way.y > 0.6) Survival.inputs(p).start(ActionType.JUMP, Action.once());
        return Outcome.RUNNING;
    }

    private Outcome end(EntityPlayerMPFake p, String why) {
        detail = why;
        Survival.inputs(p).stopMovement();
        return Outcome.FAILED;
    }

    /** The tread or the place in the room that something has come down on, or null. */
    BlockPos broken() { return broken; }
    /** Whether it is the tread itself that is gone. */
    boolean gap() { return gap; }
    @Override public String detail() { return detail; }
    @Override public void stop(EntityPlayerMPFake p) { Survival.inputs(p).stopMovement(); }
}
