package dev.olympus.server;

import com.google.gson.Gson;
import dev.olympus.server.MaterialAccess.Facts;
import dev.olympus.server.MaterialAccess.Line;
import dev.olympus.server.MaterialAccess.State;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class MaterialAccessTest {
    @org.junit.jupiter.api.BeforeAll static void blocks() { VanillaBook.blocks(); }

    private static final Set<String> RAW = Set.of("oak_log", "spruce_log", "cherry_log", "cobblestone", "sand", "clay_ball", "dirt",
            "white_wool", "iron_ingot", "gold_ingot", "quartz", "grass_block", "short_grass", "gravel");
    private static final MaterialAccess.Skills SKILLS = new MaterialAccess.Skills(SchematicPlan.executable(VanillaBook.RECIPES),
            RAW, SchematicPlan.SKILLS, Map.of("short_grass", "shears", "gold_ingot", "iron_pickaxe"));

    /** What a new world knows, and whole families on top. */
    static Set<String> known(String... families) {
        var known = new HashSet<String>();
        for (var family : BlockFamilies.all())
            if (family.start() || List.of(families).contains(family.id())) known.addAll(BlockFamilies.blocks(family.id()));
        return known;
    }

    static MaterialAccess judge(Set<String> known, Map<String, Integer> stock, Map<String, String> shut) {
        return MaterialAccess.of(new Facts(known, stock, Set.of(), shut), SKILLS);
    }

    private static final Map<String, String> NO_PORTAL = Map.of("quartz", "needs a Nether trip", "gold_nugget", "needs a Nether trip");

    @Test void quartzClimbsFromUnknownToStocked() {
        assertNull(judge(known(), Map.of(), NO_PORTAL).get("quartz_block"), "nobody has heard of it");
        var heard = judge(known("quartz"), Map.of(), NO_PORTAL).get("quartz_block");
        assertEquals(State.DISCOVERED, heard.state());
        assertEquals("needs a Nether trip", heard.reason());
        assertEquals(0, heard.stock(), "a discovery is no stock");
        var lit = judge(known("quartz"), Map.of(), Map.of()).get("quartz_block");
        assertEquals(State.OBTAINABLE, lit.state());
        assertTrue(lit.open());
        assertEquals("4 quartz per block, about " + Math.round(4 * SchematicMaterials.gatherTicks("quartz") * 64 / 1200.0) + " minutes of work a stack", lit.reason());
        var had = judge(known("quartz"), Map.of("quartz_block", 7), Map.of()).get("quartz_block");
        assertEquals(State.IN_STOCK, had.state());
        assertEquals(7, had.stock());
        assertEquals(-1, had.limit(), "and more can be fetched");
    }

    /** What the shipped crew offers a designer, with a portal lit and everything of the Nether seen. */
    private static MaterialAccess shipped(Map<String, Integer> stock) {
        var known = known("blackstone", "nether", "nether_brick", "basalt", "quartz");
        var raw = new HashSet<>(HaulPlan.RAW);
        raw.removeIf(item -> !HaulPlan.fetched(item));
        raw.addAll(RAW);
        return MaterialAccess.of(new Facts(known, stock, Set.of(), Map.of()),
                new MaterialAccess.Skills(SchematicPlan.executable(VanillaBook.RECIPES), raw, SchematicPlan.SKILLS, Map.of()));
    }

    @Test void whatAWallOverThereMayBeMadeOfIsOnlyOfferedFromTheChests() {
        var off = shipped(Map.of("blackstone", 40));
        for (var item : List.of("glowstone", "nether_bricks", "basalt", "polished_basalt")) {
            var entry = off.get(item);
            assertEquals(State.DISCOVERED, entry.state(), item);
            assertFalse(entry.open(), item);
            assertEquals(HaulPlan.LEFT, entry.reason(), item);
        }
        assertEquals(State.IN_STOCK, off.get("blackstone").state());
        assertEquals(40, off.get("blackstone").limit(), "what lies in a chest may be built with, and no more");
        assertEquals(40, off.get("polished_blackstone").limit());
        assertTrue(off.get("quartz_block").open(), "quartz is fetched as before");
        System.setProperty(HaulPlan.WALLS, "true");
        try {
            var on = shipped(Map.of("blackstone", 40));
            for (var item : List.of("glowstone", "nether_bricks", "basalt", "polished_basalt", "blackstone")) assertTrue(on.get(item).open(), item);
        } finally { System.clearProperty(HaulPlan.WALLS); }
    }

    /** The crew's own list of sources and reasons, as every survey uses it. */
    @Test void theSurveySaysPlainlyThatNobodyFetchesIt() {
        assertTrue(SchematicPlan.SOURCES.contains("quartz") && SchematicPlan.SOURCES.contains("gold_nugget"));
        for (var raw : List.of("blackstone", "basalt", "glowstone_dust", "netherrack", "soul_sand", "magma_block", "crimson_stem"))
            assertFalse(SchematicPlan.SOURCES.contains(raw), raw);
        var shut = MaterialGates.shut(Set.of(), false, true, item -> true);
        assertFalse(shut.containsKey("quartz"));
        assertEquals(HaulPlan.LEFT, shut.get("glowstone_dust"));
    }

    @Test void goldTakesNineIngotsAndAnIronPickaxe() {
        var gold = judge(known("gold", "iron"), Map.of(), Map.of()).get("gold_block");
        assertEquals("9 gold ingots per block", gold.reason());
        assertEquals(State.OBTAINABLE, gold.state(), "the crew makes the pickaxe itself");
        var noIron = judge(known("gold", "iron"), Map.of(), Map.of("iron_ingot", "nobody has seen iron yet")).get("gold_block");
        assertEquals(State.DISCOVERED, noIron.state());
        assertEquals("needs an iron pickaxe for gold ingot", noIron.reason());
        assertEquals(State.OBTAINABLE, MaterialAccess.of(new Facts(known("gold"), Map.of(), Set.of("iron_pickaxe"),
                Map.of("iron_ingot", "nobody has seen iron yet")), SKILLS).get("gold_block").state(), "one from a chest does as well");
    }

    @Test void whatNobodyCanGatherIsLimitedToWhatIsThere() {
        var shut = Map.of("gold_ingot", "nobody has seen gold yet");
        var access = judge(known("gold"), Map.of("gold_ingot", 20, "obsidian", 5), shut);
        var block = access.get("gold_block");
        assertEquals(State.OBTAINABLE, block.state());
        assertFalse(block.open());
        assertEquals(2, block.limit(), "twenty ingots make two blocks");
        assertEquals(5, access.get("obsidian").limit(), "stock teaches the block too");
        assertTrue(access.covers(Map.of("obsidian", 5, "gold_block", 2)));
        assertFalse(access.covers(Map.of("obsidian", 6)));
        // Both draw on the same twenty ingots. Each alone would fit.
        assertTrue(access.covers(Map.of("light_weighted_pressure_plate", 10)));
        assertFalse(access.covers(Map.of("gold_block", 2, "light_weighted_pressure_plate", 2)));
        assertFalse(access.covers(Map.of("purpur_block", 1)));
    }

    @Test void strippedLogsComeFromTheAxeOrTheChest() {
        var access = judge(known("spruce"), Map.of("stripped_cherry_log", 3), Map.of("cherry_log", "nobody has seen cherry log yet"));
        assertTrue(access.get("stripped_spruce_log").open());
        assertEquals(3, access.get("stripped_cherry_log").limit());
        assertTrue(access.covers(Map.of("stripped_cherry_log", 3, "stripped_spruce_log", 400)));
        assertFalse(access.covers(Map.of("stripped_cherry_log", 4)));
    }

    @Test void aNewStockKeepsTheJudgementAndANewToolChangesIt() {
        var before = judge(known("flowers", "gold"), Map.of(), Map.of("iron_ingot", "nobody has seen iron yet"));
        assertEquals("needs shears for short grass", before.get("short_grass").reason());
        var stocked = before.stocked(Map.of("gold_ingot", 9));
        assertEquals(1, stocked.get("gold_block").limit());
        assertEquals(0, before.get("gold_block").limit(), "the older answer stays as it was");
        assertTrue(before.facts.sameWays(stocked.facts));
        var shears = new Facts(known("flowers"), Map.of(), Set.of("shears"), Map.of());
        assertFalse(before.facts.sameWays(shears));
        assertTrue(MaterialAccess.of(shears, SKILLS).get("short_grass").open());
    }

    @Test void aHouseIsOfferedOnlyWhatItCanGet() {
        var access = judge(known("spruce", "quartz", "gold", "purpur"), Map.of("obsidian", 6), Map.of("quartz", "needs a Nether trip"));
        assertEquals(3, access.stocked(Map.of("quartz", 12)).get("quartz_block").limit());
        var lines = access.offer(false, Set.of("cobblestone", "spruce_log"));
        assertTrue(lines.stream().noneMatch(l -> l.state().equals("discovered")));
        assertTrue(lines.stream().noneMatch(l -> l.family().equals("quartz") || l.family().equals("purpur")));
        assertEquals(Set.of("stone", "spruce"), Set.of(lines.get(0).family(), lines.get(1).family()));
        assertNull(lines.get(0).limit());
        assertEquals(6, line(lines, "obsidian").limit());
        for (var line : lines) for (var block : line.blocks())
            assertTrue(access.covers(Map.of(BlockFamilies.row(block).item(), line.limit() == null ? 384 : line.limit())), line + " " + block);
        // The Studio hears of the rest too, and why it is not there yet.
        var studio = access.offer(true);
        assertEquals("needs a Nether trip", line(studio, "quartz").note());
        assertTrue(studio.indexOf(line(studio, "quartz")) > studio.indexOf(line(studio, "spruce")));
    }

    @Test void aLateCrewLeadsWithNobleMaterials() {
        var access = judge(known("spruce", "quartz", "iron", "gold"), Map.of(), Map.of());
        assertTrue(access.era() >= 3);
        var families = access.offer(true).stream().map(Line::family).toList();
        assertTrue(families.indexOf("quartz") < families.indexOf("spruce"));
        var young = judge(known("spruce", "quartz"), Map.of(), NO_PORTAL);
        families = young.offer(true).stream().map(Line::family).toList();
        assertTrue(families.indexOf("spruce") < families.indexOf("quartz"));
    }

    @Test void aLateHouseStillStandsOnItsOwnTimberAndKeepsLightAndWindows() {
        var access = judge(new HashSet<>(BlockFamilies.rows().keySet()), Map.of(), Map.of());
        var families = access.offer(false, Set.of("cobblestone", "spruce_log")).stream().map(Line::family).toList();
        assertTrue(families.indexOf("stone") < 4 && families.indexOf("spruce") < 4, families.toString());
        assertTrue(families.indexOf("quartz") < 12, families.toString());
        assertTrue(families.containsAll(Set.of("workshop", "glass")), families.toString());
        assertTrue(families.indexOf("books") < 0 || families.indexOf("books") > families.indexOf("quartz"), "furniture never leads");
    }

    @Test void aPriceAndAnObstacleReadAsAPersonWouldSayThem() {
        var access = judge(new HashSet<>(BlockFamilies.rows().keySet()), Map.of(), Map.of());
        assertEquals("9 iron ingots per block", access.get("iron_block").reason());
        assertEquals("1 iron ingot per 3 blocks", access.get("iron_bars").reason());
        assertEquals("0.9 iron ingots per block", access.get("lantern").reason());
        assertNull(access.get("oak_stairs").reason());
        assertEquals("needs a hunt for slime balls", access.get("slime_block").reason(), "not that slime blocks need slime blocks");
        assertEquals("needs a diamond pickaxe", access.get("obsidian").reason());
        assertEquals("needs resin from a creaking", access.get("resin_brick_stairs").reason());
    }

    @Test void anOrderListsTheWorkInWorkingOrder() {
        var access = judge(known("spruce", "quartz", "purpur", "gold"), Map.of("spruce_planks", 30, "gold_ingot", 5), NO_PORTAL);
        var order = MaterialOrder.of(Map.of("stone_brick_stairs", 60, "spruce_planks", 130, "stripped_spruce_log", 12, "gold_block", 2,
                "quartz_pillar", 10, "purpur_block", 4), access);
        var jobs = new java.util.TreeMap<String, MaterialOrder.Job>();
        for (var job : order.jobs()) jobs.put(job.work() + " " + job.item(), job);
        assertEquals(30, jobs.get("stock spruce_planks").count());
        assertEquals(37, jobs.get("gather spruce_log").count(), "25 logs for a hundred planks and 12 to strip");
        assertEquals(12, jobs.get("strip stripped_spruce_log").count());
        assertEquals(jobs.get("mine cobblestone").count(), jobs.get("smelt stone").count());
        assertTrue(jobs.get("mine cobblestone").step() < jobs.get("smelt stone").step());
        assertTrue(jobs.get("smelt stone").step() < jobs.get("cut stone_brick_stairs").step(), "the cutter takes them straight from stone");
        assertEquals(13, jobs.get("mine gold_ingot").count(), "five of the eighteen ingots are there");
        var gaps = new java.util.TreeMap<String, String>();
        order.gaps().forEach(gap -> gaps.put(gap.item() + " " + gap.count(), gap.reason()));
        assertEquals("needs a Nether trip", gaps.get("quartz 40"));
        assertEquals("needs a trip to the End", gaps.get("purpur_block 4"));
        assertEquals(2, gaps.size());
        assertTrue(order.ticks() > 0);
        assertEquals(0, order.more());
    }

    @Test void theOfferStaysSmallWhenTheWholeWorldIsKnown() {
        var access = judge(new HashSet<>(BlockFamilies.rows().keySet()), Map.of("oak_log", 900, "gold_ingot", 40), Map.of());
        for (boolean studio : new boolean[]{false, true}) {
            var offer = access.offer(studio, studio ? null : Set.of("cobblestone", "oak_log"));
            assertTrue(offer.size() <= MaterialAccess.LINES);
            assertTrue(offer.stream().mapToInt(l -> l.blocks().size()).sum() <= MaterialAccess.BLOCKS);
            assertTrue(offer.stream().allMatch(l -> l.note() == null || l.note().length() <= MaterialAccess.NOTE));
            int bytes = new Gson().toJson(offer).getBytes(StandardCharsets.UTF_8).length;
            assertTrue(bytes < (studio ? 40_000 : 30_000), bytes + " bytes");
            assertTrue(bytes + 3 * Protocol.REQUEST_CHARS < Protocol.FRAME_BYTES, "the longest brief still fits beside it");
            if (studio) for (var family : BlockFamilies.all())
                assertTrue(offer.stream().anyMatch(l -> l.family().equals(family.id())), family.id() + " is missing from the offer");
        }
    }

    /** The controller refuses what the offer leaves out, so an explored world must not lose bricks, beds or copper doors. */
    @Test void aStudioOfferLeavesNothingOutThatTheWorldKnows() {
        var known = Set.copyOf(BlockFamilies.rows().keySet());
        var access = MaterialAccess.of(new Facts(known, Map.of("oak_planks", 64, "glass", 12), Set.of("iron_pickaxe", "shears"),
                MaterialGates.shut(known, true, true, item -> true)), MaterialGates.skills(VanillaBook.RECIPES));
        var offered = new HashSet<String>();
        for (var line : access.offer(true)) offered.addAll(line.blocks());
        var missing = new java.util.TreeSet<String>();
        for (var row : BlockFamilies.rows().entrySet())
            if (access.get(row.getValue().item()) != null && !offered.contains(row.getKey())) missing.add(row.getKey());
        assertEquals(Set.of(), missing);
        assertTrue(offered.containsAll(List.of("brick_stairs", "red_bed", "copper_door", "quartz_pillar")));
    }

    private static Line line(List<Line> lines, String family) {
        return lines.stream().filter(l -> l.family().equals(family)).findFirst().orElseThrow(() -> new AssertionError("no " + family));
    }
}
