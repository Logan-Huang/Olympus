package dev.olympus.server;

import java.util.SplittableRandom;

/**
 * Small, stable habits that make one agent move and talk unlike the next. Each value derives from the
 * agent's identity alone, so it survives restarts and renames without a store. Nothing here grants
 * an ability: a habit only changes the timing and style of the player's ordinary inputs.
 */
record Persona(Voice voice, float turnRate, int glance, float curiosity, float chattiness, int restless,
               int reaction, int bedtime, int wake, int patience) {
    /** How a role tends to phrase things. Only the wording differs. */
    enum Voice { LEADER, WARM, GRUFF, BRISK, PRECISE }

    Persona {
        if (turnRate < 4 || turnRate > 14 || glance < 20 || reaction < 3 || reaction > 12) {
            throw new IllegalArgumentException("Habit out of range");
        }
    }

    static Persona of(Agent agent) { return of(agent.slot(), agent.id().getMostSignificantBits() ^ agent.id().getLeastSignificantBits()); }

    static Persona of(String slot, long seed) {
        var random = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L);
        return new Persona(voice(slot),
                // Degrees per tick at full speed. Gaze eases in and out, so the average turn is much slower.
                6f + random.nextInt(50) / 10f,
                // Ticks a casual look holds before the eyes drift elsewhere.
                45 + random.nextInt(75),
                0.45f + random.nextInt(45) / 100f,
                0.3f + random.nextInt(55) / 100f,
                // Ticks between small changes of spot while waiting.
                320 + random.nextInt(600),
                // Ticks before a non-urgent reaction: 150 to 600 ms.
                3 + random.nextInt(10),
                // Clock ticks after 11,500 when this agent starts to think about the evening.
                random.nextInt(700),
                // Clock ticks after dawn before this agent starts its first job.
                random.nextInt(900),
                // Ticks in bed before giving up on a night that will not pass.
                600 + random.nextInt(600));
    }

    /** Ticks of eased motion to rest after an action someone else drove. */
    int settle() { return 20 + reaction * 2; }

    static Voice voice(String slot) {
        return switch (slot) {
            case "Atlas" -> Voice.LEADER;
            case "Hestia", "Apollo", "Demeter", "Persephone" -> Voice.WARM;
            case "Ares", "Hades", "Orion" -> Voice.GRUFF;
            case "Hermes", "Iris", "Artemis", "Poseidon" -> Voice.BRISK;
            default -> Voice.PRECISE;
        };
    }
}
