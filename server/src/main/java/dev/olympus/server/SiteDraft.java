package dev.olympus.server;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Map;

/**
 * What a crew works out from the drawing alone, before it has seen the place. For the first lodge that was a third of the tick in which the owner orders it, and it grows
 * with the house. So the thread that reads the drawing does it, see {@link SchematicPlan#draft}. Nobody changes any of it: two crews may build from one drawing.
 *
 * @param cellTarget the target in each cell, by height, length and width, or -1
 * @param beneath    the target that each one waits for because it is below, or -1
 * @param rows       null for more than {@link #COUNTED} cells. Those of a large base take most of a second and are worked out while the crew looks round
 */
record SiteDraft(int[] cellTarget, int[] beneath, Map<Integer, int[]> massBelow, BitSet massStands, CellWeight.Rows rows, boolean glassCarries, List<DoorSteps.Exit> doors) {
    /** Also the cells whose rows one tick of a count goes over. */
    static final int COUNTED = 6_000;

    static SiteDraft of(SchematicPlan plan) {
        int n = plan.targets.size(), layer = plan.width() * plan.length();
        var cells = new int[plan.model.cells().length];
        Arrays.fill(cells, -1);
        for (int t = 0; t < n; t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) cells[plan.targets.get(t).cell()] = t;
        // Build each column from the bottom. A cap over an unbuilt cell can leave it with no open face, for
        // example a wall over a missing floor cell. Doors and liquids close last anyway, and a block hanging
        // from the one above, such as a lantern, must wait for its support instead.
        var beneath = new int[n];
        for (int t = 0; t < n; t++) {
            int cell = plan.targets.get(t).cell(), below = cell >= layer ? cells[cell - layer] : -1;
            beneath[t] = below >= 0 && below != t && plan.waitsFor(t, below) ? below : -1;
        }
        var mass = MassLayers.waits(plan, cells);
        return new SiteDraft(cells, beneath, mass, MassLayers.stands(mass), n <= COUNTED ? CellWeight.Rows.of(plan, beneath) : null, GlassWalls.carry(plan),
                plan.grounded ? DoorSteps.exits(DoorSteps.of(plan)) : List.of());
    }
}
