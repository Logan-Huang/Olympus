package dev.olympus.server;

import dev.olympus.server.SchematicRoute.Cell;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HearthTest {
    private static final Map<String, Integer> STORE = Map.of("cobblestone", 512, "sand", 96, "oak_log", 400);

    private static Map<String, Integer> spare(Map<String, Integer> pack) { return Hearth.spare(pack, Hearth.own(pack)); }
    private static Hearth.Fill fill(Map<String, Integer> pack, Map<String, Integer> made) { return Hearth.fill(spare(pack), made, 32, "oak"); }
    private static Hearth.Round round(Map<String, Integer> pack, Map<String, Integer> goods, Map<String, Integer> made, int free, int missing) {
        return Hearth.round(spare(pack), goods, made, free, missing, 9, "oak");
    }

    private static HomeStores.Building house(int x) { return new HomeStores.Building("house " + x, new BlockPos(x, 64, 0), new BlockPos(x + 20, 76, 12)); }
    private static HomeStores.Shelves shelves(HomeStores.Building house, int stones) { return new HomeStores.Shelves(house, 9, Map.of("cobblestone", stones)); }

    /** Eight furnaces beside every house would be in the way of whoever lives there. */
    @Test void aVillageHasOneRowHoweverManyHousesItGets() {
        HomeStores.Building first = house(0), second = house(40), third = house(80);
        var two = List.of(shelves(second, 64), shelves(first, 300));
        for (var house : List.of(first, second)) assertEquals(first, Hearth.village(List.of(first, second), two, house, one -> false), "where the stores are");
        var all = List.of(first, second, third);
        var three = List.of(shelves(third, 512), shelves(second, 400), shelves(first, 0));
        for (var house : all) assertEquals(first, Hearth.village(all, three, house, first::equals), "it stays there when others have more");
        assertEquals(first, Hearth.village(all, three.subList(0, 2), third, first::equals), "and when nobody gets into that house for a while");
        assertEquals(third, Hearth.village(all, three, second, one -> false), "a new one after somebody has taken the first one away");
    }

    /** No site would fetch anything from a row that is farther away than that. */
    @Test void anotherVillageHasItsOwn() {
        HomeStores.Building here = house(0), far = house(300);
        assertEquals(far, Hearth.village(List.of(here, far), List.of(shelves(here, 512), shelves(far, 64)), far, here::equals));
    }

    /** One visit to the boxes and one round at the row burn all that a lodge takes. */
    @Test void allOfItFitsIntoOneRound() {
        var round = round(Map.of(), STORE, Map.of(), 0, 8);
        assertEquals(40, round.share());
        assertEquals(8, round.furnaces());
        assertEquals(Map.of("sand", 96, "cobblestone", 200 + 64, "oak_log", 52 + 1), round.due(), "one of the logs is for a bench");
    }

    /** The first load out of a pit is there before any wood is, and the others are asked anew later. */
    @Test void nobodyBeginsWithoutSomethingToBurn() {
        assertNull(round(Map.of("cobblestone", 152), Map.of("sand", 64), Map.of(), 0, 8));
        assertNull(round(Map.of("cobblestone", 152, "coal", 4, "oak_log", 12), Map.of(), Map.of(), 8, 0), "coal for torches and wood for tools");
        assertNotNull(round(Map.of("cobblestone", 152, "coal", 6), Map.of(), Map.of(), 8, 0));
    }

    @Test void withoutStonesOnlyTheSandBurns() {
        var round = round(Map.of(), Map.of("sand", 96, "oak_log", 100), Map.of(), 8, 0);
        assertEquals(Map.of("sand", 96, "oak_log", 18), round.due());
        assertEquals(16, round.share(), "in as many furnaces as there are");
        assertNull(round(Map.of(), Map.of("sand", 96, "oak_log", 100), Map.of(), 0, 8), "a furnace is made of stones");
        assertEquals(Map.of("sand", 96, "oak_log", 17), round(Map.of("furnace", 3), Map.of("sand", 96, "oak_log", 100), Map.of(), 0, 8).due());
    }

    @Test void whatIsDoneIsNotBurntAgain() {
        assertNull(round(Map.of(), STORE, Map.of("glass", 96, "stone", 200), 8, 0));
        assertNull(round(Map.of(), STORE, Map.of("glass", 90, "stone", 196), 8, 0), "nor the last few");
        assertEquals(Map.of("cobblestone", 40, "oak_log", 8), round(Map.of(), STORE, Map.of("glass", 96, "stone", 160), 8, 0).due());
    }

    @Test void whatIsInThePackComesFirst() {
        var round = round(Map.of("cobblestone", 152, "oak_log", 76), STORE, Map.of("glass", 96), 8, 0);
        assertEquals(Map.of("cobblestone", 72), round.due());
    }

    /** The boards of the wood that the next house takes burn when there is nothing else. */
    @Test void coalAndOtherWoodBurnFirst() {
        var goods = Map.of("cobblestone", 512, "oak_log", 400, "birch_log", 20, "coal", 5);
        var due = round(Map.of(), goods, Map.of(), 8, 0).due();
        assertEquals(5, due.get("coal"));
        assertEquals(20, due.get("birch_log"));
        assertEquals(9, due.get("oak_log"));
    }

    @Test void aPackThatIsFullTakesLess() {
        var round = Hearth.round(Map.of(), STORE, Map.of(), 0, 8, 4, "oak");
        assertTrue(round.due().values().stream().mapToInt(count -> Math.ceilDiv(count, 64)).sum() <= 4);
        assertTrue(round.due().containsKey("oak_log"));
        assertNull(Hearth.round(Map.of(), STORE, Map.of(), 0, 8, 1, "oak"));
    }

    /** Every drawing has glass and only some have stone. */
    @Test void theSandGoesInBeforeTheStones() {
        var pack = Map.of("sand", 64, "cobblestone", 180, "coal", 30);
        assertEquals(new Hearth.Fill("glass", "sand", 32, new SmeltPlan.Fuel("coal", 4)), fill(pack, Map.of()));
        assertEquals(new Hearth.Fill("stone", "cobblestone", 32, new SmeltPlan.Fuel("coal", 4)), fill(pack, Map.of("glass", 96)));
        assertEquals(8, fill(pack, Map.of("glass", 96, "stone", 188)).pieces(), "a coal is not spent on the last four");
        assertNull(fill(pack, Map.of("glass", 96, "stone", 200)), "and then it is enough");
    }

    @Test void everybodyKeepsWhatTheyNeed() {
        assertNull(fill(Map.of("cobblestone", 31, "coal", 30), Map.of()), "stones for steps");
        assertNull(fill(Map.of("cobblestone", 180, "coal", 4), Map.of()), "coal for torches");
        assertNull(fill(Map.of("cobblestone", 180, "birch_planks", 50), Map.of()), "boards for tools");
        assertEquals(8, fill(Map.of("cobblestone", 180, "coal", 5), Map.of()).pieces());
        assertEquals(32, fill(Map.of("cobblestone", 180, "birch_planks", 50, "oak_log", 12), Map.of()).pieces(), "the logs are for tools then");
    }

    /** In an owner's case the first with stones had none, could not make a furnace, and the fire was lit 3,000 ticks later. */
    @Test void whoeverHasNoBenchTakesWoodForOneAsWell() {
        var with = round(Map.of("crafting_table", 1), STORE, Map.of("glass", 96), 0, 8);
        var without = round(Map.of(), STORE, Map.of("glass", 96), 0, 8);
        assertEquals(with.due().get("oak_log") + 1, without.due().get("oak_log"));
        assertEquals(with.due(), round(Map.of("furnace", 5), STORE, Map.of("glass", 96), 0, 8).due().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getValue() + (e.getKey().equals("cobblestone") ? 40 : 0))), "nor with furnaces in the pack");
        assertFalse(Hearth.boards(Map.of("oak_log", 3, "oak_planks", 2, "birch_planks", 3)));
        assertTrue(Hearth.boards(Map.of("oak_planks", 4)));
        assertEquals("birch_log", Hearth.log(Map.of("oak_log", 3, "birch_log", 1), "oak"));
    }

    /** Coal alone burns, but nobody makes a bench of it. */
    @Test void coalIsNoWoodForABench() {
        var due = round(Map.of(), Map.of("cobblestone", 300, "coal", 200, "oak_log", 100), Map.of("glass", 96), 0, 8).due();
        assertEquals(1, due.get("oak_log"), due.toString());
    }

    /** Fifteen logs that somebody has just taken out for the fire are not for tools. */
    @Test void onlyWhatWasInThePackBeforeStaysThere() {
        var own = Hearth.own(Map.of("coal", 3, "cobblestone", 10, "bread", 5));
        assertEquals(Map.of("oak_log", 15, "cobblestone", 56, "coal", 5), Hearth.spare(Map.of("oak_log", 15, "cobblestone", 66, "coal", 8, "bread", 5), own));
    }

    @Test void logsAreSawnForWhatTheBoardsDoNotBurn() {
        assertEquals(Map.entry("oak_planks", 24), Hearth.saw(Map.of("cobblestone", 136, "oak_log", 68), Map.of(), 40, "oak"));
        assertEquals("birch_planks", Hearth.saw(Map.of("cobblestone", 136, "oak_log", 68, "birch_log", 30), Map.of(), 40, "oak").getKey());
        assertNull(Hearth.saw(Map.of("cobblestone", 136, "oak_log", 68, "coal", 40), Map.of(), 40, "oak"));
        assertNull(Hearth.saw(Map.of("oak_log", 80), Map.of(), 40, "oak"), "nothing to burn");
    }

    @Test void whatBurnsAndWhatIsInThePackCounts() {
        assertEquals(Map.of("glass", 60, "stone", 64), Hearth.made(Map.of("glass", 20, "oak_log", 90), Map.of("glass", 32, "stone", 32), Map.of("glass", 8, "stone", 32)));
    }

    /** A resident smelts iron or meat in a furnace beside the house, or in one of the row. */
    @Test void aFurnaceThatSomebodyUsesStaysTheirs() {
        var loads = new KilnLoads();
        Cell home = new Cell(10, 64, 10), stance = new Cell(13, 65, 14);
        var row = loads.learn(new Cell(13, 65, 13), home, stance, false, 0);
        loads.learn(new Cell(6, 65, 5), new Cell(6, 65, 5), stance, false, 0);
        assertSame(row, loads.free(home, stance, 10), "only those that were set down for it");
        loads.taken(row, 10);
        assertNull(loads.free(home, stance, 20), "somebody else's things lie in it");
        assertNull(loads.done(home, stance, 20), "and nobody takes them out");
        assertEquals(Map.of(), loads.holding(home), "nor do they count");
    }

    private static final Cell HOME = new Cell(10, 64, 10), SITE = new Cell(66, 64, 10), STANCE = new Cell(13, 65, 14);
    private static final Map<String, Integer> NEED = Map.of("stone", 202, "glass", 96);

    /** A row of furnaces beside a house, forty pieces in each, filled at tick 0. */
    private static List<KilnLoads.Kiln> row(KilnLoads loads, String... products) {
        var row = new java.util.ArrayList<KilnLoads.Kiln>();
        for (var product : products) {
            var stance = new Cell(13 + row.size(), 65, 14);
            var kiln = loads.learn(new Cell(13 + row.size(), 65, 13), HOME, stance, false, 0);
            loads.keep(kiln);
            loads.closed(kiln, product, 0, 40, stance, 0);
            row.add(kiln);
        }
        return row;
    }

    @Test void aSiteCloseByCountsWhatIsDoneAndWhatIsRaw() {
        var loads = new KilnLoads();
        var row = row(loads, "stone", "stone", "glass");
        loads.lend(HOME, SITE, NEED, 4_000);
        assertEquals(Map.of("stone", 80, "glass", 40), loads.holding(SITE));
        assertEquals(80, loads.smelting(SITE, "stone", 4_000), "nobody digs for those again");
        assertEquals(80, loads.smelting(SITE, "stone", 9_000), "nor when all of them are done, since one goes for the whole row");
        assertEquals(row, loads.lent(SITE, STANCE, 4_000), "on one way past them");
        assertEquals(List.of(row.get(2), row.get(1), row.get(0)), loads.lent(SITE, new Cell(40, 65, 14), 4_000));
        row.reversed().forEach(kiln -> assertTrue(loads.visit(kiln, "one")));
        assertEquals(List.of(), loads.lent(SITE, STANCE, 4_000), "somebody is at them");
    }

    /** For anything else the site has its own furnaces. */
    @Test void nobodyOfTheSiteWalksToOneOfThemForABrick() {
        var loads = new KilnLoads();
        row(loads, "stone", "glass");
        loads.lend(HOME, SITE, NEED, 9_000);
        assertNull(loads.ripe(SITE, "stone", STANCE, 9_000));
        assertNull(loads.ripe(SITE, null, STANCE, 20_000), "nor after a long time, when any other load would be anybody's");
        assertNull(loads.done(SITE, STANCE, 9_000));
        assertNull(loads.along(SITE, new java.util.HashSet<>(), Map.of(), STANCE, STANCE, 9_000));
        assertEquals(0, loads.count(SITE, 9_000), "it sets up as many of its own as ever");
        assertNull(loads.row(SITE, SITE), "and sets them up at the site, not over there");
        assertFalse(loads.beside(SITE, STANCE, 8));
    }

    @Test void theSiteGetsAsMuchAsItLacks() {
        var loads = new KilnLoads();
        row(loads, "stone", "stone", "stone", "glass");
        loads.lend(HOME, SITE, Map.of("stone", 41, "glass", 0), 4_000);
        assertEquals(Map.of("stone", 80), loads.holding(SITE));
        loads.lend(HOME, SITE, Map.of(), 4_040);
        assertEquals(Map.of(), loads.holding(SITE), "the rest is for the next house");
        assertEquals(Map.of("stone", 120, "glass", 40), loads.holding(HOME));
    }

    @Test void whatIsForOneSiteIsNotForAnother() {
        var loads = new KilnLoads();
        var other = new Cell(10, 64, 60);
        row(loads, "stone");
        loads.lend(HOME, SITE, NEED, 4_000);
        loads.lend(HOME, other, NEED, 4_100);
        assertEquals(40, loads.holding(SITE, "stone"));
        assertEquals(0, loads.holding(other, "stone"));
        loads.lend(HOME, other, NEED, 4_200);
        assertEquals(40, loads.holding(other, "stone"), "the first one is over");
        var own = loads.learn(new Cell(70, 65, 10), other, STANCE, false, 4_200);
        loads.closed(own, "stone", 0, 8, STANCE, 4_200);
        loads.lend(HOME, SITE, NEED, 5_000);
        assertEquals(List.of(), loads.lent(SITE, STANCE, 5_000).stream().filter(kiln -> kiln == own).toList(), "nor what burns at another site");
    }

    /** The crew's list says where they stand. Nobody knows of 32 stones in one before somebody has opened it, and the way there is worth it all the same. */
    @Test void oneFromBeforeARestartIsWorthALookAndCountsForNothing() {
        var loads = new KilnLoads();
        var row = List.of(new Cell(13, 65, 13), new Cell(14, 65, 13), new Cell(15, 65, 13));
        for (var at : row) loads.recall(at, HOME, new Cell(at.x(), 65, 14), 0);
        assertEquals(Map.of(), loads.holding(HOME));
        loads.lend(HOME, SITE, NEED, 40);
        assertEquals(row, loads.lent(SITE, STANCE, 40).stream().map(kiln -> kiln.at).toList());
        assertEquals(new Cell(13, 65, 14), loads.lent(SITE, STANCE, 40).getFirst().stance());
        assertEquals(Map.of(), loads.holding(SITE), "nobody has seen what is in them");
        assertEquals(0, loads.smelting(SITE, "stone", 40));
        assertTrue(loads.keeps(row.getFirst(), 9_000, site -> false), "nor does anybody pack them up");
        loads.closed(loads.at(row.getFirst()), "stone", 32, 0, STANCE, 80);
        loads.lend(HOME, SITE, Map.of("stone", 32, "glass", 0), 80);
        assertEquals(32, loads.holding(SITE, "stone"));
        assertEquals(List.of(loads.at(row.getFirst())), loads.lent(SITE, STANCE, 80), "that is all the house lacks, so the others stay shut");
        loads.lend(HOME, SITE, Map.of("stone", -4), 120);
        assertEquals(List.of(), loads.lent(SITE, STANCE, 120));
    }

    @Test void theStockLooksIntoThoseAsWellAndKeepsThem() {
        var loads = new KilnLoads();
        var at = new Cell(13, 65, 13);
        loads.recall(at, HOME, STANCE, 0);
        var kiln = loads.unseen(HOME, STANCE, 10);
        assertEquals(at, kiln.at);
        assertNull(loads.unseen(SITE, STANCE, 10));
        assertNull(loads.free(HOME, STANCE, 10), "and nobody fills it before that");
        loads.closed(kiln, null, 0, 0, STANCE, 20);
        assertNull(loads.unseen(HOME, STANCE, 30));
        assertSame(kiln, loads.free(HOME, STANCE, 30));
    }

    @Test void whatTheCrewKnowsAlreadyStaysAsItIs() {
        var loads = new KilnLoads();
        var kiln = row(loads, "stone").getFirst();
        loads.recall(kiln.at, HOME, STANCE, 100);
        assertFalse(kiln.unseen());
        assertEquals(40, loads.holding(HOME, "stone"));
    }

    /** A resident has put iron into one of the row meanwhile. */
    @Test void whatSomebodyElseUsesStaysWhereItIs() {
        var loads = new KilnLoads();
        var row = row(loads, "stone", "stone");
        loads.taken(row.getFirst(), 4_000);
        loads.lend(HOME, SITE, NEED, 4_000);
        assertEquals(40, loads.holding(SITE, "stone"));
        assertEquals(List.of(row.getLast()), loads.lent(SITE, STANCE, 4_000));
    }

    @Test void theFurnaceStaysForTheNextRound() {
        var loads = new KilnLoads();
        var kiln = row(loads, "stone").getFirst();
        loads.lend(HOME, SITE, NEED, 4_000);
        loads.closed(kiln, null, 0, 0, STANCE, 4_100);
        loads.lend(HOME, SITE, NEED, 4_110);
        assertEquals(0, loads.holding(SITE, "stone"));
        assertNull(loads.free(SITE, STANCE, 4_110), "nobody walks over there with stones");
        assertSame(kiln, loads.free(HOME, STANCE, 4_110));
    }

    /** The crew burns its own when three have not got there. */
    @Test void aRowThatNobodyGetsToCountsNoLonger() {
        var loads = new KilnLoads();
        var kiln = row(loads, "stone").getFirst();
        loads.lend(HOME, SITE, NEED, 4_000);
        loads.missed(kiln, 4_000);
        assertEquals(40, loads.holding(SITE, "stone"));
        assertEquals(List.of(), loads.lent(SITE, STANCE, 4_010), "not at once");
        loads.missed(kiln, 5_000);
        loads.missed(kiln, 6_000);
        loads.lend(HOME, SITE, NEED, 6_000);
        assertEquals(0, loads.holding(SITE, "stone"));
        assertEquals(List.of(), loads.lent(SITE, STANCE, 60_000));
    }

    /** From the owner's case: the row, the site, and those who came out of the mine or stood in the house or at the site. */
    @Test void whoComesPastGoesForAllOfIt() {
        Cell row = new Cell(125, 72, 146), site = new Cell(161, 64, 209);
        assertTrue(HearthRun.passes(new Cell(190, 66, 141), row, site), "out of the mine");
        assertTrue(HearthRun.passes(new Cell(135, 72, 139), row, site), "out of the house");
        assertFalse(HearthRun.passes(new Cell(161, 65, 200), row, site), "from the wall");
        assertFalse(HearthRun.passes(new Cell(230, 66, 230), row, site), "from the other side");
    }

    /** The storehouse of the scenes has its door at the eastern end of the northern wall. */
    @Test void theRowStandsAwayFromTheDoors() {
        var min = new BlockPos(100, 64, 100);
        var max = new BlockPos(110, 68, 108);
        assertEquals(new BlockPos(97, 65, 111), Hearth.corner(min, max, List.of(new BlockPos(110, 65, 101)), java.util.Set.of()));
        assertEquals(new BlockPos(113, 65, 111), Hearth.corner(min, max, List.of(), java.util.Set.of()), "nobody has seen a door");
        assertEquals(new BlockPos(97, 65, 97), Hearth.corner(min, max, List.of(new BlockPos(110, 65, 101)), java.util.Set.of(new BlockPos(97, 65, 111))), "nothing fits in at the first one");
    }

    /** The storehouse of world 6: the point off the corner has a tree on it, the ground falls away to the west, and to the east it is level along the wall. */
    @Test void theRowStandsOnGroundWithRoomForItAndNotInTheAir() {
        var min = new BlockPos(-74, 70, 478);
        var max = new BlockPos(-64, 74, 486);
        var corner = new BlockPos(-77, 71, 489);
        java.util.function.BiFunction<Integer, Integer, Integer> hill = (x, z) -> x == -77 && z == 489 ? null : x < -78 ? (Integer) 64 : x < -74 ? 69 : x < -71 ? 70 : 71;
        var feet = Hearth.footing(min, max, corner, hill);
        assertEquals(1, Math.hypot(feet.getX() + 77, feet.getZ() - 489), "beside the tree, " + feet);
        assertEquals(69, feet.getY());
        assertEquals(corner.atY(69), Hearth.footing(min, max, corner, (x, z) -> 69), "level ground");
        assertNull(Hearth.footing(min, max, corner, (x, z) -> null), "nobody sees any");
    }

    @Test void theRowDoesNotStandOnAPostWithNothingBesideIt() {
        var min = new BlockPos(0, 70, 0);
        var max = new BlockPos(10, 74, 8);
        var corner = new BlockPos(-3, 71, 11);
        // Steps of two blocks to the west and to the south, level from one block east of the corner on.
        var feet = Hearth.footing(min, max, corner, (x, z) -> z == 11 && x >= -2 ? 71 : 71 - 2 * (Math.max(0, z - 11) + Math.max(0, -2 - x)) - 5 * Math.max(0, 11 - z));
        assertEquals(new BlockPos(-2, 71, 11), feet);
        assertTrue(Hearth.footing(min, max, corner, (x, z) -> 71).getX() < 0, "never closer to the walls than three blocks");
    }
}
