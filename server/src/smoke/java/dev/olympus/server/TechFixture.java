package dev.olympus.server;

import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * TEST-ONLY fixture placement for function-verifying technical plans in a disposable world. It sets
 * blocks directly, which shipped code never does. The crew builds these plans in survival instead.
 */
public final class TechFixture {
    private TechFixture() {}

    static BlockState state(String text) {
        try {
            return BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK, text, false).blockState();
        } catch (Exception invalid) {
            throw new AssertionError("Unparseable plan state " + text, invalid);
        }
    }

    /** Fill the plan's box and a margin with stone, as if it were dug into rock. Plan cells are placed later. */
    static void encase(ServerLevel level, BlockPos origin, TechPlan plan, int margin) {
        var stone = Blocks.STONE.defaultBlockState();
        for (int x = -margin; x < plan.width() + margin; x++) for (int y = -margin; y < plan.height() + margin; y++)
            for (int z = -margin; z < plan.depth() + margin; z++) {
                var pos = origin.offset(x, y, z);
                if (pos.getY() <= level.getMinY()) continue;
                if (!level.getBlockState(pos).is(Blocks.SPAWNER)) level.setBlock(pos, stone, Block.UPDATE_CLIENTS);
            }
    }

    /**
     * Clear, then full blocks, then attachments, then fix neighbour shapes the way a placing player would,
     * then pour only the sources. Flowing cells are left empty for the sources to fill. Cells the filter
     * rejects are skipped (crops that need water first, for example).
     */
    static void place(ServerLevel level, BlockPos origin, TechPlan plan, Predicate<TechPlan.Cell> include) {
        var placed = new ArrayList<BlockPos>();
        var attachments = new ArrayList<TechPlan.Cell>();
        var sources = new ArrayList<TechPlan.Cell>();
        for (var c : plan.cells()) {
            var pos = origin.offset(c.x(), c.y(), c.z());
            if (include.test(c) && (c.state().equals(TechDesigns.AIR) || TechPlan.flowing(c.state()))) {
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        for (var c : plan.cells()) {
            if (!include.test(c) || c.state().equals(TechDesigns.AIR) || TechPlan.flowing(c.state())) continue;
            if (TechPlan.source(c.state())) { sources.add(c); continue; }
            var state = state(c.state());
            var pos = origin.offset(c.x(), c.y(), c.z());
            if (!state.isCollisionShapeFullBlock(level, pos)) { attachments.add(c); continue; }
            level.setBlock(pos, state, Block.UPDATE_CLIENTS);
            placed.add(pos);
        }
        for (var c : attachments) {
            var pos = origin.offset(c.x(), c.y(), c.z());
            level.setBlock(pos, state(c.state()), Block.UPDATE_ALL);
            placed.add(pos);
        }
        for (var pos : placed) {
            var current = level.getBlockState(pos);
            var shaped = Block.updateFromNeighbourShapes(current, level, pos);
            if (shaped != current && !shaped.isAir()) level.setBlock(pos, shaped, Block.UPDATE_ALL);
        }
        for (var pos : placed) level.updateNeighborsAt(pos, level.getBlockState(pos).getBlock());
        for (var c : sources) level.setBlock(origin.offset(c.x(), c.y(), c.z()), state(c.state()), Block.UPDATE_ALL);
    }

    /** Planned fluid cells whose settled water or lava differs from the plan. Empty means the flow matches. */
    static List<String> fluidMismatches(ServerLevel level, BlockPos origin, TechPlan plan) {
        var wrong = new ArrayList<String>();
        for (var c : plan.cells()) {
            var block = TechPlan.block(c.state());
            if (!block.equals("water") && !block.equals("lava")) continue;
            var pos = origin.offset(c.x(), c.y(), c.z());
            var actual = level.getBlockState(pos);
            int want = Integer.parseInt(TechPlan.property(c.state(), "level"));
            if (!(actual.getBlock() instanceof LiquidBlock) || !actual.getBlock().equals(state(c.state()).getBlock())
                    || actual.getValue(LiquidBlock.LEVEL) != want)
                wrong.add(c.x() + "," + c.y() + "," + c.z() + " want " + c.state() + " got " + actual);
        }
        return wrong;
    }
}
