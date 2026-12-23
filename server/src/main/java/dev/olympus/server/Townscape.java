package dev.olympus.server;

import java.util.List;
import java.util.TreeMap;

/** Compare a surveyed plot to known settlement receipts. Coordinates here are never a source of terrain data. */
final class Townscape {
    static final int REJECT = Integer.MAX_VALUE;
    /** A new house stands at most this far from one of the town's homes. */
    static final int STREET = 20;
    private final List<Plot> homes;

    record Plot(int x, int y, int z, int width, int depth, int doorX, int doorZ, int dx, int dz) {
        static Plot at(int x, int y, int z, int width, int depth, Blueprint.Block door) {
            int dx = door.x() == 0 ? -1 : door.x() == width - 1 ? 1 : 0;
            int dz = door.z() == 0 ? -1 : door.z() == depth - 1 ? 1 : 0;
            return new Plot(x, y, z, width, depth, x + door.x(), z + door.z(), dx, dz);
        }

        int gap(Plot b) {
            int east = Math.max(b.x - x - width, x - b.x - b.width);
            int north = Math.max(b.z - z - depth, z - b.z - b.depth);
            return Math.max(east, north);
        }

        int relation(Plot b) {
            int ex = b.doorX - doorX, ez = b.doorZ - doorZ;
            int forward = ex * dx + ez * dz;
            int lateral = Math.abs(ex * dz - ez * dx);
            int facing = dx * b.dx + dz * b.dz;
            // A common building line or a pair of doors across a six-block lane.
            int lane = facing == 1 ? Math.abs(forward) * 4 :
                    facing == -1 && forward > 0 ? Math.abs(forward - 7) * 2 + lateral :
                    facing == 0 && forward > 0 && ex * b.dx + ez * b.dz < 0 ? 4 : 18;
            return Math.abs(gap(b) - (facing == -1 ? 6 : 4)) * 2 + lane + Math.abs(y - b.y) * 3;
        }
    }

    Townscape(List<ProjectJournal.Entry> history) {
        homes = history.stream().map(e -> Plot.at(e.x(), e.y(), e.z(), e.width(), e.depth(),
                e.cells().stream().filter(c -> c.role() == Blueprint.Role.DOOR).findFirst().orElseThrow())).toList();
    }

    /** Ground another crew has begun to build on. It is not a finished home yet, so it says nothing about streets. */
    interface Taken { boolean at(int x, int z, int width, int depth); }
    private Taken taken = (x, z, width, depth) -> false;
    void avoid(Taken sites) { taken = sites; }
    /** Three blocks between two sites leave room for both crews' ladders and scaffolds. */
    static boolean crowds(double minX, double minZ, double maxX, double maxZ, int x, int z, int width, int depth) {
        return x - 3 < maxX && x + width + 3 > minX && z - 3 < maxZ && z + depth + 3 > minZ;
    }
    boolean taken(int x, int z, int width, int depth) { return taken.at(x, z, width, depth); }

    private FoundingSite meeting;
    void focus(FoundingSite site) { if (homes.isEmpty()) meeting = site; }
    boolean established() { return !homes.isEmpty(); }
    boolean focused() { return meeting != null; }

    /** Test only the offsets that are independent of the chosen grade and door. */
    boolean nearStreet(int x, int z, int width, int depth) {
        if (taken(x, z, width, depth)) return false;
        if (homes.isEmpty()) return true;
        boolean close = false;
        for (var home : homes) {
            int gap = Math.max(Math.max(home.x() - x - width, x - home.x() - home.width()),
                    Math.max(home.z() - z - depth, z - home.z() - home.depth()));
            if (gap < 3) return false;
            if (gap <= STREET) close = true;
        }
        return close;
    }

    /** Whether this column can belong to a plot in the town. Every column can, while no home stands. */
    boolean reaches(int x, int z, int size) {
        return homes.isEmpty() || homes.stream().anyMatch(h -> Math.max(Math.max(h.x() - x, x - h.x() - h.width()),
                Math.max(h.z() - z, z - h.z() - h.depth())) <= STREET + size);
    }

    /** A place beside a home, another side or another home each time. Null while no home stands. */
    BuildLayout.Point beside(int turn) {
        if (homes.isEmpty()) return null;
        var home = homes.get(turn / 4 % homes.size());
        int x = home.x() + home.width() / 2, z = home.z() + home.depth() / 2;
        int out = 12, east = home.width() / 2 + out, south = home.depth() / 2 + out;
        return switch (turn % 4) {
            case 0 -> new BuildLayout.Point(x + east, z);
            case 1 -> new BuildLayout.Point(x, z + south);
            case 2 -> new BuildLayout.Point(x - east, z);
            default -> new BuildLayout.Point(x, z - south);
        };
    }

    // Express the surveyor's position in the local coordinates of a hall
    // facing the nearest existing entrance across a six-block courtyard.
    BuildLayout.Point courtAnchor(int x, int z, int center) {
        Plot nearest = null;
        long distance = Long.MAX_VALUE;
        for (var home : homes) {
            long dx = x - home.doorX, dz = z - home.doorZ;
            long d = dx * dx + dz * dz;
            if (d < distance) {
                nearest = home;
                distance = d;
            }
        }
        if (nearest == null) return null;
        int dx = x - nearest.doorX, dz = z - nearest.doorZ;
        return new BuildLayout.Point(center + dx * nearest.dz - dz * nearest.dx,
                dx * nearest.dx + dz * nearest.dz - 7);
    }

    int score(int x, int y, int z, Blueprint plan, int grading, int supports) {
        var plot = Plot.at(x, y, z, plan.width(), plan.depth(), plan.door());
        if (meeting != null) return meeting.score(plot.doorX(), plot.y(), plot.doorZ());
        int cost = REJECT;
        for (var home : homes) {
            int gap = plot.gap(home);
            if (gap < 3) return REJECT;
            if (gap <= STREET && Math.abs(y - home.y) <= 6) {
                // Prefer an approach between two entrances when the large house can fit.
                // A shared street still wins over expensive grading or an impossible route.
                int street = Courtyard.wing(plot) && !Courtyard.facing(plot, home) ? 6 : 0;
                cost = Math.min(cost, plot.relation(home) + street);
            }
        }
        return cost == REJECT ? cost : cost + grading * 6 + supports * 2;
    }

    /** Reuse the predominant verified wall timber. A plan is still subject to real stock. */
    static String wood(List<ProjectJournal.Entry> history) {
        var counts = new TreeMap<String, Integer>();
        for (var e : history) for (var b : e.cells()) {
            if (b.role() != Blueprint.Role.WALL || !b.item().endsWith("_planks")) continue;
            String wood = b.item().substring(0, b.item().length() - "_planks".length());
            if (CraftPlan.woods().contains(wood)) counts.merge(wood, 1, Integer::sum);
        }
        return counts.entrySet().stream().max(java.util.Map.Entry.comparingByValue())
                .map(java.util.Map.Entry::getKey).orElse("oak");
    }
}
