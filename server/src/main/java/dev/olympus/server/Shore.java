package dev.olympus.server;

/**
 * The best place to swim from that a walk has come by, and whether going back there beats the way by land. Whoever runs along a
 * lake learns only at its end that no way leads round, and then stands some blocks away from the water. Pure.
 */
final class Shore {
    /**
     * @param swim blocks of water from here to the far bank
     * @param round what the eyes saw of the way round the water from here, see {@link SwimPlan#detour}
     * @param beyond from the far bank to the goal
     */
    record Stand(double x, double y, double z, double swim, double round, double beyond) {
        /** Blocks of walking that the whole way by this place costs. */
        double cost(double x, double z) { return Math.hypot(x - this.x, z - this.z) + swim * SwimPlan.SWIM_COST + SwimPlan.ENTRY + beyond; }
    }

    /** Ticks between two looks at the water. */
    static final int EVERY = 60;
    /** So near to the stand what the eyes saw of the way round counts from here as well. */
    private static final double HERE = 4;

    private Stand best;
    private int looked = -EVERY;

    /** Whether it is time to look at the water: the planned way by land leads round something. */
    boolean looks(double land, double gap, int now) {
        if (now - looked < EVERY || land <= gap + SwimPlan.ENTRY) return false;
        looked = now;
        return true;
    }

    /** The body stands there now. A place farther back is kept only while it is still the better one from here. */
    void note(Stand stand) {
        if (best == null || stand.cost(stand.x, stand.z) <= best.cost(stand.x, stand.z)) best = stand;
    }

    void forget() { best = null; }

    /**
     * Where to swim from, or null as long as the way by land is hardly longer.
     * @param land the way by land from here, endless when nothing seen leads on
     */
    Stand worth(double x, double z, double land) {
        if (best == null || best.swim > SwimPlan.LONGEST) return null;
        double round = Math.hypot(x - best.x, z - best.z) < HERE ? Math.max(land, best.round + best.beyond) : land;
        return best.cost(x, z) < round ? best : null;
    }
}
