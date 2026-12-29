package dev.olympus.server;

import dev.olympus.server.CrewBalance.Free;
import dev.olympus.server.CrewBalance.Helper;
import dev.olympus.server.CrewBalance.Offer;
import dev.olympus.server.CrewBalance.Site;
import dev.olympus.server.CrewBalance.State;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CrewBalanceTest {
    private static final Map<String, Integer> NOTHING = Map.of(), STONE = Map.of("sandstone", 12), BOARDS = Map.of("planks", 32);

    private static Site hall(int open, int workers) {
        return new Site(26 * 13, 25, Map.of("planks", open), Map.of("planks", 600), Map.of("planks", 600), Map.of(State.WORKING, workers), false);
    }

    /** The last twelve blocks of a roof, one of them in the hands of each worker, and what the crew has for them. */
    private static Site cottage(int held, Map<State, Integer> crew) {
        return new Site(49, 25, Map.of("sandstone", 12 - crew.getOrDefault(State.WORKING, 0)), Map.of("sandstone", 12), Map.of("sandstone", held), crew, false);
    }

    private static Free<String> free(String who, Map<String, Integer> pack, int... blocks) { return new Free<>(who, pack, blocks); }

    @Test void twelveOpenCellsDoNotTakeTwelveBuilders() {
        assertEquals(1, cottage(12, Map.of(State.WORKING, 3)).room());
        assertEquals(0, cottage(12, Map.of(State.WORKING, 4)).room());
        assertTrue(hall(300, 5).room() >= 15);
    }

    /** Without a single block in the packs one supplier is enough, and the rest of the crew waits as it is. */
    @Test void missingBlocksNeedASupplierAndNotACrowd() {
        assertEquals(0, cottage(0, Map.of(State.WORKING, 2, State.SUPPLYING, 1)).room());
        assertEquals(1, cottage(0, Map.of(State.WORKING, 3)).room());
        var site = new Site(26 * 13, 25, Map.of("planks", 200), Map.of("planks", 320), NOTHING, Map.of(State.WORKING, 5), false);
        assertEquals(10, site.room(), "Ten loads of boards");
    }

    /** An order from nothing: the first course lies open, but nobody has a block for the walls and the roof either. */
    @Test void emptyPacksTakeHandsForTheWholeBill() {
        assertEquals(6, CrewBalance.trips(Map.of("oak_log", 27, "cobblestone", 91, "sand", 40)), "1.7 loads of logs, 2.8 of stone, 1.3 of sand");
        assertEquals(0, CrewBalance.trips(Map.of()));
        var open = Map.of("cobblestone", 24);
        var due = Map.of("cobblestone", 91, "oak_planks", 32, "oak_log", 18);
        // The course alone asked for one supplier beside the first three.
        assertEquals(0, new Site(49, 25, open, due, NOTHING, Map.of(State.SUPPLYING, 3), false).room());
        assertEquals(5, new Site(49, 25, open, due, NOTHING, Map.of(State.SUPPLYING, 3), false, 5).room());
        // Those who lay blocks still have to fit round a house of seven by seven.
        assertEquals(5, new Site(49, 25, open, due, NOTHING, Map.of(State.WORKING, 7), false, 5).room());
        assertEquals(2, new Site(49, 25, open, due, NOTHING, Map.of(State.SUPPLYING, 23), false, 5).room(), "No more than the site takes at all");
        // Nobody is sent to a crew that has just found nothing to do.
        assertEquals(0, new Site(49, 25, open, due, NOTHING, Map.of(State.SUPPLYING, 3), true, 5).room());
    }

    @Test void idleHandsAreNotJoinedByMore() {
        assertEquals(0, cottage(12, Map.of(State.WORKING, 1, State.IDLE, 2)).room());
        // The whole crew gave up. One pair of fresh eyes, and then a rest.
        assertEquals(1, cottage(12, Map.of(State.IDLE, 3)).room());
        assertEquals(0, new Site(49, 25, Map.of("sandstone", 12), Map.of("sandstone", 12), STONE, Map.of(State.IDLE, 3), true).room());
        assertEquals(0, cottage(0, Map.of(State.IDLE, 3)).room());
    }

    /** Somebody stuck in a corner does not keep the help away from a large open site. */
    @Test void oneIdleHandAmongManyIsNoSign() {
        assertTrue(new Site(26 * 13, 25, Map.of("planks", 300), Map.of("planks", 600), Map.of("planks", 600),
                Map.of(State.WORKING, 5, State.IDLE, 1), false).room() >= 15);
    }

    @Test void aFightOrAMealIsNoIdlenessAndNoVacancy() {
        assertEquals(State.AWAY, CrewBalance.state(1000, 900, 700, false));
        assertEquals(State.AWAY, CrewBalance.state(1000, 900, 700, true));
        assertEquals(State.IDLE, CrewBalance.state(1000, 1000, 900, false));
        assertEquals(State.SUPPLYING, CrewBalance.state(1000, 1000, 100, true));
        assertEquals(State.WORKING, CrewBalance.state(1000, 1000, 980, false));
        assertEquals(State.GONE, CrewBalance.state(1000, 500, 500, false));
        // Three who fight keep their places. Three who hid for the night do not.
        assertEquals(1, cottage(12, Map.of(State.AWAY, 3)).room());
        assertEquals(4, cottage(12, Map.of(State.GONE, 3)).room());
        assertEquals(0, cottage(12, Map.of(State.WORKING, 2, State.AWAY, 2)).room());
    }

    @Test void theOneWithTheMissingBlocksGoesFirstEvenBesideIdleHands() {
        var sites = List.of(hall(300, 5), cottage(0, Map.of(State.IDLE, 2, State.SUPPLYING, 1)));
        var offers = CrewBalance.offers(sites, List.of(free("near", BOARDS, 5, 5), free("carrier", STONE, 60, 90)));
        assertEquals(new Offer<>("carrier", 1), offers.getFirst());
        assertFalse(offers.contains(new Offer<>("near", 1)));
        assertTrue(offers.contains(new Offer<>("near", 0)));
    }

    @Test void onlyAnIdleCarrierWithAUsableRouteGetsTheScarceInputOffer() {
        var site = new Site(37 * 29, 25, Map.of("cobbled_deepslate_stairs", 19),
                Map.of("cobbled_deepslate_stairs", 19, "bricks", 6, "brick_wall", 1, "flower_pot", 1,
                        "mossy_cobblestone", 34, "glass_pane", 4),
                Map.of("cobbled_deepslate_stairs", 39, "glass", 4), Map.of(State.WORKING, 5, State.IDLE, 10), true);
        var pack = Map.of("clay_ball", 20, "moss_block", 1, "glass", 2);
        var candidates = List.of(free("near", NOTHING, 1), free("surveying", pack, 1), free("blocked", pack, -1),
                free("glass", Map.of("glass", 4), 3), free("bot7", pack, 240));
        assertEquals(0, site.room());
        assertEquals(List.of(new Offer<>("bot7", 0), new Offer<>("glass", 0)),
                CrewBalance.offers(List.of(site), candidates, who -> !who.equals("surveying")));
        assertTrue(CrewBalance.offers(List.of(site), candidates, who -> false).isEmpty());
        // Only idle admissions see this demand. Existing helpers stay on their own projects.
        var working = new Helper<>("busy", 1, State.WORKING, false, pack);
        assertTrue(CrewBalance.calls(List.of(site, hall(300, 5)), List.of(working), List.of()).isEmpty());
    }

    @Test void noExtraCarrierWhenFullSuppliedOrClosed() {
        var bill = Map.of("glass_pane", 4);
        var crew = Map.of(State.WORKING, 3);
        var sites = List.of(new Site(49, 3, bill, bill, NOTHING, crew, true),
                new Site(49, 25, bill, bill, Map.of("glass", 6), crew, true),
                new Site(49, 25, NOTHING, bill, NOTHING, crew, true),
                new Site(49, 25, Map.of("", 1), bill, NOTHING, crew, true));
        var carrier = free("glass", Map.of("glass", 6), 1, 1, 1, 1);
        assertTrue(CrewBalance.offers(sites, List.of(carrier), who -> true).isEmpty());
    }

    @Test void aSmallSiteIsFullAfterAFewAndTheRestGoesToTheLargeOne() {
        var crew = new HashMap<>(Map.of("hall", 5, "cottage", 3));
        var idle = new ArrayList<Free<String>>();
        for (int i = 8; i < 25; i++) idle.add(free("bot" + i, NOTHING, 10, 10));
        while (!idle.isEmpty()) {
            var offers = CrewBalance.offers(List.of(hall(300, crew.get("hall")), cottage(12, Map.of(State.WORKING, crew.get("cottage")))), idle);
            if (offers.isEmpty()) break;
            crew.merge(offers.getFirst().site() == 0 ? "hall" : "cottage", 1, Integer::sum);
            idle.removeIf(f -> f.who().equals(offers.getFirst().who()));
        }
        assertEquals(Map.of("hall", 21, "cottage", 4), crew);
    }

    /** Neither a full site nor one without open work draws anybody. */
    @Test void nobodyIsSentWhereNothingCanBeDone() {
        var done = new Site(26 * 13, 25, Map.of(), Map.of("planks", 3), BOARDS, Map.of(State.WORKING, 5), false);
        assertTrue(CrewBalance.offers(List.of(done), List.of(free("a", BOARDS, 3))).isEmpty());
        // A stopped site is not in the list at all, and the other one still takes its share.
        assertEquals(List.of(new Offer<>("a", 0)), CrewBalance.offers(List.of(hall(300, 5)), List.of(free("a", BOARDS, 3))));
    }

    @Test void amongEqualsTheNearestAndThenTheTurnDecides() {
        var offers = CrewBalance.offers(List.of(hall(300, 5)), List.of(free("far", NOTHING, 200), free("b", NOTHING, 12), free("a", NOTHING, 3)));
        assertEquals(List.of("b", "a", "far"), offers.stream().map(Offer::who).toList());
    }

    @Test void callsTheHelperWhosePackTheOtherSiteWaitsFor() {
        var waiting = cottage(0, Map.of(State.IDLE, 2, State.SUPPLYING, 1));
        var sites = List.of(hall(300, 8), waiting);
        var helpers = List.of(new Helper<>("boards", 0, State.WORKING, false, BOARDS), new Helper<>("some", 0, State.IDLE, false, Map.of("sandstone", 2)),
                new Helper<>("carrier", 0, State.WORKING, false, Map.of("sandstone", 12, "dirt", 9)));
        assertEquals(List.of("carrier"), CrewBalance.calls(sites, helpers, List.of()));
        // Once is enough, and somebody without a job comes before anybody with one.
        assertEquals(List.of(), CrewBalance.calls(sites, List.of(helpers.get(1), new Helper<>("carrier", 0, State.WORKING, true, STONE)), List.of()));
        assertEquals(List.of(), CrewBalance.calls(sites, helpers, List.of(free("home", STONE, 80, 80))));
        // Unless the way failed just now.
        assertEquals(List.of("carrier"), CrewBalance.calls(sites, helpers, List.of(free("home", STONE, 80, -1))));
        assertEquals(List.of(new Offer<>("home", 0)), CrewBalance.offers(sites, List.of(free("home", STONE, 80, -1))));
        // A fight and a supply trip come to their end first.
        for (var state : List.of(State.AWAY, State.SUPPLYING, State.GONE))
            assertEquals(List.of(), CrewBalance.calls(sites, List.of(new Helper<>("carrier", 0, state, false, STONE)), List.of()));
    }

    @Test void aSiteKeepsTheBlocksItNeedsItself() {
        var both = Map.of("planks", 600, "sandstone", 10);
        var sites = List.of(new Site(26 * 13, 25, Map.of("planks", 300), both, Map.of("planks", 600, "sandstone", 12), Map.of(State.WORKING, 8), false),
                cottage(0, Map.of(State.WORKING, 3)));
        assertEquals(List.of(), CrewBalance.calls(sites, List.of(new Helper<>("carrier", 0, State.WORKING, false, STONE)), List.of()));
        var rich = List.of(new Site(26 * 13, 25, Map.of("planks", 300), both, Map.of("planks", 600, "sandstone", 24), Map.of(State.WORKING, 8), false), sites.get(1));
        assertEquals(List.of("carrier"), CrewBalance.calls(rich, List.of(new Helper<>("carrier", 0, State.WORKING, false, STONE)), List.of()));
        // Boards the hall could use are no reason to keep the last sandstone there.
        var poor = List.of(new Site(26 * 13, 25, Map.of("planks", 300), Map.of("planks", 600), Map.of("planks", 40), Map.of(State.WORKING, 8), false), sites.get(1));
        assertEquals(List.of("carrier"), CrewBalance.calls(poor, List.of(new Helper<>("carrier", 0, State.WORKING, false,
                Map.of("sandstone", 12, "planks", 32))), List.of()));
    }

    /** What CrewOrder.volunteerDemand used to say about a cottage beside a large hall. */
    @Test void preferTheRoomierBuildUntilItsOpenWorkRunsLow() {
        var home = List.of(free("a", NOTHING, 8, 8));
        var full = new Site(49, 25, Map.of("planks", 40), Map.of("planks", 142), Map.of("planks", 142), Map.of(State.WORKING, 9), false);
        var early = new Site(49, 25, Map.of("planks", 40), Map.of("planks", 142), Map.of("planks", 142), Map.of(State.WORKING, 4), false);
        assertEquals(0, CrewBalance.offers(List.of(hall(300, 5), full), home).getFirst().site());
        assertEquals(1, CrewBalance.offers(List.of(hall(3, 5), early), home).getFirst().site());
        assertEquals(1, CrewBalance.offers(List.of(hall(3, 5), early), home).size());
    }
}
