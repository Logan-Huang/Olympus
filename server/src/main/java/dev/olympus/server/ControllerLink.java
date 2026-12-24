package dev.olympus.server;

import com.google.gson.JsonElement;
import com.google.gson.Gson;
import net.minecraft.server.MinecraftServer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.storage.LevelResource;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/** One outbound, mutually authenticated loopback connection. No game objects leave the server thread. */
final class ControllerLink implements AutoCloseable {
    private static final Gson JSON = new Gson();
    private static final int MAX_BYTES = Protocol.FRAME_BYTES;
    private static final SecureRandom RANDOM = new SecureRandom();
    private final UUID world;
    private final Thread worker;
    private volatile Session current;
    private volatile boolean closing;
    private final List<String> situationIds = List.of(System.getenv().getOrDefault("OLYMPUS_SITUATION_IDS", "").split(","));

    boolean canReason(Agent agent) {
        return ready() && situationIds.contains(agent.id().toString());
    }

    static final class Ticket {
        private final UUID id;
        private final UUID agent;
        private final UUID world;
        private final Session session;
        private final AtomicReference<Protocol.Reply> response = new AtomicReference<>();

        Ticket(UUID id, UUID agent, UUID world, Session session) {
            this.id = id;
            this.agent = agent;
            this.world = world;
            this.session = session;
        }

        Protocol.Reply reply() { return response.get(); }

        void finish(Tasks.Completion completion) {
            session.pending.remove(id, this);
            if (response.get() instanceof Protocol.Proposal) {
                session.send(Map.of("type", "outcome", "outcome", Map.of(
                        "worldId", world, "agentId", agent, "requestId", id,
                        "status", completion.status(), "detail", completion.detail())));
            } else if (response.get() == null) {
                session.send(Map.of("type", "cancel", "requestId", id));
            }
        }
    }

    private static final class Session {
        private final ArrayBlockingQueue<Object> outbound = new ArrayBlockingQueue<>(64);
        private final Map<UUID, Ticket> pending = new ConcurrentHashMap<>();

        boolean send(Object message) {
            return outbound.offer(message);
        }

        void receive(Protocol.Reply reply) throws IOException {
            if (reply instanceof Protocol.Pong) return;
            UUID id = reply instanceof Protocol.Proposal p ? p.requestId() : ((Protocol.Rejection) reply).requestId();
            var ticket = pending.get(id);
            if (ticket == null) return; // Late or unsolicited.
            if (reply instanceof Protocol.Proposal p &&
                    (!ticket.world.equals(p.worldId()) || !ticket.agent.equals(p.agentId()))) {
                throw new IOException("Controller reply did not match pending request");
            }
            ticket.response.compareAndSet(null, reply);
        }
    }

    static ControllerLink open(MinecraftServer server) {
        String port = System.getenv("OLYMPUS_BRIDGE_PORT");
        String token = System.getenv("OLYMPUS_BRIDGE_TOKEN");
        if (port == null && token == null) return null;
        try {
            if (port == null || token == null || !token.matches("[a-f0-9]{64}")) throw new IllegalArgumentException();
            int number = Integer.parseInt(port);
            if (number < 1 || number > 65535) throw new IllegalArgumentException();
            var file = server.getWorldPath(LevelResource.ROOT).resolve("olympus-world-id");
            if (!Files.exists(file)) Files.writeString(file, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW);
            if (Files.size(file) != 36) throw new IllegalArgumentException();
            return new ControllerLink(UUID.fromString(Files.readString(file)), number, token);
        } catch (IOException | IllegalArgumentException e) {
            Olympus.LOG.error("event=controller_disabled reason=invalid_configuration_or_world_identity");
            return null;
        }
    }

    private ControllerLink(UUID world, int port, String token) {
        this.world = world;
        worker = Thread.ofVirtual().name("Olympus controller link").start(() -> connect(port, token));
    }

    UUID world() { return world; }
    boolean ready() { return current != null; }
    boolean connected(Ticket ticket) { return current == ticket.session; }

    Ticket request(UUID id, UUID agent, String purpose, Object request) {
        var session = current;
        if (session == null) throw new IllegalStateException("Controller disconnected");
        var frame = frame(purpose, request);
        var ticket = new Ticket(id, agent, world, session);
        if (session.pending.putIfAbsent(id, ticket) != null) throw new IllegalStateException("Duplicate request");
        if (!session.send(frame)) {
            session.pending.remove(id);
            throw new IllegalStateException("Controller overloaded");
        }
        return ticket;
    }

