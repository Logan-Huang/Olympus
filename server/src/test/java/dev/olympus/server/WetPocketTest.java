package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic observations. The field log did not identify the shape of the shore or available supplies. */
class WetPocketTest {
    private static final At PAD = new At(0, 0, 0), LIP = new At(0, 2, -1);

    /** A fenced shallow pond south of one dry cell. The control opens a supported lane east. */
    private record Shore(boolean lane, int rows, At unseenRow, boolean build) implements HolePlan.Ground {
        Shore(boolean lane) { this(lane, 5, null, true); }

        @Override public Kind kind(At at) {
            if (unseenRow != null && at.y() == unseenRow.y() && at.z() == unseenRow.z()) return Kind.UNKNOWN;
            int x = at.x(), y = at.y(), z = at.z();
            if (z < 0) return y < 2 ? Kind.FIRM : Kind.OPEN;
            if (z == 0 && (x == 0 || lane && x > 0 && x <= 6)) return y < 0 ? Kind.FIRM : Kind.OPEN;
            if (Math.abs(x) <= 3 && z >= 1 && z <= rows)
                return y < -1 ? Kind.FIRM : y == -1 ? Kind.WET : Kind.OPEN;
            return y < 0 ? Kind.FIRM : y == 0 ? Kind.TALL : Kind.OPEN;
        }

        @Override public boolean place(At at) { return build && PAD.equals(at); }
        @Override public int cut(At at) { return HolePlan.NEVER; }
        @Override public boolean gift(At at) { return false; }
        @Override public boolean loose(At at) { return false; }
    }

    @Test void theWetCellsFillTheFirstLookButOfferNoDryStroll() {
        var shore = new Shore(false);
        var first = HolePlan.pocket(shore, PAD);
        assertTrue(first.room() && !first.hole());
        assertEquals(25, first.cells().size());
        assertEquals(24, first.cells().stream().filter(at -> shore.kind(at) == Kind.WET).count());
        assertTrue(HolePlan.away(shore, PAD, -5, 7).isEmpty());
        var exit = new HoleExit(null, null).stroll();
        assertTrue(exit.beginStroll(shore, PAD, -5, 7, true));
        assertFalse(exit.beginStroll(shore, PAD, -5, 7, true), "only one wider assessment");

        var wide = HolePlan.pocket(shore, PAD, HolePlan.WIDE);
        assertFalse(wide.room() || wide.brink() || wide.doubt());
        assertTrue(wide.hole());
        assertEquals(36, wide.cells().size());
        assertFalse(HolePlan.sunk(shore, PAD, wide), "the wide pit exception would bypass the stroll");
        assertTrue(HolePlan.enclosedShore(shore, PAD, wide));
        assertNull(new HolePlan(shore, 0, 0, -5, 7).find(PAD, wide));
        assertNull(exit.planner(shore, 0, 0, -5, 7, true).dryExit(PAD, wide));
        var paid = exit.planner(shore, 1, 0, -5, 7, true).dryExit(PAD, wide);
        assertNotNull(paid);
        assertEquals(new HolePlan(shore, 1, 0, -5, 7).find(PAD, wide), paid);
        assertTrue(paid.open());
        assertEquals(List.of(new HolePlan.Step(Act.PILLAR, PAD, PAD.above(), List.of()),
                new HolePlan.Step(Act.CLIMB, PAD.above(), LIP, List.of())), paid.steps());
        assertTrue(HolePlan.floor(shore, LIP) && HolePlan.wayOn(shore, LIP));
        assertEquals(paid.cost() + 40, exit.planner(shore, 1, 40, -5, 7, true).dryExit(PAD, wide).cost());
        var protectedPad = new Shore(false, 5, null, false);
        assertNull(exit.planner(protectedPad, 1, 0, -5, 7, true).dryExit(PAD, wide));
    }

