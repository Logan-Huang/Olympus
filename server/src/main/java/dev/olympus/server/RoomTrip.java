package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;

import java.util.Map;
import java.util.Set;

/** One stack out of a room of the settlement for a building site, by the same visit as for furniture and with its rule of one visitor, see {@link Furnishings#withdraw}. */
final class RoomTrip implements StoreTrip {
    /** Stacks that count of one house. There is one visitor at a time, and for more than this the crew has dug its own meanwhile. */
    static final int VISITS = 3;
    /** Blocks to the farthest one that somebody goes to, see there. */
    static final int FAR = 48;

    private final Skill visit;
    private final String item;
    private final int count;
    private int before = -1, brought;
    private boolean over;

    RoomTrip(Skill visit, String item, int count) {
        this.visit = visit;
        this.item = item;
        this.count = count;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (before < 0) before = SchematicSupply.held(p).getOrDefault(item, 0);
        var outcome = visit.tick(p);
        if (outcome == Outcome.RUNNING) return outcome;
        over = true;
        brought = Math.max(0, SchematicSupply.held(p).getOrDefault(item, 0) - before);
        return outcome;
    }

    @Override public Map<String, Integer> due() { return over ? Map.of() : Map.of(item, count); }
    @Override public Map<String, Integer> moved() { return brought > 0 ? Map.of(item, brought) : Map.of(); }
    @Override public Set<String> lacking() { return over && brought == 0 ? Set.of(item) : Set.of(); }
    @Override public String detail() { return visit.detail(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return visit.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { visit.stop(p); }
}
