package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** Timber for whatever takes any kind: boxes, benches, handles and the fire. It comes from the trees somebody has seen, and not from sixteen blocks around a building site that has none. */
final class SiteWood {
    private SiteWood() {}

    /** Trees this close are found without a report, and farther ones are no errand for a few boards. */
    private static final int NEAR = 16, FAR = 256;

    /** The log of the nearest kind of tree the crew has seen, or null. Thirteen kinds with at most 48 reports each. */
    static String log(ForageMap map, int x, int z, int tick) {
        var seen = nearest(map, x, z, tick);
        return seen == null ? null : seen.log();
    }

    record Seen(String log, double away) {}

    static Seen nearest(ForageMap map, int x, int z, int tick) {
        Seen best = null;
        for (var wood : CraftPlan.woods()) {
            String log = StudioTimber.log(wood);
            if (!log.endsWith("_log")) continue;
            var patch = map.lead(log, x, z, x, z, FAR, tick);
            if (patch != null && (best == null || patch.distance(x, z) < best.away())) best = new Seen(log, patch.distance(x, z));
        }
        return best;
    }

    /** A way to the trees, near or far. */
    static boolean trip(Skill step) {
        return step instanceof Gather || step instanceof MaterialTrip trip && trip.item().endsWith("_log");
    }

    /** Fell what is near. Otherwise go to where somebody has seen trees and bring the logs back here. */
    static Skill fetch(Tasks tasks, EntityPlayerMPFake p, int logs) {
        var at = p.blockPosition();
        var seen = p.level() != p.level().getServer().overworld() ? null
                : nearest(tasks.claims().vision.forage, at.getX(), at.getZ(), p.level().getServer().getTickCount());
        return seen == null || seen.away() <= NEAR || !Farm.ready(p) || p.getInventory().getFreeSlot() < 0 ? tasks.nearbyWood(logs)
                : new MaterialTrip(tasks.claims(), p, seen.log(), Math.clamp(logs, 1, 32), at, at);
    }
}
