package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Says what the crew learned: one feed line for everything found together, and a rare chat line for the bigger steps. */
final class DiscoveryNews {
    /** @param by the finder's alias, or null when several found something or a visitor did */
    record Line(String by, String text) {}

    private static final int TOGETHER = 200, CHAT_GAP = 1200, NAMED = 3;
    private final List<Discoveries.Find> feed = new ArrayList<>(), chat = new ArrayList<>();
    private int feedAt, chatAt = Integer.MIN_VALUE;

    void add(List<Discoveries.Find> finds, int tick) {
        if (finds.isEmpty()) return;
        if (feed.isEmpty()) feedAt = tick + TOGETHER;
        feed.addAll(finds);
        // Wood, flowers and stone come by the dozen on the first day. Chat keeps to what changes the skyline.
        for (var find : finds) if (BlockFamilies.family(find.family()).era() >= 2) chat.add(find);
    }

    /** The next line for the desktop's activity feed, or null. */
    Line feed(int tick) {
        if (feed.isEmpty() || tick < feedAt) return null;
        return drain(feed);
    }

    /** The next line for the owners' chat, or null. Later finds wait and share a line. */
    Line chat(int tick) {
        if (chat.isEmpty() || tick < chatAt) return null;
        chatAt = tick + CHAT_GAP;
        return drain(chat);
    }

    private static Line drain(List<Discoveries.Find> finds) {
        var batch = List.copyOf(finds);
        finds.clear();
        if (batch.size() == 1) {
            var find = batch.getFirst();
            var family = BlockFamilies.family(find.family());
            return new Line(find.by(), how(find) + ". Future designs can use " + name(family) + " ("
                    + count(BlockFamilies.blocks(family.id()).size()) + "), which still have to be gathered.");
        }
        var names = batch.stream().limit(NAMED).map(f -> name(BlockFamilies.family(f.family()))).collect(Collectors.joining(", "));
        int more = batch.size() - NAMED;
        var finders = batch.stream().map(Discoveries.Find::by).collect(Collectors.toCollection(java.util.HashSet::new));
        return new Line(finders.size() == 1 ? finders.iterator().next() : null, "Learned new building materials: " + names
                + (more > 0 ? " and " + more + " more" : "") + ". They still have to be gathered.");
    }

    private static String count(int blocks) { return blocks == 1 ? "1 block" : blocks + " blocks"; }

    private static String name(BlockFamilies.Family family) {
        var name = family.name();
        return Set.of("nether", "nether_brick", "purpur").contains(family.id()) ? name : name.substring(0, 1).toLowerCase() + name.substring(1);
    }

    private static String how(Discoveries.Find find) {
        var thing = find.via().replace('_', ' ');
        return switch (find.how()) {
            case Discoveries.PLACE -> find.via().endsWith("end") ? "Reached the End" : "Entered the Nether";
            case Discoveries.HELD -> "Obtained " + thing;
            case Discoveries.CHEST -> "Found " + thing + " in a crew chest";
            default -> "Discovered " + thing;
        };
    }
}
