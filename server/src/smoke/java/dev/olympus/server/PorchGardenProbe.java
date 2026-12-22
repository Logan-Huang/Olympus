package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.stream.IntStream;

/** Phase 85, a disposable doorway and the same plan/skill path as a completed home. */
public final class PorchGardenProbe {
    private final PorchGardener gardener = new PorchGardener();
    private final FrontDetail facade = new FrontDetail();
    private final Agent atlas = new Agent("Atlas","Atlas");
    private Tasks tasks;
    private Skill shift;
    private ProjectJournal.Entry home;
    private BlockPos door;
    private BlockPos table;
    private int ticks;
    private int shifts;
    private BlockPos leaves;
    private BlockPos hole;
    private Skill exit;

    public boolean tick(ServerPlayer actor) {
        var p = (EntityPlayerMPFake) actor;
        var bag = p.getInventory();
        var level = p.level();
        if (Boolean.getBoolean("olympus.test.porchWalk")) return porchWalk(p);
        if (hole != null) {
            check(++ticks < 1500, "Indoor recovery timed out at " + p.position());
            if (exit == null) {
                if (!p.onGround()) return false;
                check(tasks.furnishings.leaveRoom(atlas,p,tasks,tasks.settlement) == null,
                        "Tried to patch an oak floor with spruce");
                bag.add(new ItemStack(Items.OAK_PLANKS));
                exit = tasks.furnishings.leaveRoom(atlas,p,tasks,tasks.settlement);
                check(exit != null, "Did not recognize the missing floor tile at " + p.position());
            }
            var result = Solo.tick(exit, p);
            if (result == Skill.Outcome.RUNNING) return false;
            exit.stop(p);
            check(result == Skill.Outcome.SUCCESS, "Indoor recovery failed " + exit.detail() + " at " + p.position());
            check(level.getBlockState(hole).is(Blocks.OAK_PLANKS) && bag.countItem(Items.OAK_PLANKS) == 0
                    && bag.countItem(Items.SPRUCE_PLANKS) == 1, "Wrong floor debit");
            check(p.getBlockZ() < door.getZ() && !level.getBlockState(door).getValue(DoorBlock.OPEN),
                    "Did not get outside and secure the door");
            LoggerFactory.getLogger("olympus-test").info("INDOOR_RECOVERY oak=1 spruce=0 outside=true closed=true");
            return true;
        }
        if (++ticks == 1) {
            level.getServer().tickRateManager().setTickRate(70);
            tasks = StockProbe.tasks();
            var plan = Blueprint.cottage("hearth",7,7,"oak",0);
            door = p.blockPosition().south(3);
            var state = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.SOUTH);
            level.setBlock(door,state,2);
            level.setBlock(door.above(),state.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER),2);
            for (var block : plan.blocks()) {
                if (block.z() != 0 || block.y() > 2 || block.role() == Blueprint.Role.DOOR) continue;
                var backing = BuiltInRegistries.BLOCK.getValue(Identifier.withDefaultNamespace(block.item()));
                level.setBlockAndUpdate(door.offset(block.x()-3,block.y(),0),backing.defaultBlockState());
            }
            home = new ProjectJournal.Entry(1,"Hearth house","built",door.getX()-3,door.getY(),door.getZ(),7,7,
                    List.of("Atlas","Hermes","Athena"),plan.blocks(),IntStream.range(0,plan.blocks().size()).boxed().toList());
            tasks.settlement.record(home);
            if (Boolean.getBoolean("olympus.test.blockedPorch")) {
                table = door.offset(-2,0,-3);
                level.setBlockAndUpdate(table,Blocks.CRAFTING_TABLE.defaultBlockState());
            }
            bag.setItem(0,new ItemStack(Items.WOODEN_SHOVEL));
            bag.setItem(1,new ItemStack(Items.POPPY,4));
            bag.setItem(2,new ItemStack(Items.OAK_LEAVES,1));
            bag.setItem(3,new ItemStack(Items.WHEAT_SEEDS,8));
            bag.setItem(4,new ItemStack(Items.SHEARS));
        }
        check(ticks < 1300, "Garden timeout, shifts=" + shifts + " receipts=" + FinishReceipt.archive(level).forHome(home)
                + " player=" + p.position() + " skill=" + (shift == null ? "" : shift.detail()));
        if (shift == null) {
            var decision = shifts < 2 ? gardener.plan(p,tasks,tasks.settlement)
                    : facade.plan(atlas,p,tasks,tasks.settlement);
            if (decision == null) return false;
            shift = decision.action();
            shifts++;
        }
        var outcome = Solo.tick(shift, p);
        if (outcome == Skill.Outcome.RUNNING) return false;
        shift.stop(p);
        check(outcome == Skill.Outcome.SUCCESS,"Failed " + shift.detail() + " at " + p.position());
        shift = null;
        var receipts = FinishReceipt.archive(level).forHome(home);
        if (shifts == 1) {
            check(receipts.size() == 8, "Unverified first pass " + receipts);
            // A resident has just entered the house. The next gardener must still
            // recognize the door by its side edge and leave it alone.
            for (var part : List.of(door, door.above()))
                level.setBlock(part, level.getBlockState(part).setValue(DoorBlock.OPEN, true), 2);
            leaves = door.east(8).north(5);
            level.setBlockAndUpdate(leaves.east(),Blocks.OAK_LOG.defaultBlockState());
            level.setBlockAndUpdate(leaves,Blocks.OAK_LEAVES.defaultBlockState());
            return false;
        }
        if (shifts == 2) {
            check(level.getBlockState(door).getValue(DoorBlock.OPEN), "Gardener toggled the front door");
            for (var part : List.of(door, door.above()))
                level.setBlock(part, level.getBlockState(part).setValue(DoorBlock.OPEN, false), 2);
            check(receipts.size() == 9 && level.getBlockState(leaves).isAir(),
                    "Missing cutting at " + p.position() + " held " + bag.countItem(Items.OAK_LEAVES) + " " + receipts);
            bag.setItem(7,new ItemStack(Items.OAK_SLAB,3));
            bag.setItem(8,new ItemStack(Items.SPRUCE_FENCE,2));
            bag.setItem(6,new ItemStack(Items.COBBLESTONE,2));
            bag.setItem(9,new ItemStack(Items.OAK_FENCE,2));
            bag.setItem(10,new ItemStack(Items.SPRUCE_SLAB,3));
            return false;
        }
        if (receipts.size() < 16) return false;
        check(receipts.size() == 16 && receipts.stream().filter(r -> r.role().equals("trim")).count() == 7,
                "Missing trim receipt " + receipts);
        for (int dx=-1; dx<=1; dx++) {
            var base = door.offset(dx,0,-1);
            if (dx != 0) check(level.getBlockState(base).is(Blocks.COBBLESTONE)
                    && level.getBlockState(base.above()).is(Blocks.OAK_FENCE), "Missing paid post at " + base);
            var lip = level.getBlockState(base.above(2));
            check(lip.is(Blocks.SPRUCE_SLAB) && lip.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.TOP,
                    "Incorrect portico " + base + " " + lip);
        }
        check(bag.countItem(Items.OAK_SLAB)==3 && bag.countItem(Items.SPRUCE_FENCE)==2,"Spent the wrong timber");
        check(bag.countItem(Items.OAK_FENCE) == 0 && bag.countItem(Items.COBBLESTONE) == 0
                && bag.countItem(Items.SPRUCE_SLAB) == 0,"Unpaid trim");
        if (table != null) check(level.getBlockState(table).is(Blocks.CRAFTING_TABLE), "Moved the workstation");
        bag.add(new ItemStack(Items.COBBLESTONE,2));
        check(new FrontDetail().plan(atlas,p,tasks,tasks.settlement)==null, "Reordered finished trim");
        check(new PorchGardener().plan(p,tasks,tasks.settlement)==null, "Reordered finished garden");
        LoggerFactory.getLogger("olympus-test").info("PORCH_REOPEN receipts=16 table={} repeated=false",table!=null);
        for (var spot : PorchBeds.from(home).spots()) {
            var tile = spot.target();
            var target = new BlockPos(tile.x(),tile.y(),tile.z());
            check(switch (spot.detail()) {
                case PATH -> level.getBlockState(target.below()).is(Blocks.DIRT_PATH);
                case FLOWER -> level.getBlockState(target).is(Blocks.POPPY);
                case HEDGE -> level.getBlockState(target).is(Blocks.OAK_LEAVES)
                        && !GardenStock.natural(level.getBlockState(target));
            }, "Wrong garden detail " + spot);
        }
        check(bag.countItem(Items.OAK_LEAVES) == 0 && bag.countItem(Items.POPPY) == 0
                && bag.countItem(Items.WHEAT_SEEDS) == 8, "Costs or seeds changed");
        int shovel = 0, shears = 0;
        for (int i = 0; i < 36; i++) {
            var held = bag.getItem(i);
            if (held.is(Items.SHEARS)) shears += held.getDamageValue();
            if (held.is(Items.WOODEN_SHOVEL)) shovel += held.getDamageValue();
        }
        check(shovel == 3 && shears == 1, "Expected tool wear " + shovel + "/" + shears);
        var server = level.getServer();
        var directory = server.getWorldPath(LevelResource.ROOT).resolve("finish-test");
        try (var saved = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
            var copy = new FinishReceipt.Archive(receipts);
            copy.setDirty();
            saved.set(FinishReceipt.TYPE,copy);
            saved.saveAndJoin();
        }
        try (var saved = new SavedDataStorage(directory, server.getFixerUpper(), server.registryAccess())) {
            var copy = saved.get(FinishReceipt.TYPE);
            check(copy != null && copy.forHome(home).equals(receipts),"Finish receipts did not survive reload");
            var missing = receipts.stream().filter(r -> r.role().equals("hedge") || r.item().equals("cobblestone"))
                    .map(r -> new BlockPos(r.x(),r.y(),r.z())).filter(at -> Sight.sees(p,at)).findFirst().orElseThrow();
            level.setBlockAndUpdate(missing,Blocks.AIR.defaultBlockState());
            for (int i = 0; i < receipts.size(); i++) copy.revisit(p);
            check(copy.forHome(home).size() == 15,"Removed detail did not lose its receipt");
        }
        LoggerFactory.getLogger("olympus-test").info("PORCH_GARDEN paths=3 flowers=4 hedges=2 sheared=1 seeds=8 trim=7 verified={} reloaded=true retired=1",receipts.size());
        // Reproduce a one-cell drop into the rear corner behind a closed door.
        for (var pos : List.of(door, door.above()))
            level.setBlock(pos, level.getBlockState(pos).setValue(DoorBlock.OPEN, false), 2);
        hole = door.offset(2, -1, 5);
        level.setBlockAndUpdate(hole, Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(hole.above(4), Blocks.OAK_PLANKS.defaultBlockState());
        p.setPos(hole.getX() + 0.7, hole.getY(), hole.getZ() + 0.5);
        p.connection.resetPosition();
        bag.clearContent();
        bag.add(new ItemStack(Items.SPRUCE_PLANKS));
        return false;
    }

    /** A player pushed into a planted border needs to walk out without damaging the garden. */
    private boolean porchWalk(EntityPlayerMPFake p) {
        var level = p.level();
        if (door == null) {
            if (!p.onGround()) return false;
            door = p.blockPosition();
            for (int x = 0; x < 3; x++) {
                var plot = door.east(x);
                level.setBlockAndUpdate(plot.below(), Blocks.GRASS_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(plot, (x == 1 ? Blocks.OAK_SAPLING : Blocks.POPPY).defaultBlockState());
            }
            var start = new NavigationRoute.Cell(door.getX(), door.getZ());
            var adjacent = new NavigationRoute.Cell(door.getX() + 1, door.getZ());
            var walking = new NavigationTerrain(p, false);
            check(!NavigationTerrain.site(p).at(start).usable() && !NavigationTerrain.grade(p).at(adjacent).usable(),
                    "Plant accepted as a building site");
            check(walking.at(start).usable() && walking.at(adjacent).usable(), "Cannot leave the planted border");
            level.setBlockAndUpdate(door.west(), Blocks.WITHER_ROSE.defaultBlockState());
            check(!walking.at(new NavigationRoute.Cell(door.getX() - 1, door.getZ())).usable(),
                    "Dangerous rose marked as safe");
            exit = new Walk(door.east(6), 0.4);
        }
        check(++ticks < 240, "Stalled in the garden at " + p.position());
        var result = Solo.tick(exit, p);
        if (result == Skill.Outcome.RUNNING) return false;
        exit.stop(p);
        check(result == Skill.Outcome.SUCCESS && p.getBlockX() >= door.getX() + 5, exit.detail() + " at " + p.position());
        check(level.getBlockState(door).is(Blocks.POPPY) && level.getBlockState(door.east()).is(Blocks.OAK_SAPLING)
                && level.getBlockState(door.east(2)).is(Blocks.POPPY), "Damaged the garden");
        LoggerFactory.getLogger("olympus-test").info("PORCH_WALK flowers=2 sapling=1 ticks={}", ticks);
        return true;
    }

    private static void check(boolean value, String why) { if (!value) throw new AssertionError(why); }
}
