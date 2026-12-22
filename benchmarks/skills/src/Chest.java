package dev.olympus.server;

import dev.olympus.server.Card.Better;
import dev.olympus.server.CraftPlan.Stack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

/** Sorts a container with {@link SortPlan}, one confirmed move per tick as {@code SortItems} does. */
final class Chest {
    record Mess(String id, List<Stack> slots) {}

    /** {@code SortItems} stops an order after this many moves. */
    private static final int LIMIT = 108;

    static List<Mess> messes() {
        var goods = List.of("oak_log", "cobblestone", "dirt", "coal", "raw_iron", "bread", "stick", "oak_planks", "torch", "sand", "wheat_seeds");
        // java.util.Random's sequence is fixed by its specification.
        var random = new Random(26_04);
        var mixed = new ArrayList<Stack>();
        for (int i = 0; i < 20; i++) mixed.add(new Stack(goods.get(random.nextInt(goods.size())), 1 + random.nextInt(64)));
        while (mixed.size() < 27) mixed.add(Stack.EMPTY);
        Collections.shuffle(mixed, random);
        var crumbs = new ArrayList<Stack>();
        for (int i = 0; i < 36; i++) crumbs.add(new Stack(goods.get(i % goods.size()), 1 + random.nextInt(15)));
        var kept = new ArrayList<>(mixed.subList(0, 20));
        kept.set(4, new Stack("reserved:minecraft:iron_pickaxe", 1));
        kept.set(11, new Stack("reserved:minecraft:diamond_sword", 1));
        var reversed = new ArrayList<Stack>();
        for (int i = 0; i < 36; i++) reversed.add(new Stack("item_" + (char) ('a' + (35 - i) / 26) + (char) ('a' + (35 - i) % 26), 64));
        return List.of(new Mess("pack.already_sorted", List.of(new Stack("coal", 9), new Stack("dirt", 64), new Stack("dirt", 2), Stack.EMPTY)),
                new Mess("pack.chest_27", mixed), new Mess("pack.crumbs_36", crumbs), new Mess("pack.keepsakes", kept),
                new Mess("pack.reversed_36", reversed));
    }

    static Card run(Mess mess) {
        var slots = new ArrayList<>(mess.slots());
        var limits = Collections.nCopies(slots.size(), 64);
        int moves = 0, clicks = 0;
        for (var move = SortPlan.next(slots, limits); move != null && moves <= LIMIT; move = SortPlan.next(slots, limits)) {
            moves++;
            var from = slots.get(move.from());
            var to = slots.get(move.to());
            boolean merge = move.merge() > 0;
            var back = !merge ? to : from.count() == move.merge() ? Stack.EMPTY : new Stack(from.id(), from.count() - move.merge());
            slots.set(move.to(), merge ? new Stack(to.id(), to.count() + move.merge()) : from);
            slots.set(move.from(), back);
            clicks += back.equals(Stack.EMPTY) ? 2 : 3;
        }
        boolean safe = totals(slots).equals(totals(mess.slots())) && keepsakes(slots).equals(keepsakes(mess.slots()));
        boolean passed = safe && moves <= LIMIT && tidy(slots);
        return new Card(mess.id()).planner("moves", moves, Better.LOWER).planner("clicks", clicks, Better.LOWER)
                .planner("slots_used", used(slots), Better.LOWER).reference("moves_minimum", minimum(mess.slots(), slots))
                .reference("slots_used_minimum", packed(mess.slots()))
                .end(passed, !safe ? "items changed" : passed ? "sorted" : "left untidy");
    }

    private static boolean keepsake(Stack stack) { return stack.id().contains(":"); }

    private static Map<Integer, Stack> keepsakes(List<Stack> slots) {
        var kept = new TreeMap<Integer, Stack>();
        for (int i = 0; i < slots.size(); i++) if (keepsake(slots.get(i))) kept.put(i, slots.get(i));
        return kept;
    }

    private static Map<String, Integer> totals(List<Stack> slots) {
        var totals = new TreeMap<String, Integer>();
        for (var stack : slots) if (stack.count() > 0) totals.merge(stack.id(), stack.count(), Integer::sum);
        return totals;
    }

    private static int used(List<Stack> slots) { return (int) slots.stream().filter(s -> s.count() > 0).count(); }

    private static int packed(List<Stack> slots) {
        return totals(slots.stream().filter(s -> !keepsake(s)).toList()).values().stream().mapToInt(n -> Math.ceilDiv(n, 64)).sum()
                + keepsakes(slots).size();
    }

    /** Loose stacks in id order, full ones first, then the gaps. */
    private static boolean tidy(List<Stack> slots) {
        Stack before = null;
        for (var stack : slots) {
            if (keepsake(stack)) continue;
            if (before != null && stack.count() > 0 && (before.count() == 0 || before.id().compareTo(stack.id()) > 0
                    || before.id().equals(stack.id()) && before.count() < 64)) return false;
            before = stack;
        }
        return true;
    }

    /** One move changes at most two slots, and frees at most one. */
    private static int minimum(List<Stack> before, List<Stack> after) {
        int changed = 0;
        for (int i = 0; i < before.size(); i++) if (!before.get(i).equals(after.get(i))) changed++;
        return Math.max(Math.ceilDiv(changed, 2), used(before) - used(after));
    }
}
