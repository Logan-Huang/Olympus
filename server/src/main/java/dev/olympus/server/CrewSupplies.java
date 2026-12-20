package dev.olympus.server;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import carpet.patches.EntityPlayerMPFake;

/** Serialize stockholders at a single handoff or chest. Inventory snapshots
 * bound the order. New pickups never increase the requested amount. */
final class CrewSupplies {
    private final Map<UUID,Order> orders=new LinkedHashMap<>();
    private final Tasks tasks;

    CrewSupplies(Tasks tasks) { this.tasks=tasks; }
    boolean active(UUID id) { return orders.containsKey(id); }
    void clear() { orders.clear(); }

    static final class Order {
        final ServerPlayer sender;
        final SupplyRequest request;
        final DeliveryChest chest;
        final Map<Agent,Integer> candidates=new LinkedHashMap<>();
        final int deadline;
        int amount, done;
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
            int score=SupplyTrip.fit(p,request);
            if (score>0) candidates.put(agent,score);
        }

        String status() {
            return (worker==null?"Waiting for an available carrier":worker.alias()+" is working on it")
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

    String submit(Order order) {
        var request=order.request;
        boolean tool=request.kind()==SupplyRequest.Kind.TOOL;
        int available=tool?(order.candidates.isEmpty()?0:1):order.candidates.values().stream().mapToInt(i->i).sum();
        if(available==0) return tool?"No available worker needs that tool. Check for an equal or better one in Inventories."
                :"Nobody available is carrying "+request.label()+".";
        if (request.count()!=Integer.MAX_VALUE && available<request.count())
            return "We only have "+available+" "+request.label()+" on hand. Nothing moved.";
        order.amount=Math.min(available,request.count());
        orders.put(order.sender.getUUID(),order);
        return "Queued "+order.amount+" "+request.label()+(order.chest!=null?" for the chest at "+order.chest.at().toShortString()
                :request.handOver()?" for you. Stay nearby for pickup.":" for the crew.")
                +" Say “my request” for progress.";
    }

    String cancel(UUID owner) {
        var order=orders.remove(owner);
        if(order==null) return "No active request.";
        var status=order.status();
        if (order.worker!=null && tasks.current(order.worker,order.running)) {
            var p=order.sender.level().getServer().getPlayerList().getPlayer(order.worker.id());
            if(p instanceof EntityPlayerMPFake worker) tasks.cancel(order.worker,worker);
        }
        return "Stopped. "+status.substring(status.indexOf('·')+2);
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
            var assigned=selected;
            var trip=new SupplyTrip(tasks,assigned,order.sender,order.request,order.chest,count);
            order.trip=trip;
            order.candidates.remove(assigned);
            order.worker=assigned;
            order.running=UUID.randomUUID();
            tasks.start(assigned,actor,order.running,trip,result->{
                if (orders.get(owner)!=order) return;
                order.done+=trip.confirmed();
                order.trip=null;
                order.worker=null;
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
}
