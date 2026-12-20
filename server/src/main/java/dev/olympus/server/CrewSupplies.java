package dev.olympus.server;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import carpet.patches.EntityPlayerMPFake;

/** Serialize stockholders at a single handoff or chest. Inventory snapshots
 * bound the order. New pickups never increase the requested amount. When nobody
 * carries enough of a hand-over, one best-suited free worker obtains the whole
 * amount the survival way ({@link Procure}) and then hands it over (ADR 0022). */
final class CrewSupplies {
    /** Anything larger is a stockpile, not a favour: one worker obtains at most this much per order. */
    static final int OBTAIN_LIMIT = 64;
    private final Map<UUID,Order> orders=new LinkedHashMap<>();
    private final Tasks tasks;
    private final Procure.Jobs jobs;

    CrewSupplies(Tasks tasks) { this(tasks,null); }
    CrewSupplies(Tasks tasks, Procure.Jobs jobs) { this.tasks=tasks; this.jobs=jobs; }
    boolean active(UUID id) { return orders.containsKey(id); }
    void clear() { orders.clear(); }

    static final class Order {
        final ServerPlayer sender;
        final SupplyRequest request;
        final DeliveryChest chest;
        final Map<Agent,Integer> candidates=new LinkedHashMap<>();
        /** Everyone who could obtain the item, in roster order. */
        final List<Agent> crew=new ArrayList<>();
        int deadline;
        int amount, done;
        boolean obtain, attempted;
        Agent worker;
        UUID running;
        String issue="";
        SupplyTrip trip;

        Order(ServerPlayer sender, SupplyRequest request, int now) {
            this.sender=sender;
            this.request=request;
            this.deadline=now+12000;
            chest=request.kind()==SupplyRequest.Kind.STORE?DeliveryChest.find(sender,request.paired()):null;
            if (request.kind()==SupplyRequest.Kind.STORE && chest==null)
                throw new IllegalStateException("Stand close and look at the "+(request.paired()?"double ":"")
                        +"chest. I need a clear view of it outside protected land.");
        }

        void consider(Agent agent, EntityPlayerMPFake p) {
            if (p.level()!=sender.level() || !p.isAlive() || !Survival.allowed(agent,p)) return;
            crew.add(agent);
            int score=SupplyTrip.fit(p,request);
            if (score>0) candidates.put(agent,score);
        }

        int carried() { return candidates.values().stream().mapToInt(i->i).sum(); }

        String status() {
            return (worker==null?obtain&&attempted?"Stopped":"Waiting for an available carrier"
                    :worker.alias()+(obtain?" is getting it":" is working on it")+(trip==null?"":" · "+trip.stage()))
                    +" · "+(done+(trip==null?0:trip.confirmed()))+"/"+amount+" "+request.label()
                    +(chest==null?"":" at "+chest.at().toShortString());
        }
        void tell(String line) {
            if (connected()) sender.sendSystemMessage(Component.literal(line));
        }
        boolean connected() {
            return sender.level().getServer().getPlayerList().getPlayer(sender.getUUID())==sender && Olympus.canRequest(sender);
        }
    }

    String submit(Order order) { return submit(order, a -> null, 0); }

    /**
     * Admit an order. {@code ready} returns the agent's player only when it can start now; it names the worker in
     * the reply for an order that has to be obtained.
     */
    String submit(Order order, Function<Agent,EntityPlayerMPFake> ready, int now) {
        var request=order.request;
        boolean tool=request.kind()==SupplyRequest.Kind.TOOL;
        int available=tool?(order.candidates.isEmpty()?0:1):order.carried();
        String heard=request.note()==null?"":"("+request.note()+") ";
        boolean all=request.count()==Integer.MAX_VALUE;
        if (!tool && request.handOver() && !all && available<request.count())
            return obtain(order, ready, now, heard, available);
        if(available==0) return tool?"No available worker needs that tool. Check for an equal or better one in Inventories."
                :"Nobody available is carrying "+request.label()+".";
        if (!all && available<request.count())
            return "We only have "+available+" "+request.label()+" on hand. Nothing moved.";
        order.amount=Math.min(available,request.count());
        orders.put(order.sender.getUUID(),order);
        return heard+"Queued "+order.amount+" "+ItemNames.label(request.item(),order.amount)
                +(order.chest!=null?" for the chest at "+order.chest.at().toShortString()
                :request.handOver()?" for you. Stay nearby for pickup.":" for the crew.")
                +" Say “my request” for progress.";
    }

    private String obtain(Order order, Function<Agent,EntityPlayerMPFake> ready, int now, String heard, int available) {
        var request=order.request;
        String label=ItemNames.label(request.item(),request.count());
        String amount=request.count()==1?(label.matches("[aeiou].*")?"an ":"a ")+label:request.count()+" "+label;
        String carried=available==0?"Nobody is carrying "+amount:"We only have "+available+" "+label+" on hand";
        var blocked=Procurement.route(request.item());
        if (blocked!=null) return heard+carried+", and "+blocked.reason()+". Nothing started.";
        if (request.count()>OBTAIN_LIMIT)
            return heard+carried+". Ask for "+OBTAIN_LIMIT+" or fewer when the crew has to make or gather them.";
        if (order.crew.isEmpty()) return heard+carried+", and no teammate nearby can go and get it.";
        order.obtain=true;
        order.amount=request.count();
        order.candidates.clear();
        var plan=Procurement.plan(request.item(),request.count(),List.of(),Procurement.Site.NONE);
        boolean mining=plan.stream().anyMatch(s->s.kind()==Procurement.Kind.MINE);
        // Survival work takes real time: a diamond trip starts with an empty pack and ends at diamond level.
        order.deadline=now+(mining?72000:36000);
        orders.put(order.sender.getUUID(),order);
        var pick=choose(order,ready,null);
        String who=pick==null?"The next free teammate":pick.alias();
        var route=pick==null?plan:Procurement.plan(request.item(),request.count(),
                MenuActions.inventory(ready.apply(pick)),Procurement.Site.NONE);
        String how=Procurement.summary(route,request.count());
        return heard+carried+", so "+who+" will "+(how.isEmpty()?"get "+(request.count()==1?"it":"them"):how)
                +", then bring "+amount+" to you. Stay nearby. Say “my request” for progress"
                +" or “cancel my request” to stop.";
    }

