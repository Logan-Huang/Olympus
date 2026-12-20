package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** One assignee's share of a request, with independent receipts for every stack. */
final class SupplyTrip extends JobSteps {
    private final Tasks tasks;
    private final Agent agent;
    private final ServerPlayer sender;
    private final SupplyRequest request;
    private final DeliveryChest chest;
    private final int quantity;
    private final MineTrail trail=new MineTrail();
    private int steps, delivered, approaches;
    private HandOver hand;
    private Transfer deposit;
    private boolean assembled;
    // Obtain-then-deliver: nobody carried enough, so this worker makes, chops, smelts or mines it first.
    private final Procure.Jobs jobs;
    private final boolean obtain;
    private Procure procure;
    private boolean obtained;

    SupplyTrip(Tasks tasks, Agent agent, ServerPlayer sender, SupplyRequest request, DeliveryChest chest, int count) {
        this(tasks,agent,sender,request,chest,count,false,null);
    }

    SupplyTrip(Tasks tasks, Agent agent, ServerPlayer sender, SupplyRequest request, DeliveryChest chest, int count,
               boolean obtain, Procure.Jobs jobs) {
        this.tasks=tasks; this.agent=agent; this.sender=sender;
        this.request=request; this.chest=chest; quantity=count;
        this.obtain=obtain && request.kind()==SupplyRequest.Kind.GIVE && chest==null;
        this.jobs=jobs;
    }

    /** Carried plain stock. Generic requests ("wood", "planks", "food") count every member of the group. */
    static int stock(EntityPlayerMPFake p, String id) {
        return Procurement.count(MenuActions.inventory(p), id);
    }

    /** The concrete item to hand over next: the id itself, or the most plentiful member of a generic group. */
    static String concrete(EntityPlayerMPFake p, String id) {
        String best=null;
        int most=0;
        var totals=new java.util.LinkedHashMap<String,Integer>();
        for (var s:MenuActions.inventory(p)) if (Procurement.member(id,s.id())) totals.merge(s.id(),s.count(),Integer::sum);
        for (var e:totals.entrySet()) if (e.getValue()>most) { best=e.getKey(); most=e.getValue(); }
        return best;
    }

    /** What this trip is doing now, for "my request". */
    String stage() {
        if (procure!=null && !obtained) return procure.detail();
        return hand!=null || deposit!=null ? "handing over" : obtain && !obtained ? "getting ready" : "on the way";
    }

    static int fit(EntityPlayerMPFake p, SupplyRequest r) {
        int n=stock(p,r.item());
        if(r.kind()!=SupplyRequest.Kind.TOOL) return n;
        if(n>0) return 100;
        if(FieldTools.redundant(p,r.item())) return 0;
        int ingredients=switch(r.item().split("_")[0]) {
            case "diamond" -> stock(p,"diamond");
            case "stone" -> Prospect.stone(p);
            case "iron" -> stock(p,"iron_ingot")+stock(p,"raw_iron");
            case "copper" -> stock(p,"copper_ingot");
            default -> boards(p);
        };
        return 1+Math.min(3,ingredients)*12+FieldTools.level(p,"pickaxe");
    }

    private static int boards(EntityPlayerMPFake p) {
        return MenuActions.inventory(p).stream().filter(s->s.id().endsWith("_planks") && !s.id().contains(":"))
                .mapToInt(CraftPlan.Stack::count).sum();
    }

    @Override String name() {
        return (obtain?"getting "+ItemNames.label(request.item(),quantity)+" for "+sender.getGameProfile().name()
                :request.label())+" "+confirmed()+"/"+quantity;
    }
    int confirmed() { return delivered+(hand!=null?hand.confirmed():deposit!=null?deposit.verified():0); }

    @Override void completed(EntityPlayerMPFake p, Skill child) {
        if (child==procure) obtained=true;
        if (deposit!=null || hand!=null) {
            delivered=confirmed();
            hand=null;
            deposit=null;
        }
    }

    @Override Skill next(EntityPlayerMPFake p) {
        if (delivered>=quantity) return null;
        if (++steps>(obtain?2048:512) || !sender.isAlive() || sender.isRemoved() || sender.level()!=p.level())
            return fail("requester unavailable or travel budget reached");
        boolean tool=request.kind()==SupplyRequest.Kind.TOOL;
        if (obtain && !obtained) {
            // Procure succeeds only once the pack holds the full amount. Its failure ends this trip with the reason.
            if (stock(p,request.item())>=quantity-delivered) obtained=true;
            else return procure=new Procure(tasks,agent,request.item(),quantity-delivered,trail,jobs);
        }
        if (tool && stock(p,request.item())==0) {
            if(assembled || FieldTools.redundant(p,request.item())) return fail("already carrying an equivalent or better tool");
            return prepare(p);
        }
        if (tool && trail.active()) {
            var back=trail.retrace(tasks,p,false,true);
            if(back!=null) return back.action();
        }
        if (tool && !request.handOver()) {
            delivered=1;
            return null;
        }
        var at=chest==null?sender.blockPosition():chest.at();
        if (p.blockPosition().distSqr(at)>36 || chest!=null && !Sight.sees(p,at)) {
            if (++approaches>5) return fail("can't reach the destination from this side");
            if(p.getBlockY()+8<at.getY() && CaveAscent.rockAbove(p)) return new LoadedReturn(tasks,at);
            var goal=chest==null?at:sender.blockPosition().distSqr(at)<=16?sender.blockPosition():at;
            return new Walk(goal,chest==null?2.25:1.45).surfaceTrip(p.blockPosition());
        }
        int n=Math.min(64,quantity-delivered);
        if (chest==null) {
            String id=concrete(p,request.item());
            if (id==null) return fail("no "+request.label()+" left to hand over");
            return hand=new HandOver(sender,id,Math.min(n,stock(p,id)));
        }
        deposit=Transfer.delivery(request.item(),n,chest,tasks.storage());
        return new AtBlock(tasks.claims(),chest.at(),deposit);
    }

    private Skill prepare(EntityPlayerMPFake p) {
        var item=request.item();
        var dir=Civilization.heading(agent,steps/8);
        if (item.startsWith("diamond_") && stock(p,"diamond")<3
                || item.startsWith("iron_") && stock(p,"iron_ingot")<3
                || item.startsWith("stone_") && Prospect.stone(p)<3) {
            var work=Civilization.toolMaterials(agent,p,tasks,trail,item.startsWith("diamond_"));
            return work.action()==null?fail("need more material for "+request.label()):work.action();
        }
        if(item.startsWith("copper_") && stock(p,"copper_ingot")<3) return fail("need three copper ingots");
        boolean table=stock(p,"crafting_table")>0 || Workshop.visible(p,Blocks.CRAFTING_TABLE)!=null;
        int planks=(table?0:4)+(stock(p,"stick")>=2?0:2)+(item.startsWith("wooden_")?3:0);
        int need=planks-boards(p);
        if(need>0) return tasks.assistedCraft(p,"planks",Math.ceilDiv(need,4));
        if(stock(p,"stick")<2) return tasks.craft("sticks",1);
        if (CraftPlan.prepare(item,1,3,MenuActions.inventory(p)).isEmpty()) return fail("missing matching ingredients");
        assembled=true;
        return Workshop.craft(tasks,p,dir,item,1,trail);
    }
}
