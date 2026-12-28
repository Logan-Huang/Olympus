package dev.olympus.server;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Materials that a house takes and the crew cannot get. Whoever ordered it hears of that once for the whole house, and again only when something else is lacking.
 * Till the 26th December it stood in the status line alone, and only after everything else was laid: 25 people did without spruce for 16,000 ticks
 * and nobody said a word. Pure, unit tested.
 */
final class LostKinds {
    /** What iron can be there as, or something made of it that serves as well. */
    static final Set<String> IRON = Set.of("iron_ingot", "raw_iron", "bucket", "water_bucket", "shears");
    /** So long the first one waits for others that are lacking as well. Scouts come home one after the other. */
    static final int TOGETHER = 1200;
    /** Names in one sentence. */
    private static final int MOST = 4;

    /** So many different residents have to come home without a piece, and nobody with one in between, before a known place counts for nothing. */
    static final int VAIN = 3;

    /** Somebody has looked on every side. Or it takes iron, and nobody has some. Or the crew knows a place, and nobody gets there. */
    private enum Why { UNFOUND, IRON, UNREACHED }
    private final Map<String, Why> lost = new TreeMap<>();
    private final Map<String, Set<UUID>> vain = new HashMap<>();
    private final Set<String> told = new HashSet<>();
    private int since = -1;

    void unfound(String item) { lost.put(item, Why.UNFOUND); }
    void needsIron(String item) { lost.putIfAbsent(item, Why.IRON); }
    /** Somebody has seen some. That is no news, unless nobody gets there. */
    void found(String item) { if (lost.get(item) != Why.UNREACHED) lost.remove(item); }
    /**
     * This one was out for it and came home without a piece.
     * @param barred whether no way led to a place with some, and not that the place was bare or the trip was broken off
     * @param known whether the crew still knows such a place. One that is gone is looked for anew, see {@link #unfound}
     */
    void empty(String item, UUID who, boolean barred, boolean known) {
        if (!barred || !known) return;
        var home = vain.computeIfAbsent(item, key -> new HashSet<>());
        if (home.size() < VAIN) home.add(who);
        if (home.size() == VAIN) lost.putIfAbsent(item, Why.UNREACHED);
    }
    /** Somebody has come home with some. */
    void brought(String item) {
        vain.remove(item);
        lost.remove(item);
    }

    /**
     * What to tell now, or null.
     * @param due pieces of each raw material that the house still takes, @param walls those that hold something up, unlike a flower or a pot
     */
    String news(String title, Map<String, Integer> due, Set<String> walls, int now) {
        var fresh = lost.keySet().stream().filter(item -> !told.contains(item) && due.getOrDefault(item, 0) > 0).sorted(worst(due, walls)).toList();
        if (fresh.isEmpty()) {
            since = -1;
            return null;
        }
        if (since < 0) since = now;
        if (now - since < TOGETHER) return null;
        since = -1;
        told.addAll(fresh);
        var unfound = fresh.stream().filter(item -> lost.get(item) == Why.UNFOUND).toList();
        var iron = fresh.stream().filter(item -> lost.get(item) == Why.IRON).toList();
        var unreached = fresh.stream().filter(item -> lost.get(item) == Why.UNREACHED).toList();
        return (unfound.isEmpty() ? "" : "Nobody has found any " + names(unfound, "or", due) + " for " + title + ". ")
                + (iron.isEmpty() ? "" : "The crew needs iron to get the " + names(iron, "and", due) + (unfound.isEmpty() ? " for " + title : "") + ", and nobody has any. ")
                + (unreached.isEmpty() ? "" : "The crew has seen " + names(unreached, "and", unreached.size() > 1 ? due : Map.of()) + " and nobody can get there" + (unreached.size() > 1 ? " for " + title
                : ". " + title + " still takes " + due.get(unreached.getFirst())) + ". ")
                + "They go on with the rest.";
    }

    private boolean toldRound;

    /**
     * Once for each house, as soon as the scouts have been all round it without a sign of something that it cannot stand without, or null. The word that nobody has found any
     * comes when they are home from far out: in an order of the 26th December after 13,300 ticks, and they had been all round after 3,400.
     * @param unseen what nobody has seen, @param morning whether they wait for the light before they go on
     */
    String round(String title, List<String> unseen, Map<String, Integer> due, Set<String> walls, boolean morning) {
        var kinds = unseen.stream().filter(item -> walls.contains(item) && due.getOrDefault(item, 0) > 0 && !lost.containsKey(item)).sorted(worst(due, walls)).toList();
        if (toldRound || kinds.isEmpty()) return null;
        toldRound = true;
        return "The scouts have been all round " + title + ", " + Scouts.ROUND + " blocks out, and seen no " + names(kinds, "or", due) + " yet. They go further out"
                + (morning ? " in the morning." : ".");
    }

    /** For the status line, or null. */
    String line(Map<String, Integer> due, Set<String> walls) {
        var kinds = lost.keySet().stream().filter(item -> due.getOrDefault(item, 0) > 0).sorted(worst(due, walls)).toList();
        return kinds.isEmpty() ? null : "nobody can get " + names(kinds, "or", due);
    }

    /** For the status line while somebody is out looking, or null. */
    String sought(List<String> unseen) {
        var kinds = unseen.stream().filter(item -> !lost.containsKey(item)).toList();
        return kinds.isEmpty() ? null : "looking for " + names(kinds, "and", Map.of());
    }

    /** What the house cannot stand without first, and of that whatever it takes most of. By the alphabet one allium hid 198 logs of spruce among nine other things. */
    private static Comparator<String> worst(Map<String, Integer> due, Set<String> walls) {
        return Comparator.comparing((String item) -> !walls.contains(item)).thenComparing(item -> -due.getOrDefault(item, 0)).thenComparing(Comparator.naturalOrder());
    }

    /** @param due how many it takes of each, or an empty map to leave that out */
    private static String names(List<String> items, String last, Map<String, Integer> due) {
        var names = items.stream().limit(items.size() > MOST ? MOST - 1 : MOST).map(item -> name(item) + (due.containsKey(item) ? " (" + due.get(item) + ")" : "")).toList();
        if (items.size() > MOST) return String.join(", ", names) + " " + last + " " + (items.size() - names.size()) + " other things";
        return names.size() == 1 ? names.getFirst() : String.join(", ", names.subList(0, names.size() - 1)) + " " + last + " " + names.getLast();
    }

    /** As a player says it: wood of a kind and not one log of it. */
    private static String name(String item) {
        return item.endsWith("_log") ? item.substring(0, item.length() - 4).replace('_', ' ') + " wood" : item.equals("clay_ball") ? "clay" : item.replace('_', ' ');
    }
}
