package dev.olympus.server;

import dev.olympus.server.HomeStores.Building;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * An open door of a finished house is a way for whoever is in there or has to get there, and a wall for everybody else. A planner takes ground that nobody
 * has seen for open, so the room behind a door that a mate has just opened looks like a short cut. The mate shuts it on leaving, and no plain walk opens a
 * door again. Asked only where a walk really looks at an open door, and then it is one look through the boxes of the houses.
 */
final class Doorways {
    private static HomeStores known;

    private Doorways() {}

    static void of(HomeStores homes) { known = homes; }

    /** @param goal where the way leads */
    static boolean barred(ServerPlayer player, BlockPos door, BlockPos goal) {
        return known != null && player.level() == player.level().getServer().overworld() && !known.site(door)
                && barred(known.buildings(), door, player.blockPosition(), goal);
    }

    /** Of two houses that share a wall the one that is meant decides. */
    static boolean barred(List<Building> houses, BlockPos door, BlockPos from, BlockPos goal) {
        boolean barred = false;
        for (var house : houses) if (house.covers(door)) {
            if (house.covers(from) || house.covers(goal)) return false;
            barred = true;
        }
        return barred;
    }
}
