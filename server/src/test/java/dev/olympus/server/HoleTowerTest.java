package dev.olympus.server;

import dev.olympus.server.HolePlan.Act;
import dev.olympus.server.HolePlan.At;
import dev.olympus.server.HolePlan.Kind;
import dev.olympus.server.HolePlan.Side;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HoleTowerTest {
    private static final At TOP = new At(0, 0, 0);

    // Synthetic observations from a single supported cell. The log described the
    // three open sides and east wall only at the last stop, never the full shaft.
    private record Perch(At feet, int eastHeight, Kind overEast) implements HolePlan.Ground {
        @Override public Kind kind(At pos) {
            int rise = pos.y() - feet.y();
            if (pos.x() == feet.x() && pos.z() == feet.z()) return rise < 0 ? Kind.FIRM : Kind.OPEN;
            // Once level with the lip, the positive control looks out across the dry bank.
            if (eastHeight == 1 && overEast == Kind.OPEN && pos.x() > feet.x()
                    && pos.x() <= feet.x() + 5 && Math.abs(pos.z() - feet.z()) <= 2)
                return rise < eastHeight ? Kind.FIRM : Kind.OPEN;
            if (eastHeight > 0 && pos.x() == feet.x() + 1 && pos.z() == feet.z())
                return rise < eastHeight ? Kind.FIRM : overEast;
            return Math.abs(pos.x() - feet.x()) + Math.abs(pos.z() - feet.z()) == 1 ? Kind.OPEN : Kind.UNKNOWN;
        }
        @Override public int cut(At pos) { return HolePlan.NEVER; }
        @Override public boolean gift(At pos) { return false; }
        @Override public boolean loose(At pos) { return false; }

        HolePlan.Plan plan(int supply) {
            var pocket = HolePlan.pocket(this, feet);
            assertEquals(1, pocket.cells().size());
            assertTrue(pocket.hole() && pocket.brink());
            return new HolePlan(this, supply, 0, 0, 0).find(feet, pocket);
        }
    }

    // Like HoleExit.think on a one-cell pocket, execute only the first move
    // and look again. Never turn a predicted landing into an observed one.
    private static void noTower(int eastHeight, Kind overEast) {
        var feet = TOP;
        int placed = 0, predictedExits = 0;
        while (placed < 25) {
            var plan = new Perch(feet, eastHeight, overEast).plan(25 - placed);
            if (plan == null) break;
            assertEquals(new HolePlan.Step(Act.PILLAR, feet, feet.above(), List.of()), plan.first());
            if (plan.open()) predictedExits++;
            feet = plan.first().to();
            placed++;
        }
        assertTrue(placed <= 1, "Repeated ascent without a ledge, placements=" + placed + " predicted exits=" + predictedExits);
    }

    @Test void exposedPillarHasNoHigherGround() {
        noTower(0, Kind.OPEN);
    }

    @Test void oneUncuttableFaceBeyondTheSearchHeightGivesNoExit() {
        noTower(HolePlan.RISE + 2, Kind.UNKNOWN);
    }

    @Test void theUnseenTopOfTheEastWallCannotKeepReceding() {
        noTower(3, Kind.UNKNOWN);
    }

    @Test void twoPaidStepsStillReachAVisibleLedgeBesideThreeDrops() {
        var feet = TOP;
        for (int height = 3; height >= 2; height--) {
            var plan = new Perch(feet, height, Kind.OPEN).plan(height - 1);
            assertNotNull(plan);
            assertTrue(plan.open());
            assertEquals(Act.PILLAR, plan.first().act());
            assertEquals(TOP.relative(Side.EAST).above(3), plan.steps().getLast().to());
            feet = plan.first().to();
        }
        var ledge = new Perch(feet, 1, Kind.OPEN);
        var bank = HolePlan.pocket(ledge, feet);
        assertTrue(bank.cells().contains(TOP.relative(Side.EAST).above(3)));
        assertTrue(bank.room());
    }
}
