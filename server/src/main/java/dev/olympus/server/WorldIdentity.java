package dev.olympus.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** One identifier per save. Never use the seed, server endpoint or a player as its identity. */
final class WorldIdentity {
    private WorldIdentity() {}

    static UUID open(Path root) throws IOException {
        var file = root.resolve("olympus-world-id");
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS))
            Files.writeString(file, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != 36)
            throw new IOException("Missing world identity");
        return UUID.fromString(Files.readString(file));
    }
}
