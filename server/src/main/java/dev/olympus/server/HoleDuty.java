package dev.olympus.server;

/**
 * Who takes a body out of a hole near a building site: the site with its own rules, or {@link HoleWatch} as anywhere else. Whoever stood on a
 * ledge beside the yard on the way to sand or to a furnace had neither. At a cottage of the 26th two stood like that for 3,300 and 3,600
 * ticks, on two cells each. Pure.
 */
final class HoleDuty {
    private HoleDuty() {}

    /**
     * @param near in the yard or close by, @param trip out for something, @param away blocks from the ground plan
     * @param pillar up on a column of its own, which it takes down again itself
     */
    static boolean site(boolean near, boolean trip, int away, boolean pillar) { return near && (!trip || away == 0 || pillar); }
}
