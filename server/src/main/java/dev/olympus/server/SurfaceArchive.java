package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/** A world-local map cache. A bad archive must not stop gameplay or replace a live observation. */
final class SurfaceArchive {
    static final int CAPACITY = 1_280; // under 920 KiB in the 2 MiB snapshot
    private record Saved(int version, UUID world, List<LiveSurface.Tile> tiles, List<String> materials) {}
    final StudioPalette palette = new StudioPalette();

    private final UUID world;
    private final LiveSnapshotWriter<Saved> writer;
    private List<LiveSurface.Tile> previous = List.of();

    SurfaceArchive(Path root) {
        var file = root.resolve("olympus-surface.json");
        UUID id = null;
        try {
            id = WorldIdentity.open(root);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) previous = read(file, id);
        } catch (IOException | RuntimeException invalid) {
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=surface_cache_unavailable type=" + invalid.getClass().getSimpleName());
            id = null; // Leave an unreadable or mismatched archive intact.
        }
        world = id;
        writer = id == null ? null : new LiveSnapshotWriter<>(file);
    }

    private List<LiveSurface.Tile> read(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 1_048_576) {
            throw new IOException("Expected a small map archive");
        }
        var json = new GsonBuilder().setStrictness(Strictness.STRICT).create();
        var saved = json.fromJson(Files.readString(file), Saved.class);
        if (saved.version != 1 || !id.equals(saved.world) || saved.tiles.size() > CAPACITY) {
            throw new IOException("Map archive does not match this world");
        }
        var seen = new HashSet<Long>();
        for (var tile : saved.tiles) {
            long key = (long) tile.x() << 32 | (tile.z() & 0xffffffffL);
            if (tile.x() < -1_875_000 || tile.x() >= 1_875_000 || tile.z() < -1_875_000 || tile.z() >= 1_875_000
                    || !seen.add(key) || tile.pixels().length() != 683) throw new IOException("Invalid map chunk");
            byte[] raw = Base64.getDecoder().decode(tile.pixels());
            if (raw.length != 512 || !Base64.getEncoder().withoutPadding().encodeToString(raw).equals(tile.pixels())) {
                throw new IOException("Invalid map encoding");
            }
            for (int i = 0; i < raw.length; i += 2) {
                int value = (raw[i] & 255) << 8 | (raw[i + 1] & 255);
                if ((value >> 9) > 65 || value != 0 && (value & 511) == 0) throw new IOException("Invalid map pixel");
            }
        }
        if (saved.materials != null) {
            if (saved.materials.size() > 4096 || !saved.materials.stream().allMatch(StudioPalette::allowed))
                throw new IOException("Invalid discovery catalogue");
            saved.materials.forEach(palette::observe);
        }
        return List.copyOf(saved.tiles);
    }

    List<LiveSurface.Tile> restore() {
        var result = previous;
        previous = List.of();
        return result;
    }

    void save(List<LiveSurface.Tile> tiles, boolean shutdown) {
        if (writer == null) return;
        var saved = new Saved(1, world, List.copyOf(tiles), palette.blocks());
        if (shutdown) writer.finish(saved);
        else writer.publish(saved);
    }
}
