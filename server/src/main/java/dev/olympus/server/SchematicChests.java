package dev.olympus.server;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

import java.util.HashMap;
import java.util.Map;

/**
 * Resolve only isolated pairs of plain chests in a drawing, and halves that the drawing itself joins. Never infer a pair from
 * world neighbours. The first half of either kind goes in single: vanilla places no half of a double chest without the other.
 */
final class SchematicChests {
    record Half(int mate, Direction toward, Direction front) {
        BlockState placement(boolean join) {
            var single = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, front);
            if (!join) return single;
            return single.setValue(ChestBlock.TYPE, front.getClockWise() == toward ? ChestType.LEFT : ChestType.RIGHT);
        }

        boolean matches(BlockState state) {
            // The first half starts single. Previously built singles keep their inventories and orientation.
            return state.is(Blocks.CHEST) && !state.getValue(ChestBlock.WATERLOGGED)
                    && (state.getValue(ChestBlock.TYPE) == ChestType.SINGLE || state == placement(true));
        }
    }

    static Map<Integer, Half> pairs(SchematicPlan plan) {
        if (plan.bill.getOrDefault("chest", 0) < 2) return Map.of();
        var pairs = new HashMap<Integer, Half>();
        for (var t : plan.targets) {
            if (t.mode() != SchematicPlan.Mode.PLACE || !t.item().equals("chest")) continue;
            var cell = t.cell();
            var to = neighbour(plan, cell);
            if (to == null || to != Direction.EAST && to != Direction.SOUTH) continue;
            int mate = adjacent(plan, cell, to);
            if (neighbour(plan, mate) != to.getOpposite()) continue;
            var drawn = plan.entries[plan.model.cells()[cell]].state();
            var front = to == Direction.EAST ? Direction.NORTH : Direction.WEST;
            if (drawn.getValue(ChestBlock.TYPE) != ChestType.SINGLE) front = drawn.getValue(ChestBlock.FACING);
            else if (space(plan, cell, mate, front) < space(plan, cell, mate, front.getOpposite())) front = front.getOpposite();
            pairs.put(cell, new Half(mate, to, front));
            pairs.put(mate, new Half(cell, to.getOpposite(), front));
        }
        return Map.copyOf(pairs);
    }

    private static Direction neighbour(SchematicPlan p, int cell) {
        var entry = p.entries[p.model.cells()[cell]];
        var drawn = entry.state();
        if (drawn != null && drawn.is(Blocks.CHEST) && drawn.getValue(ChestBlock.TYPE) != ChestType.SINGLE) {
            var to = ChestBlock.getConnectedDirection(drawn);
            int other = adjacent(p, cell, to);
            var mate = other < 0 || p.model.cells()[other] < 0 ? null : p.entries[p.model.cells()[other]].state();
            return mate != null && mate.is(Blocks.CHEST) && !drawn.getValue(ChestBlock.WATERLOGGED)
                    && !mate.getValue(ChestBlock.WATERLOGGED) && mate.getValue(ChestBlock.FACING) == drawn.getValue(ChestBlock.FACING)
                    && mate.getValue(ChestBlock.TYPE) == drawn.getValue(ChestBlock.TYPE).getOpposite() ? to : null;
        }
        if (!entry.text().equals("minecraft:chest") && !entry.text().equals("chest")) return null;
        Direction found = null;
        for (var side : Direction.Plane.HORIZONTAL) {
            int other = adjacent(p, cell, side);
            if (other < 0 || p.model.cells()[other] < 0) continue;
            var state = p.entries[p.model.cells()[other]].state();
            if (state == null || !state.is(Blocks.CHEST)) continue;
            if (found != null) return null;
            found = side;
        }
        return found;
    }

    private static int space(SchematicPlan p, int a, int b, Direction side) {
        int score = 0;
        for (int cell : new int[]{a, b}) {
            int i = adjacent(p, cell, side);
            if (i >= 0 && (p.model.cells()[i] < 0 || p.entries[p.model.cells()[i]].mode() == SchematicPlan.Mode.AIR))
                score++;
        }
        return score;
    }

    private static int adjacent(SchematicPlan p, int cell, Direction d) {
        int x = cell % p.width() + d.getStepX(), z = cell / p.width() % p.length() + d.getStepZ();
        if (x < 0 || z < 0 || x >= p.width() || z >= p.length()) return -1;
        return cell + d.getStepX() + d.getStepZ() * p.width();
    }
}
