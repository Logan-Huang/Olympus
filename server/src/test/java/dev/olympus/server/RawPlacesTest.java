package dev.olympus.server;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RawPlacesTest {
    private static final UUID ONE = new UUID(0, 1), TWO = new UUID(0, 2), THREE = new UUID(0, 3);

    private static RawPlaces.Place at(int x, int pieces) { return new RawPlaces.Place(x, 0, pieces); }

    /** So many grains in the grass, in rows of four from there on. */
    private static void bed(ForageMap map, int x, int z, int pieces) {
        for (int i = 0; i < pieces; i++) map.remember("sand", x + i % 4, 63, z + i / 4, 100);
    }

    private static ForageMap.Patch next(ForageMap map, UUID who, int due) { return map.next("sand", who, due, 0, 0, 0, 0, 192, 200, p -> false, p -> 0); }

    @Test void itGoesOnWithLessThanHalfOfALoad() {
        assertTrue(RawPlaces.another(16, 3, 0) && RawPlaces.another(16, 7, 2) && RawPlaces.another(96, 15, 1));
        assertFalse(RawPlaces.another(16, 8, 0) || RawPlaces.another(96, 16, 0), "half of what was asked for, or of a load");
        assertFalse(RawPlaces.another(16, 3, RawPlaces.MOST), "three places and home");
        assertFalse(RawPlaces.another(2, 1, 0) || RawPlaces.another(4, 2, 0));
    }

    @Test void nobodyWalksPastTheHouseToTheNextPlace() {
        assertTrue(RawPlaces.onTheWay(40, 70, 45), "beside the way home");
        assertTrue(RawPlaces.onTheWay(60, 100, 45), "farther out on the same side");
        assertFalse(RawPlaces.onTheWay(130, 80, 50), "on the other side of the house somebody else goes there");
    }

    @Test void oneSeatForEachLoadAndForLess() {
        assertEquals(0, RawPlaces.seats(List.of()));
        assertEquals(2, RawPlaces.seats(List.of(at(0, 3), at(80, 3))));
        assertEquals(1, RawPlaces.seats(List.of(at(0, 3), at(8, 3), at(16, 3))), "three squares of one place");
        assertEquals(3, RawPlaces.seats(List.of(at(0, 20), at(8, 20))));
        assertEquals(0, RawPlaces.seats(List.of(at(0, 0))), "others are on the way there");
    }

    @Test void theLastPlaceThatTheBillTakes() {
        var places = List.of(at(90, 16), at(40, 3), at(-60, 16));
        assertEquals(40, RawPlaces.fills(places, 0, 0, 3));
        assertEquals(60, RawPlaces.fills(places, 0, 0, 19));
        assertEquals(90, RawPlaces.fills(places, 0, 0, 20));
        assertEquals(-1, RawPlaces.fills(places, 0, 0, 74), "nobody has seen as much");
        assertEquals(30, RawPlaces.fills(List.of(at(30, 32)), 0, 0, 400), "a beach goes on beyond what somebody has seen of it");
    }

    @Test void aBedBehindThreeGrainsIsWorthTheWay() {
        var map = new ForageMap();
        bed(map, 40, 0, 3);
        bed(map, 80, 80, 16);
        assertEquals(80, next(map, ONE, 16).x() / 8 * 8);
        assertEquals(40, next(map, ONE, 3).x() / 8 * 8, "for three the near ones do");
    }

    @Test void theDryWayFirst() {
        DistrictLayout.Chart river = (x, z) -> x >= 20 && x < 37 ? DistrictLayout.WATER : x == -10 || x == -11 ? DistrictLayout.WATER : 64;
        assertEquals(20, RawPlaces.water(river, 0, 0, 60, 5));
        assertEquals(0, RawPlaces.water(river, 0, 0, -60, 5), "a stream is no more than a jump");
        assertEquals(0, RawPlaces.water((x, z) -> DistrictLayout.UNKNOWN, 0, 0, 60, 5), "nobody has seen what lies there");
        assertEquals(0, RawPlaces.water(river, 5, 5, 5, 5));
        var map = new ForageMap();
        bed(map, 56, 0, 16);
        bed(map, -64, 0, 16);
        assertTrue(map.next("sand", ONE, 16, 0, 0, 0, 0, 192, 200, p -> false, p -> RawPlaces.water(river, 0, 0, p.x(), p.z())).x() < 0);
        assertTrue(next(map, ONE, 16).x() > 0);
    }

    @Test void everybodyGoesToAnotherPlace() {
        var map = new ForageMap();
        bed(map, 40, 0, 3);
        bed(map, -48, 0, 3);
        assertEquals(2, map.seats("sand", 0, 0, 192, 200, p -> false));
        var first = next(map, ONE, 16);
        map.goes("sand", ONE, first, 16, 200);
        assertEquals(first, next(map, ONE, 16), "still its own");
        var second = next(map, TWO, 16);
        assertNotEquals(first, second);
        map.goes("sand", TWO, second, 16, 200);
        assertNull(next(map, THREE, 16));
        assertEquals(0, map.seats("sand", 0, 0, 192, 200, p -> false));
        map.leaves("sand", TWO);
        assertEquals(second, next(map, THREE, 16), "on the way home it needs the place no more");
        assertEquals(first, map.next("sand", THREE, 16, first.x(), first.z(), 0, 0, 192, 200 + 600, p -> false, p -> 0), "nobody has said so for ten seconds and more");
    }

    @Test void aBeachHasRoomForMoreThanSomebodyHasSeen() {
        var map = new ForageMap();
        bed(map, 40, 0, 16);
        bed(map, 90, 0, 3);
        map.goes("sand", ONE, next(map, ONE, 64), 64, 200);
        assertTrue(next(map, TWO, 64).x() < 60);
    }

    @Test void onlyTheSquareThatWasDugIsBare() {
        var map = new ForageMap();
        bed(map, 40, 0, 4);
        bed(map, 48, 0, 4);
        map.bare("sand", new net.minecraft.core.BlockPos(41, 63, 1), 200);
        assertEquals(48, next(map, ONE, 16).x() / 8 * 8);
        map.remember("sand", 42, 63, 0, 400);
        assertEquals(1, map.seats("sand", 0, 0, 192, 30_000, p -> false), "it does not grow back");
    }

    @Test void twoTreesForTwo() {
        var map = new ForageMap();
        map.remember("birch_log", 40, 70, 0, 100);
        map.remember("birch_log", 64, 70, 0, 100);
        var first = map.next("birch_log", ONE, 12, 0, 0, 0, 0, 192, 200, p -> false, p -> 0);
        assertEquals(40, first.x());
        map.goes("birch_log", ONE, first, 12, 200);
        var second = map.next("birch_log", TWO, 12, 0, 0, 0, 0, 192, 200, p -> false, p -> 0);
        assertEquals(64, second.x());
        map.goes("birch_log", TWO, second, 12, 200);
        assertEquals(40, map.next("birch_log", THREE, 12, 0, 0, 0, 0, 192, 200, p -> false, p -> 0).x(), "a wood has more trees than somebody has seen");
    }
}