    @Test void openWaterAndAnUnseenBoundaryDoNotEstablishConfinement() {
        var open = new Shore(false, 15, null, true);
        var wide = HolePlan.pocket(open, PAD, HolePlan.WIDE);
        assertTrue(wide.room());
        assertFalse(HolePlan.enclosedShore(open, PAD, wide));

        var fog = new Shore(false, 5, new At(0, 0, 6), true);
        var uncertain = HolePlan.pocket(fog, PAD, HolePlan.WIDE);
        assertTrue(uncertain.doubt() && !uncertain.room());
        assertFalse(HolePlan.enclosedShore(fog, PAD, uncertain));

        // An unseen surface over visible water blocks a step without setting Pocket.doubt.
        var hiddenSurface = new Shore(false, 15, new At(0, 0, 6), true);
        var shortLook = HolePlan.pocket(hiddenSurface, PAD, HolePlan.WIDE);
        assertFalse(shortLook.doubt() || shortLook.room());
        assertFalse(HolePlan.enclosedShore(hiddenSurface, PAD, shortLook));
    }

    @Test void aSavedClimbCannotUseNewlyHiddenHeadroomOrAWetLanding() {
        var climb = new HolePlan.Step(Act.CLIMB, PAD.above(), LIP, List.of());
        assertTrue(HolePlan.dryStep(new Shore(false), climb));
        var hidden = new Shore(false, 5, LIP.above(), true);
        assertFalse(HolePlan.dryStep(hidden, climb));
        var wide = HolePlan.pocket(hidden, PAD, HolePlan.WIDE);
        assertTrue(HolePlan.enclosedShore(hidden, PAD, wide));
        assertNull(new HolePlan(hidden, 4, 0, -5, 7).dryExit(PAD, wide), "no speculative first rise");
        var water = new At(0, -1, 1);
        assertFalse(HolePlan.dryStep(new Shore(false), new HolePlan.Step(Act.DROP, PAD, water, List.of())));
    }

    @Test void aDryLaneBesideTheSameWaterNeedsNeitherAClimbNorASwim() {
        var shore = new Shore(true);
        assertTrue(HolePlan.pocket(shore, PAD).room());
        assertFalse(new HoleExit(null, null).stroll().beginStroll(shore, PAD, -5, 7, true));
        var walk = HolePlan.away(shore, PAD, -5, 7);
        assertFalse(walk.isEmpty());
        assertTrue(walk.getLast().to().x() > 3);
        for (var step : walk) {
            assertEquals(Act.WALK, step.act());
            assertTrue(step.cuts().isEmpty() && HolePlan.floor(shore, step.to()));
            assertEquals(Kind.OPEN, shore.kind(step.to()));
        }
    }

    @Test void aDeliberateCrossingClearsTheStalledApproachBeforeTheWiderLook() {
        var stay = new HoleWatch.Stay();
        for (int tick = 0; tick < 211; tick++) {
            stay.feet(PAD.x(), PAD.z(), tick);
            stay.job(true);
            stay.wish(tick);
        }
        assertTrue(stay.vain(211) && stay.futile(211));
        assertFalse(stay.pacing(211) || stay.balked(211));
        assertFalse(stay.crossing(211, false, false));
        assertTrue(stay.futile(211));
        assertTrue(stay.crossing(211, true, false));
        var exit = new HoleExit(null, null).stroll();
        assertTrue(HoleExit.dry(true, false, SwimPlan.MAX_AIR));
        assertFalse(exit.beginStroll(new Shore(false), PAD, -5, 7, HoleExit.dry(true, true, SwimPlan.MAX_AIR)));
        assertFalse(HoleExit.dry(false, false, SwimPlan.MAX_AIR));
        assertFalse(HoleExit.dry(true, false, SwimPlan.SAFE_FLOOR));
        stay.feet(0, 1, 212);
        assertFalse(stay.vain(212) || stay.futile(212) || stay.pacing(212));
    }
}
