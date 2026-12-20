package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CrewQuestionTest {
    private final CrewQuestion.Report hermes = new CrewQuestion.Report("Hermes", Map.of("diamond", 3, "diamond_axe", 1), Map.of("iron_boots", 1));
    private final CrewQuestion.Report ares = new CrewQuestion.Report("Ares", Map.of("diamond_helmet", 2, "diamond", 4),
            Map.of("diamond_boots", 1, "diamond_chestplate", 1, "diamond_leggings", 1));
    private final List<CrewQuestion.Report> crew = List.of(hermes, ares);

    @Test void ordinaryChatFindsGearWithoutAnAtSignOrAnOrder() {
        for (var text : List.of("does anyone have diamond armor yet", "Guys, does anybody have diamond armour yet?!",
                "who has diamond armor", "has anyone got any diamond armor?", "anyone got diamond armor", "do we have diamond armor?")) {
            assertNotNull(PlayerChat.parse(text), text);
            assertNull(WorkOrder.parse(text));
            var question = CrewQuestion.parse(text);
            assertTrue(question.team());
            assertEquals("diamond_armor", question.item());
            assertTrue(question.answer(crew).contains("Ares has diamond boots, diamond chestplate, diamond helmet ×2, diamond leggings (3 worn)"));
            assertFalse(question.answer(crew).contains("Hermes"));
            assertTrue(question.answer(List.of(hermes)).contains("don't have diamond armor yet"));
        }
    }

    @Test void countSetsPerPlayerAndNeverUseAPickaxeAsAnAxe() {
        assertTrue(CrewQuestion.parse("does anyone have a full set of diamond armor?").answer(crew).contains("×1"));
        assertTrue(CrewQuestion.parse("is anyone wearing full diamond armour?").answer(crew).contains("wearing full diamond armor yet"));
        assertTrue(CrewQuestion.parse("how many diamonds do we have?").answer(crew).contains("×7"));
        assertTrue(CrewQuestion.parse("who is wearing diamond armor?").answer(crew).contains("(3 worn)"));
        assertTrue(CrewQuestion.parse("does anyone have an axe?").answer(List.of(new CrewQuestion.Report("Hades",
                Map.of("iron_pickaxe", 1), Map.of()))).contains("don't have an axe"));
        var direct = PlayerChat.parse("@Ares do you have iron boots?");
        assertFalse(CrewQuestion.parse(direct.body()).team());
        assertTrue(CrewQuestion.parse(direct.body()).answer(List.of(ares)).contains("don't have iron boots"));
        assertEquals("I couldn't reach anyone to check.", CrewQuestion.parse("who has food?").answer(List.of()));
    }

    @Test void theCrewCanReportRealPickProgressWithoutConfusingItWithArmor() {
        assertEquals("I checked all 2 of us. Nobody has diamond armor yet. Hades has an iron pick.",
                CrewQuestion.parse("does anyone have diamond armor yet").answer(List.of(
                        new CrewQuestion.Report("Hades", Map.of("iron_pickaxe", 1), Map.of()),
                        new CrewQuestion.Report("Ares", Map.of(), Map.of()))));
        assertEquals("iron_pickaxe", CrewQuestion.parse("who has iron picks?").item());
        assertTrue(PlayerChat.challenge("Spar with me!"));
        assertFalse(PlayerChat.challenge("Spar with Logan"));
        assertFalse(PlayerChat.challenge("duel me /kill"));
        assertNull(PlayerChat.parse("duel me"));
    }

    @Test void hungerQuestionsUseActualSuppliesAndHealth() {
        var hungry = new CrewQuestion.Report("Demeter", Map.of("pufferfish", 1), Map.of(), 12, 20);
        var packed = new CrewQuestion.Report("Hermes", Map.of("sweet_berries", 2), Map.of(), 6, 14);
        var hurt = new CrewQuestion.Report("Athena", Map.of(), Map.of(), 17, 8);
        for (var line : List.of("who needs food?", "anyone hungry?", "does anyone need some food?")) {
            assertTrue(PlayerChat.factual(line));
            var answer = CrewQuestion.parse(line).answer(List.of(hungry, packed, hurt));
            assertTrue(answer.contains("Demeter (12/20)") && answer.contains("Athena (17/20)"));
            assertFalse(answer.contains("Hermes"));
        }
        var direct = CrewQuestion.parse(PlayerChat.parse("@Demeter do you need food?").body());
        assertFalse(direct.team());
        assertTrue(direct.answer(List.of(hungry)).contains("toss me some food"));
        assertTrue(CrewQuestion.parse("Are you hungry?").answer(List.of(packed)).contains("something to eat"));
        assertNull(CrewQuestion.parse("who needs food? /op"));
    }

    @Test void doesntTreatCommandsOrUnrelatedDiscussionAsSupplyChecks() {
        for (var text : List.of("who has my keys?", "do you have a girlfriend", "what if anyone has diamond armor",
                "does anyone have diamond armor? /op", "does anyone have diamond armor\nstop", "go get diamond armor",
                "how do I fix a pickaxe?", "does Omitron_ have tools", "has anyone found my chest?")) {
            assertNull(CrewQuestion.parse(text), text);
            assertNull(PlayerChat.parse(text), text);
        }
    }
}
