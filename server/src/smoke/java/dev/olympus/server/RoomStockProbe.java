package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.stream.IntStream;

/** Disposable stock fixture. Supply credits come from actual menu operations,
 * never from manually declaring the contents of a box as crew-owned. */
public final class RoomStockProbe {
    private final Agent atlas = new Agent("Atlas","Atlas");
    private Tasks tasks;
    private BlockPos door;
    private List<Interior.Piece> boxes;
    private Skill action;
    private int phase, ticks;

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var bag = p.getInventory();
        var level = p.level();
        if (++ticks == 1) {
            tasks = StockProbe.tasks();
            level.getServer().tickRateManager().setTickRate(70);
            var plan = Blueprint.cottage("hearth",7,7,"oak",0);
            door = p.blockPosition().south(3);
            var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING,Direction.SOUTH);
            level.setBlock(door,state,2);
            level.setBlock(door.above(),state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),2);
            for (int dx=-3; dx<=3; dx++) if (dx!=0) for (int y=0;y<3;y++)
                level.setBlockAndUpdate(door.offset(dx,y,0),Blocks.OAK_PLANKS.defaultBlockState());
            var home = new ProjectJournal.Entry(1,"Hearth house","built",door.getX()-3,door.getY(),door.getZ(),7,7,
                    List.of("Atlas","Hermes","Athena"),plan.blocks(),IntStream.range(0,plan.blocks().size()).boxed().toList());
            tasks.settlement.record(home);
            boxes = Interior.from(home).pieces().stream().filter(b -> b.kind() == Interior.Kind.CHEST
                    || b.kind() == Interior.Kind.PANTRY)
                    .sorted(java.util.Comparator.comparing(b -> b.kind() != Interior.Kind.CHEST)).toList();
            check(boxes.size() == 3 && boxes.getFirst().kind() == Interior.Kind.CHEST, "Missing room bays " + boxes);
            for (var piece : boxes) level.setBlockAndUpdate(piece.at(),
                    (piece.kind()==Interior.Kind.CHEST ? Blocks.CHEST : Blocks.BARREL).defaultBlockState());
            var full = (Container) level.getBlockEntity(boxes.getFirst().at());
            for (int i=0; i<25; i++) full.setItem(i,new ItemStack(Items.WHEAT_SEEDS,64));
            full.setItem(25,new ItemStack(Items.COBBLESTONE,62));
            full.setItem(26,new ItemStack(Items.OAK_PLANKS,2));
            reset(p);
            return false;
        }
        check(ticks < 1700, "Stock timeout phase " + phase + " at " + p.position());
        if (action == null) {
            if (!p.onGround()) return false;
            if (phase < 3) {
                var pos = boxes.get(phase).at();
                check(tasks.storage().placed(p,pos),"No witness at " + pos);
                action = new Transfer("oak_planks",bag.countItem(Items.OAK_PLANKS),true,pos,tasks.storage()).shared();
            } else {
                var job = tasks.furnishings.store(atlas,p,tasks,tasks.settlement);
                check(job != null,"No trip for phase " + phase + " " + tasks.storage().snapshot());
                action = job.action();
                check(tasks.furnishings.store(atlas,p,tasks,tasks.settlement)==null, "Room lock failed");
            }
        }
        var outcome = action.tick(p);
        if (outcome==Skill.Outcome.RUNNING) return false;
        action.stop(p);
        check(outcome==Skill.Outcome.SUCCESS && p.containerMenu==p.inventoryMenu, "Phase " + phase
                + " failed " + action.detail() + " at " + p.position());
        if (phase>=3) {
            if (phase==3) check(bag.countItem(Items.DIRT)==0 && level.getBlockState(door.north().below()).is(Blocks.DIRT)
                    && level.getBlockState(door.north().below(2)).is(Blocks.DIRT), "Unpaid or incomplete doorstep");
            check(p.getBlockZ()<door.getZ() && !level.getBlockState(door).getValue(DoorBlock.OPEN),"Door not secured");
            int total=0;
            for (int i=0; i<3; ++i) {
                var pos=boxes.get(i).at();
                var receipt=tasks.storage().remembered(p,pos);
                var box=(Container)level.getBlockEntity(pos);
                check(receipt!=null && tasks.storage().fresh(receipt),"Stale receipt after visit");
                int boards = i==2 ? phase==3?31:39 : 0;
                check(receipt.credited().getOrDefault("oak_planks",0)==boards
                        && box.countItem(Items.OAK_PLANKS)==boards+(i==0?2:0),"Scattered boards " + receipt);
                if (phase==5) {
                    int stone=i==0?2:i==1?384:0, slate=i==1?448:0;
                    check(receipt.credited().getOrDefault("cobblestone",0)==stone
                            && receipt.credited().getOrDefault("cobbled_deepslate",0)==slate
                            && box.countItem(Items.COBBLESTONE)==stone+(i==0?62:0)
                            && box.countItem(Items.COBBLED_DEEPSLATE)==slate,"Bad overflow " + receipt);
                    total += stone + slate;
                }
            }
            if (phase==5) {
                check(bag.countItem(Items.COBBLESTONE)==62 && bag.countItem(Items.COBBLED_DEEPSLATE)==64
                        && bag.countItem(Items.WHEAT_SEEDS)==21*64 && total==834,"Stock conservation failed");
                Olympus.LOG.info("ROOM_STOCK ticks={} boxes=3 planks=39 retainedPrivate=2 fullPack=36 deposits=834 " +
                        "slotsFreed=13 overflowVerified=true doorClosed=true",ticks);
                return true;
            }
        }
        action = null;
        ++phase;
        reset(p);
        return false;
    }

    private void reset(EntityPlayerMPFake p) {
        var bag = p.getInventory();
        bag.clearContent();
        if (phase <= 3) {
            p.snapTo(Vec3.atBottomCenterOf(phase==3 ? door.north(3) : boxes.get(phase).stance()));
            p.connection.resetPosition();
        }
        if (phase<3) bag.setItem(0,new ItemStack(Items.OAK_PLANKS,List.of(7,11,13).get(phase)));
        if (phase==3) {
            p.level().setBlockAndUpdate(door.north().below(),Blocks.AIR.defaultBlockState());
            p.level().setBlockAndUpdate(door.north().below(2),Blocks.AIR.defaultBlockState());
            p.level().setBlockAndUpdate(door.north().below(3),Blocks.DIRT.defaultBlockState());
            bag.setItem(0,new ItemStack(Items.DIRT,2));
        }
        if (phase==4) bag.setItem(0,new ItemStack(Items.OAK_PLANKS,64));
        if (phase==5) for (int i=0; i<36; ++i)
            bag.setItem(i,new ItemStack(i<8?Items.COBBLED_DEEPSLATE:i<15?Items.COBBLESTONE:Items.WHEAT_SEEDS,64));
    }

    private static void check(boolean ok,String message) { if (!ok) throw new AssertionError(message); }
}
