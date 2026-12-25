package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;

import java.util.function.BooleanSupplier;

/**
 * A load of cobblestone for a building site by the shortest way: from bare rock in view, and with none of that down through
 * the soil in a {@link StonePit}. Nobody walks over the land for what lies four blocks down.
 */
final class StoneTrip implements Skill {
    /** Ticks at bare rock without one stone. A look around takes 74 of them, and what was reported may not be in reach. */
    private static final int VAIN = 400;
    private final Claims claims;
    private final BlockPos site;
    private final int count;
    private final BooleanSupplier more;
    private final PitPick pick;
    private Skill way;
    private BlockPos from;
    private int start = -1, ticks;

    /** @param pick a better pickaxe out of what a worker carries */
    StoneTrip(Claims claims, BlockPos site, int count, BooleanSupplier more, PitPick pick) {
        this.pick = pick;
        this.claims = claims;
        this.site = site;
        this.count = Math.clamp(count, 1, SupplyPlan.PACK);
        this.more = more;
    }

    @Override public Outcome tick(EntityPlayerMPFake p) {
        if (way == null) {
            start = p.getInventory().countItem(Items.COBBLESTONE);
            from = p.blockPosition().immutable();
            way = claims.pits.isBare(from, now(p)) ? pit() : new RockFaces(claims, count, false).near();
        }
        var result = way.tick(p);
        if (!(way instanceof RockFaces)) return result;
        boolean none = p.getInventory().countItem(Items.COBBLESTONE) <= start;
        if (result == Outcome.RUNNING ? ++ticks < VAIN || !none || !p.onGround() : !none) return result;
        way.stop(p);
        claims.pits.bare(from, now(p));
        way = pit();
        return Outcome.RUNNING;
    }

    /** The site needs what is in the pack more than the rest of the load. */
    void recall() {
        if (way instanceof PitLoad pit) pit.recall();
        else if (way instanceof RockFaces rock) rock.recall();
    }

    private Skill pit() { return new PitLoad(claims, site, count, more, pick); }
    private static int now(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

    @Override public String detail() { return way == null ? "looking for stone" : way.detail(); }
    @Override public String skillName() { return way == null ? "stone" : way.skillName(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return way == null || way.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { if (way != null) way.stop(p); }
}
