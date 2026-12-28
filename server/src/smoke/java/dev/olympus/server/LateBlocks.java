package dev.olympus.server;

import org.slf4j.Logger;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * What each of the last blocks of a house waited for, one line of the log for each block and one for the house. The last sixty
 * blocks of a lodge take 1,000 to 1,500 ticks, and one stood still for 900 at 190 open ones while two packs had nearly all
 * planks. Every twenty seconds it says what is open, of which kind, and who has the most of it. Looks only, once a second.
 * For the whole house, by the hundred blocks: how long a block stood open from the moment somebody could have laid it, and in what
 * state it was meanwhile. A block that stood open for more than fifteen seconds gets a line of its own.
 */
final class LateBlocks {
    static final int COUNT = 250, EVERY = 20, SAY = 400, LONG = 300;
    private final Logger log;
    private final String name;
    private final Map<String, Map<String, Integer>> waits = new LinkedHashMap<>();
    private final Map<String, Integer> since = new LinkedHashMap<>(), all = new TreeMap<>();
    private boolean over;
    /** Since when each block could go in, what happened to it since, and the same added up for this hundred of blocks. */
    private final Map<String, Integer> ready = new LinkedHashMap<>();
    private final Map<String, Map<String, Integer>> states = new LinkedHashMap<>();
    private Map<String, Integer> sum = new TreeMap<>();
    private final java.util.ArrayList<Integer> times = new java.util.ArrayList<>();
    private int band;

    private void bands(SchematicBuild build, int now) {
        var open = build.waits(build.total());
        for (var cell : new HashSet<>(ready.keySet())) if (!open.containsKey(cell)) {
            int from = ready.remove(cell);
            times.add(now - from);
            var stood = states.remove(cell);
            stood.forEach((why, ticks) -> sum.merge(why, ticks, Integer::sum));
            if (now - from >= LONG) log.info("LATE_CELL house={} cell={} from={} open={} {}", name, cell, from, now - from, text(stood));
        }
        open.forEach((cell, why) -> {
            if (!ready.containsKey(cell) && !why.startsWith("open") && !why.startsWith("busy") && !why.startsWith("taken")) return;
            ready.putIfAbsent(cell, now);
            states.computeIfAbsent(cell, key -> new TreeMap<>()).merge(why, EVERY, Integer::sum);
        });
        if (build.verified() / 100 == band && build.verified() < build.total()) return;
        times.sort(null);
        if (!times.isEmpty()) log.info("LATE_BAND house={} blocks={} cells={} mean={} median={} worst={} {}", name, band * 100, times.size(),
                times.stream().mapToInt(t -> t).sum() / times.size(), times.get(times.size() / 2), times.getLast(),
                sum.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())).limit(14)
                        .map(e -> e.getKey() + ":" + e.getValue() / times.size()).toList());
        band = build.verified() / 100;
        times.clear();
        sum = new TreeMap<>();
    }

    LateBlocks(Logger log, String name) {
        this.log = log;
        this.name = name;
    }

    void look(SchematicBuild build, int now) {
        int left = build.total() - build.verified();
        if (!over && build.verified() > 0 && (left == 0 || now % EVERY == 0)) bands(build, now);
        if (over || left > 0 && now % EVERY != 0 || build.verified() == 0 || left > COUNT) return;
        var open = build.waits(COUNT);
        for (var cell : new HashSet<>(waits.keySet())) if (!open.containsKey(cell))
            log.info("LATE house={} left={} at={} open={} piece_away={} {}", name, left, cell, now - since.remove(cell), away(waits.get(cell)), text(waits.remove(cell)));
        open.forEach((cell, why) -> {
            since.putIfAbsent(cell, now);
            waits.computeIfAbsent(cell, key -> new TreeMap<>()).merge(why, EVERY, Integer::sum);
            all.merge(why, EVERY, Integer::sum);
        });
        if (left > 0) {
            if (now % SAY != 0) return;
            var kinds = new TreeMap<String, Integer>();
            open.forEach((cell, why) -> { if (why.startsWith("open")) kinds.merge(cell.substring(cell.indexOf('=') + 1), 1, Integer::sum); });
            log.info("LATE_OPEN house={} left={} kinds={} {}", name, left, kinds.entrySet().stream()
                    .map(e -> e.getKey() + "=" + e.getValue() + " (" + build.biggestPack(e.getKey()) + ")").toList(), waits.entrySet().stream().limit(12)
                    .map(e -> e.getKey() + " open=" + (now - since.get(e.getKey())) + " " + text(e.getValue())).toList());
            return;
        }
        over = true;
        log.info("LATE_SUM house={} piece_away={} {}", name, away(all), text(all));
    }

    /** How long nobody within twelve blocks had the piece, while the block could have gone in or somebody was at it. */
    private static int away(Map<String, Integer> why) {
        return why.entrySet().stream().filter(e -> e.getKey().contains("+")).mapToInt(Map.Entry::getValue).sum();
    }

    private static String text(Map<String, Integer> why) {
        return why.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder()))
                .map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(", ", "[", "]"));
    }
}
