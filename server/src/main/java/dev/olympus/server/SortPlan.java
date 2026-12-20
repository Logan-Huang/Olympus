package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;

import java.util.List;

/** One candidate operation in a frozen, ordinary slot view. */
final class SortPlan {
    private SortPlan() {}

    record Move(int from, int to, int merge) {}

    private static boolean plain(Stack item) { return !item.id().contains(":"); }

    // A deterministic next move. Merge into the earliest partial stack, then sort by id.
    static Move next(List<Stack> items, List<Integer> limits) {
        for (int i = 0; i < items.size(); i++) {
            var target = items.get(i);
            if (!plain(target) || target.count() == 0 || target.count() >= limits.get(i)) continue;
            for (int j = i + 1; j < items.size(); j++) {
                var source = items.get(j);
                if (source.id().equals(target.id())) return new Move(j, i,
                        Math.min(source.count(), limits.get(i) - target.count()));
            }
        }
        for (int i = 0; i < items.size(); i++) {
            if (!plain(items.get(i))) continue;
            int best = i;
            for (int j = i + 1; j < items.size(); j++) {
                var a = items.get(j);
                var b = items.get(best);
                if (a.count() != 0 && plain(a) && (b.count() == 0 || a.id().compareTo(b.id()) < 0
                        || a.id().equals(b.id()) && a.count() > b.count())) best = j;
            }
            if (best != i) return new Move(best, i, 0);
        }
        return null;
    }

}
