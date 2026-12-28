package dev.olympus.server;

import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Several scenes one after the other on the same server, since most of the time for a short scene is the wait for a server.
 * {@code -PsiteLab=LabRow '-PlabRow=ClickProbe=earth;CutWaysProbe=cut,across;FarSandProbe='} names them, each with its own {@code labCase}. Scenes that ask
 * {@link SiteStage#shift} for their place get ground of their own, {@link #APART} blocks farther for each. All others stand where they always do, so they come first and
 * must not lie in each other's way. Each begins on a morning without mobs, with empty packs, full health, nobody at work and no yard taken, and nobody remembers the
 * groves, furnaces and places of an older one. The ground of that stays as it is, so where a scene ends differently alone, that one counts. No scene can stand in the
 * row twice. One that fails or takes too long is reported by name, and the next one begins. {@code -PlabReport=true} leaves it at that.
 */
public final class LabRow implements SiteLab {
    private static final Logger LOG = LoggerFactory.getLogger("olympus-test");
    private static final boolean REPORT = Boolean.getBoolean("olympus.test.labReport");
    private static final int APART = 1200;
    private static final String CASE = "olympus.test.labCase", LAB = "olympus.test.siteLab";

    private final List<String> row = List.of(System.getProperty("olympus.test.labRow", "").split(";"));
    private final List<String> failed = new ArrayList<>();
    private SiteLab scene;
    private int next, ticks;

    @Override public int limit() { return 600_000; }

    @Override public boolean tick(MinecraftServer server, Consumer<String> command) {
        if (scene == null) {
            if (next == row.size()) {
                LOG.info("LAB_RESULT row scenes={} failed={}", row.size(), failed);
                SiteStage.check(REPORT || failed.isEmpty(), "Scenes of the row: " + failed);
                return true;
            }
            var entry = row.get(next).split("=", 2);
            // A scene reads its cases once, when its class is loaded.
            if (entry.length < 2 || entry[1].isBlank()) System.clearProperty(CASE);
            else System.setProperty(CASE, entry[1]);
            System.setProperty(LAB, entry[0]);
            SiteStage.shift = APART * next;
            LOG.info("LAB_ROW scene={} of={} name={}", ++next, row.size(), row.get(next - 1));
            ticks = 0;
            fresh(server, command);
        }
        try {
            if (scene == null) scene = SiteLab.open(282);
            if (++ticks > scene.limit()) throw new AssertionError("over its limit of " + scene.limit() + " ticks");
            // Those who came for a scene before are still here.
            if (!scene.tick(server, line -> { if (!here(server, line)) command.accept(line); })) return false;
        } catch (AssertionError | RuntimeException failure) {
            LOG.error("LAB_RESULT row failed={}", row.get(next - 1), failure);
            failed.add(row.get(next - 1));
        }
        scene = null;
        return false;
    }

    private static boolean here(MinecraftServer server, String line) {
        return line.startsWith("spawn ") && SiteStage.player(server, new Agent(line.substring(6), line.substring(6))) != null;
    }

    /** Nobody goes on with the work of the scene before, or finds anything of it in its pack or on its ground. */
    private static void fresh(MinecraftServer server, Consumer<String> command) {
        var tasks = StockProbe.tasks();
        for (var slot : Roster.SLOTS) {
            var agent = new Agent(slot, slot);
            var p = SiteStage.player(server, agent);
            if (p == null) continue;
            tasks.cancel(agent, p);
            p.removeAllEffects();
            p.clearFire();
            SiteStage.kit(p, Map.of());
            command.accept("combat " + slot + " true");
        }
        SiteStage.forget(tasks);
        for (var line : List.of("kill @e[type=!player]", "weather clear", "time set 0"))
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), line);
    }
}
