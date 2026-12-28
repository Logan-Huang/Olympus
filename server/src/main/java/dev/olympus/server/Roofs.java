package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Nobody goes over the roof of a house of the crew on the way from ground to ground. Where a bank is as high as the eaves the roof
 * lies on the straight line, and from up there no way leads down. Whoever stands on the house already, or has something to do up
 * there, walks as before.
 */
final class Roofs {
    /** What is so many blocks over the lowest floor belongs to the house. Below that are its steps and the ground before the door. */
    private static final int OVER = 3;
    /** Farther off than this no house is in the way. */
    private static final int NEAR = 64;

    /** @param x2 the first column behind the house, as z2 */
    record House(int x1, int z1, int x2, int z2, double floor) {
        boolean over(double x, double y, double z) { return x >= x1 && x < x2 && z >= z1 && z < z2 && y >= floor + OVER; }
        private boolean near(double x, double z) { return x >= x1 - NEAR && x < x2 + NEAR && z >= z1 - NEAR && z < z2 + NEAR; }
    }

    private static Claims known;

    private Roofs() {}

    /** The houses of this server, with those that are going up. */
    static void of(Claims claims) { known = claims; }

    static List<House> houses() { return known == null ? List.of() : known.houses(); }

    /** The houses near the body that this way leads round. */
    static List<House> closed(List<House> houses, double x, double y, double z, double goalX, double goalY, double goalZ) {
        var closed = new ArrayList<House>();
        for (var house : houses) if (house.near(x, z) && !house.over(x, y, z) && !house.over(goalX, goalY, goalZ)) closed.add(house);
        return closed;
    }

    /**
     * What one walker makes of the houses. They are walls until the plan has found no way round them: between two banks the roof can be
     * the only way, and then it is as good as any other ground.
     */
    static final class Round {
        /** Ticks until the houses are asked for again, and how long a roof stays open. */
        private static final int AGAIN = 100, OPEN = 1200;
        /** For so many ticks on end the plan has led only to places where the walker has been. For a tick or two that happens to every one. */
        private static final int SURE = 5;
        private List<House> houses = List.of(), closed = List.of();
        private int asked = -AGAIN, opened = -OPEN, spent;

        /** The houses that this way leads round. */
        List<House> closed() { return closed; }

        /** @return whether they are others than before, so that the way has to be planned afresh */
        boolean look(int now, Supplier<List<House>> known, double x, double y, double z, double goalX, double goalY, double goalZ) {
            if (now - asked >= AGAIN || now < asked) {
                houses = known.get();
                asked = now;
            }
            var next = now >= opened && now - opened < OPEN ? List.<House>of() : Roofs.closed(houses, x, y, z, goalX, goalY, goalZ);
            boolean other = !next.equals(closed);
            closed = next;
            return other;
        }

        /**
         * After a tick of the walk. True when no way leads round: then the same walk plans once more, over the roof.
         *
         * @param failed whether the walk would give up now
         * @param left   how far it still is as the plan sees it, infinite when it only leads back, see {@link Runner#land}
         */
        boolean opens(int now, boolean failed, double left) {
            spent = Double.isInfinite(left) ? spent + 1 : 0;
            if (closed.isEmpty() || !failed && spent < SURE) return false;
            closed = List.of();
            opened = now;
            spent = 0;
            return true;
        }

        /** This walk is not one that goes round anything. */
        void leave() { closed = List.of(); }
    }
}
