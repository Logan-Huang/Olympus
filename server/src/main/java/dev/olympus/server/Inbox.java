package dev.olympus.server;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

/** Short-lived desktop replies. Separate from public activity, memory, world and backup data. */
final class Inbox implements AutoCloseable {
    record Message(UUID nonce, String purpose, String body) {
        boolean studio() {
            return purpose.equals("design") && (body.startsWith("Studio master plan ")
                    ? body.matches("Studio master plan [0-9]{2,3}x[0-9]{2,3} · .+")
                    : body.matches("Studio (?:draft )?(Cottage|Gallery|Manor|Custom [0-9]{1,3}x[0-9]{1,3}) · .+"));
        }
        /** Only looked at in Design Studio. Never the selected preview, never an order to build. */
        boolean studioDraft() { return studio() && body.matches("Studio (?:draft|master plan) .+"); }
    }
    record Reply(UUID nonce, String alias, String purpose, String status, String text, String source,
                 long elapsedMs, long timestamp) {}
    record Frame(int version, UUID worldId, long timestamp, List<Reply> replies) {}

    private static final int WINDOW_CHARS = 400_000;
    private final UUID world;
    private final LiveSnapshotWriter<Frame> writer;
    private final LinkedHashMap<UUID, Reply> replies = new LinkedHashMap<>();

    Inbox(UUID world, Path path) {
        this.world = world;
        writer = new LiveSnapshotWriter<>(path);
        writer.publish(frame());
    }

    static String validate(String text) { return validate(text, 512); }

    /** A Studio design also carries its map and, for a megabase, the plan around the section. */
    private static String validate(String text, int most) {
        if (text.isBlank() || text.length() > most || !Protocol.plain(text)
                || Normalizer.normalize(text, Normalizer.Form.NFKC).stripLeading().startsWith("/")) {
            throw new IllegalArgumentException("Use up to " + most + " characters of plain text");
        }
        return text.strip();
    }

    static Message decode(String data, UUID world) {
        var parts = data.split(" ", 4);
        try {
            if (parts.length == 4 && parts[0].length() == 36 && parts[1].equals(world.toString())
                    && List.of("talk", "design").contains(parts[2]) && parts[3].matches("[A-Za-z0-9_-]{1,"
                    + (parts[2].equals("design") ? Protocol.REQUEST_CHARS * 4 : 2048) + "}")) {
                var nonce = UUID.fromString(parts[0]);
                var bytes = Base64.getUrlDecoder().decode(parts[3]);
                if (nonce.version() == 4 && nonce.variant() == 2 && nonce.toString().equals(parts[0])
                        && Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).equals(parts[3])) {
                    var value = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
                    return new Message(nonce, parts[2], validate(value, value.startsWith("Studio ") && parts[2].equals("design")
                            ? Protocol.REQUEST_CHARS : 512));
                }
            }
        } catch (IllegalArgumentException | CharacterCodingException rejected) {
            // Never echo a malformed command, nonce or encoded prompt.
        }
        throw new IllegalArgumentException("Invalid private request");
    }

    void reserve(Message message, Agent agent) {
        if (replies.containsKey(message.nonce())) throw new IllegalArgumentException("Repeated private request");
        if (replies.size() == 40) {
            var first = replies.values().stream().filter(r -> !r.status().equals("pending")).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Inbox full"));
            replies.remove(first.nonce());
        }
        publish(message.nonce(), agent, message.purpose(), "pending", "", "server", 0);
    }

    void publish(UUID id, Agent agent, String purpose, String status, String text, String source, long elapsed) {
        replies.put(id, new Reply(id, agent.alias(), purpose, status, text, source,
                Math.clamp(elapsed, 0L, java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(AstraHouse.STUDIO_TIMEOUT_NS) + 5000), System.currentTimeMillis()));
        // Make room for drawings within the native reader's 1 MiB window. Keep pending nonces.
        while (replies.values().stream().mapToInt(r -> r.text().length()).sum() > WINDOW_CHARS) {
            var old = replies.values().stream().filter(r -> !r.status().equals("pending") && !r.nonce().equals(id))
                    .findFirst().orElseThrow();
            replies.remove(old.nonce());
        }
        writer.publish(frame());
    }

    Frame frame() { return new Frame(1, world, System.currentTimeMillis(), List.copyOf(replies.values())); }

    @Override public void close() {
        replies.clear();
        writer.finish(frame());
    }
}
