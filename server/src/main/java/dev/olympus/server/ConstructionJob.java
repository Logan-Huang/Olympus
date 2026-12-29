package dev.olympus.server;

import carpet.patches.EntityPlayerMPFake;
import net.minecraft.core.BlockPos;

/** A live site owns its footprint, worker slots and completion callbacks independently of the preview. */
abstract class ConstructionJob {
    // Player commissions keep their crew slots during a supply shortage, death or failed walk.
    // Automatic shelter surveys use the settlement's separate alternate-site recovery policy.
    final java.util.Map<Agent, Integer> vacancies = new java.util.LinkedHashMap<>();
    // A failed walk is local to one resident and one site. A different project can still use them.
    final Approaches approaches = new Approaches();

    static final class Approaches {
        private final java.util.Map<Agent, Integer> retryAt = new java.util.HashMap<>();

        void failed(Agent agent, int now) { retryAt.put(agent, now + 600); }
        boolean ready(Agent agent, int now) { return retryAt.getOrDefault(agent, 0) <= now; }
    }

    boolean commissioned;
    /** A player asked for this building and waits for it. Everybody who can be spared comes before anybody's own plans. */
    boolean awaited;
    /** Someone asked for a Nether portal beside this one, once it is finished and safe to live in. */
    boolean portal;

    Agent vacancy(int now) {
        for (var entry : vacancies.entrySet()) if (entry.getValue() <= now) return entry.getKey();
        return null;
    }

    boolean accepts(Agent prior, Agent candidate) {
        return prior.equals(candidate) || !vacancies.containsKey(candidate);
    }

    abstract boolean active();
    abstract boolean built();
    /** The ground around the finished building, for a portal beside it. */
    abstract PortalCourt court();
    abstract LiveSnapshot.Project snapshot();
    abstract String status();
    abstract Skill member(Agent agent);
    abstract void finished(Tasks.Completion completion);
    abstract boolean working(Agent agent);
    /** This player works here and may move earth in the yard to get out of a hole. */
    boolean digs(java.util.UUID player) { return false; }
    /** This player lays blocks here. A bench it stands on the path for a moment is in nobody's way. */
    boolean builds(java.util.UUID player) { return digs(player); }
    /** A few blocks go back into a house that stands. Meanwhile its boxes and doors are still in use. */
    boolean mends() { return false; }
    /** A block the crew put there for a while, such as a step or a column of earth. It is not the ground. */
    boolean laid(BlockPos pos) { return false; }
    /** Somebody has taken such a block out from under the own feet. */
    void takenOut(BlockPos pos) {}
    /** Somebody stepped on a block of their own beside this site to get out of a hole. True when the crew takes it down again. */
    boolean stepped(BlockPos pos) { return false; }
    /** Level ground at the edge of the yard for the furnaces of the crew, by what it knows from here, or null.
     * @param edge the outermost columns of the yard: least x and z, greatest x and z */
    SchematicRoute.Cell kilnGround(EntityPlayerMPFake p, int[] edge) { return null; }
    /** Cells where no furnace goes, and places where one more would shut somebody in, see {@link KilnAisle}. */
    StationRefusal.Cause misplaced(EntityPlayerMPFake p, BlockPos pos, int[] edge) { return null; }
    /** Null when it is somebody else's turn to look in this tick. */
    Boolean pens(EntityPlayerMPFake p, BlockPos pos, BlockPos feet, int[] edge, boolean furnace) { return false; }
    /** Where somebody can stand in front of the furnaces of one row, see {@link KilnGround#row}, or null as long as there is none. */
    java.util.Set<SchematicRoute.Cell> kilnRow() { return null; }
    /** A place beside the house at the height of its floor that somebody of the crew has seen, or null. */
    BlockPos openSide() { return null; }
    void releaseExtra(Agent agent) { throw new IllegalStateException("Cannot release a core builder"); }
    abstract void transfer(Agent from, Agent to);
    abstract BlockPos rally();
    abstract int width();
    abstract int depth();
    abstract Skill volunteer(Agent agent, EntityPlayerMPFake player);
}
