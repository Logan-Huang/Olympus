package dev.olympus.server;

/**
 * How to meet a spear. It hits once as its point arrives, harder the faster its bearer comes, and then not again for half
 * a second. So the shield takes the point, and the blow follows while the bearer is still beside the worker. Pure
 * arithmetic, so every rule has a unit test. The numbers of the spear itself come from the item, see {@link Hostiles}.
 */
final class Tilt {
    private Tilt() {}

    enum Answer { GUARD, GIVE, AWAIT, FIGHT }

    /** Ticks in which the same spear cannot hit again: ten in vanilla, less one to have the shield up for the next. */
    static final int SPENT = 9;
    /** A shield needs five ticks to come up. Three more for the turn toward the spear and for a horse that is still gaining speed. */
    static final int BRACE = CombatPlan.SHIELD_DELAY + 3;
    /**
     * Without a shield, walk back before the point. A spear hurts by the speed at which it gains on somebody, and a horse
     * gains next to nothing on a walk. An arm with a weapon reaches a little further than the point does.
     */
    static final int YIELD = 6;
    /** A bearer no faster than that walk would never come into reach. With the weapon ready, stand and let it come. */
    static final int PATIENCE = 15;
    static final int NEVER = 1000;

    /** Ticks until the point arrives, by how fast it comes. A spear that stands still hurts nobody. */
    static int due(double gap, double closing) {
        return closing <= 0.03 ? NEVER : (int) Math.clamp(Math.ceil(gap / closing), 0, NEVER);
    }

    /** The mob's bare blow and one point more for each block a second at the spear's own rate. */
    static double blow(double bare, double pace, double rate) { return bare + Math.floor(20 * pace * rate); }

    /** How far the point reaches from the middle of its bearer to the middle of a player, with the ground it gains in the same tick. */
    static double reach(double range, double margin, double pace) { return range + margin + 0.3 + pace; }

    /**
     * @param faster whether the bearer comes faster than the worker walks
     * @param since ticks since the last spear landed, on the shield or on the body
     */
    static Answer answer(boolean shield, boolean ready, boolean inReach, boolean faster, int due, int since) {
        if (shield) return since >= SPENT && due <= BRACE ? Answer.GUARD : Answer.FIGHT;
        if (!ready) return due <= YIELD ? Answer.GIVE : Answer.FIGHT;
        if (inReach || since < SPENT) return Answer.FIGHT;
        if (faster && due <= YIELD) return Answer.GIVE;
        return due <= PATIENCE ? Answer.AWAIT : Answer.FIGHT;
    }

    /**
     * The spear as {@link Footwork} should see it when giving ground: where it is now, and one step too near. With the pace
     * of the horse no way would seem better than to stand.
     */
    static Footwork.Foe point(double x, double z) { return new Footwork.Foe(x, z, Math.hypot(x, z) + 1, 0, 1); }
}
