package dev.olympus.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/** One kind of material that a trip for something else should look out for, see {@link Wayside}. Pure, unit tested. */
record WayWant(String item, int count) {
    /** Kinds in one trip. */
    static final int KINDS = 8;

    /** One that a person picks up in passing. Trees, herds and ores take a trip of their own, and so does what nobody finds by walking about. */
    static boolean passing(String item) {
        var wild = WildSource.of(item);
        return wild == null ? FieldMaterials.source(item) && !FieldMaterials.BURIED.contains(item)
                : !wild.animal() && !wild.chance() && wild.shape() != WildSource.Shape.STALK && wild.yield() == WildSource.Yield.SURE && !item.equals("snowball");
    }

    /**
     * The kinds worth a look, those of the house itself before its flowers and the largest part first.
     * @param due raw material that nobody has or brings, @param main what the trip itself is for. More than a handful of one
     *            kind is a trip of its own: at the lodge of the 24th seven who went for logs dug four hundred sand on the way,
     *            where eighty-four were due, and some of them sat in the pit for thousands of ticks
     */
    static List<WayWant> of(Map<String, Integer> due, String main, Predicate<String> equipped) {
        var wants = new ArrayList<WayWant>();
        due.forEach((item, count) -> {
            if (count > 0 && count <= SupplyPlan.HANDFUL && !item.equals(main) && passing(item) && equipped.test(item)) wants.add(new WayWant(item, count));
        });
        wants.sort(Comparator.comparing((WayWant want) -> Trim.late(want.item())).thenComparing(want -> -want.count()).thenComparing(WayWant::item));
        return List.copyOf(wants.subList(0, Math.min(KINDS, wants.size())));
    }
}
