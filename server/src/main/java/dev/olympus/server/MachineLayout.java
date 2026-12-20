package dev.olympus.server;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Local coordinates rotate together. A build script contains only paid, fixed-purpose operations. */
record MachineLayout(List<Step> steps) {
    enum Action { WALK, CUT, PLACE, OPEN }

    record Step(Action action, int x, int y, int z, String item) {}

    MachineLayout {
        steps = List.copyOf(steps);
    }

    Map<String, Integer> stock() {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (var step : steps) if (step.action == Action.PLACE) result.merge(step.item, 1, Integer::sum);
        return Collections.unmodifiableMap(result);
    }

    /** A top-fed furnace with separate fuel, output storage and a two-stage ready signal. */
    static MachineLayout smelter() {
        var b = new Builder();
        b.walk(-1, 1);
        b.place(3, 0, 0, "redstone_lamp");
        b.place(2, 0, 0, "repeater");
        b.place(1, 0, 0, "comparator");
        b.place(0, 0, 0, "barrel");
        b.place(-1, 0, 0, "hopper");
        b.place(-1, 1, 0, "furnace");
        b.place(-1, 2, 0, "hopper");
        b.walk(-1, 2);
        b.place(-1, 1, 1, "hopper");
        return new MachineLayout(b.steps);
    }

    /** An isolated egg plinth, false floor, enclosed kill chamber and passive pickup. */
    static MachineLayout collector(boolean gold) {
        var b = new Builder();
        b.walk(0, 1);
        int base = gold ? -1 : 0;
        if (gold) {
            b.steps.add(new Step(Action.CUT, 0, -1, 0, ""));
            b.steps.add(new Step(Action.CUT, 0, -1, -1, ""));
        }
        b.place(0, base, -1, "barrel");
        // The recessed barrel's top is only visible before the intake fills the second socket.
        if (gold) b.place(0, 0, -1, "oak_fence");
        b.place(0, base, 0, "hopper");
        if (gold) b.place(0, 0, 0, "soul_sand");
        for (int y = 1; y <= 2; y++) b.place(0, y, -1, "oak_fence");
        b.place(1, 0, 0, "cobblestone");
        b.place(1, 1, 0, "cobblestone");
        b.walk(0, 2);
        b.place(0, 0, 1, "cobblestone");
        b.place(0, 1, 1, "oak_fence");
        b.place(0, 2, 1, "oak_fence");
        b.walk(-2, 2);
        b.walk(-2, 0);
        b.place(-1, 0, 0, "cobblestone");
        b.place(0, 1, 0, gold ? "wither_rose" : "soul_campfire");
        b.place(0, 2, 0, "oak_trapdoor");
        b.steps.add(new Step(Action.OPEN, 0, 2, 0, ""));
        b.place(-1, 1, 0, "cobblestone");
        b.place(-1, 2, 0, "cobblestone");
        b.walk(-2, 2);
        for (int x = -2; x >= -4; x--)
            for (int y = 0; y < x + 5; y++) b.place(x, y, 0, "cobblestone");
        b.walk(1, 2);
        // Last, after the drop, guide walls and collection path are confirmed.
        b.place(1, 2, 0, "turtle_egg");
        return new MachineLayout(b.steps);
    }

    private static final class Builder {
        final List<Step> steps = new ArrayList<>();

        void walk(int x, int z) { steps.add(new Step(Action.WALK, x, 0, z, "")); }
        void place(int x, int y, int z, String item) { steps.add(new Step(Action.PLACE, x, y, z, item)); }
    }
}
