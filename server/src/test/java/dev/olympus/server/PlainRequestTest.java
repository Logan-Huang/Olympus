package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class PlainRequestTest {
    private static PlainRequest.Kind kind(String text) {
        var plain = PlainRequest.parse(text);
        return plain == null ? null : plain.kind();
    }

    @Test void houseRequestsStartTheHouseFlow() {
        for (var phrase : List.of("build a house near me", "make house", "Build a house near me.", "build me a house",
                "build us a house here", "make a house", "can you build a house", "could someone build us a small house?",
                "build a home", "build a base near me", "build a shelter", "put up a house", "make me a little house",
                "build a starter house", "start building a house", "please build a house near us", "i need a house",
                "we need a house here", "construct a house next to me", "build the house", "make us a cabin",
                "build a hut nearby", "i want to build a house", "i want you to build a house", "we need a new house")) {
            assertEquals(PlainRequest.Kind.BUILD_HOUSE, kind(phrase), phrase);
            assertTrue(ChatIntent.starter(phrase), phrase);
            assertNull(SupplyRequest.parse(phrase), phrase);
        }
        // The original starter phrase keeps working.
        assertTrue(ChatIntent.starter("Build us a starter base before nightfall."));
        // Only that phrase keeps the three-agent shelter; plain house phrases become an owner house order.
        assertTrue(ChatIntent.shelter("Build us a starter base before nightfall."));
        assertFalse(ChatIntent.shelter("build a house near me"));
        assertFalse(ChatIntent.shelter("make house"));
        assertEquals(ChatIntent.ORDER, ChatIntent.parse("Build us a starter base before nightfall."));
        // Designs stay designs.
        assertNotEquals(PlainRequest.Kind.BUILD_HOUSE, kind("plan a house with a steep roof"));
        assertFalse(PlainRequest.buildHouse("don't build a house"));
        assertFalse(PlainRequest.buildHouse("the house is nice"));
        assertFalse(PlainRequest.buildHouse("build a house with a steep roof and a garden"));
    }

    @Test void aHouseCanBeOrderedWithANetherPortal() {
        for (var phrase : List.of("build a house with a nether portal", "Build me a house with a nether portal please!",
                "build a house with a nether portal near me", "build us a house and a portal", "make a base with a portal",
                "can you build a small house with its own nether portal next to it", "i want a house with a nether portal")) {
            assertEquals(PlainRequest.Kind.BUILD_HOUSE, kind(phrase), phrase);
            assertTrue(ChatIntent.starter(phrase), phrase);
            assertTrue(PlainRequest.housePortal(phrase), phrase);
            assertFalse(PlainRequest.portalBeside(phrase), phrase);
            assertNull(WorkOrder.parse(phrase), phrase);
        }
        for (var phrase : List.of("build a house near me", "make house", "build a nether portal", "find a nether portal",
                "don't build a house with a portal", "build a house with a portal and a moat", "the house with a portal"))
            assertFalse(PlainRequest.housePortal(phrase), phrase);
        for (var phrase : List.of("add a nether portal to the house", "build a portal next to the house", "build a nether portal by our base",
                "can you put a nether portal beside my house?", "give the house a nether portal", "build a portal for the house"))
            assertTrue(PlainRequest.portalBeside(phrase), phrase);
        for (var phrase : List.of("build a nether portal", "build a nether portal here", "go through the portal by the house",
                "build a house", "don't build a portal by the house"))
            assertFalse(PlainRequest.portalBeside(phrase), phrase);
    }

    @Test void finishRequestsResumeTheHouse() {
        for (var phrase : List.of("finish building the house", "finish the house", "Finish the house!", "continue building",
                "keep building", "resume building", "finish building", "get back to building", "continue the house",
                "keep building the house", "finish house", "can you finish the house", "please finish building the house",
                "resume the build", "continue construction", "back to building", "keep working on the house"))
            assertEquals(PlainRequest.Kind.FINISH_HOUSE, kind(phrase), phrase);
        for (var phrase : List.of("don't finish the house", "the house is finished", "finish", "keep going",
                "build a new house"))
            assertNotEquals(PlainRequest.Kind.FINISH_HOUSE, kind(phrase), phrase);
        // Phrases the existing house handler already owns keep routing there.
        assertTrue(PlayerChat.finishHome("finish the house"));
        assertTrue(PlayerChat.finishHome("finish building the house"));
    }

    @Test void placesAreNamedOrDeclined() {
        assertEquals(new PlainRequest(PlainRequest.Kind.PLACE, "village"), PlainRequest.parse("find a village"));
        assertEquals("village", PlainRequest.place("find the nearest village"));
        assertEquals("village", PlainRequest.place("where is a village?"));
        assertEquals("stronghold", PlainRequest.place("find the end portal"));
        assertEquals("stronghold", PlainRequest.place("find a stronghold"));
        assertEquals("fortress", PlainRequest.place("find a nether fortress"));
        assertEquals("cave", PlainRequest.place("find a cave"));
        assertEquals("cave", PlainRequest.place("find me a cave"));
        assertEquals("trees", PlainRequest.place("find a forest"));
        assertEquals("end_city", PlainRequest.place("find an end city"));
        assertNull(PlainRequest.place("find diamonds"));
        assertNull(PlainRequest.place("find a girlfriend"));
        assertTrue(PlayerChat.cave(PlainRequest.landmarkQuestion("cave")));
        assertTrue(PlayerChat.trees(PlainRequest.landmarkQuestion("trees")));
        assertTrue(PlayerChat.home(PlainRequest.landmarkQuestion("home")));
        assertEquals("water", PlayerChat.findBlock(PlainRequest.landmarkQuestion("water")));
        assertTrue(PlainRequest.unsupported("stronghold").contains("End portal"));
        assertTrue(PlainRequest.unsupported("end_city").contains("raid an End city"));
        // Existing factual answers keep their own route.
        assertNull(PlainRequest.route("where is the house", false, PlayerChat.factual("where is the house")));
    }

    @Test void requestsNothingMatchedGetHelp() {
        for (var phrase : List.of("give me a command block", "find a girlfriend", "kill the zombie", "go mine",
                "can you dance for me and then build a castle", "i want a dragon", "fly me to the end", "help me"))
            assertEquals(PlainRequest.Kind.HELP, kind(phrase), phrase);
        for (var phrase : List.of("lol nice", "hello", "the sun is nice", "gg", "brb", "what a view", "nice house"))
            assertNull(PlainRequest.parse(phrase), phrase);
        // Help only replaces silence for unaddressed messages. Talk to a named agent stays a conversation.
        assertNull(PlainRequest.route("kill the zombie", true, false));
        assertEquals(PlainRequest.Kind.HELP, PlainRequest.route("kill the zombie", false, false).kind());
        var help = PlainRequest.help();
        for (var example : List.of("give me 32 oak planks", "get me a stone pickaxe", "find diamonds",
                "build a house near me", "finish the house", "my request"))
            assertTrue(help.contains(example), example);
        for (var example : List.of("give me 32 oak planks", "get me a stone pickaxe", "I need 16 torches", "find diamonds"))
            assertNotNull(SupplyRequest.parse(example), example);
        assertTrue(PlainRequest.buildHouse("build a house near me"));
        assertTrue(PlainRequest.finishHouse("finish the house"));
    }

    @Test void untrustedTextIsBounded() {
        assertNull(PlainRequest.parse("build a house\nstop"));
        assertNull(PlainRequest.parse("x".repeat(200)));
        assertNull(PlainRequest.parse(null));
    }

    @Test void aSimpleHouseIsTheCrewsOwnDesign() {
        assertTrue(PlainRequest.simpleHouse("build a simple house near me"));
        assertTrue(PlainRequest.simpleHouse("Build me a quick cabin here"));
        assertFalse(PlainRequest.simpleHouse("build a house near me"));
        // Only a named spot keeps the house from moving to better ground.
        for (var phrase : List.of("build us a house here", "Build a house right here!", "build a house over here, please", "we need a house here",
                "build a house with a nether portal here")) assertTrue(PlainRequest.houseHere(phrase), phrase);
        for (var phrase : List.of("build a house near here", "build a house near me", "build a house", "build a hut nearby",
                "come here", "is there a house here", "build a house close to here")) assertFalse(PlainRequest.houseHere(phrase), phrase);
        assertFalse(PlainRequest.simpleHouse("a simple question"));
    }
}
