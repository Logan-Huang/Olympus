package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

record ProtectedArea(String dimension, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    ProtectedArea {
        if (!dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || minX > maxX || minY > maxY || minZ > maxZ) {
            throw new IllegalArgumentException("Invalid dimension or inverted bounds");
        }
    }

    boolean contains(String world, int x, int y, int z) {
        return holds(x, y, z) && world.equals(dimension);
    }

    /** In whatever world. */
    boolean holds(int x, int y, int z) { return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ; }

    boolean intersects(String world, int x0, int y0, int z0, int x1, int y1, int z1) {
        return world.equals(dimension) && minX <= x1 && maxX >= x0
                && minY <= y1 && maxY >= y0 && minZ <= z1 && maxZ >= z0;
    }

    static List<ProtectedArea> read(Path file) throws IOException {
        if (Files.notExists(file)) return List.of();
        var areas = new ArrayList<ProtectedArea>();
        try (var reader = Files.newBufferedReader(file)) {
            int number = 0;
            for (String line; (line = reader.readLine()) != null;) {
                number++;
                line = line.strip();
                if (line.isEmpty() || line.startsWith("#")) continue;
                var part = line.split("\\s+");
                try {
                    if (part.length != 7 || areas.size() >= 256) {
                        throw new IllegalArgumentException("Expected seven fields and at most 256 areas");
                    }
                    areas.add(new ProtectedArea(part[0], Integer.parseInt(part[1]), Integer.parseInt(part[2]),
                            Integer.parseInt(part[3]), Integer.parseInt(part[4]), Integer.parseInt(part[5]),
                            Integer.parseInt(part[6])));
                } catch (IllegalArgumentException e) {
                    throw new IOException("Invalid protection at " + file + " line " + number, e);
                }
            }
        }
        return List.copyOf(areas);
    }
}
