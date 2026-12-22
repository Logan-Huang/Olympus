package dev.olympus.server;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Unfinished houses the owner replaced or called off, per world. The crew returns to any other unfinished house by
 * itself, also after a restart, and to one of these only when asked. Losing the file costs one unwanted return.
 */
final class SetAside implements AutoCloseable {
    static final int MAX = 64;
    private record Saved(int version, List<String> sites) {}

    private final LiveSnapshotWriter<Saved> writer;
    private final List<String> sites = new ArrayList<>();

    SetAside(Path file) {
        try {
            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) <= 16384) {
                var saved = new Gson().fromJson(Files.readString(file), Saved.class);
                if (saved != null && saved.version() == 1 && saved.sites() != null)
                    for (var site : saved.sites()) if (site != null && valid(site)) keep(site);
            }
        } catch (IOException | RuntimeException unreadable) {
            sites.clear();
        }
        writer = new LiveSnapshotWriter<>(file);
    }

    static String key(int x, int y, int z) { return x + " " + y + " " + z; }
    private static boolean valid(String site) { return site.matches("-?\\d{1,8} -?\\d{1,4} -?\\d{1,8}"); }

    private void keep(String site) {
        sites.remove(site);
        sites.add(site);
        if (sites.size() > MAX) sites.removeFirst();
    }

    boolean contains(int x, int y, int z) { return sites.contains(key(x, y, z)); }

    void add(int x, int y, int z) {
        keep(key(x, y, z));
        writer.publish(saved());
    }

    void remove(int x, int y, int z) {
        if (sites.remove(key(x, y, z))) writer.publish(saved());
    }

    private Saved saved() { return new Saved(1, List.copyOf(sites)); }

    @Override public void close() {
        writer.finish(saved());
    }
}
