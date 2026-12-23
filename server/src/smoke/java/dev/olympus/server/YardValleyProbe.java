package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.function.Consumer;
import java.util.List;
import java.util.stream.IntStream;

/** The observed hillside and the graded front strip only. Leave the valley intact. */
final class YardValleyProbe {
    private final BlockPos road = new BlockPos(-12, 108, -57);
    private BlockPos start = "yardWest".equals(System.getProperty("olympus.test.shaftReturn"))
            ? new BlockPos(47, 109, 36) : new BlockPos(57, 107, 33);
    private int ticks;
    private int bottom = start.getY();
    private Skill walk;
    private boolean invited;
    private final boolean indoors = "yardDoor".equals(System.getProperty("olympus.test.shaftReturn"));
    private final boolean lost = "yardBench".equals(System.getProperty("olympus.test.shaftReturn"));
    private boolean used;
    private BlockPos door;
    private boolean sawOpen;

    // Recreate only the obstructing Tide house shell and short front strip.
    // Leave the uphill route behind the house to normal generation.
    private void room(ServerLevel level) {
        start = new BlockPos(-12, 103, -32);
        var plan = Blueprint.cottage("tide", 7, 7, "oak", 2);
        var home = new ProjectJournal.Entry(1, "Tide house", "built", -13, 103, -33, 7, 7,
                List.of("Atlas", "Hermes", "Athena"), plan.blocks(),
                IntStream.range(0, plan.blocks().size()).boxed().toList());
        StockProbe.tasks().settlement.record(home);
        door = Interior.from(home).door();
        if (!door.equals(new BlockPos(-10, 103, -27))) throw new AssertionError("Bad door " + door);
        for (var at : BlockPos.betweenClosed(door.offset(-3, -1, -6), door.offset(3, 3, 2))) {
            boolean wall = at.getZ() <= door.getZ() && (at.getZ() == door.getZ() || at.getZ() == home.z()
                    || at.getX() == home.x() || at.getX() == home.x() + 6 || at.getY() == door.getY() + 3);
            var block = wall || at.getY() < door.getY() ? Blocks.OAK_PLANKS : Blocks.AIR;
            level.setBlockAndUpdate(at, block.defaultBlockState());
        }
        var panel = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
        level.setBlock(door, panel, 2);
        level.setBlock(door.above(), panel.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), 2);
    }

    boolean tick(MinecraftServer server, Consumer<String> command) {
        if (!invited) { invited = true; command.accept("spawn Persephone"); }
        if (!(server.getPlayerList().getPlayerByName("AI.Persephone") instanceof EntityPlayerMPFake p)) return false;
        if (++ticks == 1) {
            command.accept("mode Persephone manual");
            server.tickRateManager().setTickRate(115);
            var world = server.overworld();
            world.getChunkAt(start);
            world.getChunkAt(road);
            // The live workers had already cut trees and a terrace.
            // Start on this column's unmodified surface in the fresh save.
            if (indoors) room(world);
            else if (lost) start = road;
            else start = world.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, start);
            Olympus.LOG.info("VALLEY_START at={}", start);
            for (var cell : BlockPos.betweenClosed(road.offset(-3, -1, -2), road.offset(3, 2, 2)))
                world.setBlockAndUpdate(cell, (cell.getY() < road.getY() ? Blocks.DIRT : Blocks.AIR).defaultBlockState());
            if (!lost) world.setBlockAndUpdate(road.east(2), Blocks.CRAFTING_TABLE.defaultBlockState());
            p.snapTo(Vec3.atBottomCenterOf(start));
            p.connection.resetPosition();
            p.getInventory().setItem(0, new ItemStack(Items.OAK_PLANKS, 48));
        }
        if (ticks < 50) return false;
        if (walk == null) {
            var plan = new BuildLayout(Blueprint.house("medieval", 7, 7, "oak", 2), false);
            var origin = road.subtract(SiteSurvey.at(BlockPos.ZERO, plan, plan.center(), 0, -3));
            if (!p.onGround() || !p.blockPosition().equals(start)) throw new AssertionError("Start " + p.position());
            walk = new WorkYard(StockProbe.tasks(), origin, plan, 0.28, true);
        }
        bottom = Math.min(bottom, p.getBlockY());
        var result = Solo.tick(walk, p);
        if (indoors) sawOpen |= p.level().getBlockState(door).getValue(DoorBlock.OPEN);
        if (result == Skill.Outcome.RUNNING && ticks < 4200) return false;
        walk.stop(p);
        if (lost && result == Skill.Outcome.SUCCESS && !used) {
            if (!p.level().getBlockState(road.east(2)).is(Blocks.CRAFTING_TABLE))
                throw new AssertionError("Missing replacement table " + walk.detail());
            walk = StockProbe.tasks().craft("stairs", 1);
            used = true;
            return false;
        }
        if (indoors && (!sawOpen || p.level().getBlockState(door).getValue(DoorBlock.OPEN)))
            throw new AssertionError("Did not leave and secure the Tide house at " + p.position());
        if (result != Skill.Outcome.SUCCESS || p.getHealth() < 19 || p.getInventory().countItem(Items.OAK_PLANKS) != (lost ? 38 : 48)
                || p.getInventory().countItem(Items.OAK_STAIRS) != (lost ? 4 : 0) || p.getInventory().countItem(Items.CRAFTING_TABLE) != 0
                || road.distSqr(p.blockPosition()) > 36)
            throw new AssertionError("Yard at " + p.position() + " low " + bottom + " " + walk.detail());
        Olympus.LOG.info("VALLEY_YARD tick={} low={} end={}", ticks, bottom, p.position());
        return true;
    }
}
