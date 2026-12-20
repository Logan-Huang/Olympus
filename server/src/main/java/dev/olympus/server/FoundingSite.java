package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import net.minecraft.core.BlockPos;

/** A locally shared meeting point, scoped to one save. Contains no survey evidence. */
record FoundingSite(int x, int y, int z) {
    static FoundingSite read(Path file, Path world) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 96) return null;
            return parse(Files.readString(file), WorldIdentity.open(world));
        } catch (IOException | IllegalArgumentException invalid) {
            return null;
        }
    }

    static FoundingSite parse(String text, UUID world) {
        var fields = text.strip().split(" +");
        if (fields.length != 4 || !world.toString().equals(fields[0])) return null;
        for (int n = 1; n <= 3; n++) if (!fields[n].matches("-?[0-9]{1,8}")) return null;
        int x = Integer.parseInt(fields[1]), y = Integer.parseInt(fields[2]), z = Integer.parseInt(fields[3]);
        return Math.abs(x) <= 29_999_900 && Math.abs(z) <= 29_999_900 && y >= -63 && y < 320
                ? new FoundingSite(x, y, z) : null;
    }

    BlockPos point() { return new BlockPos(x, y, z); }

    int score(int doorX, int floor, int doorZ) {
        long dx = (long) doorX - x, dz = (long) doorZ - z;
        long distance = dx * dx + dz * dz;
        if (distance > 16 * 16 || Math.abs(floor - y) > 6) return Townscape.REJECT;
        return (int) distance / 2 + Math.abs(floor - y) * 6;
    }
}
