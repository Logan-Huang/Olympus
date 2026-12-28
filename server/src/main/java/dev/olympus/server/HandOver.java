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
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.*;

/** Hand off a plain stack or an exact spare diamond armor piece. Observe the recipient's vanilla pickup
 * counter for this item only. Never read or write the player's inventory.
 * The throw waits for nothing but what it needs: a free way through the air and a floor where only the other one reaches the
 * item. Where that is missing a step to the side comes next, not a longer wait. */
final class HandOver implements Skill {
    /** Ticks somebody stands beside the other one without a throw. */
    static final int PATIENCE = 40;
    /** From here on a throw carries far enough, up a block or down three. Up a block only right at the edge. From a place that
     * was chosen for it the throw may be a longer one, past somebody beside the other one. */
    private static final double BESIDE = 2.2, EDGE = 1.5, LONG = 3.2, UP = 1.1, DOWN = 3.1, CLOSE = 0.85;
    /** From there somebody may see round the corner. The throw comes from nearer. */
    private static final double LOOKOUT = 4.2;
    /** Other places to throw from or to look round a corner, and the ticks on the way to one. */
    private static final int PLACES = 4, SIDESTEP = 50;
    /** Room a throw should have left on both sides. */
    private static final double SPARE = 0.1, NEARER = 0.2;
    /** Ticks until an item on the ground has to be picked up, and with the way to one that fell too far off. */
    private static final int PICKUP = 70, FETCH = 130;
    /** Ticks until the count of the other one shows an item that is gone from the ground. After that somebody else has it. */
    private static final int COUNTED = 5;
    private final ServerPlayer recipient;
    private final String id;
    private final int count;
    private final ItemStack armor;
    private final Navigator path=new Navigator();
    private int elapsed, sent, picked, atThrow, baseline, held;
    private Item item;
    private int splitFrom=-1,splitTo=-1;
    private String reason="";
    private boolean brief, known, cutOff;
    /** Where the next throw comes from, and where the other one stood when it was chosen. */
    private Vec3 place, stood;
    private final Set<BlockPos> tried=new HashSet<>();
    private int beside, aside, places, back, nextLook;
    /** Stands at a place that was chosen, and only somebody who walks past is in the way of the throw. */
    private boolean chosen, passing;
    private ItemEntity dropped;
    /** Where the item was seen last, and who stood there when it was gone. For the log. */
    private Vec3 seenAt;
    private String gone="";
    private int goneAt;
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

    /** Ends when there is no throw after {@link #PATIENCE} ticks beside the other one. Without this it goes on trying, for a
     * player who is busy with something.
     *
     * @param known whether it ends at once when something stands between the two, because the crew may know the way round */
    HandOver briefly(boolean known) {
        brief=true;
        this.known=known;
        return this;
    }

    /** Where the item lies when it came to rest out of the other one's reach, or null. */
    Vec3 missed() {
        if (sent<=picked || dropped==null || dropped.isRemoved() || !dropped.onGround() || elapsed-atThrow<=44) return null;
        var gap=dropped.position().subtract(recipient.position());
        return gap.horizontalDistance()>Toss.REACH-0.1 || Math.abs(gap.y)>0.6 ? dropped.position() : null;
    }

    /** What the log needs about a throw that went wrong: who got the item, how many reached the other one, and who stood close by. */
    String notes(EntityPlayerMPFake p) {
        var near=new StringBuilder();
        for (var other:others(p)) near.append(near.isEmpty()?"":", ").append(String.format(java.util.Locale.ROOT,"%s %.1f/%.2f",other.getScoreboardName(),
                other.position().subtract(recipient.position()).horizontalDistance(),other.getDeltaMovement().horizontalDistance()));
        int got=item==null || sent==0 ? 0 : recipient.getStats().getValue(Stats.ITEM_PICKED_UP,item)-baseline;
        return "thrown="+sent+" got="+got+" gone=\""+gone+"\" near=\""+near+"\"";
    }

