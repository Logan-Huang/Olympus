package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** One line about the furnaces of a site: what lies at the site for them, and for each empty one what keeps it empty. For the log. Pure. */
final class FireLog {
    /** Reasons written out in one line. Behind that only the number of furnaces. */
    private static final int REASONS = 8;
    private static final int LONGEST = 48;

    /** @param raw pieces for the fire in this pack, @param stone those of them that a furnace could be made of, @param wood boards' worth of wood, @param here at the site, @param doing in the words of the builder */
    record Pack(String who, int raw, int stone, int wood, boolean here, String doing) {}

    /** The furnaces of a site: how many stand, burn, hold finished pieces and are empty with nobody on the way, and the pieces in them without wood. */
    record Row(int standing, int burning, int done, int empty, int cold) {}

    private FireLog() {}

    static String line(List<Pack> packs, Row row, int worth, int kept) {
        int site = packs.stream().filter(Pack::here).mapToInt(Pack::raw).sum(), all = packs.stream().mapToInt(Pack::raw).sum();
        // At a lodge of the 25th 283 pieces lay there and no furnace stood: 247 of them were sand, and nobody had stones for one.
        int stone = packs.stream().filter(Pack::here).mapToInt(Pack::stone).sum(), stones = packs.stream().mapToInt(Pack::stone).sum();
        return "raw=" + site + "+" + (all - site) + " stone=" + stone + "+" + (stones - stone) + " wood=" + packs.stream().filter(Pack::here).mapToInt(Pack::wood).sum() + " kept=" + kept
                + " furnaces=" + row.standing + "/" + worth + " burning=" + row.burning + " done=" + row.done + " empty=" + row.empty + " cold=" + row.cold
                + (row.empty == 0 ? "" : " why=\"" + String.join(" | ", why(packs, row.empty)) + "\"")
                + (row.empty > 0 || row.standing >= worth ? "" : " more=\"" + more(packs) + "\"");
    }

    /** All the furnaces that stand are at work and more would pay: who has the stones for another one, or what the site has instead. */
    static String more(List<Pack> packs) {
        var able = packs.stream().filter(pack -> pack.here && pack.stone >= SmeltPlan.ROCK).max(Comparator.comparingInt(Pack::stone)).orElse(null);
        if (able != null) return able.who + " " + able.stone + " " + said(able);
        return "nobody at the site has " + SmeltPlan.ROCK + " stones, the most is " + packs.stream().filter(Pack::here).mapToInt(Pack::stone).max().orElse(0);
    }

    private static String said(Pack pack) {
        return (pack.doing.length() > LONGEST ? pack.doing.substring(0, LONGEST) : pack.doing).replace('"', '\'');
    }

    /** The fullest pack at the site is the one that the first empty furnace waits for, the next one keeps the second empty, and so on. */
    static List<String> why(List<Pack> packs, int empty) {
        var holders = packs.stream().filter(pack -> pack.here && pack.raw > 0).sorted(Comparator.comparingInt(Pack::raw).reversed()).toList();
        var out = new ArrayList<String>();
        for (int i = 0; i < Math.min(REASONS, Math.min(empty, holders.size())); i++) {
            var pack = holders.get(i);
            // As much wood as this load takes, or the lack of it is the reason.
            boolean dark = pack.wood < SmeltPlan.boards(Math.min(pack.raw, SmeltPlan.LEAST));
            // Sand and stones wait for different things.
            out.add(pack.who + " " + pack.raw + (pack.stone < pack.raw ? " with " + pack.stone + " stones" : "") + (dark ? " no wood, " : " ") + said(pack));
        }
        int rest = empty - out.size(), away = (int) packs.stream().filter(pack -> !pack.here && pack.raw > 0).count();
        if (rest > 0) out.add(rest + (holders.size() > REASONS ? " more" : " without anything to burn at the site, " + away + " away with some"));
        return out;
    }
}
