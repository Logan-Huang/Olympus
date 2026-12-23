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
    private int ticks, phase, tools;
    private Skill job;
    private Skill receive;
    private boolean wearerJob;
    private ShieldSupplyProbe forge;
    private RecoveredArmorProbe salvage;
    private DiamondBankProbe bank;
    private CrewPickProbe crewPick;
    private Tasks tasks;
    private BlockPos stand;
    private DeliveryChest pair;
    private static void check(boolean ok,String detail) { if(!ok) throw new AssertionError(detail); }
    boolean tick(MinecraftServer server, Consumer<String> command, List<Agent> crew) {
        var actor=crew.getFirst();
        var p=(EntityPlayerMPFake)server.getPlayerList().getPlayer(actor.id());
        var peer=crew.get(2);
        var recipient=(EntityPlayerMPFake)server.getPlayerList().getPlayer(peer.id());
        var smith = (EntityPlayerMPFake)server.getPlayerList().getPlayer(crew.get(1).id());
        if (crewPick != null) return crewPick.tick(smith, recipient, tasks, crew.get(1), peer);
        if (bank != null) {
            if (bank.tick(smith, recipient, tasks, crew.get(1), peer)) crewPick = new CrewPickProbe();
            return false;
        }
        if (salvage != null) {
            if (salvage.tick(smith, recipient)) bank = new DiamondBankProbe();
            return false;
        }
        if (forge != null) {
            if (forge.tick(p, recipient, tasks, peer)) salvage = new RecoveredArmorProbe();
            return false;
        }
        var inventory=p.getInventory();
        var level=p.level();
        if(++ticks==1) {
            tasks=StockProbe.tasks();
            server.tickRateManager().setTickRate(80);
            for(var a:crew) command.accept("mode "+a.alias()+" manual");
            stand=p.blockPosition();
            recipient.snapTo(Vec3.atBottomCenterOf(stand.east(2)),90,0);
            recipient.connection.resetPosition();
            var bystander=server.getPlayerList().getPlayer(crew.get(1).id());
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
            var worker=wearerJob?recipient:p;
            var result=job.tick(worker);
            if(receive!=null && result==Skill.Outcome.RUNNING)
                check(receive.tick(recipient)==Skill.Outcome.RUNNING, "receiver interrupted");
            if(result==Skill.Outcome.RUNNING) return false;
            job.stop(worker);
            wearerJob=false;
            if(receive!=null) {
                check(receive.tick(recipient)==Skill.Outcome.SUCCESS, "receiver did not confirm");
                receive.stop(recipient);
                receive=null;
            }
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
                inventory.add(new ItemStack(Items.OAK_PLANKS,5));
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
            case 7 -> {
                var copper = new ItemStack(Items.COPPER_CHESTPLATE);
                copper.setDamageValue(8);
                inventory.add(copper);
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 8 -> {
                check(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.COPPER_CHESTPLATE),
                        "recovered armor ignored");
                inventory.add(new ItemStack(Items.IRON_INGOT,9));
                inventory.add(new ItemStack(Items.OAK_LOG,2));
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 9 -> {
                if (inventory.countItem(Items.SHIELD)==0 && inventory.countItem(Items.OAK_PLANKS)>=6
                        && inventory.countItem(Items.IRON_INGOT)==9) {
                    phase--;
                    job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
                    break;
                }
                check(inventory.countItem(Items.SHIELD)==1 && inventory.countItem(Items.IRON_INGOT)==8,
                        "failed to reserve one ingot for the shield");
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 10 -> {
                check(p.getOffhandItem().is(Items.SHIELD),"failed to equip the shield");
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 11 -> {
                check(inventory.countItem(Items.IRON_INGOT)==0 && inventory.countItem(Items.IRON_CHESTPLATE)==1,
                        "failed to spend iron on armor");
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 12 -> {
                check(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE)
                        && inventory.countItem(Items.COPPER_CHESTPLATE)==1,"lost old copper armor");
                inventory.add(new ItemStack(Items.DIAMOND,13));
                inventory.add(new ItemStack(Items.STICK,3));
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 13 -> {
                // Tools come first: a sword for two, an axe for three, and only then the eight for a chestplate.
                if (tools < 2) {
                    tools++;
                    check(inventory.countItem(Items.DIAMOND)==(tools==1?11:8) && inventory.countItem(Items.DIAMOND_CHESTPLATE)==0
                            && inventory.countItem(tools==1?Items.DIAMOND_SWORD:Items.DIAMOND_AXE)==1,
                            "wrong order of diamond tools at "+tools);
                    if (tools==2) for (int i=0; i<36; i++) if (inventory.getItem(i).is(Items.WOODEN_AXE)) inventory.setItem(i,ItemStack.EMPTY);
                    phase--;
                    job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
                    break;
                }
                check(inventory.countItem(Items.DIAMOND)==0 && inventory.countItem(Items.DIAMOND_CHESTPLATE)==1,
                        "failed to spend diamonds on armor");
                job=FieldKit.plan(actor,p,tasks,Direction.NORTH,new MineTrail(),true,0).action();
            }
            case 14 -> {
                inventory.add(new ItemStack(Items.DIAMOND,16));
                var duplicate=new Craft("diamond_pickaxe",1);
                check(duplicate.tick(p)==Skill.Outcome.FAILED && duplicate.detail().contains("Already equipped"),
                        "made a second diamond pick");
                duplicate.stop(p);
                check(!Civilization.miner(peer) && ArmorShare.surplus(p)==0 && ArmorShare.hasOffer(p),
                        "lost the miner's armor reserve or ignored his spare plate");
                // Sixteen gems are no surplus while the miner's own suit is open, but they are for a first pickaxe.
                check(ArmorShare.forPick(p)==16-GemPlan.toolFund(FieldKit.gemKit(p)) && ArmorShare.forPick(recipient)==0,
                        "wrong share for a first pickaxe");
                recipient.getInventory().add(new ItemStack(Items.DIAMOND_PICKAXE));
                var aborted=ArmorShare.offer(p,recipient,false);
                check(aborted!=null,"no spare armor offer");
                aborted.receive().stop(recipient);
                check(aborted.tick(p)==Skill.Outcome.FAILED && inventory.countItem(Items.IRON_CHESTPLATE)==1,
                        "threw armor to a cancelled receiver");
                aborted.stop(p);
                var gift=ArmorShare.offer(p,recipient,false);
                job=gift;
                receive=gift.receive();
            }
            case 15 -> {
                check(inventory.countItem(Items.DIAMOND)==16 && inventory.countItem(Items.IRON_CHESTPLATE)==0
                        && recipient.getInventory().countItem(Items.IRON_CHESTPLATE)==1
                        && new Equipment().tick(recipient)==Skill.Outcome.SUCCESS, "old chestplate not worn");
                recipient.getInventory().add(new ItemStack(Items.CRAFTING_TABLE));
                recipient.getInventory().add(new ItemStack(Items.OAK_PLANKS,6));
                inventory.add(new ItemStack(Items.IRON_INGOT,16));
                check(ArmorShare.offer(p,recipient,false)==null,"spent the miner's iron reserve");
                inventory.add(new ItemStack(Items.IRON_INGOT));
                var gift=ArmorShare.offer(p,recipient,false);
                check(gift!=null && ArmorShare.hasOffer(p),"no shield offer");
                job=gift;
                receive=gift.receive();
            }
            case 16 -> {
                check(inventory.countItem(Items.IRON_INGOT)==16 && recipient.getInventory().countItem(Items.IRON_INGOT)==1,
                        "shield contribution exceeded one ingot");
                var decision=new ArmorSupply().plan(peer,recipient,tasks,new MineTrail(),0,0,true);
                check(decision!=null && decision.goal().objective().equals("Make shield"), "ignored a ready shield");
                job=decision.action();
                wearerJob=true;
            }
            case 17 -> {
                check(recipient.getInventory().countItem(Items.IRON_INGOT)==0
                        && recipient.getInventory().countItem(Items.OAK_PLANKS)==0
                        && new Equipment().tick(recipient)==Skill.Outcome.SUCCESS
                        && recipient.getOffhandItem().is(Items.SHIELD),"unpaid or unworn shield");
                inventory.add(new ItemStack(Items.ARROW,10));
                check(ArmorShare.offer(p,recipient,false)==null,"sent arrows without a bow");
                recipient.getInventory().add(new ItemStack(Items.BOW));
                var gift=ArmorShare.offer(p,recipient,false);
                check(gift!=null && ArmorShare.hasOffer(p),"no arrow offer");
                job=gift;
                receive=gift.receive();
            }
            case 18 -> {
                check(inventory.countItem(Items.ARROW)==2 && recipient.getInventory().countItem(Items.ARROW)==8
                        && ArmorShare.offer(p,recipient,false)==null,"ammunition not conserved");
                inventory.add(new ItemStack(Items.DIAMOND,8));
                var pick = inventory.getItem(FieldTools.best(p,"pickaxe"));
                pick.setDamageValue(pick.getMaxDamage() - 4);
                check(!FieldKit.diamondPick(p) && !FieldKit.advancedPick(p)
                        && !FieldTools.redundant(p, "iron_pickaxe") && ArmorShare.surplus(p) == 0,
                        "emergency cuts blocked a new ore pick");
                pick.setDamageValue(pick.getMaxDamage() - 5);
                check(FieldKit.advancedPick(p) && FieldKit.diamondPick(p),
                        "replaced a working pick early");
                pick.setDamageValue(pick.getMaxDamage() - 43);
                check(ArmorShare.surplus(p)==5 && FieldKit.diamondPick(p),"gave away replacement or retired a usable pick");
                pick.setDamageValue(pick.getMaxDamage() - 97);
                // Eight are a chestplate only for somebody who has the tools already.
                for (var tool : List.of(Items.DIAMOND_SWORD,Items.DIAMOND_AXE)) recipient.getInventory().add(new ItemStack(tool));
                var gift=ArmorShare.offer(p,recipient,false);
                check(gift!=null && ArmorShare.surplus(p)==8,"no armor offer");
                job=gift;
                receive=gift.receive();
            }
            default -> {
                check(inventory.countItem(Items.DIAMOND)==16 && recipient.getInventory().countItem(Items.DIAMOND)==8,
                        "unpaid or duplicate diamonds");
                check(p.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.DIAMOND_CHESTPLATE)
                        && recipient.getItemBySlot(net.minecraft.world.entity.EquipmentSlot.CHEST).is(Items.IRON_CHESTPLATE),
                        "lost old iron armor");
                level.setBlockAndUpdate(pair.partner(),Blocks.AIR.defaultBlockState());
                check(!pair.available(p),"accepted changed chest");
                check(FieldTools.spare(p)<0 && inventory.countItem(Items.DIAMOND_AXE)==1
                        && inventory.countItem(Items.DIAMOND_PICKAXE)==1 && inventory.countItem(Items.IRON_PICKAXE)==0
                        && inventory.countItem(Items.STONE_PICKAXE)==0 && inventory.countItem(Items.WOODEN_PICKAXE)==0,
                        "wrong tools kept");
                var box=tasks.storage().remembered(p,stand.west(2));
                check(tasks.storage().fresh(box) && box.items().values().stream().mapToInt(i->i).sum()==3
                        && box.reserved().getOrDefault("wooden_axe",0)==1,"lost tools or damage");
                org.slf4j.LoggerFactory.getLogger("olympus-test").info(
                        "SUPPLY_PROBE double=76 handoff=64 upgrades=wood,stone,iron,diamond spare=4 armor=copper,iron,diamond ticks={}",ticks);
                forge = new ShieldSupplyProbe();
                return false;
            }
        }
        return false;
    }
}
