package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Finds the boxes of buildings that were finished before the crew kept a record of them. It opens the drawing of one
 * finished site at a time off the server thread, and asks the crew to look into the boxes that the receipt confirms. */
final class HomeReceipts implements AutoCloseable {
    private static final int EVERY = 200, RETRY = 24_000;
    private final BlueprintLibrary library;
    private final Map<String, Integer> retry = new HashMap<>();
    private SchematicArchive.Site loading;
    private int next = 400;

    HomeReceipts(Path config) { library = new BlueprintLibrary(config); }

    void tick(MinecraftServer server, List<SchematicArchive.Site> sites, HomeStores homes) {
        int now = server.getTickCount();
        if (loading != null) {
            if (library.poll() == null) return;
            var site = loading;
            loading = null;
            try {
                var plan = library.schematic();
                if (plan == null || !plan.fingerprint.equals(site.fingerprint()) || plan.targets.size() != site.targets())
                    retry.put(HomeStores.key(site), now + RETRY);
                else homes.receipt(HomeStores.key(site), StudioDesigns.title(site.name()),
                        HomeStores.boxes(plan, new BlockPos(site.x(), site.y(), site.z()), site.done()));
            } finally { library.clear(); }
            return;
        }
        if (now < next) return;
        next = now + EVERY;
        // At most as many as the archive holds, 64.
        for (var site : sites) {
            var key = HomeStores.key(site);
            if (!due(site, homes::surveyed) || retry.getOrDefault(key, 0) > now) continue;
            retry.put(key, now + RETRY);
            try {
                library.recipes(SchematicRecipes.capture(server));
                library.preview(site.name());
                loading = site;
                return;
            } catch (IllegalArgumentException | IllegalStateException unavailable) {
                Olympus.LOG.info("event=storage_survey_deferred name={} reason={}", site.name(), unavailable.getMessage());
            }
        }
    }

    /** Whether the boxes of this house are still to be looked for. */
    static boolean due(SchematicArchive.Site site, java.util.function.Predicate<String> surveyed) {
        return site.stands() && !surveyed.test(HomeStores.key(site));
    }

    @Override public void close() { library.close(); }
}
