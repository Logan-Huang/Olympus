package dev.olympus.server;

/** Durability is counted in actual remaining cuts, never future drops or enchantment luck. */
record MiningReserve(int returnCuts, int cuts, int gemCuts, int stoneCuts, int timber, int sticks, boolean bench) {
    static final int ORE_RESERVE = 96;
    static final int LAST_GEM_CUTS = 4;
    static final int STONE_PICK = 131;

    static int returnCuts(int entranceY, int treads, int spans) {
        return returnCuts(entranceY, treads, spans, 0);
    }

    static int returnCuts(int entranceY, int treads, int spans, int kits) {
        return returnCuts(entranceY, treads, spans, kits, false);
    }

    /** @param daylight the entrance is known to lie in the open, however low the ground there is */
    static int returnCuts(int entranceY, int treads, int spans, int kits, boolean daylight) {
        // The existing stair normally costs nothing. Leave room for a blocked landing every
        // twelve treads, bridge work and a side alcove. An entrance below daylight may still
        // need a whole three-cut stair. Permit one short local survey on a newly lost trail.
        int rise = daylight ? 0 : Math.clamp(64 - entranceY, 0, treads <= 8 ? 24 : 120);
        // After a cave drop the known stair may start underground. Keep the
        // full price of retracing it and at least 16 levels of emergency cuts.
        // Only discount the hypothetical extension to daylight. Each complete
        // kit in the pack can cover another 40 levels with a stone pick.
        int extension = Math.max(Math.min(rise, 16), rise - Math.min(3, kits) * 40);
        return 12 + Math.ceilDiv(treads, 12) * 3 + spans * 2 + extension * 3;
    }

    boolean protectPick() {
        // One eight-tread survey can make up to 32 cuts. Make a replacement before
        // entering that margin. Retain the iron tier for valuable ore.
        return cuts <= returnCuts + 32 || stoneCuts == 0 && gemCuts <= ORE_RESERVE;
    }

    // Save the last iron edge for ore that stone cannot harvest. One working
    // stone pick buys another 131 cuts, including the way out of the tunnel.
    // Whoever would have to turn back over a half-worn one makes the next
    // before that. It never carries more than one spare.
    boolean needsRockPick() {
        return gemCuts > 0 && (stoneCuts == 0 ? protectPick() : stoneCuts < STONE_PICK && stopCutting())
                && timber >= replacementBoards() && cuts + STONE_PICK > returnCuts + 32;
    }

    boolean stopCutting() {
        return cuts <= returnCuts + 4;
    }

    /** A worn iron pick is still useful for gems while the stone pick handles ordinary rock.
     * Check the real reserve again before each cut. Never send a working pair back up to iron level. */
    boolean canWorkBranch() {
        return gemCuts > LAST_GEM_CUTS && !stopCutting() && (stoneCuts > 0 || !protectPick());
    }

    /** A healthy, equipped miner can bring a whole set's cost up a long stair.
     * Keep the shorter turn for a worn tool, a light pack or a hungry miner. */
    int bankAt(boolean diamondPick, float health, int food) {
        if (!diamondPick) return 12;
        return health >= 16 && food >= 15 && gemCuts >= returnCuts + 128
                && timber >= replacementBoards() ? 24 : 16;
    }

    /** Sticks in the pack and those its spare wood still makes: four from two boards. The bench is there already. */
    static int handles(int timber, int sticks) {
        return sticks + timber / 2 * 4;
    }

    int handleBoards() {
        return sticks >= 2 ? 0 : 2;
    }

    int replacementBoards() {
        return (bench ? 0 : 4) + handleBoards();
    }

    int packingBoards() {
        // Reserve a portable table even if the entrance has a fixed one. Carry two logs'
        // worth of fuel and spare handles in addition to a ready pair of tool recipes.
        return (bench ? 0 : 4) + 8 + (sticks < 4 ? 2 : 0);
    }

    boolean canSpend(int boards, int handles) {
        return timber - boards >= (bench ? 0 : 4) + (sticks - handles >= 2 ? 0 : 2);
    }
}
