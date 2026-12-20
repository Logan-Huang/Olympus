package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Plain item requests as players type them, including the 2026-12-19 live-play phrases. */
final class ItemRequestTest {
    private static SupplyRequest give(String item, int count) {
        return new SupplyRequest(SupplyRequest.Kind.GIVE, item, count, false, true);
    }

    private static void same(SupplyRequest expected, String... phrases) {
        for (var phrase : phrases) {
            var parsed = SupplyRequest.parse(phrase);
            assertNotNull(parsed, phrase);
            assertEquals(expected, new SupplyRequest(parsed.kind(), parsed.item(), parsed.count(), parsed.paired(),
                    parsed.handOver()), phrase);
        }
    }

    @Test void livePlayPhrases() {
        same(give("diamond", 3), "get me diamonds", "find diamonds", "Get me diamonds!", "i need diamonds",
                "can I have some diamonds", "get me some dias");
        same(give("diamond", 1), "find diamond", "find a diamond", "get me a diamond", "give me 1 diamond",
                "give me one diamond");
        same(give("stone_pickaxe", 1), "give me a stone pickaxe", "Give me a stone pickaxe.", "give me a stone pick",
                "give me stone pickaxe", "can i have a stone pickaxe please", "I need a stone pick axe",
                "bring me a stone pickaxe", "get me a stone pickaxe", "make me a stone pickaxe", "craft me a stone pickaxe",
                "give me a stone pickaxe pls", "give me a pickaxe", "i need a pick");
        same(give(ItemNames.LOGS, 16), "give me wood", "give me some wood", "gimme wood", "I need wood",
                "get me some logs", "give me logs", "can i have some wood?", "chop me some wood", "bring me some timber");
        same(give("oak_planks", 32), "give me 32 oak planks", "Give Me 32 Oak Planks!", "give me thirty two oak planks",
                "give me thirty-two oak plank", "give me 32 oak plank", "can I have 32 oak planks", "i need 32 oak planks",
                "give 32 oak planks to me", "bring me 32 oak boards", "give me 32 oak planks please", "get me 32 oak planks");
    }

    @Test void countsSynonymsAndTypos() {
        same(give("torch", 16), "i need 16 torches", "give me sixteen torches", "give me some torches", "get me 16 lights");
        same(give("stick", 12), "give me a dozen sticks", "give me 12 sticks");
        same(give("cobblestone", 10), "get me 10 cobble", "give me ten cobblestone", "bring me 10 rocks");
        same(give("cobblestone", 64), "give me a stack of cobblestone", "give me 64 cobblestone");
        same(give("iron_ingot", 3), "bring me 3 iron", "give me three iron ingots", "i need 3 ingots");
        same(give("crafting_table", 1), "give me a crafting table", "give me a workbench", "can i have a crafting table");
        same(give("furnace", 1), "give me a furnace", "make me a furnace");
        same(give("bread", 8), "can I have some bread");
        same(give(ItemNames.FOOD, 8), "give me food", "i need some food", "give me something to eat");
        same(give(ItemNames.PLANKS, 32), "give me planks", "give me some wooden planks");
        same(give("stone_pickaxe", 1), "give me a stome pickaxe", "give me a stone pikaxe");
        same(give("iron_pickaxe", 1), "give me an iron pickaxe", "give me a iron pick");
        same(give("wooden_axe", 1), "make me a wooden axe", "make me a wood axe");
        same(give("coal", 8), "get me some coal", "find coal");
        same(give("birch_log", 16), "give me some birch logs", "give me birch wood");
        same(give("diamond", 3), "get me dimonds", "get me diamons");
        assertEquals("reading “dimonds” as diamonds", SupplyRequest.parse("get me dimonds").note());
        assertEquals("reading “stome pickaxe” as stone pickaxe", SupplyRequest.parse("give me a stome pickaxe").note());
        assertNull(SupplyRequest.parse("give me 32 oak planks").note());
    }

    @Test void existingCrewOrdersKeepTheirMeaning() {
        var tool = SupplyRequest.parse("craft a stone pickaxe");
        assertEquals(SupplyRequest.Kind.TOOL, tool.kind());
        assertFalse(tool.handOver());
        assertEquals(SupplyRequest.Kind.STORE, SupplyRequest.parse("put all oak planks in the chest near me").kind());
        // A counted mob-drop hunt and the gunpowder order keep their own parsers.
        assertNull(SupplyRequest.parse("get 8 bones"));
        assertNull(SupplyRequest.parse("get 5 gunpowder"));
        assertNotNull(MobDrops.parse("get 8 bones"));
        // A recipient keeps a hand-over of a drop.
        assertEquals("string", SupplyRequest.parse("give me 8 string").item());
    }

    @Test void neverInventsItemsOrCommands() {
        for (var phrase : List.of("get me a village", "find a village", "find the end portal", "give me a house",
                "give me a command block", "give me a bedrock", "get me the moon", "find me a girlfriend",
                "give me 3 diamond; stop", "give me @everyone", "give me /op", "give me 9999 stone", "give me 0 torches",
                "give me 9 stone pickaxes", "find out what's happening",
                "get going", "get over here", "bring it on", "find a cave", "find the house", "give me a minute",
                "i need help", "i need a house", "i need to sleep", "give me a second", "i need you to follow me"))
            assertNull(SupplyRequest.parse(phrase), phrase);
    }

    @Test void numberWords() {
        assertEquals(1, ItemNames.number("a"));
        assertEquals(12, ItemNames.number("dozen"));
        assertEquals(25, ItemNames.number("twenty five"));
        assertEquals(32, ItemNames.number("thirty-two"));
        assertNull(ItemNames.number("lots"));
    }

    @Test void resolverIsClosed() {
        assertEquals("stone_pickaxe", ItemNames.resolve("stone pick").id());
        assertEquals(ItemNames.LOGS, ItemNames.resolve("wood").id());
        assertTrue(ItemNames.resolve("logs").plural());
        assertNull(ItemNames.resolve("command block"));
        assertNull(ItemNames.resolve("xyz"));
        // Short words never auto-correct: "hoe" is not "how".
        assertNull(ItemNames.resolve("how"));
        for (var phrase : ItemNames.phrases()) {
            var match = ItemNames.resolve(phrase);
            assertNotNull(match, phrase);
            assertTrue(match.id().matches("[a-z_]+"), phrase);
        }
    }
}