    /** Looks once a tick where the item is, and once at the crew when it is not there any more. */
    private void follow() {
        if (dropped==null || !gone.isEmpty()) return;
        if (!dropped.isRemoved()) { seenAt=dropped.position(); return; }
        if (seenAt==null) return;
        var by=new StringBuilder();
        for (var other:recipient.level().players()) if (other.getBoundingBox().inflate(1.3,0.8,1.3).contains(seenAt)) by.append(other.getScoreboardName()).append(' ');
        boolean merged=!recipient.level().getEntitiesOfClass(ItemEntity.class,net.minecraft.world.phys.AABB.ofSize(seenAt,2,1,2),e->e!=dropped && e.getItem().is(item)).isEmpty();
        goneAt=elapsed;
        gone=by+(merged?"beside another one ":"")+"after "+(elapsed-atThrow);
    }

    private String whereabouts() {
        if (dropped==null || dropped.isRemoved()) return "the item is gone";
        var gap=dropped.position().subtract(recipient.position());
        return String.format(java.util.Locale.ROOT,"it lies %.1f %.1f %.1f from them",gap.x,gap.y,gap.z);
    }

    /** There is something between the two, and no way round it in sight from here. */
    boolean cutOff() { return cutOff; }
    boolean thrown() { return sent > 0; }

    /** The last of it has left the pack. Whoever threw it is of no more use here. */
    boolean letGo() { return sent == count && sent > picked; }

    /** Pieces that have left the one pack and are in no other one. */
    int flying() {
        if (sent <= picked) return 0;
        int gained = recipient.getStats().getValue(Stats.ITEM_PICKED_UP, item) - baseline;
        return flying(sent - picked, gained, dropped == null ? -1 : dropped.isRemoved() ? 0 : dropped.getItem().getCount());
    }

    /** @param lies how many lie there, or -1 when nobody saw where they went. Never more than the other one still has to get, or some would count twice */
    static int flying(int thrown, int gained, int lies) {
        int left = Math.max(0, thrown - gained);
        return lies < 0 ? left : Math.min(left, lies);
    }

    /**
     * What becomes of the throw after {@link #letGo}, once a tick, for the one who gets it. The donor is at something else by then and stood there for
     * 45 ticks before, because nobody can pick up an item any sooner. Reads no more of the donor.
     */
    Outcome watch() {
        elapsed++;
        if (!recipient.isAlive() || recipient.isRemoved()) return fail("recipient unavailable");
        follow();
        return landed();
    }

