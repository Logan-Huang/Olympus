package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class StoreSharesTest {
    private static final double[] STORE = {135, 139}, SITE = {160, 209};

    private static StoreShares.Person<String> at(String who, int x, int z, int room) {
        return new StoreShares.Person<>(who, StoreShares.round(far(x, z, STORE), far(135, 139, SITE), far(x, z, SITE)), room, Map.of());
    }

    /** One of those beside the store, with that in the pack already. */
    private static StoreShares.Person<String> holding(String who, Map<String, Integer> pack) { return new StoreShares.Person<>(who, 0, 9, pack); }

    private static double far(int x, int z, double[] to) { return Math.hypot(x - to[0], z - to[1]); }

    private static Map<String, Integer> goods(Object... pairs) {
        var goods = new LinkedHashMap<String, Integer>();
        for (int i = 0; i < pairs.length; i += 2) goods.put((String) pairs[i], (Integer) pairs[i + 1]);
        return goods;
    }

    private static Map<String, LinkedHashMap<String, Integer>> deal(List<StoreShares.Person<String>> people, Map<String, Integer> goods, int most) {
        return StoreShares.deal(people, goods, most, people.stream().anyMatch(StoreShares.Person::passes), Map.of());
    }

    /** Without the handfuls. */
    private static int stacks(Map<String, Integer> load) { return load.values().stream().filter(count -> count >= HouseStock.FEW).mapToInt(count -> Math.ceilDiv(count, 64)).sum(); }

    private static Map<String, Integer> sum(Map<String, LinkedHashMap<String, Integer>> loads) {
        var sum = new HashMap<String, Integer>();
        loads.values().forEach(load -> load.forEach((item, count) -> sum.merge(item, count, Integer::sum)));
        return sum;
    }

    /** The crew of r3-n104-full at the order, in the order in which they were asked. Demeter, Daedalus and bot18 took all the bricks. */
    private static List<StoreShares.Person<String>> lodge() {
        return List.of(at("Demeter", 173, 163, 9), at("Daedalus", 177, 159, 9), at("bot18", 175, 171, 9), at("bot23", 173, 159, 9), at("bot24", 148, 163, 9),
                at("Persephone", 168, 141, 9), at("Hestia", 140, 138, 9), at("bot25", 167, 129, 9), at("bot19", 139, 135, 9), at("Hades", 139, 137, 9), at("Athena", 139, 136, 9));
    }

    @Test void thoseBesideTheStoreTakeItAllAndTheOthersGoStraight() {
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_planks", 440, "oak_log", 64, "oak_door", 3, "chest", 4);
        var loads = deal(lodge(), goods, 24);
        assertEquals(java.util.Set.of("Hestia", "bot19", "Hades", "Athena", "bot25"), loads.keySet(), "two stacks more than those four take in threes, for the next nearest one");
        assertEquals(goods, sum(loads), "each piece has one carrier");
        assertTrue(loads.values().stream().allMatch(load -> load.getOrDefault("stone_bricks", 0) <= 74), "not all bricks in one pack: " + loads);
        assertEquals(3, loads.values().stream().filter(load -> load.containsKey("stone_bricks")).count());
    }

    @Test void nothingIsHandedOutWhileTheCrewIsBeingCalled() {
        assertTrue(StoreShares.hears(0, 0));
        assertTrue(StoreShares.hears(3, 0), "the call begins a tick or two after the site");
        assertFalse(StoreShares.hears(4, 0), "nobody came");
        assertTrue(StoreShares.hears(14, 13), "one a tick");
        assertTrue(StoreShares.hears(15, 13), "one of them could not come just then");
        assertFalse(StoreShares.hears(16, 13));
        assertFalse(StoreShares.hears(24, 24), "once, and not for long");
    }

    /** The goods of s09-full111 and the seven who stood in the store or a few steps from it. Three people took it all. */
    @Test void everybodyWhoPassesByTakesAStackBeforeAnybodyTakesTwo() {
        var goods = goods("stone_bricks", 192, "glass", 96, "oak_planks", 527, "oak_log", 224, "oak_stairs", 36, "chest", 4, "crafting_table", 1, "furnace", 2, "oak_slab", 8, "oak_door", 3);
        var people = new ArrayList<StoreShares.Person<String>>();
        for (int i = 0; i < 7; i++) people.add(at("near" + i, 134 + i, 136, 9));
        people.add(at("Iris", 179, 158, 9));
        var loads = deal(people, goods, 24);
        assertEquals(goods, sum(loads));
        assertEquals(7, loads.size());
        assertFalse(loads.containsKey("Iris"));
        assertEquals(3, loads.values().stream().filter(load -> load.containsKey("stone_bricks")).count());
        assertEquals(4, loads.values().stream().filter(load -> load.containsKey("oak_log")).count());
        assertTrue(loads.values().stream().allMatch(load -> load.values().stream().mapToInt(count -> Math.ceilDiv(count, 64)).sum() <= StoreShares.EACH), loads.toString());
        loads = deal(people, goods("stone_bricks", 192, "oak_door", 3, "chest", 4), 24);
        assertEquals(3, loads.size(), "nobody goes in for three doors: " + loads);
    }

    /** The five of s09-full113. The nearest one had 60 boards and got 128 more, and for most of the house half of all boards were with that one. */
    @Test void whoeverHasBoardsComesLastForBoards() {
        var people = List.of(holding("Athena", Map.of("oak_planks", 60, "oak_log", 18, "cobblestone", 640)), holding("Hades", Map.of()), holding("Apollo", Map.of()),
                holding("Demeter", Map.of()), holding("Atlas", Map.of("oak_planks", 13)));
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_planks", 481, "oak_log", 160, "oak_door", 3);
        var loads = deal(people, goods, 24);
        assertEquals(goods, sum(loads));
        for (var who : people) assertTrue(loads.get(who.who()).get("oak_planks") + who.pack().getOrDefault("oak_planks", 0) <= 2 * 64 + 13, who + ": " + loads);
        assertFalse(loads.get("Athena").containsKey("oak_log"), loads.toString());
        // Two of the same way round, one with boards.
        loads = deal(List.of(holding("with", Map.of("oak_planks", 60)), holding("without", Map.of())), goods("oak_planks", 128, "oak_log", 64), 9);
        assertEquals(Map.of("with", goods("oak_planks", 64), "without", goods("oak_planks", 64, "oak_log", 64)), loads);
        loads = deal(List.of(holding("with", Map.of("oak_planks", 60)), holding("without", Map.of())), goods("oak_planks", 64, "oak_log", 64), 9);
        assertEquals(Map.of("without", goods("oak_planks", 64), "with", goods("oak_log", 64)), loads);
    }

    /** The logs of s09-dealnew: 211 were missing, and the last pack got 19 of the 440 in the Depot. */
    @Test void woodGoesOutInWholeStacks() {
        var people = List.of(holding("Atlas", Map.of()), holding("Demeter", Map.of()), holding("Orion", Map.of()), holding("bot16", Map.of()));
        var loads = deal(people, goods("stone_bricks", 202, "oak_planks", 440, "oak_log", 211, "oak_door", 3), 24);
        StoreShares.fill(loads, Map.of("stone_bricks", 500, "oak_planks", 900, "oak_log", 440, "oak_door", 9));
        assertEquals(Map.of("stone_bricks", 202, "oak_planks", 448, "oak_log", 256, "oak_door", 3), sum(loads), "only wood");
        assertTrue(loads.values().stream().allMatch(load -> stacks(load) <= StoreShares.EACH), "no slot more: " + loads);
        // One has set out with a whole stack and the others are asked again.
        loads = deal(people.subList(0, 3), goods("oak_log", 211 - 64), 24);
        StoreShares.fill(loads, Map.of("oak_log", 440 - 64));
        assertEquals(256 - 64, sum(loads).get("oak_log"), "the same as together");
    }

    @Test void nothingIsPromisedThatDoesNotLieThere() {
        var loads = deal(List.of(holding("one", Map.of()), holding("two", Map.of())), goods("oak_log", 90, "birch_planks", 20), 9);
        StoreShares.fill(loads, Map.of("oak_log", 100, "birch_planks", 20));
        assertEquals(Map.of("oak_log", 100, "birch_planks", 20), sum(loads));
        StoreShares.fill(loads, Map.of());
        assertEquals(Map.of("oak_log", 100, "birch_planks", 20), sum(loads));
    }

    /** At s09-full111 somebody with 70 boards got 335 more. */
    @Test void nobodyHasMoreThanTwoStacksOfAKindWhileSomebodyBesideTheStoreHasNone() {
        var goods = goods("stone_bricks", 192, "glass", 96, "oak_planks", 527, "oak_log", 224, "oak_stairs", 36);
        var people = List.of(holding("Demeter", Map.of("oak_planks", 70)), holding("Atlas", Map.of()), holding("Iris", Map.of()));
        var loads = deal(people, goods, 24);
        assertTrue(loads.values().stream().allMatch(load -> load.get("oak_planks") >= 2 * 64), "with three of them each has some: " + loads);
        // The other one has no room for boards, and those stay for somebody else.
        people = List.of(holding("Demeter", Map.of("oak_planks", 70)), new StoreShares.Person<>("Iris", 0, 1, Map.of()));
        loads = deal(people, goods("glass", 64, "oak_planks", 256), 24);
        assertEquals(Map.of("Iris", goods("glass", 64), "Demeter", goods("oak_planks", 64)), loads);
    }

    @Test void whatIsUrgentGoesToTheNearestAndIsNotLeftWhenThePacksAreFull() {
        var loads = deal(List.of(at("near", 139, 136, 2)), goods("stone_bricks", 60, "oak_planks", 64, "oak_log", 64), 9);
        assertEquals(Map.of("near", goods("stone_bricks", 60, "oak_planks", 64)), loads);
    }

    /** Two near the store and five on its far side, as at s09-full112, where two packs held all 512 boards. */
    @Test void whatThoseNearTheStoreLeaveGoesInTwosToOthers() {
        var far = List.of(at("a", 177, 159, 9), at("b", 173, 159, 9), at("c", 175, 171, 9), at("d", 173, 163, 9), at("e", 178, 170, 9));
        var people = new ArrayList<>(far);
        people.add(at("one", 139, 136, 9));
        people.add(at("two", 139, 137, 9));
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_planks", 440, "oak_log", 192, "oak_door", 3);
        var loads = deal(people, goods, 9);
        for (var who : List.of("one", "two")) {
            assertEquals(StoreShares.NEAR, stacks(loads.get(who)));
            assertTrue(loads.get(who).containsKey("stone_bricks"), "the most urgent first: " + loads);
        }
        assertEquals(7, loads.size());
        assertTrue(far.stream().allMatch(person -> !loads.containsKey(person.who()) || stacks(loads.get(person.who())) <= StoreShares.FAR), loads.toString());
        assertEquals(goods, sum(loads), "the doors go with somebody who has a load");
        assertEquals(Map.of("one", goods("oak_planks", 64)), deal(List.of(at("one", 139, 136, 1), at("a", 177, 159, 9)), goods("oak_planks", 64, "oak_door", 3), 9),
                "nobody goes a long way round for three doors");
        var all = deal(far, goods, 9);
        assertEquals(goods, sum(all), "with nobody near those with the shortest way go for all of it");
        assertEquals(4, all.size());
    }

    /** The five near the store at s09-dealnew and four of those who stood at 179,158. The five took everything. */
    @Test void threeStacksForEachOfThoseNearTheStoreAndTheRestForOthers() {
        var people = new ArrayList<StoreShares.Person<String>>();
        for (var who : List.of("Demeter", "Orion", "bot16", "Atlas")) people.add(at(who, 139, 136, 9));
        people.add(at("Persephone", 148, 136, 9));
        for (int i = 0; i < 9; i++) people.add(at("far" + i, 177 + i % 3, 156 + i, 9));
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_stairs", 36, "oak_log", 211, "oak_planks", 440, "oak_slab", 8, "chest", 4, "furnace", 2, "crafting_table", 1, "oak_door", 3);
        var loads = deal(people, goods, 24);
        assertEquals(goods, sum(loads), "also the doors, with somebody who has a load");
        assertEquals(7, loads.size(), loads.toString());
        for (var person : people) if (loads.get(person.who()) instanceof Map<String, Integer> load)
            assertTrue(stacks(load) - (load.containsKey("oak_stairs") ? 1 : 0) <= (person.passes() ? StoreShares.NEAR : StoreShares.FAR), loads.toString());
        assertTrue(loads.values().stream().filter(load -> load.containsKey("oak_planks")).count() >= 5, loads.toString());
        // Nobody else is there, and nothing stays.
        assertEquals(goods, sum(deal(people.subList(0, 5), goods, 24)));
    }

    private static long kinds(Map<String, Integer> load) {
        return load.keySet().stream().filter(List.of("oak_stairs", "glass", "furnace", "oak_slab", "stone_bricks")::contains).count();
    }

    /** What lay in the store at s04-trip1, where bot20 came with the stairs, the glass, the furnaces and 64 bricks. */
    @Test void stairsGlassAndFurnacesGoToSeveralPeopleAsLongAsThereAreSome() {
        var goods = goods("stone_bricks", 202, "furnace", 2, "oak_log", 211, "oak_planks", 440, "crafting_table", 1, "glass", 96, "oak_stairs", 36, "oak_slab", 8, "chest", 4, "oak_door", 3);
        var near = new ArrayList<StoreShares.Person<String>>();
        for (var who : List.of("Demeter", "Orion", "bot16", "Atlas", "Persephone")) near.add(at(who, 139, 136, 9));
        var all = new ArrayList<>(near);
        for (int i = 0; i < 9; i++) all.add(at("far" + i, 177 + i % 3, 156 + i, 9));
        for (var people : List.of(all, near, all.subList(2, 14), all.subList(3, 14))) {
            var loads = deal(people, goods, 24);
            assertTrue(loads.values().stream().allMatch(load -> kinds(load) <= StoreShares.KINDS), loads.toString());
            assertEquals(goods("oak_stairs", 36, "glass", 96, "furnace", 2, "oak_slab", 8, "stone_bricks", 202), sum(loads).entrySet().stream()
                    .filter(e -> kinds(Map.of(e.getKey(), 1)) > 0).collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue)), "and all of it goes: " + loads);
            for (var item : List.of("oak_stairs", "oak_slab")) assertEquals(2, loads.values().stream().filter(load -> load.containsKey(item)).count(), item + ": " + loads);
        }
    }

    /** One had all stairs and one all slabs for most of the time in which cells of those were free at s09-dealnew. */
    @Test void stairsAndSlabsGoInTwoHalvesToTwoWhoGoAnyway() {
        var goods = goods("oak_planks", 60, "oak_log", 40, "oak_stairs", 36, "oak_slab", 8, "furnace", 2, "chest", 4, "oak_door", 3);
        var loads = deal(List.of(at("a", 139, 136, 9), at("b", 139, 137, 9), at("c", 177, 159, 9)), goods, 24);
        assertEquals(goods, sum(loads));
        assertEquals(java.util.Set.of("a", "b"), loads.keySet());
        for (var load : loads.values()) assertTrue(load.get("oak_stairs") == 18 && load.get("oak_slab") == 4, loads.toString());
        for (var item : List.of("furnace", "chest", "oak_door")) assertEquals(1, loads.values().stream().filter(load -> load.containsKey(item)).count(), loads.toString());
        // Nobody sets out only for the other half.
        assertEquals(Map.of("a", goods("oak_stairs", 36)), deal(List.of(at("a", 139, 136, 9), at("b", 139, 137, 9)), goods("oak_stairs", 36), 24));
        assertEquals(Map.of("a", goods), deal(List.of(at("a", 139, 136, 9)), goods, 24));
    }

    /** Four people had all logs in six houses. Those that are laid go to all who have a load, and nobody goes for them alone. */
    @Test void logsForTheWallGoInSharesToAllWhoGo() {
        var people = new ArrayList<StoreShares.Person<String>>();
        for (var who : List.of("Demeter", "Orion", "bot16", "Atlas", "Persephone")) people.add(at(who, 139, 136, 9));
        for (int i = 0; i < 9; i++) people.add(at("far" + i, 177 + i % 3, 156 + i, 9));
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_log", 211, "oak_planks", 440, "oak_stairs", 36, "furnace", 2);
        var whole = StoreShares.deal(people, goods, 24, true, Map.of("oak_planks", 626));
        var loads = StoreShares.deal(people, goods, 24, true, Map.of("oak_planks", 626, "oak_log", 262));
        assertEquals(goods, sum(loads));
        assertEquals(whole.keySet(), loads.keySet(), "nobody goes for these alone");
        for (var load : loads.values()) assertTrue(load.get("oak_log") >= StoreShares.LOGS && load.get("oak_log") <= 3 * StoreShares.LOGS, loads.toString());
        // What is sawn stays in whole stacks.
        loads = StoreShares.deal(people, goods("oak_planks", 192, "oak_log", 128), 24, true, Map.of("oak_log", 48));
        assertTrue(loads.values().stream().anyMatch(load -> load.getOrDefault("oak_log", 0) >= 64), loads.toString());
        // One has all of them when nobody else goes.
        assertEquals(Map.of("one", goods("oak_log", 60)), StoreShares.deal(List.of(at("one", 139, 136, 9), at("two", 139, 137, 9)), goods("oak_log", 60), 24, true, Map.of("oak_log", 262)));
    }

    /** Demeter came with 60 boards to s09-deal5, got 128 more, and had half of all boards of the crew until the house was three quarters done. */
    @Test void boardsForTheWallGoToThoseWithTheFewest() {
        var people = new ArrayList<StoreShares.Person<String>>();
        people.add(new StoreShares.Person<>("Demeter", 1, 9, Map.of("oak_planks", 60)));
        for (var who : List.of("Orion", "bot16", "Atlas", "Persephone")) people.add(at(who, 139, 136, 9));
        for (int i = 0; i < 9; i++) people.add(at("far" + i, 177 + i % 3, 156 + i, 9));
        var goods = goods("stone_bricks", 202, "glass", 96, "oak_log", 211, "oak_planks", 440, "furnace", 2, "oak_stairs", 36, "oak_slab", 8);
        var loads = StoreShares.deal(people, goods, 24, true, Map.of("oak_planks", 626, "oak_log", 262));
        assertEquals(goods, sum(loads));
        assertEquals(7, loads.size(), loads.toString());
        for (var person : people) if (loads.containsKey(person.who())) {
            int boards = person.pack().getOrDefault("oak_planks", 0) + loads.get(person.who()).getOrDefault("oak_planks", 0);
            assertTrue(boards >= StoreShares.BOARDS && boards <= 3 * StoreShares.BOARDS, person.who() + " " + boards + ": " + loads);
        }
    }

    /** Ares had the doors and 18 stairs at s09-deal5 and s09-deal6, and came to the frames after the last stair. */
    @Test void theDoorsGoToSomebodyWithoutStairs() {
        var people = new ArrayList<StoreShares.Person<String>>();
        for (var who : List.of("Demeter", "Orion", "bot16", "Atlas", "Persephone")) people.add(at(who, 139, 136, 9));
        for (int i = 0; i < 9; i++) people.add(at("far" + i, 177 + i % 3, 156 + i, 9));
        for (var goods : List.of(goods("oak_door", 3, "stone_bricks", 202, "glass", 96, "oak_planks", 440, "oak_stairs", 36), goods("oak_stairs", 36, "oak_planks", 440, "glass", 96, "oak_door", 3)))
            for (int near : new int[]{3, 5}) {
                var loads = deal(people.subList(5 - near, 14), goods, 24);
                assertEquals(goods, sum(loads));
                assertTrue(loads.values().stream().noneMatch(load -> load.containsKey("oak_door") && load.containsKey("oak_stairs")), loads.toString());
            }
        // With one alone they go together.
        var goods = goods("oak_stairs", 36, "oak_door", 3);
        assertEquals(Map.of("a", goods), deal(List.of(at("a", 139, 136, 9)), goods, 24));
    }

    /** Nobody else is free to go. */
    @Test void oneOrTwoPeopleTakeEverything() {
        var goods = goods("stone_bricks", 60, "furnace", 2, "glass", 32, "oak_stairs", 36, "oak_slab", 8, "oak_planks", 60, "oak_door", 3);
        assertEquals(Map.of("one", goods), deal(List.of(at("one", 139, 136, 9)), goods, 24));
        assertEquals(Map.of("far", goods), deal(List.of(at("far", 177, 159, 9)), goods, 24));
        assertEquals(goods, sum(deal(List.of(at("one", 139, 136, 9), at("two", 139, 137, 9)), goods, 24)));
        assertEquals(goods, sum(deal(List.of(at("one", 139, 136, 9), at("far", 177, 159, 9)), goods, 24)));
        assertEquals(goods, sum(deal(List.of(at("a", 177, 159, 9), at("b", 173, 159, 9)), goods, 24)));
    }

    @Test void moreThanAStackOfAKindGoesInTwoPacks() {
        var people = List.of(at("far", 177, 159, 9), at("near", 139, 136, 9));
        var loads = deal(people, goods("stone_bricks", 158), 9);
        assertEquals(Map.of("near", goods("stone_bricks", 94), "far", goods("stone_bricks", 64)), loads);
        assertEquals(java.util.Set.of("near"), deal(people, goods("stone_bricks", 64, "glass", 40), 9).keySet(), "one stack is for one");
    }

    @Test void nobodyIsSentWhenThereIsNothingOrNobodyWithRoom() {
        assertTrue(deal(lodge(), Map.of(), 9).isEmpty());
        assertTrue(deal(List.<StoreShares.Person<String>>of(), goods("glass", 40), 9).isEmpty());
        assertTrue(deal(List.of(at("full", 139, 136, 0)), goods("glass", 40), 9).isEmpty());
    }

    @Test void oneOfTheCrewLooksAtTheGround() {
        var people = new ArrayList<StoreShares.Person<String>>();
        for (int i = 0; i < 3; i++) people.add(at("p" + i, 139, 135 + i, 9));
        assertEquals(2, deal(people, goods("stone_bricks", 202, "oak_planks", 440, "oak_log", 300), 2).size());
    }

    @Test void aHandfulGoesAlongWithTheLastStack() {
        var loads = deal(List.of(at("a", 139, 136, 9), at("b", 139, 137, 9)), goods("stone_bricks", 138), 9);
        assertEquals(List.of(64, 74), loads.values().stream().map(load -> load.get("stone_bricks")).sorted().toList());
    }

    /** The Depot of that lodge stood 57 blocks from the site. */
    @Test void whoeverPassesByCallsAlsoWithSomethingInThePack() {
        assertTrue(StoreShares.calls(0, 0, false, false), "a dozen logs and a few stones, in the Depot");
        assertTrue(StoreShares.calls(4, 2, false, true), "also with stones for the fire, two steps from the box");
        assertTrue(StoreShares.calls(16, 33, false, false));
        assertFalse(StoreShares.calls(16, 33, true, true), "those stones are waited for");
        assertFalse(StoreShares.calls(40, 46, false, false), "nobody goes round with pieces for the wall");
        assertTrue(StoreShares.calls(40, 46, true, false), "with nothing in the pack somebody does when there is nobody nearer");
        assertFalse(StoreShares.calls(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, true, false), "no house with anything in it");
    }

    @Test void somebodyGoesStraight() {
        assertEquals(9, StoreShares.most(10, 0));
        assertEquals(0, StoreShares.most(3, 2));
        assertEquals(1, StoreShares.most(1, 0), "nobody else can go");
        assertTrue(deal(List.of(holding("Atlas", Map.of())), Map.of("oak_planks", 64), 0).isEmpty());
    }
}
