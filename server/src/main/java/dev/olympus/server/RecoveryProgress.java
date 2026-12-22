package dev.olympus.server;

/** Count actual search time across brief safety interruptions. No time
 * spent fighting, eating or sheltering counts toward a risk threshold. */
final class RecoveryProgress {
    private int last = -1, elapsed, food;
    private float health;
    private int reportAt = 600;

    int observe(int tick, int level, float hp) {
        if (last < 0 || tick - last > 600 || level > food || hp > health) {
            elapsed = 0;
            reportAt = 600;
        } else if (tick != last) {
            elapsed++;
        }
        last = tick;
        food = level;
        health = hp;
        return elapsed;
    }

    boolean report() {
        if (elapsed < reportAt) return false;
        reportAt = elapsed + 1200;
        return true;
    }
}
