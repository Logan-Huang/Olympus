package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class HouseDutyTest {
    private static final String LOST = "no safe route to the crew";

    @Test void anotherCrewTakesOverAfterAPauseAndNotBefore() {
        var duty = new HouseDuty();
        assertFalse(duty.pending());
        duty.stopped("Atlas", "failed", LOST, false, 0, 962);
        assertTrue(duty.pending());
        assertFalse(duty.due(962 + HouseDuty.FIRST - 1));
        assertTrue(duty.due(962 + HouseDuty.FIRST));
        duty.started();
        assertFalse(duty.due(1_000_000));
    }

    @Test void theFirstHomeCallsItsCrewWhenChanceDoesNotBringOne() {
        assertFalse(HouseDuty.callCrew(0, 0));
        assertFalse(HouseDuty.callCrew(1, HouseDuty.MEET - 1));
        assertTrue(HouseDuty.callCrew(2, 0));
        assertTrue(HouseDuty.callCrew(0, HouseDuty.MEET));
    }

    /** Seed 7028296076307901882: Apollo had 255 boards 128 blocks away, and an empty-handed crew spent 7,200 ticks looking for wood. */
    @Test void whoeverCarriesTheTimberComesBackFirst() {
        double apollo = HouseDuty.effort(128, 0, false, false, 255);
        assertTrue(apollo < HouseDuty.effort(25, 0, false, false, 9));
        assertTrue(apollo > HouseDuty.effort(25, 0, false, false, 168));
        assertTrue(HouseDuty.effort(10, 0, false, false, 0) < HouseDuty.effort(40, 0, false, false, 20));
        assertTrue(HouseDuty.effort(20, 0, false, true, 100) > HouseDuty.effort(40, 0, false, false, 0));
    }

    @Test void aWalledInBuilderDoesNotMakeTheHouseWaitLonger() {
        var duty = new HouseDuty();
        for (int i = 0; i < 8; i++) duty.stopped("Apollo", "failed", LOST, false, 0, 1000);
        assertTrue(duty.due(1000 + HouseDuty.FIRST));
        assertEquals(0, duty.attempts());
    }

    @Test void aWalledInBuilderIsNotAskedAgainUntilTheyMoved() {
        assertTrue(HouseDuty.stillStuck(0, 200));
        assertFalse(HouseDuty.stillStuck(16, 200));
        assertFalse(HouseDuty.stillStuck(0, HouseDuty.LONGEST));
    }

    @Test void onlyAMissingWayMovesTheHouse() {
        assertTrue(HouseDuty.unreachable(LOST));
        assertTrue(HouseDuty.unreachable("crew could not reach the meeting point"));
        assertFalse(HouseDuty.unreachable("supplying PLANKS no reachable unclaimed trunk"));
        assertFalse(HouseDuty.unreachable("safety interruption during surveying Tide house"));
    }

    @Test void failuresWithoutANewBlockWaitLongerButNeverEnd() {
        var duty = new HouseDuty();
        int tick = 0, before = 0;
        for (int i = 0; i < 40; i++) {
            duty.stopped("Atlas", "failed", "no safe site", false, 0, tick);
            int wait = 0;
            while (!duty.due(tick + wait)) wait += 100;
            assertTrue(wait >= before && wait <= HouseDuty.LONGEST, "wait " + wait);
            before = wait;
            tick += wait;
            duty.started();
        }
        assertEquals(HouseDuty.LONGEST, before);
    }

    @Test void aNewBlockRestoresPatience() {
        var duty = new HouseDuty();
        for (int i = 0; i < 5; i++) duty.stopped("Atlas", "failed", "grading deadline", false, 7, 0);
        assertFalse(duty.due(HouseDuty.FIRST));
        duty.stopped("Atlas", "failed", "grading deadline", false, 8, 0);
        assertTrue(duty.due(HouseDuty.FIRST));
        assertEquals(1, duty.attempts());
    }

    @Test void deathAndDangerAreNotHeldAgainstTheSite() {
        var duty = new HouseDuty();
        // The live wording: a builder who dies ends as a cancelled task with an ordinary detail.
        for (int i = 0; i < 6; i++)
            duty.stopped("Athena", "cancelled", "returning to crafting architectural details", true, 11, 23_118);
        assertEquals(0, duty.attempts());
        assertEquals("Athena died", duty.reason());
        assertTrue(duty.due(23_118 + HouseDuty.DANGER));
        duty.stopped("Athena", "cancelled", "safety interruption during building", false, 11, 0);
        assertEquals(0, duty.attempts());
        assertEquals("Athena had to get out of danger", duty.reason());
    }

    @Test void callingItOffForgetsEverything() {
        var duty = new HouseDuty();
        duty.stopped("Atlas", "failed", LOST, false, 3, 0);
        duty.drop();
        assertFalse(duty.pending());
        assertEquals(0, duty.attempts());
        assertEquals("", duty.reason());
    }

    @Test void theNoticeSaysWhereItStandsWhyAndWhatHappensNext() {
        var duty = new HouseDuty();
        duty.stopped("Atlas", "failed", LOST, false, 0, 100);
        assertEquals("Tide house is on hold at 0 of 181 blocks: Atlas couldn't find a way to the building site. "
                + "Another crew takes over in about 10 seconds.", duty.notice("Tide house", 0, 181, 100));
        duty.waiting("it needs three free builders", 500);
        assertEquals("Tide house is on hold at 0 of 181 blocks: it needs three free builders. "
                + "Another crew takes over in about 5 seconds.", duty.notice("Tide house", 0, 181, 500));
        assertTrue(duty.notice("Tide house", 0, 181, 700).endsWith("as soon as builders are free."));
    }

    @Test void logWordingBecomesPlainWords() {
        assertEquals("Apollo couldn't find a way back to the site",
                HouseDuty.explain("Apollo", "failed", "crafting architectural details no progress toward destination", false));
        assertEquals("Apollo couldn't find enough wood nearby",
                HouseDuty.explain("Apollo", "failed", "supplying LOGS gather 0/4 no reachable unclaimed trunk in surveyed area", false));
        assertEquals("no spot for a house was found, the ground there is too steep",
                HouseDuty.explain("Apollo", "failed", "no safe site · ground too uneven · 3215 sites checked", false));
        assertEquals("the crew still needs 12 stone bricks",
                HouseDuty.explain("Apollo", "failed", "exact plan needs 12 more stone_bricks", false));
        assertEquals("the crew has no source for glass pane x16, stone bricks x9",
                HouseDuty.explain("Apollo", "failed", "need exact Studio materials {glass_pane=16, stone_bricks=9}", false));
        assertEquals("Apollo couldn't use a crafting table",
                HouseDuty.explain("Apollo", "failed", "crafting wooden_axe installing crafting_table no safe side alcove", false));
        assertEquals("Apollo was called away", HouseDuty.explain("Apollo", "cancelled", "walking", false));
        assertTrue(HouseDuty.explain("Apollo", "failed", "x".repeat(400), false).length() < 130);
    }

    @Test void theSearchMovesRoundTheAskedForPlace() {
        assertArrayEquals(new int[]{0, 0}, HouseDuty.around(0));
        var seen = new HashSet<String>();
        for (int i = 0; i <= 12; i++) {
            var at = HouseDuty.around(i);
            assertTrue(Math.abs(at[0]) + Math.abs(at[1]) <= 42);
            assertTrue(seen.add(at[0] + "," + at[1]), "repeated " + i);
        }
        assertTrue(Math.abs(HouseDuty.around(1000)[0]) + Math.abs(HouseDuty.around(1000)[1]) <= 42);
    }

    @Test void theShoppingListNamesTheLargestFewAndWhereToPutThem() {
        var items = new java.util.LinkedHashMap<String, Integer>();
        assertEquals("", HouseDuty.shopping(items));
        items.put("mud_brick_stairs", 46);
        items.put("lantern", 6);
        assertEquals("The crew can't make 46 mud brick stairs, 6 lantern. "
                + "Put them in a chest beside the site or hand them to a builder.", HouseDuty.shopping(items));
        for (int i = 0; i < 9; i++) items.put("item_" + i, 1);
        assertTrue(HouseDuty.shopping(items).contains(" and 5 more kinds."));
    }

    @Test void everyCutOfOneWoodIsSearchedForOnce() {
        var woods = java.util.Set.of("oak_log", "spruce_log", "dark_oak_log");
        for (String item : new String[]{"spruce_log", "spruce_planks", "spruce_slab", "spruce_fence_gate", "spruce_trapdoor"})
            assertEquals("spruce_log", SchematicMaterials.raw(item, woods));
        assertEquals("dark_oak_log", SchematicMaterials.raw("dark_oak_stairs", woods));
        assertEquals("cobblestone_stairs", SchematicMaterials.raw("cobblestone_stairs", woods));
        assertEquals("oak_sapling", SchematicMaterials.raw("oak_sapling", woods));
    }

    @Test void aSpotNobodyCanReachIsNamed() {
        assertEquals("the crew couldn't get at the block at 4, 91, -27",
                HouseDuty.explain("Atlas", "failed", "no reachable click for 4, 91, -27", false));
        assertEquals("the crew couldn't get at the block at -12, 94, 38",
                HouseDuty.explain("Atlas", "failed", "cannot climb for -12, 94, 38: not centered on the column", false));
    }
}
