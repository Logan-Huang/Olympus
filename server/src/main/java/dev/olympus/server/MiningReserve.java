package dev.olympus.server;

/** Durability is counted in actual remaining cuts, never future drops or enchantment luck. */
record MiningReserve(int returnCuts, int cuts, int gemCuts, int stoneCuts, int timber, int sticks, boolean bench) {
    static int returnCuts(int entranceY, int treads, int spans) {
        // The existing stair normally costs nothing. Leave room for a blocked landing every
        // twelve treads, bridge work and a side alcove. An entrance below daylight may still
        // need a whole three-cut stair. Permit one short local survey on a newly lost trail.
        int rise = Math.clamp(64 - entranceY, 0, treads <= 8 ? 24 : 120);
        return 12 + Math.ceilDiv(treads, 12) * 3 + spans * 2 + rise * 3;
    }

    boolean protectPick() {
        // One eight-tread survey can make up to 32 cuts. Make a replacement before
        // entering that margin. Retain the iron tier for valuable ore.
        return cuts <= returnCuts + 32 || stoneCuts == 0 && gemCuts <= 96;
    }

    boolean stopCutting() {
        return cuts <= returnCuts + 4;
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
