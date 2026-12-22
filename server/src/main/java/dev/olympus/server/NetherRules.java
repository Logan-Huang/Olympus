package dev.olympus.server;

/** Pure decisions for Nether jobs: when to block, when to shoot or strike, and when to go home. */
final class NetherRules {
    private NetherRules() {}

    /** Rods requested when a player does not name a count, and the most one trip will collect. */
    static final int DEFAULT_RODS = 7;
    static final int MAX_RODS = 64;
    /** At this health the job stops fighting and walks home along its own trail. */
    static final float RETURN_HEALTH = 8;

    /**
     * A blaze glows for sixty ticks before it fires three fireballs six ticks apart, then cools for a hundred.
     * Keep the shield up from shortly before the first shot until after the third.
     */
    static boolean volley(int chargingFor) {
        return chargingFor >= 48 && chargingFor <= 86;
    }

    /** A charging ghast fires ten ticks after it opens its mouth. */
    static boolean ghastVolley(boolean charging) { return charging; }

    enum Action { SHIELD, STRIKE, SHOOT, WAIT }

    /**
     * Shield first when a shot is due or a melee mob is close while the sword recharges. Strike a target in
     * reach with a charged sword. Otherwise draw the bow at range if there is a clear shot and time to finish
     * the draw before the next volley.
     */
    static Action choose(boolean shotDue, boolean inReach, boolean charged, boolean closeMelee,
                         boolean bow, boolean clear, int ticksToVolley) {
        if (inReach && charged && !shotDue) return Action.STRIKE;
        if (shotDue || closeMelee && !charged) return Action.SHIELD;
        if (inReach) return charged ? Action.STRIKE : Action.SHIELD;
        if (bow && clear && ticksToVolley > 22) return Action.SHOOT;
        return Action.WAIT;
    }

    /** Ticks until the earliest due volley of a blaze that has been charging this long, or a large value. */
    static int ticksToVolley(int chargingFor) {
        if (chargingFor < 0 || chargingFor > 86) return 60;
        return Math.max(0, 48 - chargingFor);
    }

    static boolean goHome(float health, int rods, int wanted) {
        return health <= RETURN_HEALTH || rods >= wanted;
    }

    static int rods(Integer requested) {
        if (requested == null) return DEFAULT_RODS;
        if (requested < 1 || requested > MAX_RODS) throw new IllegalArgumentException("Ask for 1 to 64 blaze rods");
        return requested;
    }
}
