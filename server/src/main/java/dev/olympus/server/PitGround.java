package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * Where round a building site the ground is good for a stone pit, by what the whole crew has seen of it. Whoever stands on the
 * wrong side of the house goes straight to the right one. Knows the tops of columns only, and the digger has a close look once
 * there. Pure, unit tested.
 */
final class PitGround {
    /** Blocks from the site, between two places, places in one go, and places asked about in one go. */
    static final int FAR = 48, GRID = 3, PLACES = 64, ASKED = 8;
    /** Columns beside the first steps that nobody needs to have seen. */
    private static final int GAPS = 4;
    private static final int WIDE = 2 * (FAR / GRID) + 1;
    /** How far ahead the ground has to be level. */
    private static final int AHEAD = 9;
    private static final Set<String> FIRM = Set.of("grass_block", "dirt", "coarse_dirt", "rooted_dirt", "podzol", "moss_block",
            "stone", "andesite", "diorite", "granite", "tuff");
    private static final Set<String> SAND = Set.of("sand", "red_sand", "gravel");

    /** @param cost blocks to walk, there and on to the site */
    record Way(BlockPos mouth, Direction ahead, double cost) {}

    private final BlockPos site, from;
    private final List<Way> ways = new ArrayList<>();
    private int next;

    PitGround(BlockPos site, BlockPos from) {
        this.site = site.immutable();
        this.from = from.immutable();
    }

    /** Goes on with the 1,089 places round the site, and is true when all have been looked at. */
    boolean look(BiFunction<Integer, Integer, LiveTerrain.Cell> map) {
        if (next >= WIDE * WIDE) return true;
        for (int i = 0; i < PLACES && next < WIDE * WIDE; i++, next++) {
            int x = site.getX() + (next % WIDE - WIDE / 2) * GRID, z = site.getZ() + (next / WIDE - WIDE / 2) * GRID;
            var top = map.apply(x, z);
            if (top == null || !FIRM.contains(top.block())) continue;
            var mouth = new BlockPos(x, top.y() + 1, z);
            for (var ahead : Direction.Plane.HORIZONTAL) if (level(map, new StonePit(mouth, ahead)))
                ways.add(new Way(mouth, ahead, StonePit.flat(from, mouth) + StonePit.flat(mouth, site)));
        }
        if (next < WIDE * WIDE) return false;
        ways.sort(Comparator.comparingDouble(Way::cost));
        return true;
    }

    /** Nothing is left to go to. */
    boolean over() { return next >= WIDE * WIDE && ways.isEmpty(); }

    /** The nearest one that suits, or null after a few that do not. Those are not asked about again. */
    Way best(Predicate<Way> suits) {
        for (int i = 0; i < ASKED && !ways.isEmpty(); i++) {
            var way = ways.removeFirst();
            if (suits.test(way)) return way;
        }
        return null;
    }

    /** The same rules as for a close look, with what is known from afar. */
    private static boolean level(BiFunction<Integer, Integer, LiveTerrain.Cell> map, StonePit pit) {
        int y = pit.mouth().getY(), gaps = 0;
        for (int step = -1; step <= AHEAD; step++) for (int lane = -1; lane <= 2; lane++) {
            var pos = pit.tread(step, lane);
            var top = map.apply(pos.getX(), pos.getZ());
            boolean stair = step > 0 && step <= StonePit.HEAD && lane == 0;
            if (top == null) {
                if (stair || step <= StonePit.HEAD + 2 && ++gaps > GAPS) return false;
                continue;
            }
            if (stair && !FIRM.contains(top.block()) && !SAND.contains(top.block())) return false;
            if (step > 0 && lane >= 0 && lane <= 1 && top.y() + 1 < y - 1) return false;
        }
        // No room under sand, and no water beside any of it.
        for (int step = -1; step <= 2 * AHEAD; step++) for (int lane = StonePit.LEFT - 1; lane <= StonePit.RIGHT + 1; lane++) {
            var pos = pit.tread(step, lane);
            var top = map.apply(pos.getX(), pos.getZ());
            if (top == null) continue;
            if (top.block().equals("water") || top.block().equals("lava")) return false;
            if (step > StonePit.ROOF && lane >= StonePit.LEFT && lane <= StonePit.RIGHT && SAND.contains(top.block())) return false;
        }
        return true;
    }
}
