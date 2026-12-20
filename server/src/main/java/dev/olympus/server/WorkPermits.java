package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Local, dedicated allowlist. Missing or malformed input grants no work authority. */
final class WorkPermits {
    private WorkPermits() {}

    static Set<UUID> read(Path file) {
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > 4096) return Set.of();
            var allowed = new HashSet<UUID>();
            for (String raw : Files.readAllLines(file)) {
                String value = raw.strip();
                if (value.isEmpty() || value.startsWith("#")) continue;
                UUID id = UUID.fromString(value);
                if (!id.toString().equalsIgnoreCase(value) || !allowed.add(id) || allowed.size() > 32)
                    return Set.of();
            }
            return Set.copyOf(allowed);
        } catch (IOException | IllegalArgumentException ignored) {
            return Set.of();
        }
    }
}
