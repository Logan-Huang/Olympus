package dev.olympus.server;

import net.minecraft.core.Direction;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Whether other blocks of a house have nothing but glass to be laid against. In front of a window the wall goes on beside and over it, and the panes can come at
 * any time. A roof on walls of glass waits for them. Pure, and asked once for each order.
 */
final class GlassWalls {
    private GlassWalls() {}

    /** Targets of a plan that this looks at, since the server waits for it. In a larger one the glass counts as needed. */
    private static final int MOST = 6_000;
    /** So few come in late with the last panes. Most examples have a lantern or two under a skylight. */
    private static final int FEW = 8;

    static boolean carry(SchematicPlan plan) { return plan.targets.size() > MOST || borne(plan) > FEW; }

    /** Blocks that one reaches from the lowest layer over the faces of others only with the glass. What closes the house does not count. Twice one look at the six neighbours of each. */
    static int borne(SchematicPlan plan) {
        var at = new int[plan.model.cells().length];
        Arrays.fill(at, -1);
        for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).mode() != SchematicPlan.Mode.WATERLOG) at[plan.targets.get(t).cell()] = t;
        var with = reached(plan, at, true);
        with.andNot(reached(plan, at, false));
        return (int) with.stream().filter(t -> !glass(plan, t) && plan.stage[t] < SchematicOrder.CLOSING).count();
    }

    private static boolean glass(SchematicPlan plan, int t) {
        return SmeltPlan.product(plan.targets.get(t).item()) instanceof SmeltPlan.Product product && product.id().equals("glass");
    }

    private static BitSet reached(SchematicPlan plan, int[] at, boolean glass) {
        var found = new BitSet();
        var next = new ArrayDeque<Integer>();
        for (int t = 0; t < plan.targets.size(); t++) if (plan.targets.get(t).y() == 0 && (glass || !glass(plan, t))) {
            found.set(t);
            next.add(t);
        }
        while (!next.isEmpty()) {
            var from = plan.targets.get(next.remove());
            for (var side : Direction.values()) {
                int x = from.x() + side.getStepX(), y = from.y() + side.getStepY(), z = from.z() + side.getStepZ();
                if (x < 0 || y < 0 || z < 0 || x >= plan.width() || y >= plan.height() || z >= plan.length()) continue;
                int t = at[(y * plan.length() + z) * plan.width() + x];
                if (t < 0 || found.get(t) || !glass && glass(plan, t) || !ClickSpots.sides(plan.state(plan.targets.get(t))).contains(side.getOpposite())) continue;
                found.set(t);
                next.add(t);
            }
        }
        return found;
    }
}
