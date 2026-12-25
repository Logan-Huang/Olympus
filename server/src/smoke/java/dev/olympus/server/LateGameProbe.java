package dev.olympus.server;

import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Collectors, enchanters and a building order side by side in one world, far enough apart not to meet, because test servers are scarce.
 * {@code -PlabCase=HAULS/SEATS/ORDER} in the words of {@link FarHaulProbe}, {@link SilkProbe} and {@link FarOrderProbe}, a dash for none,
 * and {@link EndStoneProbe} beside them unless a fourth dash says no.
 * One that fails does not end the others. The scene fails at the end if any did.
 */
public final class LateGameProbe implements SiteLab {
    private static final boolean HUT = !"false".equals(System.getProperty("olympus.test.labHut"));

    private final List<SiteLab> open = new ArrayList<>();
    private final int limit;
    private AssertionError failure;

    public LateGameProbe() {
        var cases = System.getProperty("olympus.test.labCase", "quartz:64@0/15:32/quartz").split("/");
        if (cases.length < 3) throw new IllegalArgumentException("Name three cases");
        if (!cases[0].equals("-")) open.add(new FarHaulProbe(cases[0] + (HUT ? ",glowstone_dust:24+blackstone:24@9" : ""), 0));
        if (!cases[1].equals("-")) open.add(new SilkProbe(cases[1], 10));
        if (!cases[2].equals("-")) open.add(new FarOrderProbe(cases[2], 16, 8));
        if (cases.length < 4 || !cases[3].equals("-")) open.add(new EndStoneProbe(24));
        limit = open.stream().mapToInt(SiteLab::limit).max().orElseThrow();
    }

    @Override public int limit() { return limit; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        for (var lab : List.copyOf(open)) {
            try {
                if (lab.tick(server, command)) open.remove(lab);
            } catch (AssertionError error) {
                Olympus.LOG.info("LAB_FAILED {}: {}", lab.getClass().getSimpleName(), error.getMessage());
                failure = error;
                open.remove(lab);
            }
        }
        if (!open.isEmpty()) return false;
        if (failure != null) throw failure;
        return true;
    }
}
