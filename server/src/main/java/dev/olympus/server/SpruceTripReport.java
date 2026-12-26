package dev.olympus.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** One outbound summary. Directions, local sightings, completed surveys and receipts are separate evidence. */
final class SpruceTripReport {
    private final int minedBefore, pickedBefore;
    // Up to four report assignments before leaving and four after. Keep ForageMap's 8x8 keys private.
    private final long[] squares = new long[8];
    private int distinct, repeats, untracked;
    private int stems, leaves, onReport;
    private int failedApproaches, shortApproaches, heightRejects, gatherRejects;
    private int emptyBare, emptyOther, paidGathers, retired;
    private boolean closed;

    static SpruceTripReport start(ServerPlayer p, String item, boolean wide, boolean crew, boolean aside) {
        if (!wide || !crew || aside || !"spruce_log".equals(item)) return null;
        return new SpruceTripReport(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG),
                p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG));
    }

    SpruceTripReport(int minedBefore, int pickedBefore) {
        this.minedBefore = minedBefore;
        this.pickedBefore = pickedBefore;
    }

    private static long square(int x, int z) {
        return (long) (x >> 3) << 32 | Integer.toUnsignedLong(z >> 3);
    }

    /** Once per selected report, never per walking leg or recheck. */
    void report(ForageMap.Patch lead) {
        long key = square(lead.x(), lead.z());
        for (int i = 0; i < distinct; i++) {
            if (squares[i] == key) {
                repeats++;
                return;
            }
        }
        if (distinct < squares.length) squares[distinct++] = key;
        else untracked++;
    }

    void handoff(OutcropSight.Find seen, ForageMap.Patch lead) {
        if (seen.state().is(Blocks.SPRUCE_LOG)) stems++;
        else if (seen.state().is(Blocks.SPRUCE_LEAVES)) leaves++;
        else return;
        if (lead != null && square(lead.x(), lead.z()) == square(seen.pos().getX(), seen.pos().getZ())) onReport++;
    }

    void failedApproach() { failedApproaches++; }

    void outOfRange(boolean approached) {
        if (approached) shortApproaches++;
        else heightRejects++;
    }

    /** Terminal Gather results only. A cancelled search is not a bare crown. */
    void gathered(boolean bare, int collected) {
        if (collected > 0) paidGathers++;
        else if (bare) emptyBare++;
        else emptyOther++;
    }

    void gatherRejected() { gatherRejects++; }
    void retired() { retired++; }

    void end(ServerPlayer p, MaterialTrip.Turn turn, int ticks, int failures) {
        if (closed) return;
        String fields = finish(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.SPRUCE_LOG),
                p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.SPRUCE_LOG));
        Olympus.LOG.info("event=spruce_trip agent={} turn={} ticks={} failures={} {}",
                p.getScoreboardName(), turn == null ? "STOPPED" : turn, ticks, failures, fields);
    }

    String finish(int mined, int picked) {
        if (closed) return null;
        closed = true;
        return "reportSquares=" + distinct + " repeatReports=" + repeats + " untrackedReports=" + untracked
                + " stemHandoffs=" + stems + " leafHandoffs=" + leaves + " onReportSquare=" + onReport
                + " failedApproaches=" + failedApproaches + " shortApproaches=" + shortApproaches
                + " heightRejects=" + heightRejects + " gatherRejects=" + gatherRejects
                + " emptyBare=" + emptyBare + " emptyOther=" + emptyOther + " paidGathers=" + paidGathers
                + " bareRetired=" + retired + " mined=" + (mined - minedBefore) + " picked=" + (picked - pickedBefore);
    }
}
