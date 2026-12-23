package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * The wall block over a window whose neighbours are not built yet. The only face to click is the top of the fence or pane.
 * Later double grass between the builder and the wall hides the window, as on a savanna plot. In the last two rounds
 * the builder stands in the grass itself, which hides the ground the first block of a footing or a column goes on.
 */
final class WindowTopProbe {
    private static final List<Block> PANES = List.of(Blocks.OAK_FENCE, Blocks.GLASS_PANE);
    private static final List<net.minecraft.world.item.Item> WALLS = List.of(Items.OAK_PLANKS, Items.OAK_LOG);
    private BlockPos start;
    private Skill job;
    private int round, ticks;

    boolean tick(EntityPlayerMPFake p, Tasks tasks) {
        if (start == null) {
            if (!p.onGround()) return false;
            start = p.blockPosition();
            for (var wall : WALLS) p.getInventory().add(new ItemStack(wall, 2 * PANES.size()));
        }
        if (++ticks > 1600) throw new AssertionError("Stuck in round " + round);
        if (!p.onGround() && job == null) return false;
        if (round >= 2 * PANES.size() * WALLS.size()) return wading(p, tasks, round > 2 * PANES.size() * WALLS.size());
        var world = p.level();
        // Three blocks in front of the wall, as BuildRow stands.
        boolean grass = round >= PANES.size() * WALLS.size();
        var window = start.relative(Direction.SOUTH, 3).east(6 * (round / WALLS.size())).above();
        var wall = WALLS.get(round % WALLS.size());
        if (job == null) {
            world.setBlockAndUpdate(window.below(), Blocks.OAK_PLANKS.defaultBlockState());
            world.setBlockAndUpdate(window, pane(round).defaultBlockState());
            world.setBlockAndUpdate(window.above(), Blocks.AIR.defaultBlockState());
            if (grass) {
                tasks.claims().reserveYard(new net.minecraft.world.phys.AABB(window.below()).expandTowards(0, 2, -2));
                net.minecraft.world.level.block.DoublePlantBlock.placeAt(world, Blocks.TALL_GRASS.defaultBlockState(),
                        window.below().relative(Direction.NORTH, 2), Block.UPDATE_ALL);
            }
            p.snapTo(Vec3.atBottomCenterOf(window.relative(Direction.NORTH, 3).below()));
            p.connection.resetPosition();
            job = tasks.place(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(wall).getPath(), window.above()).timber(false);
            return false;
        }
        var result = job.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError("Round " + round + ": " + job.detail());
        if (!world.getBlockState(window.above()).is(Block.byItem(wall))) throw new AssertionError("No wall block over the window");
        Olympus.LOG.info("WINDOW_TOP round={} pane={} wall={} ticks={}", round, pane(round), wall, ticks);
        job = null;
        if (grass) tasks.claims().releaseYard();
        round++;
        return false;
    }

    /** One step down from short grass, then beside double grass that reaches over the eyes. */
    private boolean wading(EntityPlayerMPFake p, Tasks tasks, boolean tall) {
        var world = p.level();
        var target = start.north(6).east(tall ? 6 : 0);
        var stand = tall ? target.south() : target.south().above();
        if (job == null) {
            world.setBlockAndUpdate(target.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            world.setBlockAndUpdate(stand.below(), Blocks.GRASS_BLOCK.defaultBlockState());
            if (tall) net.minecraft.world.level.block.DoublePlantBlock.placeAt(world, Blocks.TALL_GRASS.defaultBlockState(), stand, Block.UPDATE_ALL);
            else for (var at : List.of(target, stand)) world.setBlockAndUpdate(at, Blocks.SHORT_GRASS.defaultBlockState());
            tasks.claims().reserveYard(new net.minecraft.world.phys.AABB(target).expandTowards(0, 2, 1));
            p.snapTo(Vec3.atBottomCenterOf(stand));
            p.connection.resetPosition();
            p.getInventory().add(new ItemStack(Items.OAK_PLANKS));
            job = tasks.place("oak_planks", target).timber(false);
            return false;
        }
        var result = job.tick(p);
        if (result == Skill.Outcome.RUNNING) return false;
        job.stop(p);
        if (result != Skill.Outcome.SUCCESS) throw new AssertionError("In the grass, tall " + tall + ": " + job.detail());
        if (!world.getBlockState(target).is(Blocks.OAK_PLANKS) || !world.getBlockState(stand).isAir())
            throw new AssertionError("Expected the board and a clear stand");
        Olympus.LOG.info("WINDOW_TOP wading tall={} ticks={}", tall, ticks);
        job = null;
        tasks.claims().releaseYard();
        round++;
        return tall;
    }

    private static Block pane(int round) { return PANES.get(round / WALLS.size() % PANES.size()); }
}
