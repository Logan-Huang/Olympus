package dev.olympus.server;

import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/** One per site worker. Prefer real yard work before a new, optional departure. */
final class SeedCustody {
    // Give the ordinary 240-tick planting retry a turn. Never renew on another dispatch.
    static final int WINDOW = 300;
    private int started = -1, checked = -1;

    /** Other reported packs only. A substitute must be free and eligible for this particular trip. */
    record Others(int seeds, int logs, int planks, boolean substitute) {}

    /** True only when the normal local selector has actually taken work. No claim on either worker. */
    boolean tryLocal(int now, boolean free, Map<String, Integer> due, Map<String, Integer> held,
                     Supplier<Others> report, BooleanSupplier startLocal) {
        if (!free || now == checked || started >= 0 && now - started >= WINDOW) return false;
        int spare = held.getOrDefault("spruce_sapling", 0) - due.getOrDefault("spruce_sapling", 0);
        if (spare != 1) return false;
        int posts = due.getOrDefault("spruce_log", 0) - held.getOrDefault("spruce_log", 0);
        int boards = due.getOrDefault("spruce_planks", 0) - held.getOrDefault("spruce_planks", 0);
        if (posts + Math.max(0, boards) / 4 < 4) return false;

        checked = now;
        var others = report.get();
        // Surplus logs can pay for boards. Spare boards cannot replace posts.
        if (!others.substitute() || others.seeds() != 0
                || posts - others.logs() + Math.max(0, boards - others.planks()) / 4 < 4) return false;
        if (!startLocal.getAsBoolean()) return false;
        if (started < 0) started = now;
        return true;
    }
}
