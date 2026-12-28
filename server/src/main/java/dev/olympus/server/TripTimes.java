package dev.olympus.server;

/** Where the ticks of one trip went. Only counts, for one line in the log. Pure, unit tested. */
final class TripTimes {
    /** On the way there, looking for the next tree, cutting with the steps to it, picking up, a meal or a stop beside the way, on the way back. */
    enum Phase { OUT, LOOK, CUT, PICKUP, OTHER, BACK }
    /** What leads the way there: only a direction, a place that somebody has seen or that was handed out, or something in sight. */
    enum Lead { SCOUTING, REPORT, SEEN }

    /** What cutting is made of: the hand on a log, a leaf in front of it, up the trunk and down again, a sapling, and the steps from one log to the next. */
    enum Part { SWING, LEAVES, CLIMB, DOWN, PLANT, STEP }

    private final int[] spent = new int[Phase.values().length], led = new int[Lead.values().length], parts = new int[Part.values().length];
    /** Logs cut by hand, with an axe of wood, and with a better one. */
    private final int[] logs = new int[3];

    void add(Phase phase) { spent[phase.ordinal()]++; }
    /** One tick of the way there. The three together are {@code out}. */
    void out(Lead lead) {
        add(Phase.OUT);
        led[lead.ordinal()]++;
    }

    /** Of the way there, of the steps between two logs and of the way back, the ticks that somebody stood on the ground without a step. */
    private int stoodOut, stoodStep, stoodBack;
    /** The farthest from home, in blocks. */
    private int far;

    void stood(Phase phase) {
        if (phase == Phase.OUT) stoodOut++;
        else if (phase == Phase.BACK) stoodBack++;
    }
    void stood(Part part) { if (part == Part.STEP) stoodStep++; }
    void at(double blocks) { far = Math.max(far, (int) blocks); }

    void cut(Part part) { parts[part.ordinal()]++; }
    void log(int axe) { logs[Math.clamp(axe, 0, 2)]++; }

    @Override public String toString() {
        var line = new StringBuilder();
        for (var phase : Phase.values()) line.append(phase == Phase.OUT ? "" : " ").append(phase.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(spent[phase.ordinal()]);
        for (var lead : Lead.values()) line.append(' ').append(lead.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(led[lead.ordinal()]);
        for (var part : Part.values()) line.append(' ').append(part.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(parts[part.ordinal()]);
        line.append(" stood=").append(stoodOut).append('/').append(stoodStep).append('/').append(stoodBack).append(" far=").append(far);
        return line.append(" by=").append(logs[0]).append('/').append(logs[1]).append('/').append(logs[2]).toString();
    }
}
