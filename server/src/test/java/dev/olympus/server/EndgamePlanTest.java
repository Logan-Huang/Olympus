package dev.olympus.server;

import dev.olympus.server.EndgamePlan.Fitness;
import dev.olympus.server.EndgamePlan.Pack;
import dev.olympus.server.EndgamePlan.Step;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EndgamePlanTest {
    private static Pack pack(int eyes, int pearls, int rods, int powder, boolean portal, boolean room) {
        return new Pack(eyes, pearls, rods, powder, portal, room);
    }

    @Test void thePackDecidesTheNextStep() {
        assertEquals(Step.PORTAL, EndgamePlan.next(pack(0, 0, 0, 0, false, false)));
        assertEquals(Step.RODS, EndgamePlan.next(pack(0, 0, 0, 0, true, false)));
        assertEquals(Step.RODS, EndgamePlan.next(pack(0, 0, 5, 1, true, false)));
        assertEquals(Step.PEARLS, EndgamePlan.next(pack(0, 0, 6, 0, true, false)));
        // Rods already in hand no longer need a portal.
        assertEquals(Step.PEARLS, EndgamePlan.next(pack(0, 4, 7, 0, false, false)));
        assertEquals(Step.EYES, EndgamePlan.next(pack(0, 12, 6, 0, false, false)));
        assertEquals(Step.EYES, EndgamePlan.next(pack(5, 7, 0, 7, false, false)));
        assertEquals(Step.STRONGHOLD, EndgamePlan.next(pack(12, 0, 0, 0, false, false)));
        assertEquals(Step.ENTER, EndgamePlan.next(pack(12, 0, 0, 0, false, true)));
        // A seen room does not replace missing eyes.
        assertEquals(Step.PORTAL, EndgamePlan.next(pack(3, 0, 0, 0, false, true)));
    }

    @Test void doingEachStepAlwaysReachesTheEnd() {
        int eyes = 0, pearls = 0, rods = 0, steps = 0;
        boolean portal = false, room = false;
        for (; steps < 20; steps++) {
            var pack = pack(eyes, pearls, rods, 0, portal, room);
            var step = EndgamePlan.next(pack);
            if (step == Step.ENTER) break;
            switch (step) {
                case PORTAL -> portal = true;
                case RODS -> rods += EndgamePlan.rods(pack);
                case PEARLS -> pearls += EndgamePlan.pearls(pack);
                case EYES -> {
                    int made = EndgamePlan.craft(pack);
                    assertTrue(made > 0);
                    eyes += made;
                    pearls -= made;
                    rods -= Math.ceilDiv(made, 2);
                }
                case STRONGHOLD -> room = true;
                default -> fail();
            }
        }
        assertEquals(5, steps);
        assertEquals(EndgamePlan.EYES + EndgamePlan.SPARE, eyes);
    }

    @Test void anOrderedPortalNeedsAHealthyBuilderNotAFullKit() {
        long morning = 24000L * 7 + 1000, dusk = 24000L * 7 + 12000;
        assertNull(EndgamePlan.ready(new Fitness(20, 20, 4, 0, false, false, false, 12, false), morning));
        assertNotNull(EndgamePlan.ready(new Fitness(20, 20, 4, 0, false, false, false, 12, false), dusk));
        for (var weak : new Fitness[]{new Fitness(12, 20, 4, 4, true, true, true, 12, true),
                new Fitness(20, 9, 4, 4, true, true, true, 12, true), new Fitness(20, 20, 0, 4, true, true, true, 12, true),
                new Fitness(20, 20, 4, 4, true, true, true, 1, true)})
            assertNotNull(EndgamePlan.ready(weak, morning), weak.toString());
    }

    @Test void nobodySetsOutUnaskedUnready() {
        var fit = new Fitness(20, 20, 8, 4, true, true, true, 12, true);
        long morning = 24000L * 7 + 1000, dusk = 24000L * 7 + 12000;
        assertNull(EndgamePlan.hold(Step.PORTAL, fit, morning));
        assertNull(EndgamePlan.hold(Step.RODS, fit, morning));
        assertNull(EndgamePlan.hold(Step.EYES, fit, dusk));
        assertNull(EndgamePlan.hold(Step.PEARLS, fit, dusk));
        assertNotNull(EndgamePlan.hold(Step.PEARLS, fit, morning));
        assertNotNull(EndgamePlan.hold(Step.RODS, fit, dusk));
        assertNotNull(EndgamePlan.hold(Step.STRONGHOLD, fit, morning));
        assertNotNull(EndgamePlan.hold(Step.ENTER, fit, morning));
        for (var weak : new Fitness[]{new Fitness(17, 20, 8, 4, true, true, true, 12, true),
                new Fitness(20, 13, 8, 4, true, true, true, 12, true), new Fitness(20, 20, 3, 4, true, true, true, 12, true),
                new Fitness(20, 20, 8, 3, true, true, true, 12, true), new Fitness(20, 20, 8, 4, false, true, true, 12, true),
                new Fitness(20, 20, 8, 4, true, false, true, 12, true), new Fitness(20, 20, 8, 4, true, true, true, 5, true),
                new Fitness(20, 20, 8, 4, true, true, true, 12, false)})
            assertNotNull(EndgamePlan.hold(Step.RODS, weak, morning), weak.toString());
        // Building the portal is not a fight. It does need the pick.
        assertNull(EndgamePlan.hold(Step.PORTAL, new Fitness(20, 20, 8, 4, true, false, true, 12, false), morning));
        assertNotNull(EndgamePlan.hold(Step.PORTAL, new Fitness(20, 20, 8, 4, true, true, false, 12, true), morning));
        for (var step : Step.values()) assertFalse(EndgamePlan.title(step).isBlank());
    }

    @Test void eyesAlreadyInTheFramesAreNotFetchedAgain() {
        // Five frames still empty and seven eyes left in the pack: straight back to the frames.
        assertEquals(Step.ENTER, EndgamePlan.next(new EndgamePlan.Pack(7, 0, 0, 0, false, true, 5)));
        assertEquals(Step.ENTER, EndgamePlan.next(new EndgamePlan.Pack(0, 0, 0, 0, false, true, 0)));
        assertEquals(Step.PEARLS, EndgamePlan.next(new EndgamePlan.Pack(3, 0, 1, 0, true, true, 5)));
        assertEquals(2, EndgamePlan.rods(new EndgamePlan.Pack(3, 0, 0, 0, true, true, 5)));
        assertEquals(4, EndgamePlan.pearls(new EndgamePlan.Pack(3, 0, 1, 0, true, true, 5)));
    }
}
