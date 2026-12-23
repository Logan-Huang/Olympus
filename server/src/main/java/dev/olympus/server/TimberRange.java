package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

/** A dry local search escalates to one out-and-back expedition on the worker's own bearing. */
final class TimberRange {
    static final int RADIUS = 768;

    static boolean ready(EntityPlayerMPFake p, int missed, int failures) {
        return (missed >= 2 || failures >= 3) && forHouse(p, null);
    }

    static boolean forHouse(EntityPlayerMPFake p, String wood) {
        return (wood == null || StudioTimber.log(wood).endsWith("_log") && HouseEnvelope.log(StudioTimber.log(wood)))
                && MealPolicy.timberReady(p.getHealth(), p.getFoodData().getFoodLevel())
                && p.getInventory().getFreeSlot() >= 0 && !CaveAscent.rockAbove(p);
    }

    static Skill supply(Claims claims, Agent agent, EntityPlayerMPFake player, int count, String wood) {
        int batch = Math.clamp(count, 1, 12);
        return wood == null ? search(claims, agent, player, batch, claims.timberFailures(player), 0)
                : new MaterialTrip(claims, player, StudioTimber.log(wood), batch, null, null);
    }

    static Skill search(Claims claims, Agent agent, EntityPlayerMPFake player, int count, int missed, int failures) {
        int yaw = GroveMemory.bearing(agent.slot(), missed > 0 ? missed : failures);
        return MaterialTrip.timber(claims, player, count, yaw);
    }
}
