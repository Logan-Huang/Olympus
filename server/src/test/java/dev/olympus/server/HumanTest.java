package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import static dev.olympus.server.NightPlan.Activity;
import static dev.olympus.server.NightPlan.Census;
import static dev.olympus.server.NightPlan.Reason;
import static org.junit.jupiter.api.Assertions.*;

/** Habits, eased looking, chat wording and the evening routine. Pure logic, no server. */
final class HumanTest {
    private static final Activity IDLE = new Activity(false, false, false, false, false, false, false, false);

    @Test void habitsAreStablePerIdentityAndInRange() {
        var seen = new HashSet<Persona>();
        for (var slot : List.of("Atlas", "Athena", "Apollo", "Hephaestus", "Hades", "Demeter", "Artemis", "Ares",
                "Hermes", "Poseidon", "Iris", "Daedalus", "Persephone", "Orion", "Hestia")) {
            var agent = new Agent(slot, slot);
            var persona = Persona.of(agent);
            assertEquals(persona, Persona.of(new Agent(slot, "Renamed")), "a display name must not change habits");
            assertTrue(persona.turnRate() >= 6 && persona.turnRate() < 11);
            assertTrue(persona.reaction() >= 3 && persona.reaction() <= 12, "150 to 600 ms");
            assertTrue(persona.glance() >= 45 && persona.glance() < 120);
            assertTrue(persona.bedtime() >= 0 && persona.bedtime() < 700);
            assertTrue(persona.wake() >= 0 && persona.wake() < 900);
            assertTrue(persona.chattiness() > 0 && persona.chattiness() < 1);
            seen.add(persona);
        }
        assertEquals(15, seen.size(), "every agent has its own habits");
        assertEquals(Persona.Voice.LEADER, Persona.of(new Agent("Atlas", "Atlas")).voice());
        assertEquals(Persona.Voice.GRUFF, Persona.of(new Agent("Ares", "Ares")).voice());
        assertEquals(Persona.Voice.BRISK, Persona.of(new Agent("Hermes", "Hermes")).voice());
    }

    @Test void casualTurnsEaseInAndOutWithoutSnapping() {
        var axis = new Gaze.Axis();
        float yaw = 0, target = 150, peak = 0;
        var steps = new ArrayList<Float>();
        for (int i = 0; i < 200 && (yaw != target || i == 0); i++) {
            float next = axis.step(yaw, target, 10f, true);
            float turn = Math.abs(Gaze.wrap(next - yaw));
            steps.add(turn);
            peak = Math.max(peak, turn);
            yaw = next;
        }
        assertEquals(target, yaw, 1e-3, "the look settles on its target");
        assertTrue(peak <= 10.001f, "never faster than the habit");
        assertTrue(steps.getFirst() < 4f, "starts slowly");
        assertTrue(steps.get(steps.size() - 2) < 1.5f, "arrives slowly");
        assertTrue(steps.size() > 15, "a 150 degree glance takes most of a second");
        // Wraps through the short way round.
        var wrap = new Gaze.Axis();
        float near = wrap.step(170, -170, 10f, true);
        assertTrue(near > 170 || near < -170, "turns across 180 rather than the long way");
        assertEquals(Gaze.CEILING, Gaze.speed(40), 1e-6, "a habit cannot exceed the ceiling");
    }

    @Test void repliesRotateWithoutVerbatimRepeats() {
        var style = new ChatStyle();
        var atlas = new Agent("Atlas", "Atlas");
        var ares = new Agent("Ares", "Ares");
        String last = null;
        for (int i = 0; i < 8; i++) {
            String line = style.line(atlas, ChatStyle.Topic.HELLO);
            assertNotEquals(last, line, "no agent repeats itself back to back");
            last = line;
        }
        var recent = new ArrayList<String>();
        for (int i = 0; i < 4; i++) recent.add(style.line(ares, ChatStyle.Topic.THANKS));
        assertEquals(4, new HashSet<>(recent).size(), "four thanks, four different lines");
        assertTrue(ChatStyle.pool(Persona.Voice.GRUFF, ChatStyle.Topic.BYE).contains("Later."));
        assertEquals("b", ChatStyle.pick(List.of("a", "b"), List.of("a"), List.of(), 7));
        assertEquals("a", ChatStyle.pick(List.of("a", "b"), List.of("a", "b"), List.of(), 7), "falls back to the oldest");
        assertEquals(ChatStyle.Topic.HURT, PlayerChat.social("how are you", 4, 20));
        assertEquals(ChatStyle.Topic.HUNGRY, PlayerChat.social("how are you", 20, 3));
        assertNull(PlayerChat.social("what are you doing?", 20, 20));
    }

