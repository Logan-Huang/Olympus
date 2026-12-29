package dev.olympus.server;

/**
 * The same ground for somebody who does not go back into the water. A ledge of a few cells between the sea and a bank looks like open country as long as
 * the sea counts as ground, and no walk leads up the bank. Six of the crew stood on such ledges in three runs, most of them until the house was built.
 */
final class DryGround implements HolePlan.Ground {
    private final HolePlan.Ground ground;
    private boolean wet;

    DryGround(HolePlan.Ground ground) { this.ground = ground; }

    /** Whether any water was looked at so far. Without it this is the same ground as before. */
    boolean wet() { return wet; }

    @Override public HolePlan.Kind kind(HolePlan.At pos) {
        var kind = ground.kind(pos);
        if (kind != HolePlan.Kind.WET) return kind;
        wet = true;
        return HolePlan.Kind.BAD;
    }
    @Override public int cut(HolePlan.At pos) { return ground.cut(pos); }
    @Override public boolean gift(HolePlan.At pos) { return ground.gift(pos); }
    @Override public boolean loose(HolePlan.At pos) { return ground.loose(pos); }
    @Override public int sink(HolePlan.At pos) { return ground.sink(pos); }
    @Override public boolean place(HolePlan.At pos) { return ground.place(pos); }
    @Override public int dislike(HolePlan.At feet) { return ground.dislike(feet); }
    @Override public int strollCost(HolePlan.At start, HolePlan.At from, HolePlan.At to) { return ground.strollCost(start, from, to); }
    @Override public boolean inside(HolePlan.At feet) { return ground.inside(feet); }
}
