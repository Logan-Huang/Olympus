package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** Rejoin the roof crew from inside the finished hall through its own north porch. */
final class CustomExit implements Skill {
    private final Claims claims;
    private final BlockPos door;
    private final String item;
    private final BlockPos outside;
    private Walk walk;
    private boolean opened;
    private int ticks;

    CustomExit(Claims claims, BlockPos door, String wood) {
        this(claims,door,wood+"_door",door.south(),door.north());
    }

    CustomExit(Claims claims, BlockPos door, String item, BlockPos inside, BlockPos outside) {
        this.claims=claims;
        this.door=door;
        this.item=item;
        this.outside=outside;
        walk=new Walk(inside,0.22);
    }

    @Override public String detail() { return "returning through the front door"; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++ticks>500) return Outcome.FAILED;
        if (walk!=null) {
            var state=walk.tick(p);
            if (state==Outcome.RUNNING) return state;
            walk.stop(p);
            walk=null;
            if (state==Outcome.FAILED) return state;
        }
        if (!p.onGround() || !MenuActions.canUseMenu(p) || p.isShiftKeyDown()
                || !Protection.permits(p,door) || !Protection.permits(p,door.above())
                || !claims.acquire(p,door,this) || !claims.acquire(p,door.above(),this)
                || Place.occupied(p,door) || Place.occupied(p,door.above())) return Outcome.FAILED;
        if (!p.getMainHandItem().isEmpty()) {
            int hand=p.getInventory().getFreeSlot();
            if (hand<0 || !Craft.select(p,hand) || !p.getMainHandItem().isEmpty()) return Outcome.FAILED;
        }
        if (opened) return DoorCheck.toggle(p,door,true,item) ? Outcome.SUCCESS : Outcome.FAILED;
        if (!DoorCheck.toggle(p,door,false,item)) return Outcome.FAILED;
        opened=true;
        walk=new Walk(outside,0.25);
        return Outcome.RUNNING;
    }

    @Override public void stop(EntityPlayerMPFake p) {
        if (walk!=null) walk.stop(p);
        claims.release(this);
    }
}
