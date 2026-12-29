package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class LostKindsTest {
    private final LostKinds lost = new LostKinds();
    private final Map<String, Integer> due = new HashMap<>(Map.of("spruce_log", 56, "sandstone", 40, "wheat", 316, "dark_oak_log", 8, "clay_ball", 12, "gravel", 9));

    private final java.util.Set<String> walls = java.util.Set.of("spruce_log", "sandstone", "wheat", "dark_oak_log", "gravel");

    private String news(int now) { return lost.news("Cedar House", due, walls, now); }

    @Test void oneMessageNamesAllThatIsLacking() {
        assertNull(news(0));
        lost.unfound("spruce_log");
        assertNull(news(100), "Others may be lacking as well");
        lost.unfound("sandstone");
        assertNull(news(99 + LostKinds.TOGETHER));
        assertEquals("Nobody has found any spruce wood (56) or sandstone (40) for Cedar House. They go on with the rest.", news(100 + LostKinds.TOGETHER));
        for (int now = 2_000; now < 20_000; now += 20) {
            lost.unfound("spruce_log");
            assertNull(news(now));
        }
    }

    @Test void aSecondMessageOnlySaysWhatIsNew() {
        lost.unfound("spruce_log");
        news(0);
        assertNotNull(news(LostKinds.TOGETHER));
        // 53 set out for wheat and heard the same.
        for (int i = 0; i < 53; i++) lost.needsIron("wheat");
        assertNull(news(5_000));
        assertEquals("The crew needs iron to get the wheat (316) for Cedar House, and nobody has any. They go on with the rest.", news(5_000 + LostKinds.TOGETHER));
        assertNull(news(20_000));
        assertEquals("nobody can get wheat (316) or spruce wood (56)", lost.line(due, walls));
    }

    @Test void whatSomebodyFindsInTheMeantimeIsNoNews() {
        lost.unfound("spruce_log");
        assertNull(news(0));
        lost.found("spruce_log");
        assertNull(news(LostKinds.TOGETHER));
        lost.unfound("spruce_log");
        assertNull(news(3_000), "The wait begins anew");
        assertNotNull(news(3_000 + LostKinds.TOGETHER));
        lost.found("spruce_log");
        lost.unfound("spruce_log");
        assertNull(news(9_000), "Told is told");
        due.put("sandstone", 0);
        lost.unfound("sandstone");
        assertNull(news(9_000));
        assertNull(news(20_000), "The house takes no more of it");
    }

    /** On the 26th of December 25 of 25 went out for sandstone on a rock that nobody could climb, for the whole house, and the owner heard nothing. */
    @Test void aPlaceThatNobodyGetsToIsNewsAsWell() {
        var crew = java.util.stream.IntStream.range(0, 4).mapToObj(i -> new java.util.UUID(9, i)).toList();
        for (int i = 0; i < 5; i++) lost.empty("sandstone", crew.getFirst(), true, true);
        lost.empty("sandstone", crew.get(1), true, true);
        lost.brought("sandstone");
        lost.empty("sandstone", crew.get(2), true, true);
        lost.empty("sandstone", crew.get(3), true, true);
        assertNull(news(0));
        assertNull(news(5_000), "Two came home without any since the last piece");
        lost.empty("sandstone", crew.get(1), true, true);
        lost.found("sandstone");
        assertNull(news(6_000));
        assertEquals("The crew has seen sandstone and nobody can get there. Cedar House still takes 40. They go on with the rest.", news(6_000 + LostKinds.TOGETHER));
        assertEquals("nobody can get sandstone (40)", lost.line(due, walls));
        lost.brought("sandstone");
        assertNull(lost.line(due, walls));
        assertEquals("The crew has found sandstone after all. Cedar House still takes 40.", lost.change("Cedar House", due, 8_000, item -> null));
        lost.brought("sandstone");
        assertNull(lost.change("Cedar House", due, 9_000, item -> null), "Once for each kind");
        lost.unfound("sandstone");
        assertNull(news(20_000), "Told is told");
    }

    /** Seed 4 of the 26th of December: three who had felled the last oaks could not reach the logs in a crown, and the owner read that nobody could get there. */
    @Test void aWoodThatIsFelledIsNotOneThatNobodyGetsTo() {
        java.util.function.Function<String, LostKinds.Sighting> spruce = log -> new LostKinds.Sighting("spruce_log", 268);
        for (int i = 0; i < 2; i++) lost.empty("dark_oak_log", new java.util.UUID(9, i), true, true);
        lost.reached("dark_oak_log");
        lost.empty("dark_oak_log", new java.util.UUID(9, 2), true, true);
        assertNull(news(0));
        assertNull(news(5_000), "somebody has been there");
        lost.felled("dark_oak_log", 5_000);
        assertNull(lost.change("Cedar House", due, 5_100, spruce));
        lost.found("dark_oak_log");
        lost.felled("dark_oak_log", 5_300);
        assertNull(lost.change("Cedar House", due, 5_500, spruce), "Somebody had seen another tree in between");
        lost.unfound("dark_oak_log");
        lost.felled("dark_oak_log", 5_600);
        assertEquals("The crew has cut all the dark oak it knows, and Cedar House still takes 8 logs. It has seen spruce 270 blocks away. Some dark oak from you would help.",
                lost.change("Cedar House", due, 5_700, spruce));
        assertNull(news(6_000));
        assertNull(news(9_000), "One sentence for it");
        assertNull(lost.change("Cedar House", due, 9_000, spruce));
        lost.brought("dark_oak_log");
        assertEquals("The crew has found dark oak wood after all. Cedar House still takes 8.", lost.change("Cedar House", due, 9_100, spruce));
        lost.felled("dark_oak_log", 9_200);
        assertNull(lost.change("Cedar House", due, 12_000, spruce));
    }

    @Test void whoeverOrdersHearsAtOnceThatTheWoodIsFarAway() {
        var oak = new LostKinds.Sighting("oak_log", 291);
        var spruce = new LostKinds.Sighting("spruce_log", 268);
        assertEquals("Mossmere Cottage takes 435 oak logs, and the crew knows none near it. It has seen oak 290 blocks away and spruce 270. That takes long, and some logs from you would help.",
                LostKinds.distant("Mossmere Cottage", "oak_log", 435, oak, spruce));
        assertEquals("Mossmere Cottage takes 435 oak logs, and the crew knows none near it. It has only seen spruce, 270 blocks away. That takes long, and some logs from you would help.",
                LostKinds.distant("Mossmere Cottage", "oak_log", 435, null, spruce));
        assertEquals("Mossmere Cottage takes 435 oak logs, and the crew knows none near it. Nobody has seen any trees yet. That takes long, and some logs from you would help.",
                LostKinds.distant("Mossmere Cottage", "oak_log", 435, null, null));
        assertTrue(LostKinds.distant("Mossmere Cottage", "dark_oak_log", 1_435, new LostKinds.Sighting("dark_oak_log", 700), new LostKinds.Sighting("dark_oak_log", 700)).length() <= 200);
    }

    /** Mined out, or somebody was faster: the place is not known any more, and the scouts look for another one. */
    @Test void aPlaceThatIsGoneIsNotOneThatNobodyGetsTo() {
        for (int i = 0; i < 5; i++) lost.empty("sandstone", new java.util.UUID(9, i), true, false);
        assertNull(news(0));
        assertNull(news(5_000));
        assertNull(lost.line(due, walls));
        lost.unfound("sandstone");
        assertNull(news(6_000));
        assertEquals("Nobody has found any sandstone (40) for Cedar House. They go on with the rest.", news(6_000 + LostKinds.TOGETHER));
    }

    /** A wound, a meal, the night or a bare spot sent them home. Nobody was turned back by the way. */
    @Test void aTripThatWasBrokenOffSaysNothingAboutTheWay() {
        for (int i = 0; i < 5; i++) lost.empty("sandstone", new java.util.UUID(9, i), false, true);
        assertNull(news(0));
        assertNull(news(5_000));
        for (int i = 0; i < 2; i++) lost.empty("sandstone", new java.util.UUID(9, i), true, true);
        assertNull(news(6_000));
        assertNull(news(9_000), "Two that no way led to it are too few");
    }

    @Test void aLongListStaysOneSentence() {
        for (var item : List.of("spruce_log", "sandstone", "dark_oak_log", "clay_ball", "gravel")) lost.unfound(item);
        lost.needsIron("wheat");
        news(0);
        String text = news(LostKinds.TOGETHER);
        assertEquals("Nobody has found any spruce wood (56), sandstone (40), gravel (9) or 2 other things for Cedar House. The crew needs iron to get the wheat (316), and nobody has any. They go on with the rest.", text);
        assertTrue(text.length() <= 200 && !text.contains("_"), text);
    }

    /** On the 26th of December the owner read of allium, azalea and azure bluet, and 198 logs of spruce were among nine other things. */
    @Test void whatTheHouseCannotStandWithoutComesBeforeTheFlowers() {
        var takes = Map.of("allium", 1, "azalea", 23, "rose_bush", 43, "moss_block", 16, "spruce_log", 198, "mud", 316);
        for (var item : takes.keySet()) lost.unfound(item);
        assertNull(lost.news("Mossmere Cottage", takes, java.util.Set.of("spruce_log", "mud", "moss_block"), 0));
        assertEquals("Nobody has found any mud (316), spruce wood (198), moss block (16) or 3 other things for Mossmere Cottage. They go on with the rest.",
                lost.news("Mossmere Cottage", takes, java.util.Set.of("spruce_log", "mud", "moss_block"), LostKinds.TOGETHER));
    }

    @Test void whenTheScoutsHaveBeenAllRoundTheOwnerHearsOfItOnce() {
        assertNull(lost.round("Cedar House", List.of("clay_ball"), due, walls, false), "Pots hold nothing up");
        assertEquals("The scouts have been all round Cedar House, 200 blocks out, and seen no wheat (316) or spruce wood (56) yet. They go further out in the morning.",
                lost.round("Cedar House", List.of("spruce_log", "clay_ball", "wheat"), due, walls, true));
        assertNull(lost.round("Cedar House", List.of("sandstone"), due, walls, false), "Once for the whole house");
    }

    @Test void theStatusNamesWhatSomebodyIsOutFor() {
        var kinds = new LostKinds();
        assertNull(kinds.sought(List.of()));
        assertEquals("looking for spruce wood and clay", kinds.sought(List.of("spruce_log", "clay_ball")));
        kinds.unfound("spruce_log");
        assertEquals("looking for clay", kinds.sought(List.of("spruce_log", "clay_ball")), "The other one has a line of its own");
    }
}
