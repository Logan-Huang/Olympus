package dev.olympus.server;

import java.util.Comparator;
import java.util.List;

/**
 * Who gathers the few stones of a crew. At a lodge of the 25th the rock of the plot had given 45 stones by tick 2,400, one to seven in each
 * of nine packs. A furnace takes eight, so none stood before somebody came back from a pit at 3,000. In the short runs 80 to 110 lay in the
 * packs by then, and one or two furnaces burnt. Those who have the most get the stones of the others now, one of them for each furnace that
 * all of them together pay for. Nobody keeps that: it is asked again after each hand-over. Pure, unit tested.
 */
final class StonePool {
    private StonePool() {}

    /** A furnace and the first stones in it. Those may lie in another pack, see {@link SupplyPlan#own}. */
    static final int FULL = SmeltPlan.ROCK + SupplyPlan.PIECES;

    /** @param who for a tie, @param stones in the pack of somebody at the site who could hand them over now */
    record Pack(String who, int stones) {}

    /**
     * Those who gather, the largest pack first. Whoever has enough for a furnace makes it without anybody.
     * @param room furnaces that the house is still worth, @param due stones that empty furnaces take before that
     */
    static List<String> gather(List<Pack> packs, int room, int due) {
        int all = 0, alone = 0, loose = 0;
        for (var pack : packs) {
            all += pack.stones;
            if (pack.stones >= SmeltPlan.ROCK) alone += Math.max(1, pack.stones / FULL);
            else loose += pack.stones;
        }
        int more = Math.min(Math.min(room, (all - due) / FULL) - alone, loose / SmeltPlan.ROCK);
        return packs.stream().filter(pack -> pack.stones > 0 && pack.stones < SmeltPlan.ROCK).sorted(Comparator.comparingInt(Pack::stones).reversed().thenComparing(Pack::who))
                .limit(Math.max(0, more)).map(Pack::who).toList();
    }

    /** What this pack holds after the next hand-over, by whoever has the most. Zero when nobody has any. */
    static int next(int mine, List<Integer> others) {
        int most = others.stream().mapToInt(Integer::intValue).max().orElse(0);
        return most <= 0 ? 0 : Math.min(SmeltPlan.ROCK, mine + most);
    }
}
