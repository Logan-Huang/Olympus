package dev.olympus.server;

import dev.olympus.server.EndTrail.Point;

import java.util.List;
import java.util.Map;

/** Pure End-trip geometry: the vanilla ship layout, the enderman stare cone and return legs. */
final class EndRules {
    /** Vanilla's stare tolerance is 0.025 / distance. Keep four times that away from any enderman's eyes. */
    static final double STARE_MARGIN = 0.1;
    static final double STARE_RANGE = 64;

    /** What a set of sighted blocks adds up to. */
    enum Find { NONE, PURPUR, CITY, SHIP }

    private EndRules() {}

    static boolean palette(String id) {
        return switch (id) {
            case "purpur_block", "purpur_pillar", "purpur_stairs", "purpur_slab", "end_stone_bricks", "end_rod",
                 "magenta_stained_glass", "dragon_wall_head", "obsidian", "ladder" -> true;
            default -> false;
        };
    }

    static boolean purpur(String id) { return id.startsWith("purpur_"); }

    /** Classify a set of distinct sighted blocks. A lone purpur pillar or a player's porch is not a city. */
    static EndRules.Find classify(Map<String, Integer> counts) {
        int purpur = counts.entrySet().stream().filter(e -> purpur(e.getKey())).mapToInt(Map.Entry::getValue).sum();
        int head = counts.getOrDefault("dragon_wall_head", 0);
        int obsidian = counts.getOrDefault("obsidian", 0);
        int rods = counts.getOrDefault("end_rod", 0);
        int bricks = counts.getOrDefault("end_stone_bricks", 0);
        int glass = counts.getOrDefault("magenta_stained_glass", 0);
        if (head > 0 && purpur >= 4 || obsidian >= 3 && purpur >= 12) return EndRules.Find.SHIP;
        if (purpur >= 8 && (rods >= 1 || bricks >= 3 || glass >= 1)) return EndRules.Find.CITY;
        // A far hull or tower shows only its purpur face. Worth a closer look, not yet a raid.
        if (purpur >= 8) return EndRules.Find.PURPUR;
        return EndRules.Find.NONE;
    }

    /**
     * Would this view anger an enderman? {@code view} is normalized; {@code d} points from the player's
     * eyes to the enderman's eyes.
     */
    static boolean staring(double vx, double vy, double vz, double dx, double dy, double dz) {
        double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (distance < 1e-3 || distance > STARE_RANGE) return false;
        double dot = (vx * dx + vy * dy + vz * dz) / distance;
        return dot > 1 - STARE_MARGIN / distance;
    }

    /**
     * Where a vanilla End ship's hold is, from its dragon head. The template puts the head on the bow tip
     * facing forward; seven blocks aft and three down hangs the elytra frame, with a chest on each side
     * below it; the hold floor runs eight aft and five down. A breach two blocks to one side opens the
     * hull wall beside the frame, from a stance three blocks out under the deck overhang.
     */
    record Layout(Point frame, Point leftChest, Point rightChest, Point stance, Point support, Point breachFeet,
                  Point breachHead, int intoX, int intoZ) {}

    static Layout ship(Point head, int bowX, int bowZ, boolean starboard) {
        if (Math.abs(bowX) + Math.abs(bowZ) != 1) throw new IllegalArgumentException("Bow must be horizontal");
        int aftX = -bowX, aftZ = -bowZ;
        int rightX = -bowZ, rightZ = bowX;
        int sideX = starboard ? rightX : -rightX, sideZ = starboard ? rightZ : -rightZ;
        var frame = new Point(head.x() + 7 * aftX, head.y() - 3, head.z() + 7 * aftZ);
        var floor = new Point(head.x() + 8 * aftX, head.y() - 4, head.z() + 8 * aftZ);
        var stance = new Point(floor.x() + 3 * sideX, floor.y(), floor.z() + 3 * sideZ);
        var breach = new Point(floor.x() + 2 * sideX, floor.y(), floor.z() + 2 * sideZ);
        return new Layout(frame, new Point(frame.x() - rightX, frame.y() - 1, frame.z() - rightZ),
                new Point(frame.x() + rightX, frame.y() - 1, frame.z() + rightZ), stance, stance.below(), breach,
                new Point(breach.x(), breach.y() + 1, breach.z()), -sideX, -sideZ);
    }

    /** The last index of a level, single-axis run of adjacent cells starting next to {@code here}. */
    static int straight(List<Point> way, int from, Point here) {
        var first = way.get(from);
        if (first.y() != here.y() || first.manhattan(here) != 1) return from;
        boolean alongX = first.z() == here.z();
        int end = from;
        var previous = first;
        for (int i = from + 1; i < way.size(); i++) {
            var p = way.get(i);
            if (p.y() != here.y() || p.manhattan(previous) != 1 || (alongX ? p.z() != here.z() : p.x() != here.x())) break;
            end = i;
            previous = p;
        }
        return end;
    }
}
