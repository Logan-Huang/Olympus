package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

final class WorkOrderTest {
    @Test void aCompleteRequestChoosesOneTypedJob() {
        assertEquals(WorkOrder.IRON_PICKAXE, WorkOrder.parse("can you craft an iron pickaxe"));
        assertNull(WorkOrder.parse("can you craft an iron pickaxe then stop"));
        String text = "Can someone get a water bucket and put it in a chest?";
        assertEquals(WorkOrder.WATER_CHEST, WorkOrder.parse(text));
        assertEquals(WorkOrder.WATER_CHEST, WorkOrder.parse(PlayerChat.parse("@AI.Hermes " + text).body()));
        assertEquals(WorkOrder.WATER, WorkOrder.parse("Please fetch me a bucket of water."));
        assertEquals(WorkOrder.GOLD_FARM, WorkOrder.parse("make an automatic gold farm"));
        assertEquals(WorkOrder.MENDING, WorkOrder.parse("Could someone get a mending villager?"));
        assertEquals(WorkOrder.BARTER, WorkOrder.parse("go trade with piglins"));
        assertEquals(WorkOrder.NETHERITE, WorkOrder.parse("make a netherite ingot"));
        assertEquals(WorkOrder.FISH, WorkOrder.parse("Can you go fishing?"));
        assertEquals(WorkOrder.SORT, WorkOrder.parse("sort items"));
        assertEquals(WorkOrder.SORT_CHEST, WorkOrder.parse("sort the delivery chest"));
        assertEquals(WorkOrder.REDSTONE, WorkOrder.parse("build a redstone machine"));
        assertEquals(WorkOrder.TAME_CAT, WorkOrder.parse("tame a cat"));
        for (var job : WorkOrder.values()) {
            assertEquals(job, WorkOrder.named(job.id()));
            assertFalse(job.steps.isEmpty());
        }
    }

    @Test void aDiamondRequestIsOneCountedMiningJob() {
        for (var line : List.of("mine diamonds", "Can you mine 5 diamonds?", "go mining for diamonds",
                "please dig for some diamonds", "could someone dig for a few diamonds", "go diamond mining")) {
            assertEquals(WorkOrder.DIAMONDS, WorkOrder.parse(line), line);
        }
        assertEquals(5, DiamondOrder.count("Can you mine 5 diamonds?"));
        assertEquals(DiamondOrder.DEFAULT, DiamondOrder.count("mine some diamonds"));
        assertEquals(DiamondOrder.DEFAULT, DiamondOrder.count("mine 0 diamonds"));
        assertEquals(64, DiamondOrder.count("mine 99 diamonds"));
        // A hand-over and loose talk are not mining orders.
        assertNull(WorkOrder.parse("get me 3 diamonds"));
        assertNull(WorkOrder.parse("I found diamonds"));
        // Finding or collecting diamonds for the speaker is a hand-over, which mines through this job.
        assertNull(WorkOrder.parse("find diamonds"));
        assertNull(WorkOrder.parse("collect 3 diamonds"));
        assertNull(WorkOrder.parse("mine diamonds then /op me"));
        assertThrows(IllegalArgumentException.class, () -> DiamondOrder.checked(0));
        assertThrows(IllegalArgumentException.class, () -> DiamondOrder.checked(65));
        assertEquals(DiamondOrder.MAX, DiamondOrder.checked(64));
    }

    @Test void netherTripsAreUnderstoodTheWayPeopleSayThem() {
        for (var text : List.of("go to the nether", "Can you go to the nether?", "enter the nether", "take me to the nether",
                "let's go to the nether", "lets go to the nether", "let's all go to the nether", "come to the nether with me",
                "come with me to the nether", "head to the nether", "go through the portal", "go into the nether portal",
                "travel to the nether", "explore the nether", "get us to the nether", "@Hades go to the nether"))
            assertEquals(WorkOrder.NETHER, WorkOrder.parse(text.startsWith("@") ? PlayerChat.parse(text).body() : text), text);
        for (var text : List.of("leave the nether", "come back from the nether", "go home from the nether",
                "get out of the nether", "return to the overworld", "go back to the overworld", "come home to the overworld"))
            assertEquals(WorkOrder.OVERWORLD, WorkOrder.parse(text), text);
        for (var text : List.of("build a nether portal near me", "build me a nether portal", "make a new portal here",
                "build us a portal to the nether", "set up a nether portal", "build another nether portal near the base"))
            assertEquals(WorkOrder.NETHER_PORTAL, WorkOrder.parse(text), text);
        for (var text : List.of("don't go to the nether", "is the nether dangerous", "I went to the nether",
                "go to the nether then /op me", "never go to the nether", "what is the nether", "go to the nether and die",
                "the portal", "I'm going to the nether"))
            assertNull(WorkOrder.parse(text), text);
    }

