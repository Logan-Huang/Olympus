package dev.olympus.server;

import carpet.helpers.EntityPlayerActionPack.Action;
import carpet.helpers.EntityPlayerActionPack.ActionType;
import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** Step from the porch onto the raised ladder base before applying pressure to the wall. */
final class CustomClimb implements Skill {
    private final BlockPos foot;
    private final LadderAccess.Climb climb;
    private boolean onLadder;
    private int ticks;

    CustomClimb(BlockPos foot) {
        this.foot=foot;
        climb=new LadderAccess.Climb(foot,Direction.SOUTH,3);
    }
    @Override public Outcome tick(EntityPlayerMPFake p) {
        if(onLadder) return climb.tick(p);
        if(++ticks>32 || !Protection.permits(p,foot) || p.isInLiquid() || p.isOnFire() || !p.isAlive()) return Outcome.FAILED;
        var delta=Vec3.atBottomCenterOf(foot).subtract(p.position());
        if(delta.horizontalDistance()>1.9 || Math.abs(delta.y)>1.1) return Outcome.FAILED;
        if(ticks==1) {
            // Approaching diagonally from the porch can put the wall between us
            // and the back of the ladder. Check the exposed rung itself as well.
            var face = Vec3.atCenterOf(foot).add(0,0,0.32);
            if (!Sight.hits(Sight.ray(p,Vec3.atCenterOf(foot.south())),foot)
                    && !Sight.hits(Sight.ray(p,face),foot)) return Outcome.FAILED;
            if (!p.level().getBlockState(foot).is(Blocks.LADDER)) return Outcome.FAILED;
        }
        if(delta.horizontalDistance()<0.34 && Math.abs(delta.y)<0.07 && p.onGround()) {
            onLadder=true;
            return climb.tick(p);
        }
        Navigator.steer(p,delta,delta.horizontalDistance()>0.18);
        if(p.onGround() && delta.y>0.6) Survival.inputs(p).start(ActionType.JUMP, Action.once());
        return Outcome.RUNNING;
    }
    @Override public String detail() { return onLadder?"climbing the porch ladder":"stepping onto the porch ladder"; }
    @Override public void stop(EntityPlayerMPFake p) { climb.stop(p); }
}
