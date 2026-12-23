package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.phys.Vec3;

import java.util.LinkedHashMap;
import java.util.Map;

import static net.minecraft.world.inventory.AbstractFurnaceMenu.FUEL_SLOT;
import static net.minecraft.world.inventory.AbstractFurnaceMenu.INGREDIENT_SLOT;

/** Only verified field installations or an operator's specific request are portable.
 * Replacing a furnace at the same coordinates revokes both permissions. */
final class FieldKilns {
    private static final long PORTABLE = Long.MIN_VALUE;
    private final Map<BlockPos,Long> observed = new LinkedHashMap<>();
    private record Request(java.lang.ref.WeakReference<FurnaceBlockEntity> furnace, long expires) {}
    private final LinkedHashMap<BlockPos,Request> requested = new LinkedHashMap<>();

    void cancelRequests() { requested.clear(); }

    String authorize(Claims claims, ServerPlayer operator) {
        var hit = Sight.ray(operator, operator.getEyePosition().add(operator.getLookAngle().scale(5)));
        if (hit == null || hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK)
            throw new IllegalStateException("Aim at an empty field furnace within reach.");
        var at = hit.getBlockPos().immutable();
        if (!operator.isWithinBlockInteractionRange(at,0) || !Protection.permits(operator,at)
                || claims.building(at) || claims.inYard(at)
                || !(operator.level().getBlockEntity(at) instanceof FurnaceBlockEntity oven))
            throw new IllegalStateException("Choose a reachable furnace outside a building or work yard.");
        long now = operator.level().getGameTime();
        requested.put(at,new Request(new java.lang.ref.WeakReference<>(oven),now+2400));
        if (requested.size()>32) requested.pollFirstEntry();
        remember(operator,at);
        observed.put(at,now);
        return "Requested pickup at "+at.toShortString()+". A nearby worker with a pick can pack it if empty within two minutes.";
    }

    void placed(EntityPlayerMPFake p, BlockPos pos) {
        if (p.level() != p.level().getServer().overworld() || !(p.level().getBlockEntity(pos) instanceof FurnaceBlockEntity oven))
            return;
        ((StorageMark) oven).olympus$placed(PORTABLE);
        oven.setChanged();
        remember(p, pos);
    }

    private void remember(ServerPlayer p, BlockPos pos) {
        observed.putIfAbsent(pos.immutable(), p.level().getGameTime()+80);
        if (observed.size()>128) observed.remove(observed.keySet().iterator().next());
    }

    private boolean portable(EntityPlayerMPFake p, BlockPos pos) {
        if (!(p.level().getBlockEntity(pos) instanceof FurnaceBlockEntity oven)) return false;
        if (((StorageMark) oven).olympus$placement()==PORTABLE) return true;
        var job=requested.get(pos);
        return job!=null && job.expires()>p.level().getGameTime() && job.furnace().get()==oven;
    }

    record Receipt(BlockPos at, FurnaceBlockEntity oven, long revision) {
        // A veto on a changed station, never a source of inventory information.
        boolean valid(EntityPlayerMPFake p) {
            return p.level().getBlockEntity(at)==oven && !oven.isRemoved() && oven.isEmpty()
                    && ((StorageMark)oven).olympus$revision()==revision
                    && p.level().players().stream().noneMatch(other -> other.containerMenu instanceof FurnaceMenu menu
                            && menu.getSlot(INGREDIENT_SLOT).container==oven);
        }
    }

    Skill collect(Tasks tasks, EntityPlayerMPFake p) {
        if (p.level()!=p.level().getServer().overworld() || !p.onGround() || !Farm.ready(p)
                || !MenuActions.hasRoom(p,new ItemStack(Items.FURNACE))
                || Excavate.pick(p,Blocks.FURNACE.defaultBlockState())<0) return null;
        long now = p.level().getGameTime();
        var claims = tasks.claims();
        // Relearn a marked station after a restart only through a visible face.
        if ((p.level().getServer().getTickCount()/10 + p.getId())%8==0) {
            var pos = Workshop.visible(p, Blocks.FURNACE, at -> !observed.containsKey(at) && portable(p, at));
            if (pos != null) remember(p,pos);
        }
        BlockPos nearest = null;
        double best=16*16;
        for (var record:observed.entrySet()) {
            var at=record.getKey();
            double dist=p.blockPosition().distSqr(at);
            if (record.getValue()>now || dist>=best || claims.building(at) || claims.inYard(at)
                    || !Protection.permits(p,at) || !Sight.sees(p,at) || !portable(p,at)) continue;
            best=dist;
            nearest=at;
        }
        if (nearest==null) return null;
        var job=new Pack(claims,nearest);
        if (!claims.acquire(p,nearest,job)) return null;
        observed.put(nearest,now+200);
        return job;
    }

    private final class Pack implements Skill {
        private final Claims claims;
        private final BlockPos at;
        private final Navigator nav=new Navigator();
        private final PickupRoute route=new PickupRoute();
        private int age,before,pickup;
        private Excavate cut;
        Pack(Claims claims, BlockPos at) { this.claims=claims; this.at=at; }
        @Override public String detail() { return "packing the field furnace at "+at.toShortString(); }
        @Override public Outcome tick(EntityPlayerMPFake p) {
            if (++age>280 || !Farm.ready(p) || claims.inYard(at) || claims.building(at)
                    || !Protection.permits(p,at)) return Outcome.FAILED;
            if (pickup>0) {
                if (p.getInventory().countItem(Items.FURNACE)>before) {
                    Olympus.LOG.info("event=kiln_packed agent={} at={}", p.getScoreboardName(),at.toShortString());
                    return Outcome.SUCCESS;
                }
                if (++pickup>120) return Outcome.FAILED;
                var result=route.station(p,nav,claims,at,Items.FURNACE,pickup);
                return result==Navigator.Result.ARRIVED || result==Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.FAILED;
            }
            if (cut==null) {
                if (!Sight.sees(p,at) || !portable(p,at)) return Outcome.FAILED;
                if (p.position().distanceToSqr(Vec3.atBottomCenterOf(at))>2.5*2.5)
                    return nav.tick(p, Vec3.atBottomCenterOf(at),1.6)==Navigator.Result.WALKING ? Outcome.RUNNING : Outcome.FAILED;
                nav.stop(p);
                if (!p.onGround()) return Outcome.RUNNING;
                var oven=(FurnaceBlockEntity)p.level().getBlockEntity(at);
                requested.remove(at);
                if (!UseBlock.open(p,at,Blocks.FURNACE)) return Outcome.FAILED;
                try {
                    // A fire nobody cooks on any more is no reason to leave the furnace behind.
                    if (!(p.containerMenu instanceof FurnaceMenu menu) || menu.getBurnProgress()!=0
                            || menu.getSlot(INGREDIENT_SLOT).hasItem() || menu.getSlot(FUEL_SLOT).hasItem()
                            || menu.getResultSlot().hasItem()) return Outcome.FAILED;
                } finally { p.closeContainer(); }
                var receipt=new Receipt(at,oven,((StorageMark)oven).olympus$revision());
                claims.release(this);
                cut=Excavate.packKiln(claims,receipt,p.level().getBlockState(at));
                before=p.getInventory().countItem(Items.FURNACE);
            }
            var result=cut.tick(p);
            if (result!=Outcome.SUCCESS) return result;
            cut.stop(p);
            observed.remove(at);
            pickup=1;
            return Outcome.RUNNING;
        }
        @Override public void stop(EntityPlayerMPFake p) {
            if (cut!=null) cut.stop(p);
            claims.release(this);
            nav.stop(p);
        }
    }
}
