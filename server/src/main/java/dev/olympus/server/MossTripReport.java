package dev.olympus.server;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** One summary for a crew's own moss search. A report, a cut and a pickup are separate evidence. */
final class MossTripReport {
    enum End { HOME, RETURN_BLOCKED, STOPPED }

    private final int minedBefore, pickedBefore;
    private String lead = "none";
    private boolean seen, closed;
    private int accessMisses;
    private Skill.Outcome growth;
    private MaterialTrip.Turn turn;
    private int range;
    private End end = End.STOPPED;
    private int net;

    /** First live tick only. An incidental wayside cut already has its own receipt. */
    static MossTripReport start(ServerPlayer p, String item, boolean crew, boolean aside) {
        if (!crew || aside || !"moss_block".equals(item)) return null;
        return new MossTripReport(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK),
                p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK));
    }

    MossTripReport(int minedBefore, int pickedBefore) {
        this.minedBefore = minedBefore;
        this.pickedBefore = pickedBefore;
    }

    void report(String item) {
        if ("moss_block".equals(item)) lead = "direct";
        else if (lead.equals("none")) lead = "hint";
    }

    void sighted() { seen = true; }
    void accessMiss() { seen = true; accessMisses++; }
    void growth(Skill.Outcome result) { growth = result; }

    void turn(MaterialTrip.Turn reason, int distance) {
        if (turn != null) return;
        turn = reason;
        range = distance;
    }

    /** Only the return branches have a current inventory delta. Never rescan on cancellation. */
    void returned(End result, int load) {
        if (end != End.STOPPED) return;
        end = result;
        net = load;
    }

    void stop(ServerPlayer p, String heading, int due, int ticks, boolean recalled) {
        if (closed) return;
        String fields = finish(p.getStats().getValue(Stats.BLOCK_MINED, Blocks.MOSS_BLOCK),
                p.getStats().getValue(Stats.ITEM_PICKED_UP, Items.MOSS_BLOCK), recalled);
        if (fields != null) Olympus.LOG.info("event=moss_trip agent={} heading={} due={} ticks={} {}",
                p.getScoreboardName(), heading, due, ticks, fields);
    }

    String finish(int mined, int picked, boolean recalled) {
        if (closed) return null;
        closed = true;
        return "end=" + end + " recalled=" + recalled + " turn=" + (turn == null ? "none" : turn)
                + " range=" + (turn == null ? "na" : range) + " lead=" + lead + " seen=" + seen
                + " accessMisses=" + accessMisses + " growth=" + (growth == null ? "none" : growth)
                + " mined=" + (mined - minedBefore) + " picked=" + (picked - pickedBefore)
                + " net=" + (end == End.STOPPED ? "na" : net);
    }
}
