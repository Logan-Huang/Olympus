package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/** Put spare saplings to work on an observed patch outside the construction margin. */
final class SiteTimber extends JobSteps {
    private final Claims claims;
    private final BlockPos patch;
    private final String wood;
    private final Replant plant;
    private int stage, doses, crafts;

    private SiteTimber(Claims claims, BlockPos patch, String wood, Replant plant) {
        this.claims=claims;
        this.patch=patch;
        this.wood=wood;
        this.plant=plant;
    }

    static SiteTimber find(Claims claims, EntityPlayerMPFake p, String wood, int tick) {
        if (!wood.equals("oak") && !wood.equals("birch") && !wood.equals("spruce")) return null;
        var feet = p.blockPosition();
        // Sample a rotating part of the crew's recent surface observations.
        // Replant will check sight, headroom, occupancy, permissions and the
        // full buffer again when the worker gets there.
        for (int i=0; i<80; i++) {
            int j=Math.floorMod(tick+137*p.getId()+i*73,1089);
            var cell=claims.sighted(feet.getX()+j%33-16,feet.getZ()+j/33-16);
            if (cell==null || Math.abs(cell.y()-feet.getY())>3) continue;
            int dy=switch (cell.block()) {
                case "snow" -> 0;
                case "dirt","grass_block","podzol" -> 1;
                default -> -1;
            };
            if (dy<0) continue;
            var pos=new BlockPos(cell.x(),cell.y()+dy,cell.z());
            if (claims.inYard(pos) || claims.building(pos) || claims.besideHouse(pos,Replant.HOUSE) || !Protection.permits(p,pos)) continue;
            boolean clear=true;
            for (int x : new int[]{-3,3}) for (int z : new int[]{-3,3})
                if (claims.inYard(pos.offset(x,0,z))) clear=false;
            if (!clear) continue;
            var planting=Replant.nursery(claims,wood,pos);
            if (planting!=null) return new SiteTimber(claims,pos,wood,planting);
        }
        return null;
    }

    @Override String name() { return "growing local "+wood; }

    /** Nothing is felled yet. The sapling may stay in the pack or in the ground as it is. */
    boolean growing() { return stage<3; }
    String log() { return wood + "_log"; }

    @Override Skill next(EntityPlayerMPFake p) {
        if (!Farm.ready(p) || p.getFoodData().getFoodLevel()<7) return fail("need a break");
        if (stage==0) {
            stage++;
            if (!patch.closerThan(p.blockPosition(),3)) return new Walk(patch,2.6).surfaceTrip(p.blockPosition());
        }
        if (stage==1) { stage++; return plant; }
        if (stage==3) return null;
        var pos=plant.plantedAt();
        if (pos==null || !p.onGround() || claims.inYard(pos) || claims.building(pos)
                || !Protection.permits(p,pos) || !p.isWithinBlockInteractionRange(pos,0)
                || !Sight.sees(p,pos)) return fail("sapling out of sight");
        var block=net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(p.level().getBlockState(pos).getBlock()).getPath();
        if (block.equals(wood+"_log")) {
            stage++;
            return new Gather(claims,4,null,12).ofWood(wood);
        }
        if (!block.equals(wood+"_sapling")) return fail("sapling changed");
        if (doses>=6) return null;
        int slot=Farm.slot(p,Items.BONE_MEAL);
        if (slot<0) return crafts++<2 && Farm.slot(p,Items.BONE)>=0 ? new Craft("bone_meal",1) : null;
        var hit=Sight.aim(p,pos,Vec3.atCenterOf(pos));
        if (hit==null || !claims.acquire(p,pos,this) || !Craft.select(p,slot)
                || !p.getMainHandItem().is(Items.BONE_MEAL) || !p.mayUseItemAt(pos,hit.getDirection(),p.getMainHandItem()))
            return fail("sapling unavailable");
        int count=p.getInventory().countItem(Items.BONE_MEAL);
        UseBlock.click(p,hit);
        claims.release(this);
        if (p.getInventory().countItem(Items.BONE_MEAL)!=count-1) return fail("fertilizer not used");
        doses++;
        return new BuildRow.Settle();
    }

    @Override public void stop(EntityPlayerMPFake p) { super.stop(p); claims.release(this); }
}