    @Test void nightWorkEmergenciesAndOrdersKeepAnAgentUp() {
        assertEquals(Reason.FREE, NightPlan.staysUp(IDLE));
        assertEquals(Reason.MINING, NightPlan.staysUp(new Activity(false, false, false, true, false, false, false, true)),
                "a quarry or mine job");
        assertEquals(Reason.MINING, NightPlan.staysUp(new Activity(false, false, false, false, true, false, false, false)),
                "below the surface between jobs");
        assertEquals(Reason.NIGHT_WORK, NightPlan.staysUp(new Activity(false, false, true, false, false, false, false, true)),
                "gunpowder, bones, string and other mob drops");
        assertEquals(Reason.SLEEPLESS, NightPlan.staysUp(new Activity(false, true, true, false, false, false, false, true)),
                "phantom membranes");
        assertEquals(Reason.REFLEX, NightPlan.staysUp(new Activity(true, false, false, true, false, false, false, true)),
                "combat or an emergency outranks everything");
        assertEquals(Reason.AWAY, NightPlan.staysUp(new Activity(false, false, false, false, false, true, false, false)));
        assertEquals(Reason.ENGAGED, NightPlan.staysUp(new Activity(false, false, false, false, false, false, true, false)),
                "a meal request, conversation or unfinished project");
        assertEquals(Reason.WORK, NightPlan.staysUp(new Activity(false, false, false, false, false, false, false, true)),
                "an owner task or any other job that is not finished");
        assertTrue(NightPlan.pausable(Reason.FREE));
        assertTrue(NightPlan.pausable(Reason.MINING), "mining can stop for the night");
        for (var fixed : List.of(Reason.REFLEX, Reason.SLEEPLESS, Reason.NIGHT_WORK, Reason.AWAY, Reason.ENGAGED, Reason.WORK))
            assertFalse(NightPlan.pausable(fixed), fixed + " never stops for sleep");
        assertTrue(NightPlan.nightJob("foodtrip"), "a food trip is night work, like a meal run");
        assertFalse(NightPlan.nightJob("quarry"), "mining stays pausable");
        assertFalse(NightPlan.nightJob("patrol"), "the crew's own night shift is not an order");
    }

    @Test void sleepOnlyWhenVanillaWillSkipTheNight() {
        assertEquals(4, NightPlan.needed(4, 100));
        assertEquals(3, NightPlan.needed(5, 50));
        assertEquals(1, NightPlan.needed(5, 0), "vanilla always needs one sleeper");
        // Four agents, all idle, nobody else online.
        assertEquals(0, NightPlan.shortfall(new Census(4, 0, 0, 4, 0), 100, false), "all idle agents sleep");
        // One of them is mining. Without it the night can't pass, so nobody sleeps.
        assertEquals(-1, NightPlan.shortfall(new Census(4, 0, 0, 3, 1), 100, false), "one miner awake");
        // A person is online and awake. Vanilla needs them too.
        assertEquals(-1, NightPlan.shortfall(new Census(5, 0, 0, 4, 0), 100, false), "an awake person is needed");
        // At 50% three of five suffice, so the agents can let the night pass without the person.
        assertEquals(0, NightPlan.shortfall(new Census(5, 0, 0, 4, 0), 50, false));
        assertEquals(-1, NightPlan.shortfall(new Census(5, 0, 0, 2, 0), 50, false));
        // The owner goes to bed.
        assertEquals(0, NightPlan.shortfall(new Census(5, 1, 0, 4, 0), 100, true), "owner in bed, everyone idle");
        assertEquals(1, NightPlan.shortfall(new Census(5, 1, 0, 3, 1), 100, true), "the miner pauses because it is needed");
        assertEquals(-1, NightPlan.shortfall(new Census(5, 1, 0, 2, 1), 100, true), "a phantom hunter can't be replaced");
        assertEquals(0, NightPlan.shortfall(new Census(5, 1, 0, 2, 1), 50, true), "at 50% the miner keeps mining");
        assertEquals(0, NightPlan.shortfall(new Census(5, 1, 0, 3, 1), 50, true));
        // Agents already asleep count, and a rule above 100% never skips the night.
        assertEquals(0, NightPlan.shortfall(new Census(4, 0, 2, 2, 0), 100, false));
        assertEquals(-1, NightPlan.shortfall(new Census(4, 0, 0, 4, 0), 101, false));
    }

    @Test void eveningFollowsTheClock() {
        assertFalse(NightPlan.evening(6000));
        assertFalse(NightPlan.evening(NightPlan.DUSK - 1));
        assertTrue(NightPlan.evening(NightPlan.DUSK));
        assertTrue(NightPlan.evening(18000));
        assertFalse(NightPlan.evening(NightPlan.DAWN));
        assertFalse(NightPlan.evening(100));
    }
}
