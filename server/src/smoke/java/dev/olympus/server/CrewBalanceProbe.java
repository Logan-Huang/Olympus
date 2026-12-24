package dev.olympus.server;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

/**
 * Twenty-five residents with their ordinary defaults and two orders at once: a large hall with plenty of open wall, and beside
 * it a small cottage that lacks the twelve sandstone at the ends of its roof. Who helps where, how often they change, and what
 * they do there. {@code -PlabCase} names one case or several, which then follow each other 6,000 blocks apart:
 * {@code carrier} (a resident without a job has the last sandstone), {@code late}
 * (somebody who helps in the hall by then has it), {@code stop} (the hall is stopped half way), {@code stopsmall} (the cottage is
 * stopped at once), {@code raid} (husks at both sites, blast holes beside them) and {@code short} (few boards for the hall).
 */
public final class CrewBalanceProbe implements SiteLab {
    private static final int TICKS = Integer.getInteger("olympus.test.labTicks", 6000);
    private final List<String> cases = List.of(System.getProperty("olympus.test.labCase", "carrier").split(",")), failed = new ArrayList<>();
    private CrewBalanceScene scene;
    private int next;

    @Override public int limit() { return cases.size() * (TICKS + 4000); }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (scene == null) scene = new CrewBalanceScene(cases.get(next), new BlockPos(200 + 6000 * next++, -51, 200), TICKS);
        try {
            if (!scene.tick(server, command)) return false;
        } catch (AssertionError error) {
            Olympus.LOG.info("LAB_FAILED case={} {}", cases.get(next - 1), error.getMessage());
            failed.add(cases.get(next - 1));
        }
        scene.close(server, command);
        scene = null;
        if (next < cases.size()) return false;
        if (!failed.isEmpty()) throw new AssertionError("Crew balance failed: " + failed);
        return true;
    }
}
