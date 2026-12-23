package dev.olympus.server;

/**
 * Who may sleep tonight. Sleep is a group decision: it is only worth lying down when vanilla will
 * skip the night under the real {@code playersSleepingPercentage} rule. Pure logic, unit tested.
 */
final class NightPlan {
    /** Clock time when evening thoughts begin. Sleep itself follows the vanilla bed rule. */
    static final int DUSK = 11500;
    /** Agents leave for bed from this clock time, or at once when a person is already in bed. */
    static final int BEDTIME = 12000;
    static final int DAWN = 23400;

    private NightPlan() {}

    /**
     * Who stays out of the dark until there is a house. A shield or good armor is enough to go on. A miner with a weapon
     * is soon under the ground.
     */
    static boolean digsIn(boolean armed, boolean shield, int armor, boolean miner) {
        return !shield && armor < 10 && (!armed || !miner);
    }

    static boolean evening(long dayTime) { return dayTime >= DUSK && dayTime < DAWN; }

    /** Why an agent keeps going tonight. */
    enum Reason { FREE, REFLEX, SLEEPLESS, NIGHT_WORK, MINING, AWAY, ENGAGED, WORK }

    /** What an agent is doing as night falls. Every field comes from its own job, senses or orders. */
    record Activity(boolean reflex, boolean sleepless, boolean nightWork, boolean mining, boolean underground,
                    boolean away, boolean engaged, boolean busy) {}

    /** Every online, non-spectator player in the Overworld, as vanilla counts them for sleep. */
    record Census(int players, int humansAsleep, int agentsAsleep, int free, int pausable) {}

    /** Combat, emergencies, phantom orders and other jobs keep going. Free agents and surface mining can stop. */
    static Reason staysUp(Activity a) {
        if (a.reflex()) return Reason.REFLEX;
        if (a.sleepless()) return Reason.SLEEPLESS;
        if (a.nightWork()) return Reason.NIGHT_WORK;
        if (a.mining() || a.underground()) return Reason.MINING;
        if (a.away()) return Reason.AWAY;
        if (a.engaged()) return Reason.ENGAGED;
        if (a.busy()) return Reason.WORK;
        return Reason.FREE;
    }

    static boolean pausable(Reason reason) { return reason == Reason.FREE || reason == Reason.MINING; }

    /**
     * Jobs known by name that run through the night and can't stop halfway, for skills that don't
     * carry the {@link NightWork} marker. A food trip far from home is one: an agent who stops to
     * sleep would leave the hunt and the cooking unfinished.
     */
    static boolean nightJob(String skill) { return skill.equals("foodtrip"); }

    /** Timber far off, seeds and fields: work in the open, away from the walls. */
    static boolean outing(String skill) { return skill.equals("gather") || skill.equals("forage") || waitsForSun(skill); }

    /** Nothing grows faster for somebody who stands beside it all night. */
    static boolean waitsForSun(String skill) { return skill.equals("garden"); }

    /** The same count vanilla uses in {@code SleepStatus.sleepersNeeded}. */
    static int needed(int players, int percentage) { return Math.max(1, (int) Math.ceil(players * percentage / 100f)); }

    /**
     * How many pausable miners must stop for the night to pass, or -1 when it cannot pass tonight.
     * Free agents always go to bed when it can. Miners are asked only after a person has gone to bed.
     */
    static int shortfall(Census c, int percentage, boolean personInBed) {
        if (percentage > 100) return -1;
        int missing = needed(c.players(), percentage) - c.humansAsleep() - c.agentsAsleep() - c.free();
        if (missing <= 0) return 0;
        return personInBed && missing <= c.pausable() ? missing : -1;
    }
}
