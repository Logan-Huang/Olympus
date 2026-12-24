package dev.olympus.server;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HandiworkTest {
    /** The blocks a trip may be sent for. */
    private static final List<String> SOURCES = List.of("nether_quartz_ore", "nether_gold_ore", "netherrack", "blackstone", "basalt", "magma_block",
            "soul_sand", "soul_soil", "glowstone", "shroomlight", "crimson_stem", "warped_stem", "nether_wart_block", "warped_wart_block",
            "crimson_fungus", "warped_fungus", "nether_wart");

    private static void settle(Handiwork work) {
        for (int i = 0; i <= Handiwork.CELLS / 64 + 1 && !work.settled(); i++) work.settle();
        assertTrue(work.settled());
    }

    private static void see(Handiwork work, BlockPos pos, String block) { work.seen(pos, Handiwork.kind(block), block); }

    /** Walls of blackstone five high, seven wide and long, with lamps in the ceiling or none. */
    private static List<BlockPos> base(Handiwork work, int length, String lamp) {
        var cells = new ArrayList<BlockPos>();
        for (int x = 0; x < length; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 7; z++) {
            if (x > 0 && x < length - 1 && z > 0 && z < 6 && y < 4) continue;
            var pos = new BlockPos(x, 60 + y, z);
            cells.add(pos);
            see(work, pos, y == 4 && x % 5 == 1 && z % 4 == 1 ? lamp : "blackstone");
        }
        return cells;
    }

    @Test void aSmallBaseOfBlackstoneAndGlowstoneStaysWhole() {
        var work = new Handiwork();
        var cells = base(work, 9, "blackstone");
        settle(work);
        assertTrue(cells.stream().noneMatch(work::keeps), "without anything made it is a hill");
        see(work, new BlockPos(0, 61, 3), "warped_door");
        settle(work);
        assertTrue(cells.stream().allMatch(work::keeps));
        assertTrue(work.keeps(new BlockPos(-11, 61, 3)), "the ground in front of it as well");
        assertFalse(work.keeps(new BlockPos(-20, 61, 3)), "and the hill farther off is anybody's");
    }

    @Test void theFarEndOfALongHallHangsTogetherWithItsDoor() {
        var work = new Handiwork();
        see(work, new BlockPos(0, 61, 3), "warped_door");
        var cells = base(work, 60, "glowstone");
        settle(work);
        assertTrue(cells.stream().allMatch(work::keeps));
        // Glowstone on the ceiling of the cavern above has nothing to do with it.
        var wild = new BlockPos(58, 74, 3);
        see(work, wild, "glowstone");
        assertFalse(work.keeps(wild));
    }

    /** A traveller took a lamp and four stones from the corner of a hut before the door in the same wall came into view. */
    @Test void aLampInAWallGivesTheHouseAwayBeforeItsDoor() {
        for (boolean lampFirst : new boolean[]{true, false}) {
            var work = new Handiwork();
            var lamp = new BlockPos(940, 71, 10);
            if (lampFirst) see(work, lamp, "glowstone");
            see(work, lamp.east(), "blackstone");
            see(work, lamp.above(), "blackstone");
            if (!lampFirst) see(work, lamp, "glowstone");
            settle(work);
            for (var pos : List.of(lamp, lamp.east(), lamp.above(), lamp.offset(6, 0, 6))) assertTrue(work.keeps(pos), pos + " " + lampFirst);
        }
        // Under a ceiling of basalt it grew there, and in the crown of a fungus as well.
        var wild = new Handiwork();
        var glow = new BlockPos(0, 90, 0);
        see(wild, glow.above(), "basalt");
        see(wild, glow, "glowstone");
        see(wild, new BlockPos(50, 90, 0), "shroomlight");
        see(wild, new BlockPos(51, 90, 0), "nether_wart_block");
        settle(wild);
        assertFalse(wild.keeps(glow));
        assertFalse(wild.keeps(new BlockPos(50, 90, 0)));
    }

    @Test void aWallIsKnownWithGapsAndStillHangsTogether() {
        var work = new Handiwork();
        for (int x = 0; x <= 40; x += 2) see(work, new BlockPos(x, 60, 0), "blackstone");
        see(work, new BlockPos(0, 61, 0), "torch");
        settle(work);
        assertTrue(work.keeps(new BlockPos(40, 60, 0)));
        // One seen later joins at once.
        see(work, new BlockPos(42, 60, 0), "blackstone");
        assertTrue(work.keeps(new BlockPos(42, 60, 0)));
    }

    @Test void theGroundItselfTiesNothingTogether() {
        var work = new Handiwork();
        for (int x = 0; x <= 40; x++) see(work, new BlockPos(x, 60, 0), "netherrack");
        see(work, new BlockPos(0, 61, 0), "torch");
        settle(work);
        assertTrue(work.keeps(new BlockPos(11, 60, 0)));
        assertFalse(work.keeps(new BlockPos(30, 60, 0)));
    }

    @Test void whatIsNotOfTheNetherWasPutThere() {
        for (var made : List.of("oak_door", "red_bed", "chest", "torch", "soul_wall_torch", "rail", "oak_sign", "glass", "warped_planks", "stripped_crimson_stem",
                "quartz_pillar", "quartz_bricks", "stone_bricks", "crafting_table", "red_nether_bricks", "soul_lantern", "something_new"))
            assertEquals(Handiwork.Kind.MADE, Handiwork.kind(made), made);
        // A fortress, a bastion and a broken portal stand there without anybody's doing.
        for (var wild : List.of("nether_bricks", "nether_brick_fence", "polished_blackstone_bricks", "gold_block", "quartz_block", "obsidian", "nether_portal", "glowstone"))
            assertEquals(Handiwork.Kind.LOOSE, Handiwork.kind(wild), wild);
        for (var id : SOURCES) assertNotEquals(Handiwork.Kind.MADE, Handiwork.kind(id), id);
    }

    @Test void theEndHasItsOwnGround() {
        for (var wild : List.of("end_stone", "chorus_plant", "iron_bars", "end_portal", "dragon_egg", "obsidian", "bedrock"))
            assertNotEquals(Handiwork.Kind.MADE, Handiwork.endKind(wild, 90, 0), wild);
        assertEquals(Handiwork.Kind.GROUND, Handiwork.endKind("wall_torch", 1, 0), "on the pillar over the way out");
        assertEquals(Handiwork.Kind.MADE, Handiwork.endKind("wall_torch", 40, 0));
        assertEquals(Handiwork.Kind.MADE, Handiwork.endKind("end_stone_bricks", 40, 0));
    }

    @Test void whenThereIsTooMuchToRememberEverythingStays() {
        var work = new Handiwork();
        for (int i = 0; i <= Handiwork.MARKS; i++) see(work, new BlockPos(i * 2, 60, 0), "glass");
        assertTrue(work.keeps(new BlockPos(0, 60, 5000)));
        // Wild rock alone never fills it up.
        var hills = new Handiwork();
        for (int i = 0; i < 3 * Handiwork.CELLS; i++) see(hills, new BlockPos(i, 60, 0), "basalt");
        assertFalse(hills.keeps(new BlockPos(5, 60, 0)));
    }
}
