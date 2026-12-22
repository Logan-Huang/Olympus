package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.*;

/** Hand off a plain stack or an exact spare diamond armor piece. Observe the recipient's vanilla pickup
 * counter for this item only. Never read or write the player's inventory. */
final class HandOver implements Skill {
    private final ServerPlayer recipient;
    private final String id;
    private final int count;
    private final ItemStack armor;
    private final Navigator path=new Navigator();
    private int elapsed, sent, picked, atThrow, baseline;
    private Item item;
    private int splitFrom=-1,splitTo=-1;
    private String reason="";
    HandOver(ServerPlayer recipient, String id, int count) {
        this.recipient=recipient;
        this.id=id;
        this.count=count;
        armor = ItemStack.EMPTY;
    }

    /** Only the crew armor exchange may offer a worn item. The ordinary
     * supply request path still accepts plain stacks exclusively. */
    HandOver(EntityPlayerMPFake wearer, ItemStack piece) {
        if (!diamondArmor(piece)) throw new IllegalArgumentException("Not a spare diamond armor piece");
        recipient = wearer;
        armor = piece.copy();
        id = BuiltInRegistries.ITEM.getKey(piece.getItem()).getPath();
        count = 1;
    }

    static boolean diamondArmor(ItemStack stack) {
        return stack.getCount() == 1 && (stack.is(Items.DIAMOND_HELMET) || stack.is(Items.DIAMOND_CHESTPLATE)
                || stack.is(Items.DIAMOND_LEGGINGS) || stack.is(Items.DIAMOND_BOOTS))
                && (stack.getComponentsPatch().isEmpty() || stack.isDamaged()
                    && stack.getComponentsPatch().forget(type -> type == DataComponents.DAMAGE).isEmpty())
                && FieldTools.usable(stack);
    }

    private boolean matches(ItemStack stack) {
        return armor.isEmpty() ? MenuActions.read(stack).id().equals(id) : ItemStack.matches(armor, stack);
    }

    /** Where to look so that a dropped stack lands in reach of the other. */
    static net.minecraft.world.phys.Vec3 aim(ServerPlayer p, ServerPlayer recipient) {
        double range = recipient.position().subtract(p.position()).horizontalDistance();
        return recipient.position().with(Direction.Axis.Y, p.getEyeY() - range * 0.46);
    }

    boolean thrown() { return sent > 0; }
    int confirmed() { return picked; }
    private Outcome fail(String why) { reason=why; return Outcome.FAILED; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++elapsed>1500 || !recipient.isAlive() || recipient.isRemoved() || p.level()!=recipient.level()
                || recipient.isSpectator() || recipient.isInvisibleTo(p) || !MenuActions.canUseMenu(p)
                || p.containerMenu!=p.inventoryMenu) return fail("recipient or hand unavailable");
        if (sent>picked) {
            int gained=recipient.getStats().getValue(Stats.ITEM_PICKED_UP,item)-baseline;
            if (gained==sent-picked) {
                picked=sent;
                if(picked==count) return Outcome.SUCCESS;
            } else if(gained>sent-picked || elapsed-atThrow>70) return fail("pickup unconfirmed, check the ground");
            else return Outcome.RUNNING;
        }
        var step=path.rendezvous(p,recipient.position(),2.05);
        if (step==Navigator.Result.WALKING) return Outcome.RUNNING;
        if (step!=Navigator.Result.ARRIVED) return fail("could not reach the handoff");
        // Aiming at feet from a block away lands inside the donor's pickup box.
        double range=recipient.position().subtract(p.position()).horizontalDistance();
        if(range<0.85) return fail("take a step back for the handoff");
        var target=aim(p,recipient);
        if (!p.onGround() || !recipient.onGround() || p.distanceToSqr(recipient)>4.84
                || Math.abs(p.getY()-recipient.getY())>0.55 || recipient.getDeltaMovement().horizontalDistance()>0.06
                || p.getDeltaMovement().horizontalDistance()>0.05 || !p.hasLineOfSight(recipient)
                || !Protection.permits(p,p.blockPosition()) || !Protection.permits(p,recipient.blockPosition())
                || !Sight.clearToss(p,target) || !p.level().getEntities(p, recipient.getBoundingBox().inflate(1.8),
                e->e!=recipient && (e instanceof ServerPlayer && !e.isSpectator()
                        || e instanceof ItemEntity drop && (armor.isEmpty() ? matches(drop.getItem())
                        : drop.getItem().is(armor.getItem())))).isEmpty())
            return Outcome.RUNNING;
        var inv=p.getInventory();
        int slot=-1, empty=-1, remaining=count-sent;
        for (int i=0;i<36;i++) {
            var stack=inv.getItem(i);
            if (stack.isEmpty()) empty=i;
            if (!matches(stack)) continue;
            if (slot<0 || stack.getCount()<=remaining) slot=i;
            if (stack.getCount()==remaining) break;
        }
        // Split partial requests through ordinary inventory clicks, four units per tick.
        if(splitFrom<0 && slot>=0 && inv.getItem(slot).getCount()>remaining && remaining>1 && empty>=0) {
            splitFrom=slot;
            splitTo=empty;
        }
        if(splitFrom>=0) {
            var menu=p.inventoryMenu;
            var from=menu.getSlot(menu.findSlot(inv,splitFrom).orElseThrow());
            var to=menu.getSlot(menu.findSlot(inv,splitTo).orElseThrow());
            if (!MenuActions.read(from.getItem()).id().equals(id)
                    || (to.hasItem() && !MenuActions.read(to.getItem()).id().equals(id))) return fail("stock changed");
            for(int i=0;i<4 && to.getItem().getCount()<remaining;i++)
                if(!MenuActions.moveOne(p,from,to)) return fail("couldn't separate the stack");
            if(to.getItem().getCount()<remaining) return Outcome.RUNNING;
            slot=splitTo;
            splitFrom=splitTo=-1;
        }
        if(slot<0 || !Craft.select(p,slot)) return fail("stock changed");
        var held=p.getMainHandItem();
        if(!matches(held)) return fail("hand changed");
        item=held.getItem();
        int before=inv.countItem(item);
        int n=held.getCount()<=count-sent?held.getCount():1;
        baseline=recipient.getStats().getValue(Stats.ITEM_PICKED_UP,item);
        Survival.inputs(p).lookAt(target);
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                n==held.getCount()?DROP_ALL_ITEMS:DROP_ITEM,BlockPos.ZERO,Direction.DOWN,0));
        if (inv.countItem(item)!=before-n) return fail("throw rejected");
        sent+=n;
        atThrow=elapsed;
        return Outcome.RUNNING;
    }
    @Override public String detail() { return "handing over "+id+" "+picked+"/"+count+" "+reason; }
    @Override public void stop(EntityPlayerMPFake p) { path.stop(p); }
}
