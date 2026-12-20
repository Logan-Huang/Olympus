package dev.olympus.server;

import dev.olympus.server.GlidePhysics.State;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** Closed-loop flights with the vanilla glide model, a rate-limited view and random rocket lifetimes. */
final class FlightPlanTest {
    private record Flight(int ticks, double miss, int damage, int rockets, boolean struck, double speed, double sink,
                          State touchdown) {}

    private static Flight fly(FlightPlan.Ground terrain, State start, double sx, double sz, boolean rockets,
                              FlightPlan.Mode mode) {
        var s = start;
        float yaw = GlidePhysics.yaw(sx - s.x(), sz - s.z()), pitch = 0;
        int left = 0, since = 100, used = 0;
        var random = new Random(7);
        double siteY = terrain.top((int) Math.floor(sx), (int) Math.floor(sz));
        double cruise = Math.max(siteY, start.y()) + FlightPlan.CRUISE_CLEARANCE;
        for (int tick = 0; tick < 6000; tick++) {
            float bearing = GlidePhysics.yaw(sx - s.x(), sz - s.z());
            var situation = new FlightPlan.Situation(s, yaw, pitch, sx, siteY, sz, cruise, Math.max(0, Math.min(left, GlidePhysics.ROCKET_MIN_TICKS - since)),
                    rockets && left <= 0 && since > GlidePhysics.ROCKET_MIN_TICKS, mode);
            var choice = FlightPlan.choose(situation, terrain, bearing, bearing + 30, bearing - 30, bearing + 60, bearing - 60);
            if (choice.rocket()) {
                left = GlidePhysics.ROCKET_MIN_TICKS + random.nextInt(6) + random.nextInt(7);
                used++;
                since = 0;
            }
            yaw = Heading.turn(yaw, choice.yaw(), FlightPlan.YAW_RATE);
            pitch += Math.clamp(choice.pitch() - pitch, -FlightPlan.PITCH_RATE, FlightPlan.PITCH_RATE);
            var before = s;
            s = GlidePhysics.step(s, yaw, pitch, left > 0);
            left--;
            since++;
            double top = terrain.top((int) Math.floor(s.x()), (int) Math.floor(s.z()));
            if (s.y() <= top) {
                boolean struck = top > before.y() + 0.01;
                return new Flight(tick, Math.hypot(sx - s.x(), sz - s.z()), GlidePhysics.landingDamage(s.fall()), used,
                        struck, s.horizontal(), s.vy(), s);
            }
        }
        return fail("no touchdown");
    }

    private static Flight fail(String why) {
        throw new AssertionError(why);
    }

    private static void landsSoftly(Flight flight, double within, int maxRockets) {
        assertEquals(0, flight.damage(), "fall damage " + flight);
        assertFalse(flight.struck(), "struck terrain " + flight);
        assertTrue(flight.miss() <= within, "missed " + flight);
        assertTrue(flight.rockets() <= maxRockets, "rockets " + flight);
        assertTrue(flight.sink() > -GlidePhysics.SAFE_SINK, "sink " + flight);
    }

    @Test void rocketTakeoffFromFlatGroundLandsOnAFarPad() {
        FlightPlan.Ground flat = (x, z) -> 64;
        var flight = fly(flat, new State(0.5, 72, 0.5, 0, 0.6, 0.3, 0), 0.5, 320.5, true, FlightPlan.Mode.CRUISE);
        landsSoftly(flight, 2.5, 5);
        assertTrue(flight.ticks() < 420, "slow " + flight);
    }

    @Test void towerGlideNeedsNoRockets() {
        FlightPlan.Ground flat = (x, z) -> 64;
        var flight = fly(flat, new State(0.5, 124, 0.5, 0, -0.2, 0.2, 0), 0.5, 160.5, false, FlightPlan.Mode.CRUISE);
        landsSoftly(flight, 2.5, 0);
    }

    @Test void climbsOverARidgeInThePath() {
        FlightPlan.Ground ridge = (x, z) -> z > 120 && z < 140 ? 100 : 64;
        var flight = fly(ridge, new State(0.5, 72, 0.5, 0, 0.6, 0.3, 0), 0.5, 320.5, true, FlightPlan.Mode.CRUISE);
        landsSoftly(flight, 2.5, 7);
    }