    /** Whether the count of the other one shows what was thrown. */
    private Outcome landed() {
        int gained = recipient.getStats().getValue(Stats.ITEM_PICKED_UP, item) - baseline;
        if (gained == sent - picked) {
            picked = sent;
            return picked == count ? Outcome.SUCCESS : Outcome.RUNNING;
        }
        if (gained > sent - picked || elapsed - atThrow > (missed() == null ? PICKUP : FETCH) || !gone.isEmpty() && elapsed - goneAt > COUNTED)
            return fail("pickup unconfirmed, " + whereabouts());
        return Outcome.RUNNING;
    }
    int confirmed() { return picked; }
    private Outcome fail(String why) { reason=why; return Outcome.FAILED; }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (++elapsed>1500 || !recipient.isAlive() || recipient.isRemoved() || p.level()!=recipient.level()
                || recipient.isSpectator() || recipient.isInvisibleTo(p) || !MenuActions.canUseMenu(p)
                || p.containerMenu!=p.inventoryMenu) return fail("recipient or hand unavailable");
        if (sent>picked) {
            follow();
            var step=landed();
            if (step==Outcome.RUNNING && sent>picked && dropped!=null && dropped.isRemoved() && p.getInventory().countItem(item)>=held) {
                // It fell back to our own feet. Once more, from somewhere else.
                if (++back>1) return fail("it fell back twice");
                sent=picked;
                elsewhere(p);
            }
            return step;
        }
        if (place!=null) {
            // The other one has gone on, or this place is as good as reached.
            boolean here=recipient.position().distanceToSqr(stood)<0.5*0.5;
            if (here && ++aside<=SIDESTEP) {
                var left=place.subtract(p.position());
                if (p.onGround() && left.horizontalDistance()<0.6 && Math.abs(left.y)<0.1) {
                    // Beside somebody else the throw fits there and hardly anywhere around it.
                    if (left.horizontalDistance()>0.1 || p.getDeltaMovement().horizontalDistance()>0.03) {
                        YardPace.level(p,place,true);
                        return Outcome.RUNNING;
                    }
                } else if (path.leg(p,place,false)==Navigator.Result.WALKING) return Outcome.RUNNING;
            }
            path.stop(p);
            place=null;
            chosen=here;
        }
        if (chosen && recipient.position().distanceToSqr(stood)>=0.5*0.5) chosen=false;
        var gap=recipient.position().subtract(p.position());
        boolean seen=p.hasLineOfSight(recipient);
        if (gap.horizontalDistance()>(chosen?LONG:gap.y>0.5?EDGE:BESIDE) || gap.y>UP || gap.y<-DOWN) {
            var step=path.rendezvous(p,recipient.position(),2.05);
            if (step==Navigator.Result.WALKING) return Outcome.RUNNING;
            path.stop(p);
            cutOff=!seen;
            return !known && gap.horizontalDistance()<=LONG && elsewhere(p) ? Outcome.RUNNING : fail("could not reach the handoff");
        }
        path.stop(p);
        if (!seen) {
            // A look round the corner. Whoever knows the yard goes by that first.
            cutOff=true;
            reason="something stands between the two";
            return !brief || !known && elsewhere(p) ? Outcome.RUNNING : Outcome.FAILED;
        }
        if (!p.onGround() || p.getDeltaMovement().horizontalDistance()>0.05) return Outcome.RUNNING;
        beside++;
        var aim=aim(p,gap);
        if (aim==null) {
            // They are gone in a moment. Any other place takes longer.
            if (passing && beside<=PATIENCE) return Outcome.RUNNING;
            if (elsewhere(p)) return Outcome.RUNNING;
            if (beside<=(passing ? 2*PATIENCE : PATIENCE)) return Outcome.RUNNING;
            if (brief) return fail(reason);
            // A player may do something else for a while. Then all of it once more.
            beside=places=0;
            tried.clear();
            return Outcome.RUNNING;
        }
        reason="";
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
        var hand=p.getMainHandItem();
        if(!matches(hand)) return fail("hand changed");
        item=hand.getItem();
        int before=inv.countItem(item);
        int n=hand.getCount()<=count-sent?hand.getCount():1;
        held=before;
        baseline=recipient.getStats().getValue(Stats.ITEM_PICKED_UP,item);
        double down=Math.toRadians(aim.pitch()), size=gap.horizontalDistance();
        Survival.inputs(p).lookAt(p.getEyePosition().add(gap.x/size*Math.cos(down),-Math.sin(down),gap.z/size*Math.cos(down)));
        p.connection.handlePlayerAction(new ServerboundPlayerActionPacket(
                n==hand.getCount()?DROP_ALL_ITEMS:DROP_ITEM,BlockPos.ZERO,Direction.DOWN,0));
        if (inv.countItem(item)!=before-n) return fail("throw rejected");
        sent+=n;
        atThrow=elapsed;
        gone="";
        seenAt=null;
        dropped=p.level().getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(1),
                e->e.tickCount==0 && e.getItem().is(item)).stream().findFirst().orElse(null);
        return Outcome.RUNNING;
    }

    /** Whoever stands close by, and whoever is on the way and may get here before the item can be picked up. */
    private List<net.minecraft.world.entity.Entity> others(EntityPlayerMPFake p) {
        var near=recipient.getBoundingBox().inflate(4,2,4);
        return p.level().getEntities(p,near.inflate(Toss.LIES*0.29,0,Toss.LIES*0.29),
                e->e!=recipient && e instanceof ServerPlayer && !e.isSpectator() && (walks(e) || e.getBoundingBox().intersects(near)));
    }

    /** Its own steps count and not its speed, which the ground has slowed down already when anybody else looks. */
    private static boolean walks(net.minecraft.world.entity.Entity other) { return Math.hypot(other.getX()-other.xo,other.getZ()-other.zo)>0.03; }

    /** Somebody else gets what lies here, from where it stands or on its way past. */
    private static boolean reached(List<net.minecraft.world.entity.Entity> others, Vec3 at) {
        for (var other:others) if (at.y>other.getY()-0.6 && at.y<other.getY()+other.getBbHeight()+0.6
                && Toss.comesBy(other.getX()-at.x,other.getZ()-at.z,other.getX()-other.xo,other.getZ()-other.zo)) return true;
        return false;
    }

    /** The throw from here, or null and what is missing. At most 66 looks at the floor, as many again when somebody walks past, and 80
     * along two flights. */
    private Toss.Aim aim(EntityPlayerMPFake p, Vec3 gap) {
        double range=gap.horizontalDistance(), floor=recipient.getY(), eye=p.getEyeY()-floor;
        passing=false;
        if (!recipient.onGround() || recipient.getDeltaMovement().horizontalDistance()>0.06) return no("the other one is moving");
        if (range<CLOSE) return no("too close to throw");
        if (!Protection.permits(p,p.blockPosition()) || !Protection.permits(p,recipient.blockPosition())) return no("the place is protected");
        // It would count as the one that was thrown.
        if (!p.level().getEntities(p,recipient.getBoundingBox().inflate(1.05,0.55,1.05),e->e instanceof ItemEntity drop
                && (armor.isEmpty() ? matches(drop.getItem()) : drop.getItem().is(armor.getItem()))).isEmpty()) return no("one already lies there");
        var way=new Vec3(gap.x/range,0,gap.z/range);
        var others=others(p);
        // Somebody who walks by at ten blocks counts here as well. Only with floor in their reach are they what is in the way.
        var theirs=new boolean[1];
        var span=Toss.span(range,Toss.reach(way.x,way.z),at->{
            var spot=spot(p,way,at,floor);
            boolean floored=lies(p,spot), reached=reached(others,spot);
            theirs[0]|=floored && reached;
            return floored && !reached;
        });
        var still=span!=null ? others : others.stream().filter(e->!walks(e)).toList();
        passing=still.size()<others.size() && Toss.span(range,Toss.reach(way.x,way.z),at->!reached(still,spot(p,way,at,floor)) && lies(p,spot(p,way,at,floor)))!=null;
        if (span==null) return no(theirs[0] ? "somebody else would pick it up" : "no floor to throw it on");
        var aim=Toss.aim(span,eye);
        if (aim==null) return no(theirs[0] ? "somebody else would pick it up" : "too little floor to throw it on");
        for (boolean weak:new boolean[]{false,true}) {
            var flight=Toss.flight(aim.pitch(),eye,weak);
            for (var point:flight) if (point.along()<=range && !Sight.clearToss(p,spot(p,way,point.along(),floor+point.height())))
                return no("something is in the way of the throw");
            // Up a ledge it has to come down on it and not in front of it.
            if (flight.isEmpty() || !lies(p,spot(p,way,Math.min(range,flight.getLast().along()),floor))) return no("the edge is too far off");
        }
        return aim;
    }

    private Toss.Aim no(String why) { reason=why; return null; }

    private static Vec3 spot(EntityPlayerMPFake p, Vec3 way, double along, double y) {
        return new Vec3(p.getX()+way.x*along,y,p.getZ()+way.z*along);
    }

    /** Whether the floor here is in sight and about as high as the other one stands. A wall behind them stops the item too. */
    private boolean lies(EntityPlayerMPFake p, Vec3 at) {
        var hit=Sight.soil(p,at.add(0,-0.1,0));
        if (hit==null || hit.getType()!=HitResult.Type.BLOCK || !p.level().getFluidState(hit.getBlockPos()).isEmpty()) return false;
        if (hit.getDirection()==Direction.UP) return hit.getLocation().y-at.y>-0.65 && hit.getLocation().y-at.y<0.35;
        return hit.getDirection()!=Direction.DOWN && hit.getLocation().subtract(p.position()).horizontalDistance()>Toss.REACH+0.1;
    }

    /** A step to another place beside the other one, or to where they may come into sight. Only where this one sees the floor,
     * room for a body and the way of the throw. Goes over 147 cells around them, at most every tenth tick. */
    private boolean elsewhere(EntityPlayerMPFake p) {
        if (!recipient.onGround() || recipient.getDeltaMovement().horizontalDistance()>0.06) return false;
        tried.add(p.blockPosition());
        if (places>=PLACES || elapsed<nextLook) return false;
        var others=others(p);
        var to=recipient.position();
        boolean seen=p.hasLineOfSight(recipient);
        Vec3 best=null;
        double least=Double.MAX_VALUE;
        for (int dy=-1;dy<=1;dy++) for (int dx=-3;dx<=3;dx++) for (int dz=-3;dz<=3;dz++) {
            var cell=recipient.blockPosition().offset(dx,dy,dz);
            var middle=Vec3.atBottomCenterOf(cell);
            double whole=middle.subtract(to).horizontalDistance();
            // From farther away a throw scatters more. A little nearer is still inside the cell.
            double nearer=whole>2 ? NEARER : 0, range=whole-nearer;
            var at=nearer==0 ? middle : middle.add(to.subtract(middle).multiply(nearer/whole,0,nearer/whole));
            double far=at.distanceTo(p.position())+Math.abs(dy);
            if (range<0.95 || range>(!seen?LOOKOUT:to.y-at.y>0.5?EDGE:LONG) || far>=least || tried.contains(cell) || to.y-at.y>UP) continue;
            var way=to.subtract(at).multiply(1/range,0,1/range);
            var span=Toss.span(range,Toss.reach(way.x,way.z),along->!reached(others,at.add(way.scale(along)).with(Direction.Axis.Y,to.y)));
            if (seen && span==null) continue;
            var floor=Sight.soil(p,at.add(0,-0.1,0));
            if (floor==null || floor.getType()!=HitResult.Type.BLOCK || floor.getDirection()!=Direction.UP || Math.abs(floor.getLocation().y-at.y)>0.1
                    || !Protection.permits(p,cell) || Place.occupied(p,cell)
                    || !Sight.clearToss(p,at.add(0,0.4,0)) || !Sight.clearToss(p,at.add(0,1.6,0))) continue;
            if (seen) {
                var aim=Toss.aim(span,at.y+p.getEyeHeight()-to.y);
                if (aim==null) continue;
                // Nobody stops exactly on the middle. Where it fits only just, a few more steps are the better way.
                far+=10*Math.max(0,SPARE-aim.room());
            }
            // A block that this one sees is in the way there as well. What lies round the corner nobody knows from here.
            var hand=at.add(0,1.3,0);
            boolean open=true;
            for (int i=1;i<4 && open;i++) {
                var point=hand.lerp(to.add(0,0.4,0),i/4.0);
                var hit=Sight.soil(p,point);
                if (hit==null || hit.getType()==HitResult.Type.MISS) continue;
                open=!seen && !hit.getBlockPos().equals(BlockPos.containing(point));
                far++;
            }
            if (!open || far>=least) continue;
            best=at;
            least=far;
        }
        if (best==null) {
            nextLook=elapsed+10;
            return false;
        }
        tried.add(BlockPos.containing(best));
        places++;
        aside=0;
        place=best;
        stood=to;
        return true;
    }
    @Override public String detail() { return "handing over "+id+" "+picked+"/"+count+" "+reason; }
    @Override public void stop(EntityPlayerMPFake p) { path.stop(p); }
}
