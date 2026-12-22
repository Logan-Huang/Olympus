package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FootworkTest {
    private static final double ZOMBIE = 0.117, SPIDER = 0.2, REACH = 1.43;

    private static Footwork.Foe zombie(double x, double z) { return new Footwork.Foe(x, z, REACH, ZOMBIE, 3); }

    private static double[] open() {
        var room = new double[Footwork.HEADINGS];
        Arrays.fill(room, 3.6);
        return room;
    }

    private static double[] solid() {
        var brink = new double[Footwork.HEADINGS];
        Arrays.fill(brink, Footwork.OPEN);
        return brink;
    }

    private static Footwork.Step step(List<Footwork.Foe> foes, double[] room) {
        return Footwork.choose(foes, room, solid(), 14, 0, 0, -1, false);
    }

    @Test void backsAwayFromTheMiddleOfAPack() {
        var step = step(List.of(zombie(-0.8, 2), zombie(0, 2.2), zombie(0.8, 2)), open());
        assertFalse(step.stand());
        assertTrue(Footwork.z(step.heading()) < -0.9, "straight back");
        assertEquals(0, step.hurt(), 1e-9);
        assertTrue(step.clearance() > 1);
    }

    @Test void slipsOutBetweenTwoSides() {
        var step = step(List.of(zombie(0, 2.2), zombie(0, -2.2)), open());
        assertFalse(step.stand());
        assertTrue(Math.abs(Footwork.x(step.heading())) > 0.9, "sideways, not into the other one");
    }

    @Test void turnsAlongAnEdge() {
        var room = open();
        // A drop right behind: headings with a backward part are closed.
        for (int i = 0; i < room.length; i++) if (Footwork.z(i) < -0.1) room[i] = 0;
        var step = step(List.of(zombie(0, 2)), room);
        assertFalse(step.stand());
        assertTrue(Footwork.z(step.heading()) > -0.1);
        assertTrue(Math.abs(Footwork.x(step.heading())) > 0.7);
    }

    @Test void keepsAwayFromADropBehind() {
        // Three blocks of ground behind, then nothing. With a wall there the way back is as good as any.
        var room = open();
        var brink = solid();
        for (int i = 0; i < room.length; i++) if (Footwork.z(i) < -0.7) {
            room[i] = 2.6;
            brink[i] = 3 / -Footwork.z(i);
        }
        var foes = List.of(zombie(0, 2.2));
        var walled = Footwork.choose(foes, room, solid(), 14, 0, 0, -1, false);
        var edge = Footwork.choose(foes, room, brink, 14, 0, 0, -1, false);
        assertTrue(Footwork.z(walled.heading()) < -0.7, "back");
        assertTrue(Footwork.z(edge.heading()) > Footwork.z(walled.heading()), "along the edge");
        assertEquals(0, edge.hurt(), 1e-9);
    }

    @Test void standsWhenNobodyIsNear() {
        assertTrue(step(List.of(zombie(0, 9)), new double[Footwork.HEADINGS]).stand());
        assertTrue(step(List.of(zombie(0, 1.5)), new double[Footwork.HEADINGS]).hurt() > 0, "boxed in: a hit is coming");
    }

    @Test void thePullOnlyBendsASafeStep() {
        var foes = List.of(zombie(0, 2.4));
        var bent = Footwork.choose(foes, open(), solid(), 12, 1.5, 0, -1, false);
        assertTrue(Footwork.x(bent.heading()) > 0.3, "curves toward the pull");
        assertEquals(0, bent.hurt(), 1e-9);
        var firm = Footwork.choose(foes, open(), solid(), 12, 0, 1.5, -1, false);
        assertTrue(Footwork.z(firm.heading()) < 0.5, "but never through the mob");
        assertEquals(0, firm.hurt(), 1e-9);
    }

    @Test void aSprintOutrunsWhatAWalkCannot() {
        var vindicator = List.of(new Footwork.Foe(0, 3.5, REACH, 0.27, 13));
        var walk = Footwork.choose(vindicator, open(), solid(), 16, 0, 0, -1, false);
        assertFalse(walk.run());
        var spider = Footwork.choose(List.of(new Footwork.Foe(0, 2.6, 1.83, SPIDER, 2)), open(), solid(), 12, 0, 0, -1, true);
        assertFalse(spider.run(), "no need to turn the back on a spider");
    }

    @Test void anArrowDueCostsLeastAcrossItsLine() {
        var toll = Footwork.toll(List.of(new ArcherRules.Line(new ArcherRules.Heading(0, 1), 9)), 4);
        assertEquals(4, toll[Footwork.HEADINGS], 1e-9, "standing still");
        assertEquals(4, toll[0], 1e-9, "straight at the archer");
        assertTrue(toll[Footwork.HEADINGS / 4] < 1, "straight across");
    }

    @Test void aFighterBetweenAZombieAndAnArrowStepsOutOfBoth() {
        var toll = Footwork.toll(List.of(new ArcherRules.Line(new ArcherRules.Heading(0, 1), 9)), 4);
        var step = Footwork.choose(List.of(zombie(1.5, 1.5)), open(), solid(), 10, 0, 0, -1, toll, List.of());
        assertTrue(Footwork.x(step.heading()) < -0.5, "away from the zombie, across the line");
        assertEquals(0, step.hurt(), 1e-9);
    }

    @Test void aRunnerPicksTheOpenSide() {
        // A bank straight behind, open ground to the left.
        var room = open();
        for (int i = 0; i < room.length; i++) if (Footwork.z(i) < -0.3 && Footwork.x(i) > -0.5) room[i] = 0.5;
        var step = Footwork.away(List.of(zombie(0, 2.5), zombie(0.5, 4)), room, solid(), 0, 0, -1);
        assertTrue(step.run());
        assertTrue(Footwork.x(step.heading()) < -0.4);
        assertEquals(0, step.hurt(), 1e-9);
    }

    @Test void walkingGainsOnAZombie() {
        double gained = Footwork.travelled(13, false) - 13 * ZOMBIE;
        assertTrue(gained > 0.9, "one recharge of a sword");
        assertEquals(0, Footwork.travelled(3, true), 1e-9);
        assertTrue(Footwork.travelled(40, true) > Footwork.travelled(40, false));
    }
}