    @Test void rollingHillsAndAWallBehindThePad() {
        FlightPlan.Ground hills = (x, z) -> 64 + 12 * Math.sin(z / 37.0) * Math.cos(x / 23.0);
        double pad = Math.floor(hills.top(0, 300));
        FlightPlan.Ground site = (x, z) -> Math.abs(x) <= 3 && Math.abs(z - 300) <= 3 ? pad : hills.top(x, z);
        landsSoftly(fly(site, new State(0.5, 72, 0.5, 0, 0.6, 0.3, 0), 0.5, 300.5, true, FlightPlan.Mode.CRUISE), 2.5, 6);
        FlightPlan.Ground wall = (x, z) -> z > 330 && z < 336 ? 90 : 64;
        landsSoftly(fly(wall, new State(0.5, 72, 0.5, 0, 0.6, 0.3, 0), 0.5, 320.5, true, FlightPlan.Mode.CRUISE), 2.5, 5);
    }

    @Test void touchdownSlideStopsShortOfAFenceBeyondThePad() {
        // A fence a cell and a half past the pad centre, square across the approach. The body slides on after
        // touchdown and must come to rest with its front clear of the fence column.
        FlightPlan.Ground fenced = (x, z) -> z == 322 && Math.abs(x) <= 4 ? 65.5 : 64;
        var flight = fly(fenced, new State(0.5, 72, 0.5, 0, 0.6, 0.3, 0), 0.5, 320.5, true, FlightPlan.Mode.CRUISE);
        landsSoftly(flight, 2.5, 5);
        var at = flight.touchdown();
        double front = at.z() + Math.max(0, at.vz()) * FlightPlan.SLIDE + FlightPlan.HALF_WIDTH;
        assertTrue(front < 322, "slid into the fence " + flight + " front=" + front);
    }

    @Test void footprintAndRolloutCoverTheWholeBody() {
        FlightPlan.Ground post = (x, z) -> x == 3 && z == 0 ? 65.5 : 64;
        assertEquals(65.5, FlightPlan.footprint(post, 2.8, 0.5));
        assertEquals(64, FlightPlan.footprint(post, 2.6, 0.5));
        assertTrue(FlightPlan.clearRollout(post, 0.5, 0.5, 1.5, 0.5, 64));
        assertFalse(FlightPlan.clearRollout(post, 1.5, 0.5, 2.9, 0.5, 64));
        FlightPlan.Ground drop = (x, z) -> x >= 3 ? 60 : 64;
        assertFalse(FlightPlan.clearRollout(drop, 1.5, 0.5, 2.9, 0.5, 64));
        FlightPlan.Ground unseen = (x, z) -> x >= 3 ? Double.NaN : 64;
        assertTrue(FlightPlan.clearRollout(unseen, 1.5, 0.5, 2.9, 0.5, 64));
        assertTrue(Double.isNaN(FlightPlan.footprint((x, z) -> Double.NaN, 0.5, 0.5)));
    }

    @Test void arrivingHighAndCloseStillTouchesDownGently() {
        FlightPlan.Ground flat = (x, z) -> 64;
        landsSoftly(fly(flat, new State(0.5, 90, 0.5, 0, 0, 1.4, 0), 0.5, 20.5, false, FlightPlan.Mode.CRUISE), 2.5, 0);
        landsSoftly(fly(flat, new State(0.5, 80, 0.5, 0, 0, 1.0, 0), 0.5, 40.5, false, FlightPlan.Mode.CRUISE), 2.5, 0);
    }

    @Test void forcedLandingUsesNoRocketsOverOpenGround() {
        FlightPlan.Ground flat = (x, z) -> 64;
        var flight = fly(flat, new State(0.5, 110, 0.5, 0, -0.1, 1.5, 0), 0.5, 60.5, true, FlightPlan.Mode.LAND_NOW);
        landsSoftly(flight, 3, 0);
    }

    @Test void rocketChoiceIsBoundedPerTick() {
        // 5 headings x 13 pitches x 48 ticks, twice: well under a millisecond of arithmetic per decision.
        FlightPlan.Ground flat = (x, z) -> 64;
        var situation = new FlightPlan.Situation(new State(0, 80, 0, 0, 0, 1.4, 0), 0, 0, 0, 64, 300, 110, 0, true,
                FlightPlan.Mode.CRUISE);
        long begin = System.nanoTime();
        for (int i = 0; i < 200; i++) FlightPlan.choose(situation, flat, 0, 30, -30, 60, -60);
        double each = (System.nanoTime() - begin) / 200.0 / 1e6;
        assertTrue(each < 5, "ms per decision " + each);
    }

    @Test void budgetsForDurabilityAndRockets() {
        assertTrue(FlightPlan.landEarly(200, 300, 30));
        assertFalse(FlightPlan.landEarly(8000, 300, 30));
        assertEquals(4, FlightPlan.rocketsFor(320));
        assertTrue(FlightPlan.profile(0, 40) <= 0);
        assertEquals(40, FlightPlan.profile(2000, 40));
        assertEquals(FlightPlan.SLOW, FlightPlan.speed(10));
        assertEquals(FlightPlan.FAST, FlightPlan.speed(500));
    }
}
