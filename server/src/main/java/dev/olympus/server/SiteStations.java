package dev.olympus.server;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Who on a crew works where. A builder keeps the blocks it can lay from its standing place, so the next one plans round
 * them and goes to another piece of the wall. A place that turned out to give no click is not looked at again until
 * something near it has changed, by nobody. Game thread only.
 */
final class SiteStations {
    /** Searches the whole crew may start in one tick. The others get their turn in the next ones. */
    private static final int TURNS = 1;
    /** A place without a click is worth another look after this long even with nothing changed: somebody stood in the way. */
    private static final int FORGET = 900;

    private final int[] owner, until;
    private final Map<BlockPos, int[]> poor = new HashMap<>();
    private final Map<Long, Integer> changes = new HashMap<>();
    private int turns, tick, found = -1000, nextOwner;

    SiteStations(int targets) {
        owner = new int[targets];
        until = new int[targets];
        Arrays.fill(owner, -1);
    }

    /** Crew positions change whenever a helper leaves. A reservation follows the shift. */
    int join() { return nextOwner++; }

    /** Whether this builder may search now. */
    boolean turn(int now) {
        if (tick != now) { tick = now; turns = 0; }
        return turns++ < TURNS;
    }

    /** When anybody on the crew last found a place to stand with something to lay from it. */
    int found() { return found; }
    void found(int now) { found = now; }

    /** These blocks are this builder's until then. */
    void keep(int who, int[] cells, int then) {
        for (int t : cells) { owner[t] = who; until[t] = then; }
    }

    /** It goes elsewhere. What it has not laid is open to everybody. */
    void leave(int who, int[] cells) {
        for (int t : cells) if (owner[t] == who) owner[t] = -1;
    }

    boolean others(int who, int target, int now) { return owner[target] >= 0 && owner[target] != who && until[target] > now; }

    private static long region(int x, int z) { return (long) (x >> 3) << 32 | (z >> 3) & 0xffffffffL; }

    /** A block was laid, or a pillar went up or came down. */
    void changed(BlockPos pos) { changes.merge(region(pos.getX(), pos.getZ()), 1, Integer::sum); }

    private int stamp(BlockPos feet) {
        int sum = 0;
        for (int x = feet.getX() - 4 >> 3; x <= feet.getX() + 4 >> 3; x++) for (int z = feet.getZ() - 4 >> 3; z <= feet.getZ() + 4 >> 3; z++)
            sum += changes.getOrDefault((long) x << 32 | z & 0xffffffffL, 0);
        return sum;
    }

    void poor(BlockPos feet, int now) {
        if (poor.size() > 4096) poor.clear();
        poor.put(feet.immutable(), new int[]{stamp(feet), now + FORGET});
    }

    boolean isPoor(BlockPos feet, int now) {
        var seen = poor.get(feet);
        if (seen == null) return false;
        if (seen[0] == stamp(feet) && seen[1] > now) return true;
        poor.remove(feet);
        return false;
    }

    private static int bit(Direction side) { return 1 << side.ordinal(); }

    /** The neighbors a click on which can give this block, one bit for each. */
    static int sides(BlockState s) {
        int mask = 0;
        for (var side : ClickSpots.sides(s)) mask |= bit(side);
        return mask;
    }

    /** The side a player looks to while placing it, or -1 where that makes no difference. */
    static int look(BlockState s) { return ClickSpots.look(s); }
}
