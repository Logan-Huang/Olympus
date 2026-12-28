package dev.olympus.server;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What somebody has to have before they set out to put something into the furnaces: a furnace that takes it, and wood. At an order of the 26th ten such errands for panes
 * took 4,936 builder ticks, and four of them 850 to 1,115 each. Pure, so the counts come from the caller.
 */
final class FireKit {
    /** Stones in the packs at the site from which on somebody there has enough for a furnace. */
    static final int LIES = 4 * SmeltPlan.ROCK;

    /** Mates who were given the job and have not gone. */
    private final Set<Object> told = new HashSet<>();

    /**
     * Without wood for the fire: whether this mate, who has pieces for the same thing and wood for them, takes the job. Each one is given it once, so that whoever has no
     * wood goes for some in the end when none of them comes away from the wall.
     * @param goes the mate is on the way there with it
     */
    boolean gives(Object mate, boolean goes) {
        if (!goes) return told.add(mate);
        told.remove(mate);
        return true;
    }

    /** Whether there is coal in this pack that its own pieces do not need. Nobody lays coal, so it is not among the wood that is kept out of the wall. */
    static boolean coal(Map<String, Integer> pack) { return SiteKiln.spare(pack, "coal") > 0; }

    /** This one has wood again. */
    void lit() { told.clear(); }

    /**
     * One person for each furnace that is free. Two set out for the same one within eleven ticks, each with more than it takes.
     * @param empty furnaces that are free, @param bringing others on the way with more than a handful
     */
    static boolean free(int empty, int bringing) { return empty > bringing; }

    /**
     * Whether room on top of what burns is worth the way. Somebody walked 80 ticks with 44 pieces to a furnace that took one of them.
     * @param room pieces that still go in, @param held those in the pack, @param due those that the house still wants out of the fire
     */
    static boolean worth(int room, int held, int due) { return room >= Math.min(SupplyPlan.PIECES, Math.min(held, Math.max(1, due))); }

    /**
     * Whether somebody with sand makes a furnace for it. Stones for that are in the pack, or nobody at the site has any, or no furnace stands there at all. Three people
     * went to a chest of the village for 7 to 32 stones instead, some 60 blocks each way, while hundreds lay in the packs of the others, and no furnace came of it.
     * @param standing furnaces of the site, @param own stones in the pack, @param lying stones in the packs at the site
     */
    static boolean makes(int standing, int own, int lying) { return standing == 0 || own >= SmeltPlan.ROCK || lying < LIES; }
}