    /** An oversized frame would close the link and take every other conversation with it, so it is never sent. */
    static JsonElement frame(String purpose, Object request) {
        var frame = JSON.toJsonTree(Map.of("type", purpose, "request", request));
        if (JSON.toJson(frame).getBytes(StandardCharsets.UTF_8).length > MAX_BYTES)
            throw new IllegalStateException("The request is too long. Shorten the brief");
        return frame;
    }

    private record Experience(UUID worldId, UUID agentId, UUID eventId, String skill, String status,
                              String detail, String dimension, int x, int y, int z, List<UUID> team) {}

    void experience(Agent agent, UUID id, String skill, String status, String detail,
                    String dimension, BlockPos position, List<UUID> team) {
        var session = current;
        if (session == null || !Protocol.plain(detail) || detail.isBlank() || detail.length() > 320
                || !skill.matches("[a-z][a-z_]{0,39}") || dimension.length() > 128) return;
        var event = new Experience(world, agent.id(), id, skill, status, detail, dimension,
                position.getX(), position.getY(), position.getZ(), List.copyOf(team));
        if (!session.send(Map.of("type", "experience", "experience", event))) {
            Olympus.LOG.warn("event=experience_skipped reason=queue_full agent={}", agent.alias());
        }
    }

    /** Low priority and fire and forget. Leaves room for interactive requests and never blocks the game thread. */
    boolean unanswered(ChatTriage.Message message) {
        var session = current;
        return session != null && session.outbound.remainingCapacity() > 32
                && session.send(Map.of("type", "unanswered", "message", message));
    }

    private void connect(int port, String token) {
        int delay = 250;
        while (!closing && !Thread.currentThread().isInterrupted()) {
            try (var socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 2000);
                socket.setSoTimeout(2000);
                socket.setTcpNoDelay(true);
                var out = socket.getOutputStream();
                var reader = new Frames(new BufferedInputStream(socket.getInputStream()));
                var bytes = new byte[32];
                RANDOM.nextBytes(bytes);
                String nonce = HexFormat.of().formatHex(bytes);
                write(out, Map.of("type", "hello", "version", 1, "nonce", nonce,
                        "proof", Protocol.proof(token, "java:" + nonce)));
                Protocol.authenticate(reader.read(), token, nonce);
                socket.setSoTimeout(40);
                Olympus.LOG.info("event=controller_connected version=1");
                delay = 250;
                current = new Session();
                current.send(Map.of("type", "world", "worldId", world));
                pump(reader, out, current);
            } catch (IOException | RuntimeException failure) {
                if (current != null && !Thread.currentThread().isInterrupted()) Olympus.LOG.warn("event=controller_disconnected");
            } finally {
                current = null;
            }
            if (closing) return;
            try {
                Thread.sleep(delay);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            delay = Math.min(delay * 2, 10000);
        }
    }

    private void pump(Frames reader, OutputStream out, Session session) throws IOException {
        long lastPong = System.nanoTime();
        long lastPing = lastPong;
        while (!Thread.currentThread().isInterrupted()) {
            long now = System.nanoTime();
            if (now - lastPong > 15_000_000_000L) throw new IOException("Controller heartbeat expired");
            if (now - lastPing > 5_000_000_000L) {
                write(out, Map.of("type", "ping"));
                lastPing = now;
            }
            for (int i = 0; i < 32; i++) {
                var next = session.outbound.poll();
                if (next == null) break;
                write(out, next);
            }
            if (closing) {
                if (session.outbound.isEmpty()) return;
                continue;
            }
            try {
                var reply = Protocol.decode(reader.read());
                if (reply instanceof Protocol.Pong) lastPong = System.nanoTime();
                else session.receive(reply);
            } catch (SocketTimeoutException waiting) {
                // Keep any partially read frame and service the outgoing queue.
            }
        }
    }

    private static void write(OutputStream out, Object message) throws IOException {
        byte[] bytes = JSON.toJson(message).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Oversized controller request");
        out.write(bytes);
        out.write('\n');
        out.flush();
    }

    static final class Frames {
        private final InputStream stream;
        private final byte[] buffer = new byte[MAX_BYTES];
        private int length;

        Frames(InputStream stream) { this.stream = stream; }

        String read() throws IOException {
            while (true) {
                int next = stream.read();
                if (next < 0) throw new EOFException();
                if (next == '\n') {
                    var data = ByteBuffer.wrap(buffer, 0, length);
                    length = 0;
                    return StandardCharsets.UTF_8.newDecoder().decode(data).toString();
                }
                if (length == buffer.length) throw new IOException("Oversized controller frame");
                buffer[length++] = (byte) next;
            }
        }
    }

    @Override public void close() {
        closing = true;
        if (current != null) {
            try {
                worker.join(350);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        if (worker.isAlive()) worker.interrupt();
    }
}
