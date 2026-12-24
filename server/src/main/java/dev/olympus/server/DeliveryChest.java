package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.lang.ref.WeakReference;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** A deposit-only destination designated from the requester's view.
 * Retain block identity, never the contents. A replacement invalidates the job. */
record DeliveryChest(BlockPos at, BlockPos partner, boolean first,
                     WeakReference<BlockEntity> box, WeakReference<BlockEntity> other) {
    static DeliveryChest find(ServerPlayer sender, boolean paired) {
        var aim=Sight.ray(sender,sender.getEyePosition().add(sender.getLookAngle().scale(5)),5);
        if (aim!=null && aim.getType()==HitResult.Type.BLOCK) {
            var direct=visible(sender,aim.getBlockPos(),paired);
            if (direct!=null) return direct;
        }
        DeliveryChest nearest=null;
        double distance=16;
        for (var pos:BlockPos.betweenClosed(sender.blockPosition().offset(-3,-1,-3),sender.blockPosition().offset(3,2,3))) {
            double d=sender.getEyePosition().distanceToSqr(Vec3.atCenterOf(pos));
            if (d>=distance) continue;
            var candidate=visible(sender,pos,paired);
            if (candidate!=null) {
                distance=d;
                nearest=candidate;
            }
        }
        return nearest;
    }

    /** The chest a repair has put back in this place. */
    static DeliveryChest at(EntityPlayerMPFake p, BlockPos pos) { return visible(p, pos, false); }

    private static DeliveryChest visible(ServerPlayer p, BlockPos pos, boolean paired) {
        if (!p.isWithinBlockInteractionRange(pos,0) || !Protection.permits(p,pos) || !Sight.sees(p,pos)) return null;
        var state=p.level().getBlockState(pos);
        if (!state.is(Blocks.CHEST)) return null;
        var type=state.getValue(ChestBlock.TYPE);
        if (paired && type==ChestType.SINGLE) return null;
        var mate=type==ChestType.SINGLE?pos:pos.relative(ChestBlock.getConnectedDirection(state));
        if (!Protection.permits(p,mate) || !Sight.sees(p,mate)) return null;
        var otherState=p.level().getBlockState(mate);
        if (!pos.equals(mate) && (!otherState.is(Blocks.CHEST) || otherState.getValue(ChestBlock.TYPE)==ChestType.SINGLE
                || !mate.relative(ChestBlock.getConnectedDirection(otherState)).equals(pos))) return null;
        var left=p.level().getBlockEntity(pos);
        var right=p.level().getBlockEntity(mate);
        if (left==null || right==null) return null;
        return new DeliveryChest(pos.immutable(),mate.immutable(),type!=ChestType.LEFT,
                new WeakReference<>(left),new WeakReference<>(right));
    }

    boolean paired() { return !at.equals(partner); }
    boolean available(EntityPlayerMPFake p) {
        var now=visible(p,at,paired());
        return now!=null && partner.equals(now.partner) && first==now.first
                && box.get()==now.box.get() && other.get()==now.other.get();
    }

    boolean observe(EntityPlayerMPFake p, StorageLedger ledger, ChestMenu menu, List<CraftPlan.Stack> slots,
                    String item, int delta) {
        if (!paired()) return ledger.observe(p,at,menu,slots,item,delta);
        if (p.containerMenu!=menu || !menu.stillValid(p) || !available(p) || slots.size()!=54) return false;
        // Vanilla orders the RIGHT block before LEFT. Keep two 27-slot
        // observations so this cannot double the stock or grant withdrawal rights.
        var here=first?slots.subList(0,27):slots.subList(27,54);
        // Our own double chest keeps its receipts and gets the credit for this delivery.
        if (ledger.remembered(p,at)!=null && ledger.remembered(p,partner)!=null) return ledger.observe(p,at,menu,here,item,delta);
        var dimension=p.level().dimension().identifier().toString();
        var a=first?at:partner;
        var b=first?partner:at;
        ledger.observe(dimension,a.getX(),a.getY(),a.getZ(),slots.subList(0,27));
        ledger.observe(dimension,b.getX(),b.getY(),b.getZ(),slots.subList(27,54));
        return true;
    }
}
