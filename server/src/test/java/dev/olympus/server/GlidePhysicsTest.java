package dev.olympus.server;

import dev.olympus.server.GlidePhysics.State;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class GlidePhysicsTest {
    private static State settle(float pitch, boolean rocket) {
        var s = new State(0, 200, 0, 0, 0, 0.8, 0);
        for (int i = 0; i < 600; i++) s = rocket ? GlidePhysics.step(s, 0, pitch, true) : GlidePhysics.step(s, 0, pitch, false);
        return s;
    }

    @Test void levelGlideSettlesNearTenToOne() {
        var s = settle(0, false);
        assertEquals(1.51, s.horizontal(), 0.03);
        assertEquals(-0.149, s.vy(), 0.01);
        assertTrue(s.horizontal() / -s.vy() > 9.5);
        // The sink stays slow, so the fall distance keeps resetting to one block: a touchdown costs nothing.
        assertTrue(s.fall() < 1.2);
        assertEquals(0, GlidePhysics.landingDamage(s.fall()));
    }

    @Test void raisedViewFliesSlowWithAGentleSink() {
        var s = settle(-20, false);
        assertTrue(s.horizontal() < 0.45 && s.horizontal() > 0.3, "speed " + s.horizontal());
        assertTrue(s.vy() > -0.1, "sink " + s.vy());
    }

    @Test void steepDivesBuildFallDistance() {
        var s = new State(0, 300, 0, 0, 0, 0.5, 0);
        for (int i = 0; i < 80; i++) s = GlidePhysics.step(s, 0, 60, false);
        assertTrue(s.vy() < -GlidePhysics.SAFE_SINK);
        assertTrue(GlidePhysics.landingDamage(s.fall()) > 0);
    }

    @Test void rocketsPushTowardOnePointFiveAlongTheView() {
        var s = new State(0, 200, 0, 0, 0, 0.2, 0);
        for (int i = 0; i < 16; i++) s = GlidePhysics.step(s, 0, 0, true);
        assertEquals(1.67, s.horizontal(), 0.1);
        var climb = new State(0, 200, 0, 0, 0, 0.5, 0);
        double start = climb.y();
        for (int i = 0; i < 16; i++) climb = GlidePhysics.step(climb, 0, -45, true);
        assertTrue(climb.y() - start > 15, "climb " + (climb.y() - start));
    }

    @Test void yawFollowsTheVanillaConvention() {
        assertEquals(0, GlidePhysics.yaw(0, 1), 1e-4);
        assertEquals(90, GlidePhysics.yaw(-1, 0), 1e-4);
        assertEquals(-90, GlidePhysics.yaw(1, 0), 1e-4);
        assertEquals(-1, GlidePhysics.lookX(90, 0), 1e-6);
        assertEquals(1, GlidePhysics.lookY(-90), 1e-6);
    }

    @Test void damageThresholds() {
        assertEquals(0, GlidePhysics.landingDamage(3.0));
        assertEquals(1, GlidePhysics.landingDamage(4.0));
        assertEquals(0, GlidePhysics.wallDamage(1.2, 0.95));
        assertTrue(GlidePhysics.wallDamage(1.5, 0) > 0);
    }

    @Test void elytraTimeCountsWholeTwentyTickSteps() {
        // A fresh elytra: 432 durability, refuses to open at one point left.
        assertEquals(19 + 430 * 20, GlidePhysics.ticksLeft(432, 0, 0));
        assertEquals(0, GlidePhysics.ticksLeft(432, 431, 0));
        assertEquals(20, GlidePhysics.ticksLeft(432, 430, 19));
        assertEquals(1, GlidePhysics.ticksLeft(432, 430, 18));
    }
}
