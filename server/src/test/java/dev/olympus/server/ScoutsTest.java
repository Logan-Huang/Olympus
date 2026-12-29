package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ScoutsTest {
    @Test void fourLeaveForTwoKindsAndEachOfThemToAnotherSide() {
        var scouts = new Scouts();
        assertFalse(scouts.sends(25, 0), "Everything the house takes has been seen");
        scouts.look(List.of("spruce_log", "sandstone"), true, true);
        var sides = new HashSet<Float>();
        int out = 0;
        while (scouts.sends(25, out)) {
            var way = scouts.next();
            assertTrue(way.near(), "First all round close by");
            sides.add(way.from());
            out++;
        }
        assertEquals(Scouts.MOST, out);
        assertEquals(Set.of(0f, 90f, 180f, 270f), sides);
        assertTrue(scouts.holds("sandstone", 25, out), "Nobody else looks for it meanwhile");
        assertFalse(scouts.holds("oak_log", 25, out));
        scouts.look(List.of("sandstone"), false, true);
        assertFalse(scouts.goes(List.of("spruce_log")), "Somebody has seen a spruce, and who looked for that alone turns round");
        assertTrue(scouts.goes(List.of("spruce_log", "sandstone")));
    }

    @Test void noMoreThanTwoLookForOneKindAndASmallCrewSparesOne() {
        var scouts = new Scouts();
        scouts.look(List.of("spruce_log"), true, true);
        assertEquals(List.of(0, 0, 1, 2, 2, 2), List.of(1, 2, 3, 6, 10, 25).stream().map(scouts::heads).toList());
        assertFalse(scouts.holds("spruce_log", 2, 0), "Two go for it as for anything else");
        scouts.look(List.of("spruce_log", "sand"), true, true);
        assertEquals(List.of(0, 0, 1, 2, 4, 4), List.of(1, 2, 3, 6, 10, 25).stream().map(scouts::heads).toList());
        scouts.look(List.of("spruce_log", "sand"), false, true);
        assertEquals(2, scouts.heads(25), "For the end of the house two are enough");
    }

    /** One scout on foot. */
    private static final class Walker {
        ScoutCourse course;
        double x, z;
        boolean home;
        int left, walked;
    }

    /** @param at the tick at which somebody saw it, or -1, @param nearest blocks to it at the closest, @param blocks walked, @param ways sent out */
    private record Search(int at, double nearest, int blocks, int ways, Scouts scouts) {}

    /** On flat ground a beach that lies eight blocks down shows from 32 blocks. */
    private static final int BEACH = 32;

    /** The crew looks on open ground. @param view blocks from which it shows, @param pace ticks for a block, @param ticks at the most */
    private static Search search(List<String> kinds, boolean early, boolean walls, int crew, double toX, double toZ, int view, double pace, int ticks) {
        var scouts = new Scouts();
        scouts.look(kinds, early, walls);
        var out = new java.util.ArrayList<Walker>();
        int ways = 0, blocks = 0, most = 0;
        double nearest = Double.MAX_VALUE;
        for (double tick = 0; tick < ticks; tick += pace) {
            int now = (int) tick;
            while (scouts.sends(crew, (int) out.stream().filter(w -> !w.home).count())) {
                var walker = new Walker();
                walker.course = new ScoutCourse(scouts.next());
                out.add(walker);
                ways++;
            }
            most = Math.max(most, (int) out.stream().filter(w -> !w.home).count());
            assertTrue(most <= scouts.heads(crew));
            for (var w : out) {
                while (!w.home && w.course.done()) {
                    var next = scouts.onward(w.course.way());
                    if (next != null) w.course = new ScoutCourse(next);
                    else {
                        w.home = true;
                        scouts.back(w.course.way(), w.course.open(), false);
                    }
                }
                double x = (w.home ? 0 : w.course.x()) - w.x, z = (w.home ? 0 : w.course.z()) - w.z, far = Math.max(1, Math.hypot(x, z));
                if (w.home && far <= 1) continue;
                w.x += x / far;
                w.z += z / far;
                blocks++;
                if (!w.home) w.course.at(w.x, w.z, (int) Math.ceil(pace));
                double left = Math.hypot(toX - w.x, toZ - w.z);
                nearest = Math.min(nearest, left);
                if (left <= view) return new Search(now, nearest, blocks, ways, scouts);
            }
        }
        return new Search(-1, nearest, blocks, ways, scouts);
    }

    /** The first design on a hill, 25 people. Scouts walked 9 to 20 ticks a block there, all of them straight out, and came to 120 to 392 blocks. Spruce stood 534 blocks east, 122 south. */
    @Test void onTheHillOfThe26thSomebodyComesPastTheSpruce() {
        int[][] ways = {{270, 270}, {90, 190}, {180, 120}, {0, 245}, {225, 392}, {45, 257}, {135, 190}, {315, 175}};
        for (var way : ways) {
            double x = -Math.sin(Math.toRadians(way[0])) * way[1], z = Math.cos(Math.toRadians(way[0])) * way[1];
            assertTrue(Math.hypot(534 - x, 122 - z) > 2 * Sight.VIEW, "Nobody came near it: " + way[0]);
        }
        var found = search(List.of("spruce_log", "sandstone", "moss_block", "sand", "mud"), true, true, 25, 534, 122, Sight.VIEW, 9, 40_000);
        assertTrue(found.at() >= 0 && found.at() < 9_000, "Seen at " + found.at() + ", closest " + found.nearest());
    }

    /** A pond 150 blocks northwest in a hollow. Two went 1,014 and 1,026 blocks to the east and south for 6,000 ticks, and later one came past it at 39 blocks. */
    @Test void sandIsFoundOnEverySideBeforeAnybodyGoesFar() {
        double x = -Math.sin(Math.toRadians(135)) * 150, z = Math.cos(Math.toRadians(135)) * 150;
        int pond = search(List.of("sand"), false, true, 8, x, z, BEACH, 4.7, 3_600).at();
        assertTrue(pond >= 0, "Not seen in 3,600 ticks");
        int soon = 0, all = 0, near = 0, close = 0;
        for (int side = 0; side < 360; side += 10) for (int far = 60; far <= 240; far += 20) {
            var found = search(List.of("sand"), false, true, 8, -Math.sin(Math.toRadians(side)) * far, Math.cos(Math.toRadians(side)) * far, BEACH, 4.7, 6_000);
            assertTrue(found.ways() <= 2);
            all += far;
            if (found.at() >= 0) soon += far;
            if (far > 160) continue;
            close++;
            if (found.at() >= 0) near++;
        }
        // Each circle counts by its length, for so many places lie on it.
        assertTrue(3 * soon >= 2 * all, 100 * soon / all + "% of all places up to 240 blocks");
        assertTrue(10 * near >= 9 * close, 100 * near / close + "% of those up to 160");
    }

    @Test void theNearCircleIsLookedAtOnceEachSideHasBeenWalkedToItsEnd() {
        var scouts = new Scouts();
        scouts.look(List.of("spruce_log"), true, true);
        var ways = java.util.stream.IntStream.range(0, 4).mapToObj(i -> scouts.next()).toList();
        for (var way : ways.subList(0, 3)) scouts.onward(way);
        assertFalse(scouts.round());
        // It turned round for a meal, and somebody else walks the rest.
        assertTrue(scouts.back(ways.get(3), true, false));
        assertFalse(scouts.round());
        var rest = scouts.next();
        assertTrue(rest.again() && rest.reach() == Scouts.ROUND);
        scouts.onward(rest);
        assertTrue(scouts.round());
        scouts.look(List.of("azalea"), false, false);
        assertFalse(scouts.round(), "Nobody goes further out for flowers");
    }

    /** An order at 12,174. While nobody left after 9,000 and nobody else was let go, the sand waited for 11,826 ticks before anybody looked for it. */
    @Test void atNightTheNearCirclesAreWalkedAndTheFarOnesWait() {
        var scouts = new Scouts();
        scouts.at(12_174);
        scouts.look(List.of("sand"), true, true);
        assertFalse(scouts.tomorrow());
        Scouts.Way way = null;
        int ways = 0;
        while (scouts.sends(25, 0)) {
            way = scouts.next();
            assertTrue(way.near(), "Nobody goes far out at night");
            ways++;
        }
        assertEquals(12, ways, "All three circles");
        assertNull(scouts.onward(way), "Home and not on into the dark");
        assertTrue(scouts.tomorrow());
        assertFalse(scouts.lost("sand", 0), "Nobody tells the owner that there is none before the far ways");
        scouts.look(List.of("sand", "clay_ball"), true, true);
        assertFalse(scouts.holds("clay_ball", 25, 0), "Somebody has seen that one before, and goes on their own as ever");
        scouts.at(24_000);
        assertFalse(scouts.tomorrow());
        assertTrue(scouts.sends(25, 0));
        assertEquals(Scouts.FAR, scouts.next().reach());
    }

    /** In a scene of the 26th four people set out over one pane that was laid and not looked at yet. */
    @Test void aKindIsLackingWhenTwoBillsInARowSaySo() {
        var scouts = new Scouts();
        assertEquals(java.util.Set.of("clay_ball"), scouts.lasting(java.util.Set.of("clay_ball")), "Nothing is under way before the first piece");
        assertEquals(java.util.Set.of("clay_ball"), scouts.lasting(java.util.Set.of("clay_ball", "sand")));
        assertEquals(java.util.Set.of(), scouts.lasting(java.util.Set.of()));
        assertEquals(java.util.Set.of(), scouts.lasting(java.util.Set.of("sand")));
        assertEquals(java.util.Set.of("sand"), scouts.lasting(java.util.Set.of("sand")));
    }

    @Test void whoeverLooksForTreesGoesPastTheInnerCircles() {
        var scouts = new Scouts();
        scouts.look(List.of("spruce_log", "clay_ball"), true, true);
        assertEquals(Scouts.ROUND, scouts.next().reach());
        scouts.look(List.of("clay_ball"), false, true);
        assertTrue(scouts.next().reach() < Scouts.ROUND, "The trees are found, and clay lies low");
        assertTrue(Scouts.low("sand") && Scouts.low("poppy") && Scouts.low("mud"));
        assertFalse(Scouts.low("spruce_log") || Scouts.low("azalea_leaves") || Scouts.low("bamboo"));
    }

    /** Then the walks end. On the 26th sixteen went for spruce for 52,615 ticks, half of them after the scouts. */
    @Test void whereThereIsNoneNobodyGoesAgain() {
        for (boolean early : new boolean[]{true, false}) {
            var none = search(List.of("spruce_log", "mud"), early, true, 25, 9_000, 9_000, BEACH, 5, 60_000);
            assertEquals(early ? 12 : 6, none.ways());
            assertTrue(none.blocks() < (early ? 14_500 : 8_500), none.blocks() + " blocks");
            var scouts = none.scouts();
            assertFalse(scouts.sends(25, 0));
            assertTrue(scouts.holds("spruce_log", 25, 0), "Nobody goes for it on its own either");
            assertTrue(scouts.lost("spruce_log", 0));
            assertTrue(scouts.spent("spruce_log", 0), "Only a long way out for a stack is left");
            assertFalse(scouts.spent("oak_log", 0), "Somebody knows where that one stands");
            assertFalse(new Scouts().spent("spruce_log", 0));
            scouts.look(List.of("mud"), early, true);
            scouts.look(List.of("spruce_log", "mud"), early, true);
            assertFalse(scouts.holds("spruce_log", 25, 0), "Somebody has seen some meanwhile, and what is left stands about there");
        }
        var pots = search(List.of("clay_ball"), false, false, 25, 9_000, 9_000, BEACH, 5, 60_000);
        assertTrue(pots.blocks() < 3_500, "For pots nobody leaves the near circle: " + pots.blocks());
    }

    /** One came home from 120 blocks north with 57 sand and one from 190 west with a single one. Nobody looked further on those two sides. */
    @Test void aLoadOfSandDoesNotEndTheWayForSpruce() {
        var scouts = new Scouts();
        var kinds = List.of("spruce_log", "sandstone", "moss_block", "sand", "mud");
        scouts.look(kinds, true, true);
        assertFalse(scouts.brings("sand", kinds, 54, 54), "Somebody else goes for it");
        assertTrue(scouts.brings("spruce_log", kinds, 198, 198), "The wall waits for this one");
        assertFalse(scouts.brings("spruce_log", kinds, 1, 198), "Others bring nearly all of it");
        scouts.look(List.of(), false, false);
        assertTrue(scouts.brings("sand", kinds, 1, 54), "There is nothing else to look for");
        assertFalse(scouts.brings("sand", kinds, 0, 54));
    }

    @Test void whatIsLeftOfAWayIsWalkedOnceMore() {
        var scouts = new Scouts();
        scouts.look(List.of("spruce_log"), true, true);
        for (int i = 0; i < 4; i++) assertEquals(Scouts.ROUND, scouts.next().reach());
        var way = scouts.next();
        assertEquals(Scouts.FAR, way.reach());
        assertTrue(scouts.back(way, true, true));
        var ways = new java.util.ArrayList<Scouts.Way>();
        for (int i = 0; i < 8; i++) ways.add(scouts.next());
        var again = ways.stream().filter(Scouts.Way::again).findFirst().orElseThrow();
        assertEquals(way.from(), again.from());
        assertFalse(scouts.back(again, true, false), "But not a third time");
        assertFalse(scouts.sends(25, 0));
        scouts.again(way);
        assertTrue(scouts.sends(25, 0), "One did not get away from the site");
    }

    /** At a lake it goes on to the next side, and on a hill it takes the time it needs. */
    @Test void aScoutGoesOnAsLongAsItGetsOn() {
        var slow = new ScoutCourse(new Scouts.Way(270, 315, 512, false));
        for (int x = 0; x < 500; x++) slow.at(x, 0, 20);
        assertFalse(slow.done());
        assertEquals("southeast", slow.side(), "10,000 ticks for 500 blocks");
        var lake = new ScoutCourse(new Scouts.Way(270, 315, 512, false));
        for (int t = 0; t < 1_200; t += 20) lake.at(100, t % 40, 20);
        lake.at(100, 0, 20);
        assertEquals("southeast", lake.side());
        assertFalse(lake.open(), "Nobody else gets over it either");
    }

    @Test void theyLookForWhatStandsInTheOpen() {
        for (var item : List.of("spruce_log", "sandstone", "sand", "gravel", "clay_ball", "poppy")) assertTrue(Scouts.kind(item), item);
        for (var item : List.of("cobblestone", "iron_ingot", "wheat", "white_wool", "sulfur", "dirt")) assertFalse(Scouts.kind(item), item);
    }

    /** Dark oak for the roof, 300 blocks away: a way of 7,000 ticks, and 25 people lay some 1,100 blocks in that time. */
    @Test void somebodyLeavesInTimeForWhatLiesFarAway() {
        assertFalse(Scouts.far(300, 1_600, 25), "The pit comes first");
        assertTrue(Scouts.far(300, 1_100, 25));
        assertFalse(Scouts.far(300, 200, 3), "Three lay 200 blocks in 10,000 ticks");
        assertFalse(Scouts.far(60, 0, 25), "Close by is a trip like any other");
    }

    /** The sand for 74 panes on the second seed: the nearest 44 blocks away, and a dozen places for all of it. */
    @Test void sandInManySmallPlacesIsFarHoweverNearTheFirstOneIs() {
        int fire = 74 * SupplyPlan.HEAT;
        assertTrue(Scouts.poor(100, 44, fire, 600, 25));
        assertTrue(Scouts.poor(-1, 44, fire, 600, 25), "nobody has seen enough of it");
        assertFalse(Scouts.poor(44, 44, fire, 0, 25), "one place has it all");
        assertFalse(Scouts.poor(40, 12, fire, 0, 25), "all of them lie at the house");
        assertFalse(Scouts.poor(100, 44, fire, 1_200, 25), "the walls come first");
    }

    @Test void oneLeavesForThatAndTheOthersFollowByTheWorkInIt() {
        var kinds = SchematicMaterials.Kind.CRAFT;
        var sources = Set.of("oak_log", "dark_oak_log");
        var routes = SchematicMaterials.routes(List.of(), sources, Set.of(), Set.of(kinds));
        var bill = Map.of("oak_log", 200, "dark_oak_log", 30);
        for (boolean out : new boolean[]{false, true}) {
            var gone = out ? Map.of("dark_oak_log", 1) : Map.<String, Integer>of();
            var stock = new SupplyPlan.Stock(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), 0, gone, 0, 0, Map.of(), Map.of(), 0, List.of("dark_oak_log"));
            var load = new SupplyPlan(Map.of("oak_log", 40), Map.of("oak_log", 200), bill, stock, 25, routes, "oak_log").next(Map.of(), next -> true);
            assertEquals(out ? "oak_log" : "dark_oak_log", load.item());
        }
    }

    /** The plan for an ordered house names a wood that nobody has seen, and takes none of it for a chest. */
    @Test void aPlanForAnOrderAsksForAWoodThatNobodyHasSeen() {
        var kinds = SchematicMaterials.Kind.CRAFT;
        var recipes = List.of(new SchematicMaterials.Recipe("oak", kinds, "oak_planks", 4, 1, 1, List.of(List.of("oak_log"))),
                new SchematicMaterials.Recipe("spruce", kinds, "spruce_planks", 4, 1, 1, List.of(List.of("spruce_log"))),
                new SchematicMaterials.Recipe("stick", kinds, "stick", 4, 1, 2, List.of(List.of("spruce_planks", "oak_planks"), List.of("spruce_planks", "oak_planks"))));
        var sources = Set.of("oak_log", "spruce_log");
        var routes = SchematicMaterials.routes(recipes, sources, Set.of(), Set.of("spruce_log"), Set.of(kinds));
        var plan = SchematicMaterials.plan(Map.of("spruce_planks", 8, "stick", 16), Map.of(), routes);
        assertEquals(Map.of("spruce_log", 2, "oak_log", 2), plan.gather());
        assertTrue(plan.shut().isEmpty() && plan.missing().isEmpty());
        assertEquals(Map.of("spruce_log", 2), SchematicMaterials.plan(Map.of("spruce_planks", 8), Map.of(), SchematicMaterials.routes(recipes, sources, Set.of("spruce_log"), Set.of(kinds))).shut());
    }

    @Test void onlyWhatNobodyHasSeenIsOpenedForAnOrder() {
        var shut = MaterialGates.shut(Set.of("oak_log", "oak_leaves", "sand"), false, false, item -> false);
        var searched = MaterialGates.searched(shut, Set.of("oak_log", "oak_leaves", "sand"));
        assertTrue(shut.containsKey("spruce_log"));
        assertTrue(searched.contains("spruce_log"));
        assertFalse(searched.contains("oak_log"));
        assertTrue(searched.stream().noneMatch(MaterialGates.LEADS::contains), "Nobody walks about for what is too rare for that");
        assertTrue(searched.stream().noneMatch(HaulPlan::known), "The Nether takes a gate");
    }

    @Test void aHouseGoesOnWithoutThePanesThatNobodyHasSeenAnySandFor() {
        var scouts = new Scouts();
        var open = Map.of("glass", 44, "oak_door", 2, "lantern", 3, "oak_planks", 0);
        java.util.function.Function<String, java.util.Set<String>> raws = item -> item.equals("glass") ? java.util.Set.of("sand") : java.util.Set.of("oak_log");
        assertEquals(open, scouts.without(open, raws));
        scouts.look(List.of("sand"), false, false);
        assertEquals(Map.of("oak_door", 2, "lantern", 3, "oak_planks", 0), scouts.without(open, raws));
        scouts.look(List.of(), false, false);
        assertEquals(open, scouts.without(open, raws));
    }
}
