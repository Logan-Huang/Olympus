package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.TrapDoorBlock;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

/** A free floor cell against a wall of a finished house where one more chest is in nobody's way. */
final class IndoorSpot {
    private static final int ROOF = 10;

    private IndoorSpot() {}

    /** @param reach the places a resident can get to in there. Every rule is checked in seen cells only. */
    static BlockPos find(HouseGround ground, HomeStores.Building house, HouseSearch.Reach reach, BlockPos near, Predicate<BlockPos> allowed) {
        // A porch or a terrace is the last choice.
        var exposed = exposed(ground, house, reach);
        return reach.height.entrySet().stream().filter(e -> e.getValue() == e.getKey().y())
                .map(e -> HouseGround.at(e.getKey())).filter(pos -> house.covers(pos) && fits(ground, reach, pos) && allowed.test(pos))
                .min(java.util.Comparator.comparing((BlockPos pos) -> exposed.contains(HouseGround.cell(pos)))
                        .thenComparingDouble(pos -> pos.distSqr(near)).thenComparing(BlockPos::asLong)).orElse(null);
    }

    /** Places in there that somebody gets to from the open without a door. One pass over the places reached. */
    private static Set<Cell> exposed(HouseGround ground, HomeStores.Building house, HouseSearch.Reach reach) {
        var seen = new HashSet<Cell>();
        for (var cell : reach.height.keySet()) if (!house.covers(HouseGround.at(cell))) seen.add(cell);
        var open = new ArrayDeque<>(seen);
        while (!open.isEmpty()) {
            var at = open.poll();
            for (var side : Direction.Plane.HORIZONTAL) for (int dy = 1; dy >= -1; dy--) {
                var next = at.offset(side.getStepX(), dy, side.getStepZ());
                if (reach.height.containsKey(next) && !ground.door(next) && seen.add(next)) open.add(next);
            }
        }
        return seen;
    }

    private static boolean fits(HouseGround ground, HouseSearch.Reach reach, BlockPos pos) {
        var level = ground.level();
        var cell = HouseGround.cell(pos);
        // Bare floor under a free cell, a lid that opens, and a roof over it.
        if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.above()).isAir() || !ground.floor(cell) || !roofed(ground, cell))
            return false;
        int walls = 0, front = 0;
        for (var side : Direction.Plane.HORIZONTAL) {
            var next = cell.offset(side.getStepX(), 0, side.getStepZ());
            if (!ground.known(next)) return false;
            var state = level.getBlockState(HouseGround.at(next));
            // Never beside a way through, and never beside another chest, where the two would join.
            if (HouseGround.gate(state) || used(state.getBlock()) || state.is(BlockTags.BEDS)) return false;
            if (state.isFaceSturdy(level, HouseGround.at(next), side.getOpposite())) walls++;
            else if (reach.height.containsKey(next)) front++;
        }
        return walls > 0 && front > 0 && passable(offset -> reach.height.containsKey(cell.offset(offset.x(), 0, offset.z()))
                || reach.height.containsKey(cell.offset(offset.x(), 1, offset.z()))
                || reach.height.containsKey(cell.offset(offset.x(), -1, offset.z())));
    }

    private static boolean used(Block block) {
        return block instanceof ChestBlock || block instanceof LadderBlock || block instanceof TrapDoorBlock || block instanceof StairBlock
                || block == Blocks.CRAFTING_TABLE || block == Blocks.FURNACE || block == Blocks.BARREL;
    }

    static boolean roofed(HouseGround ground, Cell cell) {
        for (int up = 2; up <= ROOF; up++) {
            var over = cell.offset(0, up, 0);
            if (!ground.known(over)) return false;
            if (!ground.clear(over)) return true;
        }
        return false;
    }

    /** With the cell taken, the free ones around it must still hang together. */
    static boolean passable(Predicate<Cell> free) {
        var ring = new HashSet<Cell>();
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++)
            if ((x != 0 || z != 0) && free.test(new Cell(x, 0, z))) ring.add(new Cell(x, 0, z));
        var sides = List.of(new Cell(1, 0, 0), new Cell(-1, 0, 0), new Cell(0, 0, 1), new Cell(0, 0, -1));
        var start = sides.stream().filter(ring::contains).findFirst().orElse(null);
        if (start == null) return false;
        var open = new ArrayDeque<>(List.of(start));
        ring.remove(start);
        while (!open.isEmpty()) {
            var at = open.poll();
            for (var side : sides) {
                var next = at.offset(side.x(), 0, side.z());
                if (ring.remove(next)) open.add(next);
            }
        }
        // A corner that only touches the cell itself is reached some other way or not at all.
        return ring.stream().noneMatch(sides::contains);
    }
}
