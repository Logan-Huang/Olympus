package dev.olympus.server;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** One scenario's result. Every number says where it came from, so a model estimate can't pass for a measurement. */
final class Card {
    enum Source {
        /** Counted directly from what the production planners returned. */
        PLANNER,
        /** Computed by this benchmark from vanilla rules around those decisions. An estimate. */
        MODEL,
        /** Worked out without the planner, for comparison: a hand-calculated minimum or a whole-map route. */
        REFERENCE
    }

    enum Better { LOWER, HIGHER, NEUTRAL }

    record Metric(Source source, Better better, double value) {}

    final String id;
    final Map<String, Metric> metrics = new LinkedHashMap<>();
    boolean passed;
    String outcome = "";

    Card(String id) { this.id = id; }

    Card planner(String name, double value, Better better) { return put(name, Source.PLANNER, better, value); }
    Card model(String name, double value, Better better) { return put(name, Source.MODEL, better, value); }
    Card reference(String name, double value) { return put(name, Source.REFERENCE, Better.NEUTRAL, value); }

    Card end(boolean passed, String outcome) {
        this.passed = passed;
        this.outcome = outcome;
        return this;
    }

    double get(String name) { return metrics.get(name).value(); }

    private Card put(String name, Source source, Better better, double value) {
        if (!Double.isFinite(value)) throw new IllegalStateException(id + " " + name + " is not a number");
        // Two decimals hide last-bit differences between processors.
        if (metrics.put(name, new Metric(source, better, Math.round(value * 100) / 100.0)) != null)
            throw new IllegalStateException(id + " repeats " + name);
        return this;
    }

    static String text(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(Locale.ROOT, "%.2f", value);
    }
}
