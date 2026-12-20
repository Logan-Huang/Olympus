package dev.olympus.server;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * Signed public chat that received no agent reply, forwarded once to the local controller for an informational
 * category. Server thread only. It holds no game objects, never reaches a command dispatcher and drops rather
 * than blocks. A conversation counts as answered when an agent spoke, a recognized job or report replied directly,
 * or an owner order was admitted. Everything else that an eligible human said is unanswered:
 * <ul>
 *   <li>{@code unaddressed}: the message never opted in to the crew, or named someone outside the roster;</li>
 *   <li>{@code dropped}: a conversation was refused before any request started, or every group member skipped;</li>
 *   <li>{@code no_reply}, {@code cancelled}, {@code fallback}: every started request ended without a real reply.</li>
 * </ul>
 */
final class ChatTriage {
    record Message(UUID worldId, UUID messageId, String sender, String text, String reason, long sentAt, long dropped) {}

    static final int CAPACITY = 32;
    static final int TRACKED = 64;
    static final int PER_TICK = 2;
    static final long PATIENCE_MS = 60_000;
    static final long STALE_MS = 600_000;

    private static final class Tracker {
        final UUID id = UUID.randomUUID();
        final String sender;
        final String text;
        final long sentAt;
        final boolean group;
        int attached;
        int outstanding;
        boolean answered;
        boolean dispatched;
        boolean closed;
        String reason = "no_reply";

        Tracker(String sender, String text, long sentAt, boolean group) {
            this.sender = sender;
            this.text = text;
            this.sentAt = sentAt;
            this.group = group;
        }
    }

    private final UUID world;
    private final boolean enabled;
    private final Predicate<Message> sink;
    private final LongSupplier clock;
    private final Consumer<String> log;
    private final ArrayDeque<Message> queue = new ArrayDeque<>();
    private final Map<UUID, Tracker> open = new LinkedHashMap<>();
    private Tracker current;
    private long dropped;
    private long forwarded;

    /** The log receives structured facts only, never a sender or message text. */
    ChatTriage(UUID world, boolean enabled, Predicate<Message> sink, LongSupplier clock, Consumer<String> log) {
        this.world = world;
        this.enabled = enabled && world != null;
        this.sink = sink;
        this.clock = clock;
        this.log = log;
    }

    boolean enabled() { return enabled; }
    long dropped() { return dropped; }
    long forwarded() { return forwarded; }
    int queued() { return queue.size(); }
    int tracked() { return open.size(); }

    /** Eligible signed chat that never opted in to a crew conversation. */
    void unaddressed(String sender, String text) {
        if (enabled) offer(sender, text, "unaddressed", clock.getAsLong());
    }

    /** Starts tracking one conversation dispatch on the current call stack. A group needs one admitted request. */
    void begin(String sender, String text, boolean group) {
        current = enabled ? new Tracker(sender, text, clock.getAsLong(), group) : null;
    }

    /** A conversation request was admitted for the current dispatch. Returns the tracking id, if any. */
    UUID attach() {
        var t = current;
        if (t == null) return null;
        if (t.attached == 0) {
            if (open.size() >= TRACKED) {
                drop("tracker_full");
                current = null;
                return null;
            }
            open.put(t.id, t);
        }
        t.attached++;
        t.outstanding++;
        return t.id;
    }

    /** The current dispatch received a direct deterministic reply. */
    void answered() {
        if (current != null) current.answered = true;
    }

    /** The current dispatch returned normally. */
    void dispatched() {
        if (current != null) current.dispatched = true;
    }

    /** Closes the current dispatch. Unanswered messages without pending requests are queued now. */
    void end() {
        var t = current;
        current = null;
        if (t == null) return;
        t.closed = true;
        if (t.outstanding == 0) conclude(t);
    }

    /** One tracked request finished. Only a real reply answers the message. */
    void settle(UUID id, boolean replied, String reason) {
        var t = id == null ? null : open.get(id);
        if (t == null) return;
        t.outstanding = Math.max(0, t.outstanding - 1);
        if (replied) t.answered = true;
        else t.reason = reason;
        if (t.closed && t.outstanding == 0) conclude(t);
    }

    private void conclude(Tracker t) {
        open.remove(t.id);
        if (t.answered) return;
        if (t.attached > 0) offer(t.sender, t.text, t.reason, t.sentAt);
        else if (!t.dispatched || t.group) offer(t.sender, t.text, "dropped", t.sentAt);
        // A non-group dispatch that returned without starting a conversation was answered directly.
    }

    /** Bounded per-tick work: expiry and at most {@link #PER_TICK} low-priority frames. */
    void tick() {
        if (!enabled) return;
        long now = clock.getAsLong();
        var it = open.values().iterator();
        while (it.hasNext()) {
            var t = it.next();
            if (now - t.sentAt <= PATIENCE_MS) break;
            it.remove();
            if (!t.answered) offer(t.sender, t.text, "no_reply", t.sentAt);
        }
        while (!queue.isEmpty() && now - queue.peekFirst().sentAt() > STALE_MS) {
            queue.pollFirst();
            drop("stale");
        }
        for (int i = 0; i < PER_TICK && !queue.isEmpty(); i++) {
            var next = queue.peekFirst();
            var frame = new Message(next.worldId(), next.messageId(), next.sender(), next.text(), next.reason(),
                    next.sentAt(), dropped);
            if (!sink.test(frame)) break;
            queue.pollFirst();
            forwarded++;
        }
    }

    private void offer(String sender, String text, String reason, long sentAt) {
        if (!eligible(sender, text)) {
            drop("invalid");
            return;
        }
        if (queue.size() >= CAPACITY) {
            drop("queue_full");
            return;
        }
        queue.addLast(new Message(world, UUID.randomUUID(), sender, text.strip(), reason, sentAt, dropped));
    }

    static boolean eligible(String sender, String text) {
        return sender != null && sender.matches("[A-Za-z0-9_]{1,16}") && text != null && !text.isBlank()
                && text.strip().length() <= 256 && Protocol.plain(text);
    }

    private void drop(String reason) {
        dropped++;
        if (dropped == 1 || dropped % 32 == 0) log.accept("event=chat_triage_dropped reason=" + reason + " total=" + dropped);
    }
}
