package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** The civilization's discoveries in the world folder. A bad or newer file is left alone and never stops play. */
final class DiscoveryArchive implements AutoCloseable {
    private static final int VERSION = 1, BYTES = 131_072, LIMIT = 256, EDGE = 30_000_000;
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_]{0,63}");
    private static final Pattern DIMENSION = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_/.-]{1,64}");
    private record Saved(int version, UUID world, List<Discoveries.Find> finds, List<Discoveries.Progress> clues) {}

    final Discoveries discoveries;
    private final UUID world;
    private final LiveSnapshotWriter<Saved> writer;

    /** @param palette with the blocks this world already knew, from which an older world learns its families */
    DiscoveryArchive(Path root, StudioPalette palette) {
        discoveries = new Discoveries(palette, System::currentTimeMillis);
        var file = root.resolve("olympus-discoveries.json");
        UUID id = null;
        Saved saved = null;
        try {
            id = WorldIdentity.open(root);
            if (Files.exists(file, LinkOption.NOFOLLOW_LINKS)) saved = read(file, id);
        } catch (IOException | RuntimeException invalid) {
            System.getLogger("olympus").log(System.Logger.Level.WARNING,
                    "event=discoveries_unavailable type=" + invalid.getClass().getSimpleName());
            id = null;
            saved = null;
        }
        world = id;
        writer = id == null ? null : new LiveSnapshotWriter<>(file);
        discoveries.restore(saved == null ? null : saved.finds, saved == null ? List.of() : saved.clues);
    }

    private static Saved read(Path file, UUID id) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > BYTES)
            throw new IOException("Unexpected discovery record");
        var saved = new GsonBuilder().setStrictness(Strictness.STRICT).create().fromJson(Files.readString(file), Saved.class);
        if (saved == null || saved.version != VERSION || !id.equals(saved.world) || saved.finds == null || saved.clues == null
                || saved.finds.size() > LIMIT || saved.clues.size() > LIMIT) throw new IOException("Wrong world or version");
        var seen = new HashSet<String>();
        for (var find : saved.finds) if (!valid(find) || !seen.add(find.family())) throw new IOException("Invalid discovery");
        for (var clue : saved.clues)
            if (clue == null || BlockFamilies.family(clue.id()) == null || !line(clue.note(), 96) || !seen.add(clue.id()))
                throw new IOException("Invalid clue");
        return saved;
    }

    private static boolean valid(Discoveries.Find find) {
        if (find == null || BlockFamilies.family(find.family()) == null || find.how() == null || !Discoveries.WAYS.contains(find.how())
                || find.via() == null || !ID.matcher(find.via()).matches() || find.by() != null && !line(find.by(), 32)
                || find.at() != null && find.at() < 0) return false;
        var at = find.where();
        return at == null || at.dimension() != null && DIMENSION.matcher(at.dimension()).matches()
                && Math.abs((long) at.x()) <= EDGE && Math.abs((long) at.z()) <= EDGE && Math.abs((long) at.y()) <= 4096;
    }

    private static boolean line(String text, int length) {
        return text != null && !text.isEmpty() && text.length() <= length && Protocol.plain(text);
    }

    /** After every discovery. They are rare, so each one is on disk within moments. */
    void flush() {
        if (discoveries.takeChange() && writer != null) writer.publish(snapshot());
    }

    private Saved snapshot() {
        return new Saved(VERSION, world, discoveries.finds().stream().filter(f -> !f.how().equals(Discoveries.START)).toList(),
                discoveries.clues());
    }

    @Override public void close() {
        if (writer != null) writer.finish(snapshot());
    }
}
