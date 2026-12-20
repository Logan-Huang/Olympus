package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;

/** Isolated fixtures for physical stock deliveries, spare gear and paid crafting. */
final class SupplyProbe {
    private int ticks, phase;
    private Skill job;
    private Tasks tasks;
    private BlockPos stand;
    private DeliveryChest pair;
    private static void check(boolean ok,String detail) { if(!ok) throw new AssertionError(detail); }
    boolean tick(MinecraftServer server, Consumer<String> command, List<Agent> crew) {
        var actor=crew.getFirst();
        var p=(EntityPlayerMPFake)server.getPlayerList().getPlayer(actor.id());
        var recipient=(EntityPlayerMPFake)server.getPlayerList().getPlayer(crew.get(1).id());
        var inventory=p.getInventory();
        var level=p.level();
        if(++ticks==1) {
            tasks=StockProbe.tasks();
            server.tickRateManager().setTickRate(80);
            for(var a:crew) command.accept("mode "+a.alias()+" manual");
            stand=p.blockPosition();
            recipient.snapTo(Vec3.atBottomCenterOf(stand.east(2)),90,0);
            recipient.connection.resetPosition();
            var bystander=server.getPlayerList().getPlayer(crew.get(2).id());
            bystander.snapTo(Vec3.atBottomCenterOf(stand.east(9)),0,0);
            bystander.connection.resetPosition();
            var chest=Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING,Direction.NORTH);
            level.setBlockAndUpdate(stand.south(2),chest.setValue(ChestBlock.TYPE,ChestType.LEFT));
            level.setBlockAndUpdate(stand.south(2).east(),chest.setValue(ChestBlock.TYPE,ChestType.RIGHT));
            level.setBlockAndUpdate(stand.west(2),chest);
            level.setBlockAndUpdate(stand.north(2),Blocks.CRAFTING_TABLE.defaultBlockState());
            inventory.add(new ItemStack(Items.COBBLESTONE,64));
            inventory.add(new ItemStack(Items.COBBLESTONE,64));
            inventory.add(new ItemStack(Items.COBBLESTONE,15));
            return false;
        }
        if(ticks<8) return false;
        check(ticks<2400,"supply timeout "+phase);
        if(job!=null) {
            if(ticks%100==0) org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                    "SUPPLY phase={} at={} player={} job={}",phase,p.position(),recipient.position(),job.detail());
            var result=job.tick(p);
            if(result==Skill.Outcome.RUNNING) return false;
            job.stop(p);
            check(result==Skill.Outcome.SUCCESS,"phase "+phase+" "+job.detail()+" donor="+inventory.countItem(Items.COBBLESTONE)
                    +" recipient="+recipient.getInventory().countItem(Items.COBBLESTONE)
                    +" stat="+recipient.getStats().getValue(net.minecraft.stats.Stats.ITEM_PICKED_UP,Items.COBBLESTONE));
            job=null;
            phase++;
        }
        switch(phase) {
            case 0 -> {
                pair=DeliveryChest.find(recipient,true);
                check(pair!=null && pair.paired(),"missing visible double chest");
                job=new SupplyTrip(tasks,actor,recipient,SupplyRequest.parse("put all the cobblestone in the double chest near me"),pair,76);
            }
            case 1 -> {
                check(inventory.countItem(Items.COBBLESTONE)==67,"wrong deposit quantity");
                int witnessed=tasks.storage().entries().stream().mapToInt(e->e.items().getOrDefault("cobblestone",0)).sum();
                check(witnessed==76,"wrong receipt "+witnessed);
                job=new SupplyTrip(tasks,actor,recipient,SupplyRequest.parse("give me 64 cobblestone"),null,64);
            }
            case 2 -> {
                check(inventory.countItem(Items.COBBLESTONE)==3 && recipient.getInventory().countItem(Items.COBBLESTONE)==64,
                        "handoff was not paid");
                inventory.add(new ItemStack(Items.OAK_PLANKS,12));
                inventory.add(new ItemStack(Items.STICK,14));
                job=new SupplyTrip(tasks,actor,recipient,SupplyRequest.parse("craft a wooden pickaxe"),null,1);
            }
            case 3 -> {
                check(inventory.countItem(Items.WOODEN_PICKAXE)==1,"no starter pick");
                var duplicate=new Craft("wooden_pickaxe",1);
                check(duplicate.tick(p)==Skill.Outcome.FAILED && duplicate.detail().contains("Already equipped"),"crafted twice");
                duplicate.stop(p);
                var stage=new VillageWork().outfit(actor,p,tasks,tasks.settlement,0,0,new MineTrail(),true);
                job=stage.action();
            }
            case 4 -> {
                check(inventory.countItem(Items.STONE_PICKAXE)==1,"stone upgrade missed");
                inventory.add(new ItemStack(Items.IRON_INGOT,3));
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 5 -> {
                check(inventory.countItem(Items.IRON_PICKAXE)==1,"iron upgrade missed");
                inventory.add(new ItemStack(Items.DIAMOND,3));
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 6 -> {
                check(inventory.countItem(Items.DIAMOND_PICKAXE)==1,"diamond upgrade missed");
                var axe=new ItemStack(Items.WOODEN_AXE);
                axe.setDamageValue(10);
                inventory.add(axe);
                inventory.add(new ItemStack(Items.WOODEN_AXE));
                var box=stand.west(2);
                check(tasks.storage().placed(p,box),"failed to register test chest");
                job=new AtBlock(tasks.claims(),box,new StockCheck(tasks.storage(),box).stowTools());
            }
            default -> {
                level.setBlockAndUpdate(pair.partner(),Blocks.AIR.defaultBlockState());
                check(!pair.available(p),"accepted changed chest");
                check(FieldTools.spare(p)<0 && inventory.countItem(Items.WOODEN_AXE)==1
                        && inventory.countItem(Items.DIAMOND_PICKAXE)==1 && inventory.countItem(Items.IRON_PICKAXE)==0
                        && inventory.countItem(Items.STONE_PICKAXE)==0 && inventory.countItem(Items.WOODEN_PICKAXE)==0,
                        "wrong tools kept");
                var box=tasks.storage().remembered(p,stand.west(2));
                check(tasks.storage().fresh(box) && box.items().values().stream().mapToInt(i->i).sum()==3
                        && box.reserved().getOrDefault("wooden_axe",0)==1,"lost tools or damage");
                org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                        "SUPPLY_PROBE double=76 handoff=64 upgrades=wood,stone,iron,diamond spare=4 ticks={}",ticks);
                return true;
            }
        }
        return false;
    }
}
