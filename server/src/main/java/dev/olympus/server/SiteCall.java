package dev.olympus.server;

import java.util.Set;

/**
 * Calls the crew to a house that a player has just asked for: one resident a tick until nobody free is left or the site has no more
 * room. The decision rounds send three at most, and with a few seconds between two rounds the last of twenty-five set out a minute
 * after the order, while they all stood together and waited. After this first call the rounds go on alone.
 */
final class SiteCall {
    /** Own plans that nobody drops for a house: meals and deliveries for others, the way out of a hole or a tree, a night's sleep. */
    private static final Set<String> KEPT = Set.of("mealrun", "foodtrip", "share", "sleep", "descent", "exit", "hole_exit", "watch");

    /**
     * Whether somebody finishes this first. A hole in the ground waits: it stays on record, and whoever is free later fills it, see {@link Craters#offer}.
     * Four residents went on looking for its earth for 900 to 2,400 ticks after an order. Only a door that was opened for it is shut first.
     */
    static boolean kept(Skill plan) { return KEPT.contains(plan.skillName()) || plan instanceof CraterFill fill && fill.doorOpen(); }

    /** Ticks after the order in which it calls, and ticks to wait after nobody could come. */
    static final int FRESH = 1_200, PAUSE = 20;

    private Object site;
    private int until, next;

    /** @param awaited the newest site that a player waits for, or null */
    boolean due(Object awaited, int now) {
        if (awaited != site) {
            site = awaited;
            until = now + FRESH;
            next = now;
        }
        return site != null && now < until && now >= next;
    }

    /** One of them has set out, or nobody could just now. */
    void called(boolean came, int now) { next = now + (came ? 1 : PAUSE); }

    /**
     * Where nobody may build, in a protected spawn, a resident counts as busy for every other work: nothing there would succeed. The
     * way to a house that a player waits for is only a walk out of it.
     */
    static boolean reaches(boolean permitted, ConstructionJob site) { return permitted || site instanceof SchematicBuild && site.awaited; }
}
