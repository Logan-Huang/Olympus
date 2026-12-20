package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.Map;

/** Row coordinates are relative to standing height. The work lane stays on the right. */
record WorksPlan(String kind, int length, List<Step> steps) {
    static final List<String> KINDS = List.of("road", "garden", "bridge", "wall", "bench", "lamps", "workshop", "porch", "balcony");
    static final List<String> BEARINGS = List.of("north", "east", "south", "west");

    record Step(int along, int height, String material, int depth) {
        Step(int along, int height, String material) { this(along, height, material, 0); }
    }

    WorksPlan {
        steps = List.copyOf(steps);
    }

    static WorksPlan create(String kind, int length) {
        if (!KINDS.contains(kind) || length < 1 || length > 12) throw new IllegalArgumentException("Unknown work or length");
        if (kind.equals("workshop") && length != 3) throw new IllegalArgumentException("Workshop length must be three");
        if ((kind.equals("porch") || kind.equals("balcony")) && length != 5 && length != 7) {
            throw new IllegalArgumentException("Porch or balcony width must be five or seven");
        }
        var steps = new ArrayList<Step>();
        if (kind.equals("balcony")) {
            for (int depth = 0; depth < 3; depth++) {
                for (int i = 0; i < length; i++) {
                    boolean end = i == 0 || i == length - 1;
                    boolean entry = depth == 2 && i == length / 2;
                    if (depth == 1 && i == 0) steps.add(new Step(i, 0, "dirt", depth));
                    if (end && depth != 1 || entry) steps.add(new Step(i, 0, "log", depth));
                    steps.add(new Step(i, 1, "planks", depth));
                    if (end || depth != 1 && !entry) steps.add(new Step(i, 2, "fence", depth));
                }
            }
            steps.add(new Step(length / 2, 1, "ladder", 3));
            steps.add(new Step(length / 2, 0, "ladder", 3));
            return new WorksPlan(kind, length, steps);
        }
        for (int i = 0; i < length; ++i) {
            switch (kind) {
                case "bridge" -> steps.add(new Step(i, -1, "planks"));
                case "road" -> steps.add(new Step(i, -1, "path"));
                case "garden" -> steps.add(new Step(i, -1, "wheat_seeds"));
                case "wall" -> {
                    for (int y = 0; y < (i % 2 == 0 ? 3 : 2); ++y) steps.add(new Step(i, y, "cobblestone"));
                }
                case "bench" -> steps.add(new Step(i, 0, "stairs"));
                case "lamps" -> {
                    if (i % 4 == 0) {
                        steps.add(new Step(i, 0, "log"));
                        steps.add(new Step(i, 1, "log"));
                        steps.add(new Step(i, 2, "torch"));
                    }
                }
                case "porch" -> {
                    int end = Math.min(i, length - 1 - i);
                    if (end <= 1) {
                        steps.add(new Step(i, 0, end == 0 ? "log" : "planks"));
                        steps.add(new Step(i, 1, end == 0 ? "log" : "torch"));
                    }
                    // Continue the canopy from the preceding timber, leaving the central approach clear.
                    steps.add(new Step(i, 2, "planks"));
                }
                case "workshop" -> {
                    steps.add(new Step(i, 0, List.of("crafting_table", "planks", "chest").get(i)));
                    if (i == 1) steps.add(new Step(i, 1, "torch"));
                }
                default -> throw new IllegalArgumentException("Work unavailable");
            }
        }
        return new WorksPlan(kind, length, steps);
    }

    /** Keep the protective two-block course. The style controls the parapet silhouette. */
    WorksPlan styled(String style) {
        if (!kind.equals("wall") || style.equals("site") || style.startsWith("hearth")) return this;
        // Tide uses paired merlons, Briar widely spaced sentinels. The work never extends beyond the surveyed row.
        int period = style.startsWith("tide") ? 4 : 3;
        var fitted = new ArrayList<Step>();
        for (var step : steps) {
            if (step.height() == 2) continue;
            fitted.add(step);
            int i = style.endsWith("west") ? length-1-step.along() : step.along();
            if (step.height() == 1 && i % period < period-2) fitted.add(new Step(step.along(),2,"cobblestone"));
        }
        return new WorksPlan(kind,length,fitted);
    }

    Map<String, Integer> demand() {
        var needs = new TreeMap<String, Integer>();
        for (var step : steps) needs.merge(step.material(), 1, Integer::sum);
        return Map.copyOf(needs);
    }
}
