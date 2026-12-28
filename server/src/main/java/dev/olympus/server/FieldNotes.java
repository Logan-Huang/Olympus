package dev.olympus.server;

import com.google.gson.GsonBuilder;
import com.google.gson.Strictness;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A private record of the owner's Overworld trips and crops. No work orders or control state. */
record FieldNotes(int version, List<Point> path, List<Exit> deadEnds, int initialGems, boolean returning,
                  int spans, Point bridge, int turns, List<Point> plots, boolean rainFed, List<String> stones) {
    static final int TRAIL_LIMIT = 1280;
    FieldNotes(int version, List<Point> path, List<Exit> deadEnds, int initialGems, boolean returning,
               int spans, Point bridge, int turns, List<Point> plots) {
        this(version, path, deadEnds, initialGems, returning, spans, bridge, turns, plots, false, List.of());
    }

    FieldNotes withRainBed() {
        return new FieldNotes(version, path, deadEnds, initialGems, returning, spans, bridge, turns, plots, true, stones);
    }

    FieldNotes withStones(List<LaidStone> laid) {
        return new FieldNotes(version, path, deadEnds, initialGems, returning, spans, bridge, turns, plots, rainFed, laid.stream().map(LaidStone::toString).toList());
    }

    /** What the crew has laid in this stair to get up on it. */
    List<LaidStone> laid() { return stones.stream().map(LaidStone::read).toList(); }

    record Point(int x, int y, int z) {
        Point {
            if (Math.abs((long) x) >= 30_000_000 || Math.abs((long) z) >= 30_000_000 || y < -64 || y > 320)
                throw new IllegalArgumentException("Invalid field coordinate");
        }
        boolean near(Point p) {
            long dx = x - p.x, dy = y - p.y, dz = z - p.z;
            return dx * dx + dy * dy + dz * dz <= 9;
        }

        /** Only an aligned two-rise gap has a single, unambiguous intermediate stair. */
        Point middleStair(Point end) {
            int dx = end.x - x, dz = end.z - z;
            if (end.y - y != 2 || !(dx == 0 && Math.abs(dz) == 2 || dz == 0 && Math.abs(dx) == 2))
                return null;
            return new Point(x + dx / 2, y + 1, z + dz / 2);
        }
    }

    record Exit(Point from, int facing) {
        Exit {
            if (from == null || facing < 0 || facing > 3) throw new IllegalArgumentException("Invalid turn");
        }
    }

    FieldNotes {
        path = List.copyOf(path);
        deadEnds = List.copyOf(deadEnds);
        plots = List.copyOf(plots);
        // Older notes have none. A line that nobody can read is left out, and the block there then counts as one that nobody knows.
        var known = stones == null ? List.<String>of() : stones.stream().filter(line -> LaidStone.read(line) != null).toList();
        stones = List.copyOf(known.subList(Math.max(0, known.size() - LaidStone.MOST), known.size()));
        if (version != 1 || path.size() > TRAIL_LIMIT || deadEnds.size() > 128 || plots.size() > GardenLayout.HOE
                || rainFed && plots.size() != GardenLayout.HOE
                || initialGems < -1 || initialGems > 36 * 64 || spans < 0 || spans > 8
                || (spans == 0) != (bridge == null) || turns < 0 || turns > 3
                || returning && path.isEmpty() || new HashSet<>(plots).size() != plots.size())
            throw new IllegalArgumentException("Invalid trip record");
        for (int i = 1; i < path.size(); i++) if (!path.get(i - 1).near(path.get(i)))
            throw new IllegalArgumentException("Discontinuous trail");
    }

    List<Point> pathFrom(Point here) {
        if (path.isEmpty() || path.getLast().near(here)) return path;
        return path.subList(0, path.lastIndexOf(here) + 1);
    }

    static Map<UUID, FieldNotes> read(Path file) {
        if (!Files.exists(file)) return Map.of();
        try {
            if (Files.size(file) > 110_000L * Roster.SLOTS.size()) throw new IOException("Field notes too large");
            var gson = new GsonBuilder().setStrictness(Strictness.STRICT).create();
            var notes = gson.fromJson(Files.readString(file), new TypeToken<Map<UUID, FieldNotes>>() {});
            if (notes == null || notes.size() > Roster.SLOTS.size() || !notes.keySet().stream().allMatch(Roster::known))
                throw new IOException("Invalid field notes");
            return Map.copyOf(notes);
        } catch (RuntimeException | IOException failure) {
            throw new IllegalStateException("Cannot validate olympus-field-notes.json. Preserve it for recovery.", failure);
        }
    }
}
