package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StockQuestionTest {
    private static final String HERE = "minecraft:overworld";

    private static StorageLedger.Chest box(String dimension, String kind, int x, boolean crew, boolean verified) {
        return new StorageLedger.Chest(dimension, x, 69, -7, 1200, kind, crew, true, verified,
                Map.of("diamond", 9, "oak_log", 22), Map.of("oak_log", 6), Map.of("iron_axe", 1), null, null);
    }

    @Test void factualQuestionsAreNotCommands() {
        for (String phrase : List.of("Where are our oak logs stored?", "Where are the barrels?",
                "What's in storage?", "How many logs do we have in storage?")) {
            assertTrue(PlayerChat.factual(phrase));
            assertEquals(ChatIntent.CHAT, ChatIntent.parse(phrase));
            assertEquals("Athena", PlayerChat.parse("Athena " + phrase).alias());
        }
        for (String message : List.of("Where are the trees?", "Take all our oak logs from storage",
                "empty storage", "what's in storage? /stop", "crew stock report\n/stop"))
            assertNull(StockQuestion.parse(message));
    }

    @Test void reportIsScopedToVerifiedCrewGoodsInTheSpeakersDimension() {
        var boxes = List.of(box(HERE, "chest", 3, true, true), box(HERE, "barrel", 4, true, true),
                box(HERE, "chest", 5, false, true), box(HERE, "chest", 6, true, false),
                box("minecraft:the_nether", "chest", 7, true, true));
        assertEquals("We can use 6 oak logs in the chest at 3, 69, -7 and 6 oak logs in the barrel at 4, 69, -7. I still need to check 1 container.",
                StockQuestion.parse("Where are our oak logs stored?").answer(boxes, HERE));
        assertEquals("We can use 6 oak logs in the barrel at 4, 69, -7.",
                StockQuestion.parse("What's in the barrels?").answer(boxes, HERE));
        assertFalse(StockQuestion.parse("What's in storage?").answer(boxes, HERE).contains("diamond"));
        assertTrue(StockQuestion.parse("How many sticks do we have in storage?").answer(boxes, HERE)
                .startsWith("I can't confirm"));
    }
}
