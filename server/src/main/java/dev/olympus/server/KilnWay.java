package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;

import java.util.Deque;

/**
 * The way to one furnace, the same for whoever uses it and for whoever takes it along: to where somebody last stood, then to
 * the other sides, see {@link KilnSides}, and no longer than its distance is worth.
 */
final class KilnWay {
    /** Ticks for the way, and for each block of it. Whoever needs longer keeps the furnace from the others. */
    private static final int PATIENCE = 300, PACE = 8;

    /** What the crew knows of its own site, for somebody whose house stands between here and the furnace. */
    interface Yard {
        /** Within the walls or up on them. */
        boolean inside(BlockPos feet);
        /** The known way round the house or out of it to that side of the furnace or towards it. Null where the house is not
         * in between or no way is known. */
        Skill way(EntityPlayerMPFake p, BlockPos side);
        /** This worker never got out. */
        void shut(EntityPlayerMPFake p);
    }

    private final BlockPos at;
    /** Without one the navigator looks for the whole way. */
    Yard yard;
    private Deque<Cell> ways;
    private Skill out;
    private int until;
    private boolean round, asked, turned;

    KilnWay(BlockPos at) { this.at = at; }

    /** In front of it, with a look at it. {@code stance} is where somebody last used it. */
    boolean there(EntityPlayerMPFake p, Cell stance) {
        if (ways == null) {
            // The station itself is only looked for from close by, so go back to where somebody used it before.
            ways = KilnSides.around(SiteKiln.cell(at), stance, SiteKiln.cell(p.blockPosition()), side -> taken(p, SiteKiln.pos(side)));
            until = p.tickCount + patience(p);
        }
        return !round && within(p);
    }

    /**
     * Within reach on the way already. The spot where somebody last stood may lie behind the row or across the water, and at a lodge of the
     * 25th people walked on round it until their time was up. Not for somebody who has tried from one side in vain.
     */
    boolean near(EntityPlayerMPFake p) { return ways != null && !turned && within(p); }

    private boolean within(EntityPlayerMPFake p) {
        return at.distSqr(p.blockPosition()) <= 16 && (Sight.sees(p, at) || UseBlock.seesFurnaceTop(p, at));
    }

    /** The next walk, or null when no side is left. */
    Skill next(EntityPlayerMPFake p) {
        round = false;
        if (ways.isEmpty()) return null;
        // The navigator takes the open doorway for the way through. Twelve times at one house somebody ended at its back wall and
        // walked about in there until the time was up.
        if (yard != null && !asked) {
            asked = true;
            out = yard.way(p, SiteKiln.pos(ways.peek()));
            if (out != null) return out;
        }
        return new Walk(SiteKiln.pos(ways.poll()), 1.2).surfaceTrip(p.blockPosition());
    }

    /** The house may have grown over the known way since. From there on the navigator looks for itself. */
    boolean leaving(Skill failed) { return out != null && failed == out; }

    boolean empty() { return ways == null || ways.isEmpty(); }

    boolean again(EntityPlayerMPFake p) { return !empty() && p.tickCount < until; }

    /** Round to the next side, even if this one is close enough. */
    boolean round() { return round = turned = true; }

    /** Round to the next side, with the time for a new way. */
    boolean afresh(EntityPlayerMPFake p) {
        until = p.tickCount + patience(p);
        return round();
    }

    boolean late(EntityPlayerMPFake p) { return ways != null && p.tickCount > until; }

    /** Ended in the house or on its roof. That says nothing about the furnace. */
    boolean shutIn(EntityPlayerMPFake p) { return yard != null && yard.inside(p.blockPosition()); }

    private int patience(EntityPlayerMPFake p) { return PATIENCE + PACE * (int) Math.sqrt(at.distSqr(p.blockPosition())); }

    /** A mate in front of a furnace waits there, and one furnace beside the other is a wall. */
    private static boolean taken(EntityPlayerMPFake p, BlockPos side) {
        return Place.occupied(p, side) || FieldKilns.crews(p.level(), side);
    }
}
