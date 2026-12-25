package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Map;
import java.util.Set;

/** A drawing owns its floors and interior air. Exterior open ground follows the hillside. */
final class SiteGround {
    private SiteGround() {}
    private static final Set<String> SURFACE = Set.of("snow", "snow_block", "grass_block", "dirt",
            "coarse_dirt", "podzol", "sand", "red_sand", "stone", "gravel", "short_grass", "fern");

    static boolean natural(String block) { return SURFACE.contains(block); }

    // Follow the actual floor outline, including recessed corners. Short
    // runs of a wider shoulder break up a long wall without a square plinth.
    static boolean shoulder(int x, int z, int w, int d, int[] targets) {
        int width = 1 + (Math.sin(.81*x+.43*z)+Math.cos(.29*x-.77*z) > .35 ? 1 : 0);
        for (int dz=-width; dz<=width; dz++) for (int dx=-width; dx<=width; dx++) {
            if (Math.abs(dx)+Math.abs(dz)>width || x+dx<0 || x+dx>=w || z+dz<0 || z+dz>=d) continue;
            if (targets[x+dx+(z+dz)*w]>=0) return true;
        }
        return false;
    }

    /** Only ground reachable from the plot edge without crossing a floor or low wall. */
    static BitSet exterior(int w, int d, int[] targets) {
        var open = new BitSet(w*d);
        var queue = new ArrayDeque<Integer>();
        int area = w*d;
        for (int i = 0; i < area; i++) {
            if (i < w || i >= area-w || i%w == 0 || i%w == w-1) queue.add(i);
        }
        var checked = new BitSet(area);
        while (!queue.isEmpty()) {
            int i = queue.removeFirst();
            if (checked.get(i)) continue;
            checked.set(i);
            if (targets[i] >= 0 || i+area < targets.length && targets[i+area] >= 0
                    || i+2*area < targets.length && targets[i+2*area] >= 0) continue;
            open.set(i);
            if (i >= w) queue.add(i-w);
            if (i < area-w) queue.add(i+w);
            if (i%w > 0) queue.add(i-1);
            if (i%w < w-1) queue.add(i+1);
        }
        return open;
    }

    /** Match a visible bank with surplus material. Turf can spread onto ordinary dirt. */
    static String fill(String surface, boolean solid, Map<String,Integer> held, Map<String,Integer> bill) {
        String kind = switch (surface) {
            case "snow", "snow_block" -> "snow_block";
            case "sand", "red_sand" -> solid ? surface : "dirt";
            case "grass_block", "short_grass", "fern" -> "grass_block";
            case "podzol", "stone", "coarse_dirt" -> surface;
            default -> "dirt";
        };
        if (held.getOrDefault(kind,0) > bill.getOrDefault(kind,0)) return kind;
        if (kind.equals("snow_block") && held.getOrDefault("snowball",0) - bill.getOrDefault("snowball",0) >= 4)
            return kind;
        return "dirt";
    }
}
