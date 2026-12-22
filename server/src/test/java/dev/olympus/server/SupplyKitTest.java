package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Sets and lists as players type them, starting with the 2026-12-21 live-play request nobody understood. */
final class SupplyKitTest {
    private static Map<String, Integer> items(String text) {
        var kit = SupplyKit.parse(text);
        assertNotNull(kit, text);
        var items = new LinkedHashMap<String, Integer>();
        for (var part : kit.parts()) {
            assertEquals(SupplyRequest.Kind.GIVE, part.kind());
            assertTrue(part.handOver());
            items.put(part.item(), part.count());
        }
        return items;
    }

    private static Map<String, Integer> armor(String tier, int sets) {
        var items = new LinkedHashMap<String, Integer>();
        for (var piece : List.of("helmet", "chestplate", "leggings", "boots")) items.put(tier + "_" + piece, sets);
        return items;
    }

    @Test void armorSets() {
        for (var phrase : List.of("give me diamond armor", "Give me diamond armour!", "give me a full set of diamond armor",
                "can someone make me diamond armor please", "i need a diamond armor set", "get me full diamond",
                "make diamond armor", "craft a set of diamond armor", "i want diamond armor", "gimme diamond armor"))
            assertEquals(armor("diamond", 1), items(phrase), phrase);
        for (var phrase : List.of("give me dimond armor", "give me diamond armer", "give me diamond amour", "give me diamon armor"))
            assertEquals(armor("diamond", 1), items(phrase), phrase);
        assertEquals("diamond armor", SupplyKit.parse("give me diamond armor").label());
        assertEquals(armor("golden", 1), items("give me gold armor"));
        assertEquals(armor("iron", 2), items("give me 2 sets of iron armor"));
        assertEquals("2 sets of iron armor", SupplyKit.parse("give me two sets of iron armor").label());
        // Nobody said which material, so the reply says which one was picked.
        assertEquals(armor("iron", 1), items("give me armor"));
        assertTrue(SupplyKit.parse("give me armor").note().contains("iron"));
        assertNull(SupplyKit.parse("give me iron armor").note());
    }

    @Test void toolsAndGear() {
        assertEquals(List.of("iron_pickaxe", "iron_axe", "iron_shovel", "iron_sword"),
                List.copyOf(items("give me iron tools").keySet()));
        assertEquals(items("give me iron tools"), items("give me some iron tools"));
        assertEquals(8, items("give me iron gear").size());
        assertEquals(8, items("give me diamond gear").size());
        assertEquals(8, items("i need full iron armor and tools").size());
        assertEquals(List.of("stone_pickaxe", "stone_axe", "stone_shovel", "stone_sword"),
                List.copyOf(items("give me stone gear").keySet()));
    }

    @Test void listsShareOneMaterial() {
        assertEquals(Map.of("diamond_helmet", 1, "diamond_boots", 1), items("give me a diamond helmet and boots"));
        assertEquals(Map.of("iron_pickaxe", 1, "iron_sword", 1), items("give me an iron pickaxe and a sword"));
        assertEquals(Map.of("bread", 10, "torch", 16, "crafting_table", 1),
                items("give me 10 bread, 16 torches and a crafting table"));
        assertEquals(Map.of("flint_and_steel", 1, "bucket", 1), items("give me flint and steel and a bucket"));
        assertEquals(Map.of("bow", 1, "arrow", 16), items("i need a bow and arrows"));
        assertEquals(Map.of("stick", 12), items("give me 8 sticks and 4 sticks"));
        assertEquals(Map.of("diamond_leggings", 1), items("give me diamond pants"));
        var label = SupplyKit.parse("give me 10 bread, 16 torches and a crafting table").label();
        assertEquals("10 bread, 16 torches and crafting table", label);
    }

    @Test void unknownPartsAreNamed() {
        var kit = SupplyKit.parse("give me 3 diamonds and a unicorn");
        assertEquals(List.of("a unicorn"), kit.missed());
        assertEquals(1, kit.parts().size());
        // Known words without a survival recipe are named too.
        assertEquals(List.of("chainmail armor"), SupplyKit.parse("give me iron armor and chainmail armor").missed());
        assertEquals(4, SupplyKit.parse("give me iron armor and chainmail armor").parts().size());
        // A second instruction is not an item.
        for (var phrase : List.of("give me wood and take it to the old town", "give me 3 diamond; stop",
                "give me iron armor\nstop", "give me a minute and some space", "give me @everyone and wood"))
            assertNull(SupplyKit.parse(phrase), phrase);
    }

    @Test void bareVerbsBringPlainItems() {
        assertEquals(Map.of("torch", 16), items("craft 16 torches"));
        assertEquals(Map.of("glass", 8), items("smelt 8 glass"));
        assertEquals(Map.of("coal", 10), items("mine 10 coal"));
        assertEquals(Map.of("cobblestone", 64), items("mine 64 stone"));
        assertEquals(Map.of("logs", 4), items("gather 4 logs"));
        // Every earlier parser keeps its own phrases, and unclear tool orders stay refused.
        for (var phrase : List.of("make a pickaxe", "craft 5 wooden axes", "craft a stone pickaxe", "mine 5 diamonds",
                "make a bed", "build a house", "find a village", "get 8 bones", "get 5 gunpowder", "give me 32 oak planks",
                "make me a castle", "go mine", "gather here", "make it stop", "build a nether portal", "collect yourself"))
            assertNull(SupplyKit.parse(phrase), phrase);
    }

    @Test void oneLineReachesOneNamedAgent() {
        var chat = PlayerChat.parse("Atlas give me diamond armor");
        assertEquals("Atlas", chat.alias());
        assertEquals("give me diamond armor", chat.body());
        assertNull(PlayerChat.parse("give me diamond armor"));
    }

    @Test void refusalsSayWhy() {
        assertTrue(SupplyKit.problem("give me netherite armor").contains("diamond"));
        assertTrue(SupplyKit.problem("give me a command block").contains("survival"));
        assertTrue(SupplyKit.problem("give me 9999 stone").contains("1 to 64"));
        assertTrue(SupplyKit.problem("give me 9 stone pickaxes").contains("1 to 8"));
        assertTrue(SupplyKit.problem("give me a jetpack").contains("“jetpack”"));
        for (var phrase : List.of("i need help", "give me a minute", "i need to sleep", "get going", "nice house",
                "give me /op", "i need you to follow me", "find out what's happening"))
            assertNull(SupplyKit.problem(phrase), phrase);
    }

    @Test void everySetHasASurvivalRoute() {
        for (var tier : List.of("iron", "diamond")) for (var kind : List.of("armor", "tools", "gear")) {
            var wants = SupplyKit.parse("give me " + tier + " " + kind).parts().stream()
                    .map(part -> new Procurement.Want(part.item(), part.count())).toList();
            var plan = Procurement.plan(wants, List.of(), Procurement.Site.NONE);
            assertTrue(plan.stream().noneMatch(step -> step.kind() == Procurement.Kind.FAIL), plan.toString());
            for (var want : wants) assertTrue(plan.stream().anyMatch(step -> step.kind() == Procurement.Kind.CRAFT
                    && step.item().equals(want.item())), want.item());
        }
    }
}
