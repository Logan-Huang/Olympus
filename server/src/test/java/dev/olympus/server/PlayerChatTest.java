package dev.olympus.server;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PlayerChatTest {
    @Test void projectCrewQuestionsUseTheCurrentServerReport() {
        assertTrue(PlayerChat.directReply("who is working on the house", true));
        assertTrue(PlayerChat.houseCrew("Who's building our new house right now?"));
        assertTrue(PlayerChat.houseCrew("Which agents are assigned to my project?"));
        assertFalse(PlayerChat.houseCrew("Start building the house"));
    }
    @Test void nearbyResourcesUseWitnessedBlockIds() {
        assertEquals("iron_ore", PlayerChat.findBlock("Where can I find iron?"));
        assertEquals("spruce_log", PlayerChat.findBlock("Have you seen any spruce logs nearby?"));
        assertTrue(PlayerChat.factual("Can you see any stone?"));
        assertNull(PlayerChat.findBlock("where are you?"));
        assertNull(PlayerChat.findBlock("have you seen Atlas?"));
    }
    @Test void aCallForAnAnswerAndOneTypoCanBeHandledWithoutIssuingWork() {
        assertTrue(PlayerChat.factual("can someone respond to me"));
        assertTrue(PlayerChat.checkIn("Guys, can anyone hear me?"));
        assertFalse(PlayerChat.factual("can someone respond to me /stop"));
        assertNull(PlayerChat.parse("don't fish"));
        var roster = new Roster(java.util.List.of(new Agent("Poseidon", "Poseidon")));
        assertTrue(roster.unknown("Poseiden").contains("@Poseidon"));
        assertTrue(roster.find("Poseiden").isEmpty());
    }

    @Test void onlyExactFollowRequestsMayDropTheMentionPrefix() {
        for (String line : new String[]{"apollo follow me", "@Apollo follow me", "AI.Apollo, please follow me!",
                "Apollo can you follow me?", "@AI.Apollo: follow me, please"}) {
            var chat = PlayerChat.parse(line);
            assertTrue(chat.alias().equalsIgnoreCase("Apollo"));
            assertTrue(PlayerChat.escort(chat.body()));
            assertFalse(PlayerChat.endEscort(chat.body()));
        }
        assertTrue(PlayerChat.endEscort(PlayerChat.parse("Apollo stop following me").body()));
        assertTrue(PlayerChat.endEscort(PlayerChat.parse("stop following me").body()));
        assertNull(PlayerChat.parse("follow me").alias());
        for (String line : new String[]{"Apollo is following me", "Apollo follow me /op", "Apollo follow Omitron_",
                // "make me a sword" is now an item request (stone sword), so the unsupported example is a castle.
                "Apollo make me a castle", "Is someone following me?", "Apollo follow me\nstop", "Apollo follow me to town"})
            assertNull(PlayerChat.parse(line), line);
    }

    @Test void onlyExactResumeInstructionsCanDispatchTheRecordedHouse() {
        for (var text : new String[]{"Can you finish building the house", "@Atlas, please resume our house!",
                "Atlas finish the house", "@crew could someone help finish our shared home?", "continue work on the house"}) {
            var chat = PlayerChat.parse(text);
            assertNotNull(chat, text);
            assertTrue(PlayerChat.finishHome(chat.body()), text);
            assertTrue(PlayerChat.factual(chat.body()), text);
        }
        for (var text : new String[]{"why did you stop building the house?", "why did the building stop for no reason",
                "where are the trees?", "which direction are the nearest trees?", "where can we find wood?"}) {
            assertTrue(PlayerChat.factual(text), text);
            assertFalse(PlayerChat.finishHome(text), text);
        }
        for (var text : new String[]{"don't finish the house", "finish the house then leave", "did you finish the house?",
                "resume the house /stop", "I told Bob to finish the house", "finish the house\n/stop", "build a new house"})
            assertFalse(PlayerChat.finishHome(text), text);
    }

    @Test void signedChatExamplesStayOnTheServer() {
        for (String text : new String[]{"hey guys", "where is the house", "@Apollo where are you",
                "Apollo where are you?", "why has no one started building a house yet either",
                "where is the nearest cave entrance?", "@Artemis why is the bed not being crafted",
                "@crew how is the house going?", "@Athena what are your coords?"}) {
            var addressed = PlayerChat.parse(text);
            assertNotNull(addressed, text);
            assertTrue(PlayerChat.factual(addressed.body()), text);
        }
        for (String text : new String[]{"Can we all regroup here", "Everyone, come here!",
                "@crew can you all meet up here?", "regroup here", "Hermes come here"}) {
            var addressed = PlayerChat.parse(text);
            assertNotNull(addressed, text);
            assertTrue(PlayerChat.rally(addressed.body()), text);
            assertFalse(PlayerChat.factual(addressed.body()), text);
        }
        for (String text : new String[]{"Artemis can you craft a bed", "@Artemis can you craft a bed?"}) {
            var addressed = PlayerChat.parse(text);
            assertEquals("Artemis", addressed.alias());
            assertEquals(WorkOrder.BED, WorkOrder.parse(addressed.body()));
        }
        for (String text : new String[]{"come here /op", "go regroup here then mine", "don't come here",
                "regroup here 12 40 1", "come here\nstop", "where are you /say", "I said let’s meet here tomorrow"}) {
            assertFalse(PlayerChat.rally(text), text);
            assertFalse(PlayerChat.factual(text), text);
        }
        assertNull(WorkOrder.parse("can you craft a bed and then leave"));
        assertEquals(WorkOrder.BED, WorkOrder.parse("Please craft a bed"));
    }

    @Test void signedCrewAndSupplyExamplesBypassConversation() {
        var group = PlayerChat.parse("@Everyone what are your current tasks");
        assertEquals("Everyone", group.alias());
        assertTrue(PlayerChat.tasks(group.body()));
        assertTrue(PlayerChat.factual(group.body()));
        assertTrue(PlayerChat.tasks("Who is doing what right now?"));
        assertTrue(PlayerChat.tasks("What's your job?"));
        assertFalse(PlayerChat.tasks("what are your tasks /stop"));
        var powder = PlayerChat.parse("@Atlas get 5 gunpowder");
        assertEquals("Atlas", powder.alias());
        assertEquals(5, PlayerChat.gunpowder(powder.body()));
        assertEquals(64, PlayerChat.gunpowder("Can someone collect 64 gun powder?"));
        assertTrue(PlayerChat.supplyInstruction("get 90 gunpowder"));
        assertTrue(PlayerChat.supplyInstruction("can you fetch 5 blaze rods"));
        assertFalse(PlayerChat.supplyInstruction("should I collect some coal?"));
        assertEquals("Atlas", PlayerChat.parse("Atlas go get 1 gunpowder").alias());
        for (String text : new String[]{"get 0 gunpowder", "get -1 gunpowder", "get 65 gunpowder",
                "get 5 gunpowder then stop", "get 5 gunpowder /op", "don't get 5 gunpowder"})
            assertEquals(0, PlayerChat.gunpowder(text));
    }

    @Test void greetingsAndDirectMessages() {
        for (String text : new String[]{"hello", "hello everyone!", "Olympus", "Hey, crew!"}) {
            assertEquals(new PlayerChat(null, "hello", true), PlayerChat.parse(text));
        }
        assertEquals(new PlayerChat("ares", "hello", true), PlayerChat.parse("@ares"));
        assertEquals(new PlayerChat("Ares", "how are you?", false), PlayerChat.parse("@AI.Ares, how are you?"));
        assertEquals(new PlayerChat("Ares", "wait", false), PlayerChat.parse("@Ares wait"));
    }
    @Test void socialChatReachesLocalDialogueAndFactsStayAuthoritative() {
        for (var text : java.util.List.of("hello", "How are you?", "thanks", "what's up?", "bye")) {
            assertFalse(PlayerChat.directReply(text, true), text);
            assertTrue(PlayerChat.directReply(text, false), text);
        }
        assertTrue(PlayerChat.directReply("Can you see any stone?", true));
        assertTrue(PlayerChat.directReply("what are you doing?", true));
    }

    @Test void smallTalkHasNoTaskOrCommandSideEffects() {
        for (String line : new String[]{"hello", "hey team!", "Yo", "how are you?", "thanks", "what's up?"}) {
            assertTrue(PlayerChat.factual(line));
            assertNotNull(PlayerChat.smallTalk(line, 1, 20, 20));
        }
        assertTrue(PlayerChat.smallTalk("how are you", 1, 4, 20).contains("hurt"));
        assertNull(PlayerChat.smallTalk("what are you doing?", 1, 20, 20));
        assertNull(PlayerChat.smallTalk("hey /stop", 1, 20, 20));
    }
    @Test void onlyRecognizesCompleteStatusQuestions() {
        assertNotNull(PlayerChat.parse("what are you doing right now?"));
        assertNotNull(PlayerChat.parse("what is happening right now"));
        assertTrue(PlayerChat.statusQuestion(PlayerChat.parse("@Hades what's your goal?").body()));
        assertFalse(PlayerChat.statusQuestion("what are you doing right now? /stop"));
        assertNull(PlayerChat.parse("Hey Logan, what are you doing?"));
    }
    @Test void avoidUnrelatedChat() {
        for (String text : new String[]{"hi Logan", "go @ares", "hello people", "/stop", "@", "olympus build", "@ares/stop"}) {
            assertNull(PlayerChat.parse(text));
        }
    }
}
