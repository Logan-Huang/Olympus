package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;

/** Disposable field camp. Three loose installations, one stocked and one unmarked. */
final class FieldKilnProbe {
    private BlockPos start;
    private Skill action;
    private int ticks, installed, collected;
    private static final int[][] SPOTS={{0,-2},{-2,0},{2,0},{0,2}};

    boolean tick(EntityPlayerMPFake p, Tasks tasks) {
        if (++ticks>1400) throw new AssertionError("Pack timeout "+installed+"/"+collected+" "+p.position());
        if (start==null) {
            if (!p.onGround()) return false;
            p.level().getServer().tickRateManager().setTickRate(100);
            start=p.blockPosition();
            p.getInventory().clearContent();
            p.getInventory().add(new ItemStack(Items.STONE_PICKAXE));
            p.getInventory().add(new ItemStack(Items.FURNACE,4));
            p.level().setBlockAndUpdate(start.south(2).east(),Blocks.FURNACE.defaultBlockState());
        }
        if (action==null && installed<4) {
            var spot=SPOTS[installed];
            action=tasks.place("furnace",start.offset(spot[0],0,spot[1])).portableKiln();
        }
        if (action==null) action=tasks.claims().kilns.collect(tasks,p);
        if (action==null) return false;
        var result=Solo.tick(action, p);
        if (result==Skill.Outcome.RUNNING) return false;
        action.stop(p);
        if (installed<4) {
            if (result!=Skill.Outcome.SUCCESS) throw new AssertionError("Install "+installed+" "+action.detail());
            if (++installed==4)
                ((FurnaceBlockEntity)p.level().getBlockEntity(start.south(2))).setItem(1,new ItemStack(Items.COAL));
        } else if (result==Skill.Outcome.SUCCESS) {
            collected++;
        }
        action=null;
        if (collected<3) return false;
        var legacy = start.south(2).east();
        if (p.getInventory().countItem(Items.FURNACE)!=collected
                || !(p.level().getBlockEntity(start.south(2)) instanceof FurnaceBlockEntity oven)
                || !oven.getItem(1).is(Items.COAL))
            throw new AssertionError("Missing pickup or unsafe mining");
        if (collected == 3) {
            // Exercise the targeted request separately from the human-only command gate.
            if (!p.level().getBlockState(legacy).is(Blocks.FURNACE)
                    || Sight.aim(p, legacy, net.minecraft.world.phys.Vec3.atCenterOf(legacy)) == null)
                throw new AssertionError("Unmarked furnace missing or obstructed from " + p.position());
            tasks.claims().kilns.authorize(tasks.claims(), p);
            return false;
        }
        if (!p.level().getBlockState(legacy).isAir()) throw new AssertionError("Missed authorized furnace");
        Olympus.LOG.info("FIELD_KILNS packed=3 stocked=protected unmarked=protected requested=1 ticks={}",ticks);
        return true;
    }
}
