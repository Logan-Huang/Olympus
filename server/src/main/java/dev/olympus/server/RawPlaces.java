package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * Which of the known places of a raw material somebody goes to, and for how many more there is one. At an order on the second seed the wall stood
 * for 5,000 ticks with 34 panes missing: three were out for sand, nine of thirteen trips had come home with six grains or fewer, and after each empty
 * one nobody else was let go for 400 ticks, although the crew knew other places. Pure, unit tested.
 */
final class RawPlaces {
    private RawPlaces() {}

    /** Places for one trip. After that it goes home with what there is. */
    static final int MOST = 3;
    /** Pieces that one takes from a place, and those of which half are worth the way home. */
    static final int TAKES = SupplyPlan.HANDFUL, LOAD = 2 * SupplyPlan.HANDFUL;
    /** A place that shows so many goes on beyond what somebody has seen of it, and is enough for a house. */
    private static final int BEACH = 2 * SupplyPlan.HANDFUL;
    /** Everything within so many blocks is one place. */
    static final int NEAR = ForageMap.AROUND;

    /** @param pieces that somebody has seen there and nobody is on the way to */
    record Place(int x, int z, int pieces) {
        boolean near(int atX, int atZ) { return Math.abs(x - atX) <= NEAR && Math.abs(z - atZ) <= NEAR; }
    }

    /** Whether the trip goes on when nothing more is in sight. With half of a load somebody goes home. @param places it has been to */
    static boolean another(int due, int load, int places) { return places < MOST && 2 * load < Math.min(due, LOAD); }

    /** Blocks of the way for one piece. Four times the way for one more grain is no bargain, and three grains close by are not worth more than a bed behind them. */
    static double cost(double way, int pieces, int due) { return pieces <= 0 ? Double.POSITIVE_INFINITY : way / Math.clamp(pieces, 1, Math.max(1, due)); }

    /** The way there from where somebody stands is part of the way home, or the next one who sets out from the house has it shorter.
     * @param on blocks to it, @param back from there to the house, @param home to the house from here */
    static boolean onTheWay(double on, double back, double home) { return on + back - home <= 1.5 * back; }

    /** How many more can go: one for each {@link #TAKES} pieces of a place, and one for less. One pass over the places for each of them. */
    static int seats(Collection<Place> open) {
        int seats = 0;
        for (var place : together(open)) seats += Math.ceilDiv(place.pieces(), TAKES);
        return seats;
    }

    /** Blocks to the last place that it takes for so many pieces, the nearest first, or -1 when all of them hold less. */
    static double fills(Collection<Place> open, int x, int z, int due) {
        int left = due;
        for (var place : together(open).stream().sorted(Comparator.comparingDouble((Place place) -> Math.hypot(place.x() - x, place.z() - z))).toList())
            if (place.pieces() >= BEACH || (left -= place.pieces()) <= 0) return Math.hypot(place.x() - x, place.z() - z);
        return -1;
    }

    /** Blocks of dry way that a crossing costs, and columns of water that are more than a stream. */
    private static final int SWIM = 20, STREAM = 3;

    /** What the water on the straight way there adds to it, as far as the crew has seen the ground. At most as many looks as there are blocks. */
    static int water(DistrictLayout.Chart ground, int fromX, int fromZ, int toX, int toZ) {
        int steps = (int) Math.hypot(toX - fromX, toZ - fromZ), wet = 0, swims = 0;
        for (int i = 1; i <= steps; i++) {
            boolean water = ground.feet(fromX + Math.round((toX - fromX) * (float) i / steps), fromZ + Math.round((toZ - fromZ) * (float) i / steps)) == DistrictLayout.WATER;
            if (!water) wet = 0;
            else if (++wet == STREAM) swims++;
        }
        return swims * SWIM;
    }

    private static List<Place> together(Collection<Place> open) {
        var places = new ArrayList<Place>();
        for (var one : open) {
            int i = 0;
            while (i < places.size() && !places.get(i).near(one.x(), one.z())) i++;
            if (i == places.size()) places.add(one);
            else places.set(i, new Place(places.get(i).x(), places.get(i).z(), places.get(i).pieces() + one.pieces()));
        }
        return places.stream().filter(place -> place.pieces() > 0).toList();
    }
}
