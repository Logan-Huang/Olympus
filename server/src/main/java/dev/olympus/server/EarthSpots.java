package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;

/**
 * Where a crew has dug earth beside its site and where there was none, so that nobody looks twice in the same place.
 * Holds only what somebody has found out by digging there. The oldest entries go first.
 */
final class EarthSpots {
    static final int KEPT = 24, BARE = 48, REFUSED = 48;
    /** Snow falls and thaws, and a crew cuts trees. A bare place gets another look after two minutes. */
    static final int FORGET = 2400;
    /** Ticks nobody of the crew tries a block again that did not come out. Whatever was in the way has often moved on by then. */
    static final int REST = 600;
    /** A bare footing speaks for the ground this far round it. The next look is worth a walk only beyond that. */
    static final int REACH = 4;
    /** Another crew member's good footing this close to a bare one is used up as well. */
    private static final int SAME = 2;

    private final Map<Cell, Integer> dug = new LinkedHashMap<>(), bare = new LinkedHashMap<>(), refused = new LinkedHashMap<>();

    private Predicate<Cell> kept = ground -> false;

    /** Ground that stays as it is, such as the way out of a door. */
    void keep(Predicate<Cell> kept) { this.kept = kept; }

    boolean isKept(Cell ground) { return kept.test(ground); }

    private Predicate<BlockPos> seen;

    /** Which cells round the site somebody of the crew has seen. */
    void sees(Predicate<BlockPos> seen) { this.seen = seen; }

    /** The same, or null for a builder without a crew. */
    Predicate<BlockPos> seen() { return seen; }

    void dug(Cell footing, int now) { put(dug, footing, now, KEPT); }

    void bare(Cell footing, int now) {
        dug.keySet().removeIf(at -> beside(at, footing, SAME));
        put(bare, footing, now, BARE);
    }

    void refused(Cell ground, int now) { put(refused, ground, now, REFUSED); }

    boolean isRefused(Cell ground, int now) { return isKept(ground) || refused.containsKey(ground) && now - refused.get(ground) < REST; }

    boolean isBare(Cell at, int now) {
        for (var e : bare.entrySet()) if (now - e.getValue() < FORGET && beside(e.getKey(), at, REACH)) return true;
        return false;
    }

    /** Somebody has stood in this column or near it, at whatever height, and had no earth round the feet. */
    boolean isBareAt(int x, int z, int now) {
        for (var e : bare.entrySet()) if (now - e.getValue() < FORGET && beside(e.getKey(), new Cell(x, e.getKey().y(), z), REACH)) return true;
        return false;
    }

    /** The nearest footing where earth came out, or null. */
    Cell nearest(Cell from, Predicate<Cell> allowed) {
        Cell best = null;
        long least = Long.MAX_VALUE;
        for (var at : dug.keySet()) {
            long dx = at.x() - from.x(), dy = at.y() - from.y(), dz = at.z() - from.z(), far = dx * dx + dy * dy + dz * dz;
            if (far >= least || !allowed.test(at)) continue;
            best = at;
            least = far;
        }
        return best;
    }

    private static boolean beside(Cell a, Cell b, int reach) {
        return Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())) <= reach && Math.abs(a.y() - b.y()) <= reach;
    }

    private static void put(Map<Cell, Integer> places, Cell at, int now, int most) {
        places.remove(at);
        places.put(at, now);
        if (places.size() > most) places.remove(places.keySet().iterator().next());
    }
}
