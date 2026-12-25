package dev.olympus.server;

import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.locks.LockSupport;

/** Looks several times in a millisecond where the server thread is while it walks somebody. For the bench only, with {@code -PnavProfile=true}. */
final class WalkSamples {
    private volatile Thread watched;
    private final Map<String, Integer> own = new HashMap<>(), within = new HashMap<>();
    private int count;

    WalkSamples() {
        var thread = new Thread(this::run, "walk samples");
        thread.setDaemon(true);
        thread.start();
    }

    void watch(Thread thread) { watched = thread; }

    private void run() {
        while (true) {
            LockSupport.parkNanos(150_000);
            var thread = watched;
            if (thread != null) add(thread.getStackTrace());
        }
    }

    private synchronized void add(StackTraceElement[] stack) {
        var seen = new HashSet<String>();
        String first = null;
        for (var frame : stack) {
            String name = frame.getClassName().substring(frame.getClassName().lastIndexOf('.') + 1) + "." + frame.getMethodName();
            if (name.equals("NavBenchProbe.tick")) break;
            if (first == null) first = name;
            if (frame.getClassName().startsWith("dev.olympus")) seen.add(name + ":" + frame.getLineNumber());
            seen.add(name);
        }
        if (first == null) return;
        count++;
        own.merge(first, 1, Integer::sum);
        for (var name : seen) within.merge(name, 1, Integer::sum);
    }

    synchronized void print() {
        var log = LoggerFactory.getLogger("olympus-test");
        for (var table : java.util.List.of(Map.entry("own", own), Map.entry("within", within)))
            table.getValue().entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(70)
                    .forEach(e -> log.info("NAVPROFILE {} {}% {}", table.getKey(), Math.round(1000.0 * e.getValue() / Math.max(1, count)) / 10.0, e.getKey()));
        log.info("NAVPROFILE samples={}", count);
    }
}
