package dev.olympus.server;

import java.util.List;

/** One sample per second. Hysteresis prevents flapping around the active load limit. */
final class Performance {
    static final List<String> PROFILES = List.of("auto", "eco", "balanced", "maximum");

    record Budget(String name, int mapRays, int expansions, int decisionInterval) {}
    static final Budget ECO = new Budget("eco", 2, 1, 100);
    static final Budget BALANCED = new Budget("balanced", 10, 3, 20);
    static final Budget MAXIMUM = new Budget("maximum", 16, 5, 10);

    private String profile;
    private Budget active;
    private final int limit;
    private int stressed;
    private int stable;
    private long routeNanos;

    Performance(String profile, int limit) {
        if (limit < 10 || limit > 50) throw new IllegalArgumentException("Expected a load threshold from 10 to 50 ms");
        this.limit = limit;
        configure(profile);
    }

    static Performance fromEnvironment() {
        return new Performance(System.getenv().getOrDefault("OLYMPUS_PERFORMANCE", "auto"),
                Integer.parseInt(System.getenv().getOrDefault("OLYMPUS_TARGET_MSPT", "38")));
    }

    void configure(String name) {
        active = switch (name) {
            case "eco" -> ECO;
            case "balanced", "auto" -> BALANCED;
            case "maximum" -> MAXIMUM;
            default -> throw new IllegalArgumentException("Expected eco, balanced, maximum or auto");
        };
        profile = name;
        stressed = stable = 0;
    }

    void sample(double mspt, double heapFraction) {
        if (!profile.equals("auto")) return;
        boolean pressure = !Double.isFinite(mspt) || !Double.isFinite(heapFraction)
                || mspt >= limit || heapFraction >= 0.9;
        boolean spare = mspt < limit * 0.7 && heapFraction < 0.75;
        stressed = pressure ? Math.min(3, stressed + 1) : 0;
        stable = spare ? Math.min(20, stable + 1) : 0;
        if (stressed >= 3) active = ECO;
        if (stable >= 20) active = BALANCED;
    }

    String profile() { return profile; }
    Budget active() { return active; }

    void recordRoute(long nanos) { routeNanos += nanos; }
    double consumePathMillis() {
        double result = routeNanos / 1e6;
        routeNanos = 0;
        return result;
    }
}