    /** The free worker with the shortest survival route to the item, then the nearest. */
    private static Agent choose(Order order, Function<Agent,EntityPlayerMPFake> ready, Agent avoid) {
        Agent best=null;
        double score=Double.POSITIVE_INFINITY;
        int remaining=Math.max(1,order.amount-order.done);
        for (var agent:order.crew) {
            if (agent.equals(avoid)) continue;
            var p=ready.apply(agent);
            if (p==null || p.level()!=order.sender.level()) continue;
            var plan=Procurement.plan(order.request.item(),remaining,MenuActions.inventory(p),
                    new Procurement.Site(false,false,FieldTools.level(p,"pickaxe")));
            if (!plan.isEmpty() && plan.getFirst().kind()==Procurement.Kind.FAIL) continue;
            boolean mining=plan.stream().anyMatch(s->s.kind()==Procurement.Kind.MINE);
            double value=plan.size()*12+p.distanceTo(order.sender)/4
                    -(mining?FieldTools.level(p,"pickaxe")*6+(Civilization.miner(agent)?10:0):0);
            if (value<score) { score=value; best=agent; }
        }
        return best;
    }

    String cancel(UUID owner) {
        var order=orders.remove(owner);
        if(order==null) return "No active request.";
        var status=order.status();
        if (order.worker!=null && tasks.current(order.worker,order.running)) {
            var p=order.sender.level().getServer().getPlayerList().getPlayer(order.worker.id());
            if(p instanceof EntityPlayerMPFake worker) tasks.cancel(order.worker,worker);
        }
        return "Stopped. "+status.substring(status.lastIndexOf(" · ")+3);
    }

    String status(UUID owner) { return orders.get(owner).status(); }

    void tick(int now, java.util.function.Function<Agent,EntityPlayerMPFake> ready) {
        for(var order:java.util.List.copyOf(orders.values())) {
            var owner=order.sender.getUUID();
            if (!order.connected() || !order.sender.isAlive() || order.sender.isSpectator() || now>order.deadline) {
                order.tell(cancel(owner));
                continue;
            }
            if (order.worker!=null || now%5!=0) continue;
            if (order.obtain) {
                if (order.done>=order.amount || order.attempted) {
                    orders.remove(owner);
                    order.tell((order.done>=order.amount?"Completed ":"Stopped after ")+order.done+"/"+order.amount+" "
                            +order.request.label()+(order.issue.isEmpty()?"":". "+order.issue));
                    continue;
                }
                var assigned=choose(order,ready,null);
                if (assigned==null) continue;
                begin(order,assigned,ready.apply(assigned),order.amount-order.done,true,owner);
                continue;
            }
            if (order.done>=order.amount || order.candidates.isEmpty()) {
                orders.remove(owner);
                order.tell((order.done>=order.amount?"Completed ":"Stopped after ")+order.done+"/"+order.amount+" "
                        +order.request.label()+(order.issue.isEmpty()?"":". "+order.issue));
                continue;
            }
            Agent selected=null;
            EntityPlayerMPFake actor=null;
            int count=0;
            double best=Double.NEGATIVE_INFINITY;
            boolean tool=order.request.kind()==SupplyRequest.Kind.TOOL;
            for(var agent:java.util.List.copyOf(order.candidates.keySet())) {
                var p=ready.apply(agent);
                if (p==null || p.level()!=order.sender.level()) continue;
                int stock=SupplyTrip.fit(p,order.request);
                if(stock==0) { order.candidates.remove(agent); continue; }
                int n=tool?1:Math.min(order.amount-order.done,Math.min(stock,order.candidates.get(agent)));
                double score=(tool?stock*5:Math.min(n,64)*2)-p.distanceTo(order.sender);
                if (score>best) { selected=agent; actor=p; best=score; count=n; }
            }
            if(selected==null) continue;
            order.candidates.remove(selected);
            begin(order,selected,actor,count,false,owner);
        }
    }

    private void begin(Order order, Agent assigned, EntityPlayerMPFake actor, int count, boolean obtain, UUID owner) {
        boolean tool=order.request.kind()==SupplyRequest.Kind.TOOL;
        var trip=new SupplyTrip(tasks,assigned,order.sender,order.request,order.chest,count,obtain,jobs);
        order.trip=trip;
        order.worker=assigned;
        order.running=UUID.randomUUID();
        order.attempted|=obtain;
        tasks.start(assigned,actor,order.running,trip,result->{
            if (orders.get(owner)!=order) return;
            order.done+=trip.confirmed();
            order.trip=null;
            order.worker=null;
            Olympus.LOG.info("event=supply_trip agent={} item={} obtain={} status={} confirmed={}",
                    assigned.alias(),order.request.item(),obtain,result.status(),trip.confirmed());
            if (!result.status().equals("succeeded")) {
                order.issue=assigned.alias()+" "+result.status()+" · "+result.detail();
                // A missed pickup or ambiguous click is never a reason to send the items twice.
                if(tool || order.request.count()!=Integer.MAX_VALUE || result.status().equals("cancelled"))
                    order.candidates.clear();
            }
        });
        order.tell(order.status());
    }
}
