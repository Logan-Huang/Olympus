package dev.olympus.server;

import dev.olympus.server.ArcherRules.Heading;
import dev.olympus.server.ArcherRules.Line;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ArcherPassTest {
    @Test void observedCoverAtBothRangeCrossingsKeepsOnlyTheWalkBearing() {
        var walk = new Walk(new BlockPos(216, -51, 180), 8).timberReturn(new BlockPos(216, -51, 216), null);
        var pass = new CombatPlan.ArcherPass<Skill>();
        // sixArcherPass. Both plan ticks coincide with the cover scan (clock % 6 == 1).
        var first = Combat.Duty.forTick(walk, true, true, true);
        assertNull(first.selection());
        first.exposed(pass, 2, 85, new Vec3(.000002796409, 0, -.117859068517));
        var second = Combat.Duty.forTick(walk, true, true, true);
        assertNull(second.selection());
        second.exposed(pass, 2, 301, new Vec3(.037116006772, 0, -.111862243244));

        // Age 267, the first arrow due. The following tick already holds a committed course.
        var out = new Heading(-.97973303699488, -.2003077038478284);
        var last = new Heading(-.9804464684393777, -.19678598152498683);
        var toward = new Heading(-out.x(), -out.z());
        // The exact gap four ticks after the crossing was not logged. Check both
        // the crossing distance and nearby distances giving the same top-ranked heading.
        for (double gap : new double[]{15.86457, 16, 16.5}) {
            var line = new Line(toward, gap);
            var due = List.of(line);
            var ranked = ArcherRules.headings(due, out, 2, last);
            int alternate = pass.side(301, 2, out, last, due, ranked);
            assertEquals(1, alternate);
            assertEquals(.5511369384968643, ranked.getFirst().z(), 1e-9);
            assertEquals(-.8344148099262763, ranked.get(alternate).z(), 1e-9);
            assertEquals(ranked.getFirst().dot(out), ranked.get(alternate).dot(out), 1e-9);
            assertEquals(line.cleared(ranked.getFirst()), line.cleared(ranked.get(alternate)), 1e-9);
            assertEquals(0, pass.side(301, 2, out, ranked.getFirst(), due, ranked));
        }
    }

    @Test void ordinarySelectionStillRequiresUninterruptedWorkWithoutCover() {
        var walk = new Walk(BlockPos.ZERO, 8);
        assertSame(walk, Combat.Duty.forTick(walk, true, false, false).selection());
        assertSame(Combat.Duty.NONE, Combat.Duty.forTick(walk, true, true, false));
        assertSame(Combat.Duty.NONE, Combat.Duty.forTick(walk, false, true, true));
        assertSame(Combat.Duty.NONE, Combat.Duty.forTick(walk, false, false, false));
        assertSame(Combat.Duty.NONE, Combat.Duty.forTick(null, true, true, true));
    }

    // Second encounter in ArcherBoundaryProbe. The bearing is from the preceding walk samples.
    // A slight southward drift is illustrative, since the old course isn't in the receipt.
    private static final double OUT = Math.atan2(191.57677 - 194.39197, 212.82517 - 228.43796);
    private static final Heading AWAY = heading(OUT), LAST = heading(OUT - .015);
    private static final Heading TRAVEL = heading(Math.atan2(191.57677 - 204.48389, 212.82517 - 208.54236));
    private static final Line BOW = new Line(heading(OUT + Math.PI), 15.86457);
    private static final List<Line> DUE = List.of(BOW);
    private static final List<Heading> RANKED = ArcherRules.headings(DUE, AWAY, 2, LAST);
    private final CombatPlan.ArcherPass<Object> pass = new CombatPlan.ArcherPass<>();
    private final Object worker = new Object();

    private static Heading heading(double angle) { return new Heading(Math.cos(angle), Math.sin(angle)); }

    private int choose(int now, Object job, int shooter, double speed) {
        pass.begin(job, shooter, now, TRAVEL.x() * speed, TRAVEL.z() * speed);
        return pass.side(now, shooter, AWAY, LAST, DUE, RANKED);
    }

    @Test void secondPassKeepsClearanceAndSeparationWhileGainingGroundOnTheWalk() {
        assertEquals(0, choose(47, worker, 2, .12));
        int mirror = choose(263, worker, 2, .12);
        assertTrue(mirror > 0 && mirror < 7);
        var original = RANKED.getFirst();
        var other = RANKED.get(mirror);
        assertTrue(original.dot(TRAVEL) < 0 && other.dot(TRAVEL) > 0);
        assertEquals(original.dot(AWAY), other.dot(AWAY), 1e-9);
        assertEquals(BOW.cleared(original), BOW.cleared(other), 1e-9);
        assertTrue(other.dot(LAST) > 0);
    }

    @Test void freshShooterChangedWorkNoMovementOrStaleRunKeepsOriginalOrder() {
        assertEquals(0, choose(47, worker, 2, .12));
        assertEquals(0, choose(263, worker, 3, .12));
        assertEquals(0, choose(487, new Object(), 3, .12));
        assertEquals(0, choose(715, worker, 3, .12));
        assertEquals(0, choose(883, worker, 3, 0));
        assertEquals(0, choose(1200, worker, 3, .12));
    }

    @Test void noSwitchForOtherShotsCommittedDodgeOrReducedClearance() {
        choose(47, worker, 2, .12);
        assertTrue(choose(263, worker, 2, .12) > 0);
        assertEquals(0, pass.side(263, 3, AWAY, LAST, DUE, RANKED));
        assertEquals(0, pass.side(264, 2, AWAY, LAST, DUE, RANKED));
        assertEquals(0, pass.side(263, 2, AWAY, LAST, List.of(), RANKED));
        assertEquals(0, pass.side(263, 2, AWAY, LAST, List.of(BOW, BOW), RANKED));
        assertEquals(0, pass.side(263, 2, AWAY, RANKED.getFirst(), DUE, RANKED));
        var oblique = new Line(heading(OUT + Math.PI + Math.PI / 4), 15);
        assertEquals(0, pass.side(263, 2, AWAY, LAST, List.of(oblique), RANKED));
        assertEquals(0, pass.side(263, 2, AWAY, LAST, DUE, List.of(AWAY, TRAVEL)));
    }
}