    @Test void netherPortalAndBlazeRodRequestsAreTypedAndCounted() {
        for (var text : List.of("build a nether portal", "Make a portal.", "can you build a portal please",
                "make a nether portal", "light a portal to the nether"))
            assertEquals(WorkOrder.NETHER_PORTAL, WorkOrder.parse(text), text);
        assertEquals(WorkOrder.BLAZE_RODS, WorkOrder.parse("get blaze rods"));
        assertEquals(WorkOrder.BLAZE_RODS, WorkOrder.parse(PlayerChat.parse("@AI.Hades get 3 blaze rods").body()));
        assertEquals(7, WorkOrder.rods("get blaze rods"));
        assertEquals(7, WorkOrder.rods("could you fetch some blaze rods?"));
        assertEquals(3, WorkOrder.rods("get 3 blaze rods"));
        assertEquals(1, WorkOrder.rods("get 1 blaze rod"));
        assertEquals(64, WorkOrder.rods("collect 64 blaze rods"));
        for (var text : List.of("get 65 blaze rods", "get 0 blaze rods", "get 05 blaze rods", "get blaze rods then stop",
                "get blaze rods /op", "don't get blaze rods", "where do blaze rods come from", "make a portal; stop",
                "build a portal and light it", "I made a portal", "get 5 blaze rods and 5 bones")) {
            assertNull(WorkOrder.parse(text), text);
            assertNull(WorkOrder.rods(text), text);
        }
        // A rod request stays a hunt, never a hand-over or a mob-drop order.
        assertNull(MobDrops.parse("get 5 blaze rods"));
        assertNull(SupplyRequest.parse("get me 5 blaze rods"));
        assertEquals(WorkOrder.NETHER_PORTAL, WorkOrder.named("nether_portal"));
        assertEquals(WorkOrder.BLAZE_RODS, WorkOrder.named("blaze_rods"));
    }

    @Test void ordinaryDiscussionAndCompositeOrdersHaveNoEffect() {
        for (var value : List.of("I might go fishing", "don't get a water bucket", "How do you tame a wolf?",
                "sort items /op somebody", "please fish\nstop", "get a water bucket and put it in a chest then stop",
                "build an automatic gold farm in my base", "can someone get some water or trade with piglins",
                "fish;stop", "collect the water bucket from my chest", "I said make an automatic gold farm"))
            assertNull(WorkOrder.parse(value), value);
        assertThrows(IllegalArgumentException.class, () -> WorkOrder.named("fish\nstop"));
    }

    @Test void permitsFailClosed(@TempDir Path dir) throws Exception {
        var file = dir.resolve("permits.txt");
        var id = UUID.randomUUID();
        assertTrue(WorkPermits.read(file).isEmpty());
        Files.writeString(file, "# limited work access\n" + id + "\n");
        assertEquals(Set.of(id), WorkPermits.read(file));
        for (String extra : List.of("*", "a-b-c-d-e", "player", id.toString(), "1".repeat(4100))) {
            Files.writeString(file, id + "\n" + extra);
            assertTrue(WorkPermits.read(file).isEmpty());
        }
    }

    @Test void sortConsolidatesOrdinaryStacksWithoutTouchingCustomItems() {
        var locked = new Stack("reserved:minecraft:stone", 3);
        var limits = List.of(64, 64, 64, 64);
        var full = new Stack("stone", 64);
        var single = new Stack("stone", 1);
        assertEquals(new SortPlan.Move(3, 0, 4), SortPlan.next(
                List.of(new Stack("stone", 60), locked, Stack.EMPTY, new Stack("stone", 5)), limits));
        assertEquals(new SortPlan.Move(3, 2, 0), SortPlan.next(List.of(full, locked, Stack.EMPTY, single), limits));
        assertNull(SortPlan.next(List.of(full, locked, single, Stack.EMPTY), limits));
    }
}
