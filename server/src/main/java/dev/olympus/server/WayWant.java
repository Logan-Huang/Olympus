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
     * @param due raw material that nobody has or brings, @param main what the trip itself is for. Keep large sand
     *            orders on their own trips. Two clay blocks pay for the smallest bulk furnace load.
     */
    static List<WayWant> of(Map<String, Integer> due, String main, Predicate<String> equipped) {
        var wants = new ArrayList<WayWant>();
        due.forEach((item, count) -> {
            if (count <= 0 || item.equals(main) || !passing(item)) return;
            int take = count <= SupplyPlan.HANDFUL ? count : switch (item) {
                case "clay_ball" -> SupplyPlan.LEAST;
                case "moss_block", "vine" -> SupplyPlan.FEW;
                default -> 0;
            };
            if (take > 0 && equipped.test(item)) wants.add(new WayWant(item, take));
        });
        wants.sort(Comparator.comparing((WayWant want) -> Trim.late(want.item())).thenComparing(want -> -want.count()).thenComparing(WayWant::item));
        return List.copyOf(wants.subList(0, Math.min(KINDS, wants.size())));
    }
}
