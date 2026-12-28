package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/**
 * Where round a building site the ground is good for a stone pit, by what the whole crew has seen of it. Whoever stands on the
 * wrong side of the house goes straight to the right one. Knows the ground in patches only, and the digger has a close look once
 * there. Pure, unit tested.
 */
final class PitGround {
    /** Blocks from the site, places in one go, and places asked about in one go. */
    static final int FAR = 48, PLACES = 64, ASKED = 8;
    /** Blocks of walking that it is worth to dig where there is rock for sure, and to go where the ground shows. */
    static final int DOUBT = 40, DARK = 40;
    private static final int GRID = LandMap.SIZE, WIDE = 2 * (FAR / GRID) + 1;
    /** Steps and lanes of a pit that stand for all of it, a patch apart. */
    private static final int[] STEPS = {-2, 2, 6, 10, 14, 18}, LANES = {-4, 0, 4};
    /** Of those {@code STEPS} times {@code LANES} so many may be ground that nobody has seen. */
    private static final int BLIND = 9;

    /** @param cost blocks to walk, there and on to the site, and more where nobody knows of rock or has seen the ground */
    record Way(BlockPos mouth, Direction ahead, double cost) {}

    private final BlockPos site, from;
    private final ToIntFunction<BlockPos> doubt;
    private final List<Way> ways = new ArrayList<>();
    private int next;

    /** @param doubt how doubtful it is that there is rock under a place, from 0 to 2 */
    PitGround(BlockPos site, BlockPos from, ToIntFunction<BlockPos> doubt) {
        this.doubt = doubt;
        this.site = site.immutable();
        this.from = from.immutable();
    }

    /** Goes on with the 625 patches round the site, and is true when all have been looked at. At most 72 questions to the map for each. */
    boolean look(LandMap map) {
        for (int i = 0; i < PLACES && next < WIDE * WIDE; i++, next++) {
            int x = middle(site.getX() + (next % WIDE - WIDE / 2) * GRID), z = middle(site.getZ() + (next / WIDE - WIDE / 2) * GRID);
            var top = map.at(x, z);
            if (top == null || !top.firm() || top.wet()) continue;
            var mouth = new BlockPos(x, top.y() + 1, z);
            for (var ahead : Direction.Plane.HORIZONTAL) {
                int dark = dark(map, mouth, ahead);
                if (dark <= BLIND) ways.add(new Way(mouth, ahead, StonePit.flat(from, mouth) + StonePit.flat(mouth, site) + DOUBT * doubt.applyAsInt(mouth)
                        + DARK * dark / (double) (STEPS.length * LANES.length)));
            }
        }
        if (next < WIDE * WIDE) return false;
        ways.sort(Comparator.comparingDouble(Way::cost));
        return true;
    }

    private static int middle(int at) { return Math.floorDiv(at, GRID) * GRID + GRID / 2; }

    /** Places left that nobody has asked about, for the log. */
    int left() { return ways.size(); }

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

    /**
     * How much of the ground for a pit nobody has seen, and more than {@link #BLIND} where what they have seen is no good: water, nothing but sand, or
     * a fall in front of the stair and over the room. The close look knows better about a block more or less.
     */
    private static int dark(LandMap map, BlockPos mouth, Direction ahead) {
        int dark = 0, floor = mouth.getY() - 1;
        for (int step : STEPS) for (int lane : LANES) {
            var pos = mouth.relative(ahead, step).relative(ahead.getClockWise(), lane);
            var patch = map.at(pos.getX(), pos.getZ());
            if (patch == null) {
                // Nobody goes for a stair whose first steps lie in the dark.
                if (step == 2 && lane == 0) return BLIND + 1;
                dark++;
                continue;
            }
            if (patch.wet() || !patch.firm() || patch.sand() && step > 2) return BLIND + 1;
            if (patch.y() < floor - (lane == 0 && step <= 10 ? 1 : 3)) return BLIND + 1;
        }
        return dark;
    }
}
