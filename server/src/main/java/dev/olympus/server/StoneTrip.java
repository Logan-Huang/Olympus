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
    private final boolean bare;
    private Skill way;
    /** Where it began, and the rock that somebody has seen from there. */
    private BlockPos from, rock;
    private int start = -1, ticks;
    private final Promise promise = new Promise();

    /**
     * Whether a site reckons with the rest of the load. Not when no stone has come for a while, and not after a pit was given up, until there are stones out of
     * the next one. At a lodge of the 25th three of the first six lost their pits. The plan had 150 stones for tick 2,500 that came from 3,200 to 5,400,
     * and nobody went in their place. Pure, unit tested.
     */
    static final class Promise {
        /** Ticks without a new stone. With a pickaxe of wood the first run of sixteen is in the pack after 450 at the rock, and it takes some 700 to get there. */
        static final int LATE = 1000;
        private int age, had, last, failed;
        private boolean lost;

        /** Once a tick. @param stones brought so far, less what was used, @param pits given up so far */
        void tick(int stones, int pits) {
            age++;
            if (stones > had) {
                last = age;
                lost = false;
            }
            had = stones;
            lost |= pits > failed;
            failed = pits;
        }
        boolean holds() { return !lost && age - last <= LATE; }
    }
    boolean promises() { return promise.holds(); }

    /** @param pick a better pickaxe out of what a worker carries */
    StoneTrip(Claims claims, BlockPos site, int count, BooleanSupplier more, PitPick pick) { this(claims, site, count, more, pick, false); }

    /**
     * For somebody without a pickaxe while the first ones are made: the stair of a pit through the earth down to the rock, or nothing when rock
     * is in sight. It brings no stones, and those who come with a pickaxe begin at the rock.
     */
    static StoneTrip stair(Claims claims, BlockPos site, BooleanSupplier more) { return new StoneTrip(claims, site, 1, more, null, true); }

    private StoneTrip(Claims claims, BlockPos site, int count, BooleanSupplier more, PitPick pick, boolean bare) {
        this.bare = bare;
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
            // Rock close by is better than any pit, but it takes a pickaxe.
            rock = claims.vision.rock(p, claims);
            boolean open = open(from, rock, at -> claims.pits.isBare(at, now(p))) && !claims.pits.owns(rock) && !claims.inYard(rock);
            if (bare && open) return Outcome.SUCCESS;
            // Then the pits count how many can dig for the site.
            if (!bare && !open) claims.pits.bare(from, now(p));
            way = bare || !open ? pit() : new RockFaces(claims, count, false).near().armed(pick);
        }
        var result = way.tick(p);
        promise.tick(p.getInventory().countItem(Items.COBBLESTONE) - start, way instanceof PitLoad pit ? pit.givenUp() : 0);
        if (!(way instanceof RockFaces faces)) return result;
        boolean none = p.getInventory().countItem(Items.COBBLESTONE) <= start;
        // At two lodges the first one was sent off to dig a pit with the stones of the first run lying on the ground.
        if (result == Outcome.RUNNING ? ++ticks < VAIN || !none || faces.struck() || !p.onGround() : !none) return result;
        way.stop(p);
        claims.pits.bare(from, now(p));
        claims.pits.bare(rock, now(p));
        way = pit();
        return Outcome.RUNNING;
    }

    /**
     * Whether anybody of the crew has seen open rock close by that nobody has gone to in vain. Everybody used to stand still for a look of 74 ticks
     * first, and two at a lodge went to the same cliff one after the other, for 400 ticks each. From its edge there was nothing to dig.
     */
    static boolean open(BlockPos from, BlockPos rock, java.util.function.Predicate<BlockPos> vain) {
        return rock != null && rock.closerThan(from, RockFaces.CLOSE) && !vain.test(from) && !vain.test(rock);
    }

    /** The site needs what is in the pack more than the rest of the load. */
    void recall() {
        if (way instanceof PitLoad pit) pit.recall();
        else if (way instanceof RockFaces faces) faces.recall();
    }

    private Skill pit() { return bare ? PitLoad.stair(claims, site, more) : new PitLoad(claims, site, count, more, pick); }
    private static int now(EntityPlayerMPFake p) { return p.level().getServer().getTickCount(); }

    @Override public String detail() { return way == null ? "looking for stone" : way.detail(); }
    @Override public String skillName() { return way == null ? "stone" : way.skillName(); }
    @Override public boolean yieldForRetreat(EntityPlayerMPFake p) { return way == null || way.yieldForRetreat(p); }
    @Override public void stop(EntityPlayerMPFake p) { if (way != null) way.stop(p); }
}
