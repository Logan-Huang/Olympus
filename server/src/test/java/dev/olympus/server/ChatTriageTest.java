package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ChatTriageTest {
    private final UUID world = UUID.randomUUID();
    private final List<ChatTriage.Message> sent = new ArrayList<>();
    private final List<String> log = new ArrayList<>();
    private long now = 1_000_000L;
    private boolean accepting = true;

    private ChatTriage triage(boolean enabled) {
        return new ChatTriage(world, enabled, message -> accepting && sent.add(message), () -> now, log::add);
    }

    private List<String> reasons() { return sent.stream().map(ChatTriage.Message::reason).toList(); }

    @Test void humanConversationNeverOptsInToTheCrew() {
        // Mirrors the chat handler's early exit. These lines stay between humans and are only categorized.
        for (String line : new String[]{"lol nice build", "anyone want to trade iron for wool?", "brb dinner",
                "Hey Logan, what are you doing?", "there's a creeper behind your house", "this server is laggy today",
                "we should build a lighthouse on the cliff"}) {
            String text = line.strip();
            assertNull(PlayerChat.parse(text), line);
            assertNull(WorkOrder.parse(text), line);
            assertNull(SupplyRequest.parse(text), line);
            assertFalse(SupplyRequest.resembles(text), line);
            assertNull(TownRequest.parse(text), line);
            assertFalse(ChatIntent.starter(text), line);
        }
        for (String line : new String[]{"@Atlas how are you?", "hello", "what are your current tasks", "follow me"})
            assertNotNull(PlayerChat.parse(line), line);
    }

    @Test void unaddressedChatIsForwardedOnceWithoutTouchingTheGame() {
        var triage = triage(true);
        triage.unaddressed("Steve", "  anyone want to trade iron?  ");
        assertEquals(1, triage.queued());
        triage.tick();
        triage.tick();
        assertEquals(1, sent.size());
        var message = sent.getFirst();
        assertEquals(world, message.worldId());
        assertEquals("Steve", message.sender());
        assertEquals("anyone want to trade iron?", message.text());
        assertEquals("unaddressed", message.reason());
        assertEquals(now, message.sentAt());
        assertEquals(4, message.messageId().version());
        assertEquals(1, triage.forwarded());
    }

    @Test void disabledOrMissingControllerKeepsChatOnTheServer() {
        var off = triage(false);
        off.unaddressed("Steve", "hello there");
        off.begin("Steve", "@Atlas tell me a joke", false);
        assertNull(off.attach());
        off.end();
        off.tick();
        assertFalse(off.enabled());
        assertEquals(0, off.queued());
        var unlinked = new ChatTriage(null, true, message -> sent.add(message), () -> now, log::add);
        unlinked.unaddressed("Steve", "hello there");
        unlinked.tick();
        assertFalse(unlinked.enabled());
        assertTrue(sent.isEmpty());
    }

    @Test void invalidSendersAndTextAreCountedNotForwarded() {
        var triage = triage(true);
        for (String text : new String[]{"", "   ", "hi\u202eevil", "§cAdmin", "line\nbreak", "x".repeat(257)})
            triage.unaddressed("Steve", text);
        triage.unaddressed("AI.Atlas", "agents are excluded by name too");
        triage.unaddressed("bad name", "spaces");
        triage.tick();
        assertTrue(sent.isEmpty());
        assertEquals(8, triage.dropped());
    }

    @Test void boundedQueueDropsAndCountsWhileTheLinkIsBusy() {
        var triage = triage(true);
        accepting = false;
        for (int i = 0; i < ChatTriage.CAPACITY + 5; i++) triage.unaddressed("Steve", "message " + i);
        triage.tick();
        assertEquals(ChatTriage.CAPACITY, triage.queued());
        assertEquals(5, triage.dropped());
        accepting = true;
        triage.tick();
        assertEquals(ChatTriage.PER_TICK, sent.size());
        assertEquals("message 0", sent.getFirst().text());
        assertEquals(5, sent.getFirst().dropped());
        for (int i = 0; i < ChatTriage.CAPACITY; i++) triage.tick();
        assertEquals(ChatTriage.CAPACITY, sent.size());
        assertEquals(0, triage.queued());
        assertEquals(List.of("event=chat_triage_dropped reason=queue_full total=1"), log);
    }

    @Test void staleMessagesExpireWhileTheControllerIsAway() {
        var triage = triage(true);
        accepting = false;
        triage.unaddressed("Steve", "anyone around?");
        now += ChatTriage.STALE_MS + 1;
        triage.tick();
        assertEquals(0, triage.queued());
        assertEquals(1, triage.dropped());
        accepting = true;
        triage.tick();
        assertTrue(sent.isEmpty());
    }

    @Test void directRepliesAndAdmittedOrdersAreAnswered() {
        var triage = triage(true);
        // A crew report, deterministic factual reply or admitted owner order returns without a conversation.
        triage.begin("Steve", "@Atlas where are you?", false);
        triage.answered();
        triage.dispatched();
        triage.end();
        triage.begin("Owner", "@Atlas craft a crafting table", false);
        triage.dispatched();
        triage.end();
        triage.tick();
        assertEquals(List.of("handled", "handled"), reasons());
    }

    @Test void refusedDispatchesAndFullySkippedGroupsAreDropped() {
        var triage = triage(true);
        triage.begin("Steve", "@Atlas tell me a story", false);
        triage.end(); // No one free, rate limited, paused, busy or controller unavailable.
        triage.begin("Owner", "@everyone thoughts on the new wall?", true);
        triage.dispatched(); // Every member answered "skipped".
        triage.end();
        triage.tick();
        assertEquals(List.of("dropped", "dropped"), reasons());
        assertEquals("@Atlas tell me a story", sent.getFirst().text());
    }

    @Test void conversationsWithoutARealReplyAreQueuedOnceAfterTheLastOutcome() {
        var triage = triage(true);
        triage.begin("Steve", "@Atlas what do you think of my castle?", false);
        var id = triage.attach();
        assertNotNull(id);
        triage.dispatched();
        triage.end();
        triage.tick();
        assertTrue(sent.isEmpty(), "Still waiting for the reply");
        triage.settle(id, false, "fallback");
        triage.settle(id, false, "no_reply");
        triage.tick();
        assertEquals(List.of("fallback"), reasons());
        assertEquals(0, triage.tracked());

        triage.begin("Steve", "@Hermes hi, can we talk?", false);
        var answered = triage.attach();
        triage.dispatched();
        triage.end();
        triage.settle(answered, true, "no_reply");
        triage.tick();
        assertEquals(List.of("fallback", "handled"), reasons());
    }

    @Test void aGroupIsAnsweredWhenAnyMemberReplies() {
        var triage = triage(true);
        triage.begin("Owner", "@everyone what should we build next?", true);
        var first = triage.attach();
        var second = triage.attach();
        assertEquals(first, second);
        triage.dispatched();
        triage.end();
        triage.settle(first, false, "no_reply");
        triage.settle(second, true, "no_reply");
        triage.tick();
        assertEquals(List.of("handled"), reasons());

        triage.begin("Owner", "@everyone anyone up for a raid?", true);
        var one = triage.attach();
        var two = triage.attach();
        triage.dispatched();
        triage.end();
        triage.settle(one, false, "no_reply");
        triage.settle(two, false, "cancelled");
        triage.tick();
        assertEquals(List.of("handled", "cancelled"), reasons());
    }

    @Test void anOutcomeBeforeTheDispatchClosesIsStillCountedOnce() {
        var triage = triage(true);
        triage.begin("Steve", "@Atlas are you mad at me?", false);
        var id = triage.attach();
        triage.settle(id, false, "no_reply");
        triage.tick();
        assertTrue(sent.isEmpty());
        triage.dispatched();
        triage.end();
        triage.tick();
        assertEquals(List.of("no_reply"), reasons());
    }

    @Test void abandonedTrackersExpireAndLateOutcomesAreIgnored() {
        var triage = triage(true);
        triage.begin("Steve", "@Atlas you there?", false);
        var id = triage.attach();
        triage.dispatched();
        triage.end();
        now += ChatTriage.PATIENCE_MS + 1;
        triage.tick();
        triage.settle(id, false, "cancelled");
        triage.tick();
        assertEquals(List.of("no_reply"), reasons());
        assertEquals(0, triage.tracked());
    }

    @Test void trackingIsBounded() {
        var triage = triage(true);
        for (int i = 0; i < ChatTriage.TRACKED; i++) {
            triage.begin("Steve", "question " + i, false);
            assertNotNull(triage.attach());
            triage.dispatched();
            triage.end();
        }
        triage.begin("Steve", "one too many", false);
        assertNull(triage.attach());
        triage.dispatched();
        triage.end();
        assertEquals(ChatTriage.TRACKED, triage.tracked());
        assertEquals(1, triage.dropped());
    }

    @Test void requestsOutsideAChatDispatchAreNotTracked() {
        var triage = triage(true);
        assertNull(triage.attach()); // Console and desktop requests.
        triage.answered();
        triage.dispatched();
        triage.end();
        triage.settle(null, false, "no_reply");
        triage.settle(UUID.randomUUID(), false, "no_reply");
        triage.tick();
        assertTrue(sent.isEmpty());
    }
}
