package dev.olympus.server;

/** Where the ticks of one trip went. Only counts, for one line in the log. Pure, unit tested. */
final class TripTimes {
    /** On the way there, looking for the next tree, cutting with the steps to it, picking up, a meal or a stop beside the way, on the way back. */
    enum Phase { OUT, LOOK, CUT, PICKUP, OTHER, BACK }
    /** What leads the way there: only a direction, a place that somebody has seen or that was handed out, or something in sight. */
    enum Lead { SCOUTING, REPORT, SEEN }

    private final int[] spent = new int[Phase.values().length], led = new int[Lead.values().length];

    void add(Phase phase) { spent[phase.ordinal()]++; }
    /** One tick of the way there. The three together are {@code out}. */
    void out(Lead lead) {
        add(Phase.OUT);
        led[lead.ordinal()]++;
    }

    @Override public String toString() {
        var line = new StringBuilder();
        for (var phase : Phase.values()) line.append(phase == Phase.OUT ? "" : " ").append(phase.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(spent[phase.ordinal()]);
        for (var lead : Lead.values()) line.append(' ').append(lead.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(led[lead.ordinal()]);
        return line.toString();
    }
}
