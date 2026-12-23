package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** A camp on grass terraces. The bench and furnace drops can bounce down a step. */
final class SlopeDropsProbe {
    private BlockPos camp;
    private static final int ROUNDS = 5;
    private int ticks, stage, round;
    private Skill job;
    private ItemEntity loose;

    boolean tick(EntityPlayerMPFake p, Tasks tasks) {
        var world = p.level();
        var bag = p.getInventory();
        if (camp == null) {
            if (!p.onGround()) return false;
            world.getServer().tickRateManager().setTickRate(100);
            camp = p.blockPosition().above(3);
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                int h = x < 0 ? 1 : x > 0 ? -1 : 0;
                for (int y = -3; y < h; y++)
                    world.setBlockAndUpdate(camp.offset(x,y,z), (y==h-1 ? Blocks.GRASS_BLOCK : Blocks.DIRT).defaultBlockState());
            }
            p.snapTo(Vec3.atBottomCenterOf(camp.west().south().above()).add(.47,0,.2));
            p.connection.resetPosition();
            bag.add(new ItemStack(Items.STONE_PICKAXE));
            bag.add(new ItemStack(Items.FURNACE));
            bag.add(new ItemStack(Items.CRAFTING_TABLE));
            bag.add(new ItemStack(Items.IRON_INGOT,3*ROUNDS));
        }
        if (++ticks < 18) return false;
        if (ticks > 500*ROUNDS || !p.isAlive() || p.getHealth() < 20)
            throw new AssertionError("Stranded on stage "+stage+" at "+p.position());
        if (job == null && p.onGround()) {
            job = switch (stage) {
                case 0 -> tasks.place("furnace",camp).portableKiln();
                case 1 -> tasks.claims().kilns.collect(tasks,p);
                case 2 -> Workshop.BenchJob.bucket(tasks, p.blockPosition(), camp);
                default -> tasks.claims().salvage.plan(p,tasks.claims(),false);
            };
        }
        if (job == null) return false;
        var result=Solo.tick(job, p);
        if (result==Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result!=Skill.Outcome.SUCCESS) throw new AssertionError("Stage "+stage+" "+job.detail()+" "+p.position()
                +" camp="+camp+" items="+world.getEntitiesOfClass(ItemEntity.class,p.getBoundingBox().inflate(6))
                .stream().map(i->i.getItem()+"@"+i.position()).toList());
        job=null;
        if (++stage==1) return false;
        if (bag.countItem(Items.FURNACE)!=1 || !world.getBlockState(camp).isAir())
            throw new AssertionError("Missing furnace");
        if (stage>=3 && (bag.countItem(Items.CRAFTING_TABLE)!=1 || bag.countItem(Items.BUCKET)!=round+1))
            throw new AssertionError("Missing table or bucket");
        if (stage==4) {
            if (loose.isAlive() || bag.countItem(Items.OAK_LOG)!=8*(round+1) || p.getY()>=camp.getY())
                throw new AssertionError("No physical downhill pickup");
            Olympus.LOG.info("SLOPE_DROPS round={} ticks={} furnace=1 table=1 buckets={} logs={}",
                    ++round,ticks,bag.countItem(Items.BUCKET),bag.countItem(Items.OAK_LOG));
            if (round==ROUNDS) return true;
            stage=0;
        }
        // Reset only the start of the next independent exercise.
        p.snapTo(Vec3.atBottomCenterOf(camp.west().south().above()).add(.47,0,.2));
        p.setDeltaMovement(Vec3.ZERO);
        p.connection.resetPosition();
        if (stage==3) {
            var at=Vec3.atBottomCenterOf(camp.east().below()).add(.27,0,.1);
            loose=new ItemEntity(world,at.x,at.y,at.z,new ItemStack(Items.OAK_LOG,8),0,0,0);
            world.addFreshEntity(loose);
        }
        return false;
    }
}
