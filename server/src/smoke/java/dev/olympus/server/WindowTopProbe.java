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

/** The wall block over a window whose neighbours are not built yet. The only face to click is the top of the fence or pane. */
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
            for (var wall : WALLS) p.getInventory().add(new ItemStack(wall, PANES.size()));
        }
        if (++ticks > 800) throw new AssertionError("Stuck in round " + round);
        if (!p.onGround() && job == null) return false;
        var world = p.level();
        // Three blocks in front of the wall, as BuildRow stands.
        var window = start.relative(Direction.SOUTH, 3).east(6 * (round / WALLS.size())).above();
        var wall = WALLS.get(round % WALLS.size());
        if (job == null) {
            world.setBlockAndUpdate(window.below(), Blocks.OAK_PLANKS.defaultBlockState());
            world.setBlockAndUpdate(window, PANES.get(round / WALLS.size()).defaultBlockState());
            world.setBlockAndUpdate(window.above(), Blocks.AIR.defaultBlockState());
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
        Olympus.LOG.info("WINDOW_TOP round={} pane={} wall={} ticks={}", round, PANES.get(round / WALLS.size()), wall, ticks);
        job = null;
        return ++round == PANES.size() * WALLS.size();
    }
}
