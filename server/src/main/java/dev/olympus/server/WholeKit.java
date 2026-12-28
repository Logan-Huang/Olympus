package dev.olympus.server;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the crew has together, also in the packs of those who are away, against what the house still takes. A house that a restart
 * left with exactly the logs it needs lost two of them: one was away with sixteen slabs in the pack, another one made those slabs
 * a second time, bench and all, and where no tree stands nobody ever closed the gap. One plan for all, and one more for each kind
 * somebody asks for. Pure, unit tested.
 */
final class WholeKit {
    /** The share of what is short anyway that nobody counts. */
    private static final int LITTLE = 10;

    private final Map<String, Integer> due, packs;
    private final SchematicMaterials.Routes routes;
    private final String wood;
    private final SchematicMaterials.Plan plan;
    private final Map<String, Boolean> costs = new HashMap<>();
    private final Map<List<Object>, Boolean> takes = new HashMap<>();

    /** @param packs of everybody who can still lay or bring what is in there, and what burns for them */
    WholeKit(Map<String, Integer> due, Map<String, Integer> packs, SchematicMaterials.Routes routes, String wood) {
        this.due = Map.copyOf(due);
        this.packs = Map.copyOf(packs);
        this.routes = routes;
        this.wood = wood;
        plan = SchematicMaterials.plan(this.due, this.packs, routes, wood);
    }

    /** For the log. */
    String line(String item) { return "due=" + due.getOrDefault(item, 0) + " packs=" + packs.getOrDefault(item, 0) + " gather=" + plan.gather(); }

    /** Every piece of this kind that the house still takes is in some pack. */
    boolean covers(String item) { return due.containsKey(item) && packs.getOrDefault(item, 0) >= due.get(item); }

    /** Every piece that the house still takes is in some pack, so nobody makes anything for it any more. */
    boolean whole() { return due.keySet().stream().allMatch(this::covers); }

    /**
     * How many of these may be made now. Pieces that somebody has are made again only as long as that takes nothing of which the crew
     * has just enough. What the house needs beyond them is made in any case, for its own sake or on the way to something else.
     * @param own the pack of the one who would make them
     */
    int most(String item, Map<String, Integer> own) {
        if (packs.getOrDefault(item, 0) == 0 || !costs.computeIfAbsent(item, this::costs)
                && !takes.computeIfAbsent(List.of(item, Map.copyOf(own)), key -> takes(item, own))) return Integer.MAX_VALUE;
        return plan.steps().stream().filter(step -> step.recipe().output().equals(item)).mapToInt(step -> step.batches() * step.recipe().count()).sum();
    }

    /**
     * Whether making all of these anew would take noticeably more than the crew has to go for anyway. A few logs beside a hundred do
     * not count. But sixteen logs that were just thrown to a mate looked like wood to go for, and somebody sawed twelve others.
     */
    private boolean costs(String item) {
        var others = new HashMap<>(packs);
        others.remove(item);
        return SchematicMaterials.plan(due, others, routes, wood).gather().entrySet().stream().anyMatch(raw -> !raw.getKey().equals(item)
                && raw.getValue() - plan.gather().getOrDefault(raw.getKey(), 0) > plan.gather().getOrDefault(raw.getKey(), 0) / LITTLE);
    }

    /**
     * Whether this one would take something for it that the house has just enough of, though others have what does as well. The crew had boards to spare for two
     * stairs that lay in the pack of a mate, but in other packs, and so the bench got one of the last twenty logs for twenty cells.
     */
    private boolean takes(String item, Map<String, Integer> own) {
        var made = SchematicMaterials.plan(Map.of(item, 1), without(own, item), routes, wood);
        if (!made.gather().isEmpty() || !made.missing().isEmpty()) return false;
        var after = new HashMap<>(packs);
        without(own, item).forEach((id, count) -> after.merge(id, made.left().getOrDefault(id, 0) - count, Integer::sum));
        made.left().forEach((id, count) -> { if (!own.containsKey(id)) after.merge(id, count, Integer::sum); });
        after.values().removeIf(count -> count <= 0);
        return SchematicMaterials.plan(due, after, routes, wood).gather().entrySet().stream().anyMatch(raw -> raw.getValue() > plan.gather().getOrDefault(raw.getKey(), 0));
    }

    private static Map<String, Integer> without(Map<String, Integer> pack, String item) {
        var rest = new HashMap<>(pack);
        rest.remove(item);
        return rest;
    }
}
