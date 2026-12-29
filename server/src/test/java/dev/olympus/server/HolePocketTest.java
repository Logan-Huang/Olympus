package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import dev.olympus.server.HolePlan.Side;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class HolePocketTest {
    private static final At HERE = new At(73, 59, -116);
    private static final int HAND = 814;

    /** Bot18's hole_shut describes the four adjacent columns. The swimmer's own column is hypothetical. */
    private static final class View implements HolePlan.Ground {
        final Map<At, Kind> cells = new HashMap<>();
        final Set<At> estimated = new HashSet<>();

        View(Kind feet, Kind ceiling) {
            cells.put(HERE, feet);
            cells.put(HERE.above(), Kind.OPEN);
            cells.put(HERE.above(2), ceiling);
            for (var side : Side.values()) {
                var next = HERE.relative(side);
                // Every adjacent foot cell was UNKNOWN-. Only the three UNKNOWN41 cells carry a cut estimate.
                if (side == Side.SOUTH) {
                    cells.put(next.above(), Kind.WET);
                    cells.put(next.above(2), Kind.WET);
                } else {
                    cells.put(next.above(), Kind.FIRM);
                    estimated.add(next.above(2));
                }
            }
        }

        @Override public Kind kind(At at) { return cells.getOrDefault(at, Kind.UNKNOWN); }
        @Override public int cut(At at) { return kind(at) == Kind.UNKNOWN && estimated.contains(at) ? 41 : HolePlan.NEVER; }
        @Override public boolean gift(At at) { return false; }
        @Override public boolean loose(At at) { return false; }
        @Override public boolean place(At at) { return at.equals(HERE) && kind(at.below()) == Kind.FIRM; }

        HolePlan planner() { return new HolePlan(this, HAND, 0, 0, 0); }
    }

    @Test void adjacentObservationsAloneLeaveOneCellAndNoRoute() {
        for (var feet : List.of(Kind.UNKNOWN, Kind.WET, Kind.OPEN))
            for (var ceiling : List.of(Kind.UNKNOWN, Kind.FIRM, Kind.WET, Kind.OPEN)) {
                var view = new View(feet, ceiling);
                var pocket = HolePlan.pocket(view, HERE);
                String scenario = "feet=" + feet + " ceiling=" + ceiling;
                assertEquals(Set.of(HERE), pocket.cells(), scenario);
                assertFalse(pocket.doubt(), scenario);
                assertTrue(pocket.hole(), scenario);
                assertNull(view.planner().find(HERE, pocket), scenario);
            }
    }

    @Test void evenWithSupportAndPermissionAPillarNeedsDryFeetAndKnownHeadroom() {
        var view = new View(Kind.WET, Kind.OPEN);
        view.cells.put(HERE.below(), Kind.FIRM);
        assertNull(view.planner().digUp(HERE));
        view.cells.put(HERE, Kind.OPEN);
        view.cells.put(HERE.above(2), Kind.UNKNOWN);
        assertNull(view.planner().digUp(HERE));
        view.cells.put(HERE.above(2), Kind.OPEN);
        assertEquals(new HolePlan.Step(Act.PILLAR, HERE, HERE.above(), List.of()), view.planner().digUp(HERE));
    }

    @Test void aWitnessedDryStepAndClearanceGiveACutFreeWayOut() {
        var view = new View(Kind.WET, Kind.UNKNOWN);
        // Synthetic control. Replace the southern water column with a step onto an open bank.
        var first = HERE.relative(Side.SOUTH);
        for (int x = -2; x <= 2; x++) for (int z = 0; z < 5; z++) {
            var at = new At(first.x() + x, first.y(), first.z() + z);
            view.cells.put(at, Kind.FIRM);
            view.cells.put(at.above(), Kind.OPEN);
            view.cells.put(at.above(2), Kind.OPEN);
        }
        assertTrue(HolePlan.away(view, HERE, 0, 0).isEmpty());
        view.cells.put(HERE.above(2), Kind.OPEN);
        assertTrue(HolePlan.pocket(view, HERE).room());
        var steps = HolePlan.away(view, HERE, 0, 0);
        assertEquals(new HolePlan.Step(Act.CLIMB, HERE, first.above(), List.of()), steps.getFirst());
        for (var step : steps) {
            assertTrue(step.cuts().isEmpty());
            assertEquals(Kind.FIRM, view.kind(step.to().below()));
            assertEquals(Kind.OPEN, view.kind(step.to()));
            assertEquals(Kind.OPEN, view.kind(step.to().above()));
        }
        view.cells.remove(first);
        assertEquals(Set.of(HERE), HolePlan.pocket(view, HERE).cells());
        assertTrue(HolePlan.away(view, HERE, 0, 0).isEmpty());
    }
}
