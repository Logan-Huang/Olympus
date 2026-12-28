package dev.olympus.server;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;

/**
 * What a slow search for the next stand spends its time on, one line in the log for each. A lodge has some 1,500 of these searches at 5 to 7 ms, and one of them
 * takes 100 to 190, which is three ticks of the server. The time on the processor tells a dear search from a thread that had to wait.
 */
final class SearchClock {
    /** From so many nanoseconds on a search is worth a line. */
    static final long SLOW = 25_000_000;
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private final StringBuilder parts = new StringBuilder();
    private long began, own, last;

    void begin() {
        parts.setLength(0);
        began = last = System.nanoTime();
        own = THREADS.isCurrentThreadCpuTimeSupported() ? THREADS.getCurrentThreadCpuTime() : 0;
    }

    /** The part up to here. Only what took a millisecond is named. */
    void lap(String part, int size) {
        long now = System.nanoTime(), took = now - last;
        last = now;
        if (took >= 1_000_000) parts.append(parts.isEmpty() ? "" : " ").append(part).append('=').append(took / 1000).append('/').append(size);
    }

    /** Null for a search as quick as most of them. */
    String end() {
        long now = System.nanoTime();
        if (now - began < SLOW) return null;
        lap("rest", 0);
        return "micros=" + (now - began) / 1000 + " own=" + (own == 0 ? -1 : (THREADS.getCurrentThreadCpuTime() - own) / 1000) + " parts=\"" + parts + '"';
    }
}
