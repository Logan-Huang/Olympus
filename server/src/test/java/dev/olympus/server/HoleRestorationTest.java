package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HoleRestorationTest {
    private static final At TREAD = new At(0, 0, 0), NEXT = new At(0, 0, 1);
    private static final BlockPos FIRST = new BlockPos(0, 0, 4), SECOND = FIRST.south();
    private static final At CAP = new At(0, 0, 6), BEYOND = new At(0, 0, 7);

    // Only the support just beyond the grass is missing from the eight-column view.
    private static final class Spur implements HolePlan.Ground {
        private final Map<At, Kind> changed = new java.util.HashMap<>();
        private boolean permitted = true;

        @Override public Kind kind(At at) {
            if (changed.containsKey(at)) return changed.get(at);
            if (at.x() != 0 || at.z() < -1 || at.y() > 0) return Kind.OPEN;
            if (at.z() > CAP.z()) return Kind.UNKNOWN;
            if (at.z() == -1) return at.y() < -1 ? Kind.FIRM : Kind.OPEN;
            return at.y() < 0 || at.equals(CAP) ? Kind.FIRM : Kind.OPEN;
        }

        @Override public int cut(At at) { return at.equals(CAP) ? 20 : HolePlan.NEVER; }
        @Override public boolean gift(At at) { return false; }
        @Override public boolean loose(At at) { return false; }
        @Override public boolean place(At at) { return permitted; }
        HolePlan.Plan ordinary() {
            var planner = new HolePlan(this, 6, 0, 0, -1);
            return planner.find(TREAD, HolePlan.pocket(this, TREAD));
        }

        HolePlan.Step restore(HoleExit way, int stock, HolePlan.Plan plan) {
            var planner = way.planner(this, stock, 0, 0, -1, true);
            return way.restore(planner, this, HolePlan.pocket(this, TREAD), plan);
        }
    }

    private static HoleWatch.Rounds firstRescue() {
        var rounds = new HoleWatch.Rounds();
        rounds.begins(0, -1, -1, 0);
        rounds.finish(true, FIRST, HoleSight.pos(TREAD));
        rounds.begins(0, 0, 0, 210);
        return rounds;
    }

    private static HoleExit thirdRescue() {
        var rounds = firstRescue();
        rounds.finish(true, SECOND, SECOND);
        rounds.begins(0, 0, 0, 335);
        return prepare(rounds, true);
    }

    private static HoleExit prepare(HoleWatch.Rounds rounds, boolean held) {
        return rounds.prepare(new HoleExit(null, null), Map.of(), held, HolePlan.WIDE);
    }

    @Test void repeatedLevelCutsTowardsAnUnseenLipPreferOneReversiblePaidRise() {
        var spur = new Spur();
        var plan = spur.ordinary();
        assertEquals(8, HolePlan.pocket(spur, TREAD).cells().size());
        assertTrue(plan.open());
        assertEquals(new HolePlan.Step(Act.WALK, TREAD, NEXT, List.of()), plan.first());
        assertEquals(new HolePlan.Step(Act.WALK, HoleSight.at(SECOND), CAP, List.of(CAP)), plan.steps().get(5));
        assertEquals(new HolePlan.Step(Act.CLIMB, CAP, BEYOND.above(), List.of()), plan.steps().getLast());
        assertEquals(new HolePlan.Step(Act.PILLAR, TREAD, TREAD.above(), List.of()), spur.restore(thirdRescue(), 1, plan));
        assertNull(spur.restore(thirdRescue(), 0, plan));
        spur.permitted = false;
        assertNull(spur.restore(thirdRescue(), 6, plan));
    }

    @Test void noSubstitutionForKnownGroundOrAnUnsafeOrIsolatedRise() {
        var spur = new Spur();
        var plan = spur.ordinary();
        spur.changed.put(BEYOND, Kind.FIRM);
        assertNull(spur.restore(thirdRescue(), 6, plan));
        var known = spur.ordinary();
        assertEquals(9, HolePlan.pocket(spur, TREAD).cells().size());
        assertEquals(Act.PILLAR, known.first().act());
        assertNull(spur.restore(thirdRescue(), 6, known));
        for (var cell : List.of(TREAD.below(), TREAD.above(), TREAD.above(2), NEXT.below(), NEXT.above(2))) {
            spur.changed.clear();
            spur.changed.put(cell, Kind.UNKNOWN);
            assertNull(spur.restore(thirdRescue(), 6, plan), cell.toString());
        }
        spur.changed.clear();
        spur.changed.put(NEXT, Kind.WET);
        assertNull(spur.restore(thirdRescue(), 6, plan));
    }

    private static void unchanged(HoleWatch.Rounds rounds, boolean held, int now) {
        var spur = new Spur();
        rounds.begins(0, 0, 0, now);
        assertNull(spur.restore(prepare(rounds, held), 6, spur.ordinary()));
    }

    @Test void aFailedOrInterruptedRescueDoesNotConfirmAnExtension() {
        unchanged(firstRescue(), true, 335);
        var failed = firstRescue();
        failed.finish(true, null);
        unchanged(failed, true, 335);
        var walked = firstRescue();
        walked.finish(true, SECOND);
        unchanged(walked, true, 335);
        for (var landing : List.of(FIRST, FIRST.east())) {
            var elsewhere = firstRescue();
            elsewhere.finish(true, landing, landing);
            unchanged(elsewhere, true, 335);
        }
    }

    @Test void onlyTheImmediateThirdHeldRescueMayRestore() {
        var expired = firstRescue();
        expired.finish(true, SECOND, SECOND);
        unchanged(expired, true, 210 + HoleWatch.Rounds.SOON);
        var rounds = firstRescue();
        rounds.finish(true, SECOND, SECOND);
        unchanged(rounds, false, 335);
        unchanged(rounds, true, 350);
        assertEquals(3, rounds.count);
    }
}
