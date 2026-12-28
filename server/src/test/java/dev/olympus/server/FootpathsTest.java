package dev.olympus.server;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class FootpathsTest {
    private static final UUID ATHENA = new UUID(0, 1), APOLLO = new UUID(0, 2);

    private static List<Footpaths.Stand> route(Footpaths paths, double x, double y, double z, double gx, double gy, double gz) {
        var search = paths.search(x, y, z, gx, gy, gz, 1.5);
        for (int i = 0; i < 10_000 && !search.advance(7); i++) assertTrue(i < 9_999);
        return search.route();
    }

    @Test void theWayOutLeadsHomeAroundTheCliff() {
        var paths = new Footpaths();
        // Out from home at 0,0: east along z=0, south at x=30, back west along z=40. A cliff bars the straight line.
        for (int x = 0; x <= 30; x++) paths.step(ATHENA, x, 64, 0);
        for (int z = 1; z <= 40; z++) paths.step(ATHENA, 30, 64 - z / 8, z);
        for (int x = 29; x >= 5; x--) paths.step(ATHENA, x, 59, 40);
        var home = route(paths, 5.5, 59, 40.5, 0.5, 64, 0.5);
        assertEquals(new Footpaths.Stand(5, 59, 40), home.getFirst());
        assertTrue(home.getLast().distance(0.5, 0.5) <= 1.5);
        assertTrue(home.contains(new Footpaths.Stand(30, 64, 5)), "goes round by the way out");
        for (int i = 1; i < home.size(); i++) assertTrue(Math.abs(home.get(i).y() - home.get(i - 1).y()) <= 1);
    }

    @Test void aDropIsNoWayBackUp() {
        var paths = new Footpaths();
        for (int x = 0; x <= 10; x++) paths.step(ATHENA, x, 70, 0);
        for (int x = 11; x <= 20; x++) paths.step(ATHENA, x, 67, 0);
        assertTrue(route(paths, 20.5, 67, 0.5, 0.5, 70, 0.5).isEmpty());
        assertFalse(route(paths, 0.5, 70, 0.5, 20.5, 67, 0.5).isEmpty());
        // A teammate who found the ramp connects the two.
        for (int z = 0; z <= 6; z++) paths.step(APOLLO, 20, 67 + z / 2, z);
        for (int x = 19; x >= 5; x--) paths.step(APOLLO, x, 70, 6);
        for (int z = 5; z >= 0; z--) paths.step(APOLLO, 5, 70, z);
        assertFalse(route(paths, 15.5, 67, 0.5, 0.5, 70, 0.5).isEmpty());
    }

    @Test void swimmingFlyingAndRespawningDoNotJoinTwoPlaces() {
        var paths = new Footpaths();
        paths.step(ATHENA, 0, 64, 0);
        paths.lift(ATHENA);
        paths.step(ATHENA, 3, 64, 0);
        assertTrue(route(paths, 0.5, 64, 0.5, 3.5, 64, 0.5).size() < 2);
        paths.step(APOLLO, 100, 64, 100);
        paths.step(APOLLO, 200, 64, 100);
        assertTrue(route(paths, 100.5, 64, 100.5, 200.5, 64, 100.5).isEmpty());
    }

    @Test void aBlockedStepIsNotTriedAgain() {
        var paths = new Footpaths();
        for (int x = 0; x <= 12; x++) paths.step(ATHENA, x, 64, 0);
        paths.forget(new Footpaths.Stand(6, 64, 0), new Footpaths.Stand(7, 64, 0));
        assertTrue(route(paths, 0.5, 64, 0.5, 12.5, 64, 0.5).isEmpty());
        assertFalse(route(paths, 12.5, 64, 0.5, 0.5, 64, 0.5).isEmpty());
    }

    private static List<Footpaths.Stand> unless(Footpaths paths, UUID who, java.util.function.BiPredicate<Footpaths.Stand, Footpaths.Stand> shut, double x, double gx) {
        var search = paths.search(x, 64, 0.5, gx, 64, 0.5, 1.5).unless(who, shut);
        for (int i = 0; i < 10_000 && !search.advance(7); i++) assertTrue(i < 9_999);
        return search.route();
    }

    /** Straight along z 0, and once round by z 6. */
    private static Footpaths straightAndRound() {
        var paths = new Footpaths();
        for (int x = 0; x <= 12; x++) paths.step(ATHENA, x, 64, 0);
        for (int z = 1; z <= 6; z++) paths.step(ATHENA, 12, 64, z);
        for (int x = 11; x >= 0; x--) paths.step(ATHENA, x, 64, 6);
        for (int z = 5; z >= 0; z--) paths.step(ATHENA, 0, 64, z);
        return paths;
    }

    @Test void noWayLeadsThroughAWallThatOneHasSeen() {
        var paths = straightAndRound();
        // Nobody of the crew has built it. The walk that asks has seen it at x 7.
        java.util.function.BiPredicate<Footpaths.Stand, Footpaths.Stand> wall = (from, to) -> from.z() == 0 && to.z() == 0 && Math.max(from.x(), to.x()) == 7;
        var round = unless(paths, APOLLO, wall, 0.5, 12.5);
        assertTrue(round.contains(new Footpaths.Stand(6, 64, 6)), round.toString());
        // It was a door, and by now it is open again.
        assertTrue(unless(paths, APOLLO, (from, to) -> false, 0.5, 12.5).contains(new Footpaths.Stand(7, 64, 0)));
        // However often the same one sees it, that is one witness. With a second one nobody is led there any more.
        for (int i = 0; i < 5; i++) unless(paths, APOLLO, wall, 0.5, 12.5);
        assertTrue(route(paths, 0.5, 64, 0.5, 12.5, 64, 0.5).contains(new Footpaths.Stand(7, 64, 0)));
        unless(paths, ATHENA, wall, 0.5, 12.5);
        assertTrue(route(paths, 0.5, 64, 0.5, 12.5, 64, 0.5).contains(new Footpaths.Stand(6, 64, 6)));
        // Until somebody walks there.
        for (int x = 0; x <= 12; x++) paths.step(APOLLO, x, 64, 0);
        assertTrue(route(paths, 0.5, 64, 0.5, 12.5, 64, 0.5).contains(new Footpaths.Stand(7, 64, 0)));
    }

    @Test void noWayBeginsBehindAWallThatOneHasSeen() {
        var paths = new Footpaths();
        for (int x = 0; x <= 12; x++) paths.step(ATHENA, x, 64, 1);
        var body = new Footpaths.Stand(0, 64, 0);
        assertFalse(unless(paths, APOLLO, (from, to) -> false, 0.5, 12.5).isEmpty());
        assertTrue(unless(paths, APOLLO, (from, to) -> from.equals(body), 0.5, 12.5).isEmpty());
    }

    @Test void nobodyWalkedHere() {
        var paths = new Footpaths();
        paths.step(ATHENA, 0, 64, 0);
        assertTrue(route(paths, 40, 64, 40, 0.5, 64, 0.5).isEmpty());
    }

    @Test void memoryIsBoundedAndKeepsWhatIsStillUsed() {
        var paths = new Footpaths(1000);
        for (int round = 0; round < 40; round++) {
            for (int x = 0; x < 100; x++) paths.step(ATHENA, x, 64, 0); // the daily way
            paths.lift(ATHENA);
            for (int x = 0; x < 100; x++) paths.step(APOLLO, 1000 + round * 100 + x, 64, 0); // always new ground
            assertTrue(paths.size() <= 1000);
        }
        assertFalse(route(paths, 0.5, 64, 0.5, 99.5, 64, 0.5).isEmpty());
        assertTrue(route(paths, 1000.5, 64, 0.5, 1050.5, 64, 0.5).isEmpty());
    }

    /** The site lies in a cut, eight blocks below the slope beside it. Somebody has walked out of it and up the hill. */
    private static Footpaths cut() {
        var paths = new Footpaths();
        for (int x = 13; x >= -4; x--) paths.step(ATHENA, x, 91, 6);
        for (int z = 7; z <= 16; z++) paths.step(ATHENA, -4, 91, z);
        for (int x = -3; x <= 22; x++) paths.step(ATHENA, x, 91 + (x + 4) / 3, 16);
        return paths;
    }

    private static List<Footpaths.Stand> overland(Footpaths paths, double x, double y, double z, double gx, double gz) {
        return overland(paths, x, y, z, gx, gz, Double.POSITIVE_INFINITY);
    }

    private static List<Footpaths.Stand> overland(Footpaths paths, double x, double y, double z, double gx, double gz, double nearest) {
        var search = paths.overland(x, y, z, gx, gz, 3, nearest);
        for (int i = 0; i < 10_000 && !search.advance(7); i++) assertTrue(i < 9_999);
        return search.route();
    }

    @Test void aColumnIsReachedAtWhateverHeightItsGroundLies() {
        var paths = cut();
        assertTrue(route(paths, 13.5, 91, 6.5, 22.5, 91, 16.5).isEmpty(), "at the height of the site there is only the inside of the hill");
        assertEquals(new Footpaths.Stand(19, 98, 16), overland(paths, 13.5, 91, 6.5, 22.5, 16.5).getLast());
    }

    @Test void whereNobodyHasBeenTheNearestPlaceWillDo() {
        assertEquals(new Footpaths.Stand(22, 99, 16), overland(cut(), 13.5, 91, 6.5, 34.5, 16.5).getLast());
        assertTrue(overland(cut(), 13.5, 91, 6.5, 13.5, -10.5).isEmpty(), "nothing known is nearer than here");
    }

    @Test void aMineUnderTheColumnIsNotItsGround() {
        var paths = new Footpaths();
        for (int x = 0; x <= 30; x++) {
            boolean roof = x > 5;
            paths.step(ATHENA, x, 64, 0, () -> roof);
        }
        assertEquals(new Footpaths.Stand(5, 64, 0), overland(paths, 0.5, 64, 0.5, 30.5, 0.5).getLast());
        for (int x = 30; x >= 0; x--) paths.step(APOLLO, x, 64, 0);
        assertEquals(new Footpaths.Stand(27, 64, 0), overland(paths, 0.5, 64, 0.5, 30.5, 0.5).getLast(), "the roof is gone");
    }

    /** A ravine crosses the way. The walk came to its rim at 0 and went along it to 22, where the way round begins. */
    @Test void aWalkDoesNotGoBackToWhereItHasBeen() {
        var paths = new Footpaths();
        for (int z = 0; z <= 22; z++) paths.step(ATHENA, 15, 64, z);
        assertEquals(new Footpaths.Stand(15, 64, 0), overland(paths, 15.5, 64, 22.5, 52.5, 0.5).getLast());
        assertTrue(overland(paths, 15.5, 64, 22.5, 52.5, 0.5, 37).isEmpty());
        // What somebody else has walked beyond that place still helps.
        for (int x = 15; x <= 30; x++) paths.step(APOLLO, x, 64, x == 15 ? 22 : 23);
        for (int z = 23; z >= 4; z--) paths.step(APOLLO, 30, 64, z);
        assertEquals(new Footpaths.Stand(30, 64, 4), overland(paths, 15.5, 64, 22.5, 52.5, 0.5, 37).getLast());
    }

    /**
     * The first trips for wood at a lodge: the trees stand behind a ravine, and the crew has come to its rim at 20. A known path led
     * there, since no other place was nearer.
     */
    @Test void noWayEndsWhereOthersHaveTurnedBack() {
        var paths = new Footpaths();
        for (int x = 0; x <= 20; x++) paths.step(ATHENA, x, 64, 0);
        assertEquals(20, overland(paths, 3.5, 64, 0.5, 40.5, -1.5).getLast().x());
        paths.stuck(20.5, 64, 0.5, 29.5, 0.5);
        assertTrue(overland(paths, 13.5, 64, 0.5, 40.5, -1.5).isEmpty(), "nothing else is nearer");
        // Whoever wants to go somewhere else may well begin there.
        assertEquals(20, overland(paths, 3.5, 64, 0.5, 21.5, -30.5).getLast().x());
        // Somebody has found the end of the ravine. Two blocks past it is on the other side.
        for (int z = 0; z <= 14; z++) paths.step(APOLLO, 20, 64, z);
        for (int x = 21; x <= 24; x++) paths.step(APOLLO, x, 64, 14);
        for (int z = 13; z >= 0; z--) paths.step(APOLLO, 24, 64, z);
        assertEquals(24, overland(paths, 3.5, 64, 0.5, 40.5, -1.5).getLast().x());
    }

    @Test void aSecondWayDoesNotLeadBackOverTheFirst() {
        var paths = new Footpaths();
        // South to the end of a ravine and on, and from before that a way east that ends a little nearer.
        for (int z = 0; z <= 40; z++) paths.step(ATHENA, 0, 64, z);
        for (int x = 1; x <= 20; x++) paths.step(ATHENA, x, 64, 40);
        var goal = new net.minecraft.world.phys.Vec3(50.5, 64, 41.5);
        var first = found(new TrailWalk(paths, goal, paths.overland(0.5, 64, 0.5, 50.5, 41.5, 3, Double.POSITIVE_INFINITY)));
        assertTrue(first.leads(60));
        for (int x = 0; x <= 34; x++) paths.step(APOLLO, x, 64, 30);
        java.util.function.Supplier<TrailWalk> second = () -> new TrailWalk(paths, goal, paths.overland(20.5, 64, 40.5, 50.5, 41.5, 3, Double.POSITIVE_INFINITY));
        assertTrue(found(second.get()).leads(60), "nearer by more than three blocks");
        assertFalse(found(second.get().after(first)).leads(60), "over thirty blocks of the way just walked");
        // But for the goal itself it may.
        for (int x = 35; x <= 50; x++) paths.step(APOLLO, x, 64, 30);
        for (int z = 31; z <= 41; z++) paths.step(APOLLO, 50, 64, z);
        assertTrue(found(second.get().after(first)).leads(60));
    }

    private static TrailWalk found(TrailWalk way) {
        for (int i = 0; i < 1000 && !way.look(100); i++) assertTrue(i < 999);
        return way;
    }

    /** The short way led over the hill in which the plot lies now. */
    @Test void noWayLeadsOverGroundThatTheCrewHasDugAway() {
        var ring = new SiteRing(new net.minecraft.core.BlockPos(0, 0, 0), new net.minecraft.core.BlockPos(6, 8, 6));
        var paths = new Footpaths();
        for (int z = 14; z >= -14; z--) paths.step(ATHENA, 3, 64 + Math.clamp(7 - z, 0, 8), z);
        for (int z = 14; z >= 1; z--) paths.step(APOLLO, 3, 64, z);
        var over = paths.leaving(ring, 3.5, 64, 1.5, 3, -24);
        while (!over.advance(7)) { }
        assertTrue(over.route().getLast().z() < 0, "it is still there");
        for (int z = 0; z < 7; z++) for (int y = 64; y < 71 - z; y++) paths.dug(3, y, z);
        var round = paths.leaving(ring, 3.5, 64, 1.5, 3, -24);
        while (!round.advance(7)) { }
        assertTrue(round.route().getLast().z() > 6, "out to the valley: " + round.route());
    }

    @Test void aWallLeavesTheWayThroughItsDoorwayAlone() {
        var paths = new Footpaths();
        for (int z = 10; z >= -10; z--) paths.step(ATHENA, 3, 64, z);
        // And over a scaffold on top of the wall.
        for (int x = -6; x <= 12; x++) paths.step(APOLLO, x, 67, 0);
        for (int x : new int[]{2, 4}) for (int y = 64; y < 67; y++) paths.laid(x, y, 0);
        paths.laid(3, 66, 0);
        var way = paths.search(3.5, 64, 10.5, 3.5, 64, -9.5, 1);
        while (!way.advance(7)) { }
        assertFalse(way.route().isEmpty());
        var over = paths.search(-5.5, 67, 0.5, 12.5, 67, 0.5, 1);
        while (!over.advance(7)) { }
        assertFalse(over.route().isEmpty());
        paths.laid(3, 65, 0);
        var shut = paths.search(3.5, 64, 10.5, 3.5, 64, -9.5, 1);
        while (!shut.advance(7)) { }
        assertTrue(shut.route().isEmpty(), "at the height of the head");
        assertFalse(paths.knows(new Footpaths.Stand(3, 64, 0)));
        assertTrue(paths.knows(new Footpaths.Stand(3, 64, 1)) && paths.knows(new Footpaths.Stand(3, 67, 0)));
    }

    /** Poseidon was led right through the finished house, with the way round it known as well. */
    @Test void theHouseThatStandsAcrossTheWayIsWalkedRound() {
        var paths = new Footpaths();
        for (int z = -7; z <= 14; z++) paths.step(ATHENA, 7, 64, z);
        for (int x = 8; x <= 20; x++) paths.step(ATHENA, x, 64, 14);
        for (int z = 13; z >= -7; z--) paths.step(ATHENA, 20, 64, z);
        for (int x = 19; x >= 7; x--) paths.step(ATHENA, x, 64, -7);
        var through = paths.search(7.5, 64, -6.5, 7.5, 64, 13.5, 1.5);
        while (!through.advance(7)) { }
        assertTrue(through.route().stream().allMatch(at -> at.x() == 7), "nothing is built yet");
        for (int y = 64; y < 66; y++) for (int x = 0; x < 15; x++) for (int z = 0; z < 7; z++)
            if (x == 0 || z == 0 || x == 14 || z == 6) paths.laid(x, y, z);
        var round = paths.search(7.5, 64, -6.5, 7.5, 64, 13.5, 1.5);
        while (!round.advance(7)) { }
        assertEquals(20, round.route().stream().mapToInt(Footpaths.Stand::x).max().orElse(0));
        assertTrue(round.route().stream().noneMatch(at -> at.x() < 15 && at.z() >= 0 && at.z() < 7), "through the walls: " + round.route());
    }

    /** Past the corner of a hedge the way led over the diagonal. The corner of a house has no gap there. */
    @Test void nobodyGoesThroughTheCornerOfTwoWalls() {
        var paths = new Footpaths();
        for (int i = -5; i <= 5; i++) paths.step(ATHENA, i, 64, -i);
        paths.laid(1, 64, 0);
        assertFalse(route(paths, -4.5, 64, 5.5, 5.5, 64, -4.5).isEmpty(), "one side of the corner is open");
        paths.laid(0, 64, -1);
        assertTrue(route(paths, -4.5, 64, 5.5, 5.5, 64, -4.5).isEmpty());
        assertTrue(paths.knows(new Footpaths.Stand(0, 64, 0)) && paths.knows(new Footpaths.Stand(1, 64, -1)), "the places themselves are as good as before");
        // The wall is taken down, and somebody goes that way again.
        paths.dug(1, 64, 0);
        paths.step(APOLLO, 0, 64, 0);
        paths.step(APOLLO, 1, 64, -1);
        assertFalse(route(paths, -4.5, 64, 5.5, 5.5, 64, -4.5).isEmpty());
    }

    @Test void nobodyJumpsThroughAWallThatStandsThereNow() {
        var paths = new Footpaths();
        for (int x = 0; x <= 8; x++) if (x < 3 || x > 5) paths.step(ATHENA, x, 64, 0);
        assertFalse(route(paths, 0.5, 64, 0.5, 8.5, 64, 0.5).isEmpty());
        paths.laid(4, 64, 1);
        paths.laid(4, 66, 0);
        paths.laid(4, 63, 0);
        assertFalse(route(paths, 0.5, 64, 0.5, 8.5, 64, 0.5).isEmpty(), "beside it, over it and under it");
        paths.laid(4, 65, 0);
        assertTrue(route(paths, 0.5, 64, 0.5, 8.5, 64, 0.5).isEmpty(), "at the height of the head");
    }

    @Test void aStepStopsOnlyTheHead() {
        var paths = new Footpaths();
        for (int z = -5; z <= 5; z++) paths.step(ATHENA, 3, 64, z);
        paths.laid(3, 64, 0, false);
        assertFalse(route(paths, 3.5, 64, -4.5, 3.5, 64, 5.5).isEmpty());
        paths.laid(3, 65, 0, false);
        assertTrue(route(paths, 3.5, 64, -4.5, 3.5, 64, 5.5).isEmpty());
        // Up one block there is no room for the head any more once the ceiling is in.
        var stair = new Footpaths();
        for (int x = 0; x <= 6; x++) stair.step(ATHENA, x, 64 + (x > 3 ? 1 : 0), 0);
        assertFalse(route(stair, 0.5, 64, 0.5, 6.5, 65, 0.5).isEmpty());
        stair.laid(3, 66, 0);
        assertTrue(route(stair, 0.5, 64, 0.5, 6.5, 65, 0.5).isEmpty());
    }

    /** Somebody stands outside at the wall. The nearest known place is on the other side of it. */
    @Test void aWayDoesNotBeginBehindTheWall() {
        var paths = new Footpaths();
        for (int x = 0; x <= 9; x++) paths.step(ATHENA, x, 64, 2);
        for (int x = 0; x <= 9; x++) paths.step(APOLLO, x, 64, -2);
        assertEquals(2, route(paths, 4.5, 64, 0.9, 9.5, 64, 2.5).getFirst().z());
        for (int x = 0; x <= 9; x++) paths.laid(x, 64, 1);
        assertEquals(-2, route(paths, 4.5, 64, 0.9, 9.5, 64, -1.5).getFirst().z());
        assertTrue(route(paths, 4.5, 64, 0.9, 9.5, 64, 2.5).isEmpty());
    }

    @Test void whatTheCrewOpensOrClimbsIsAWay() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        for (var block : List.of(Blocks.OAK_DOOR, Blocks.OAK_TRAPDOOR, Blocks.OAK_FENCE_GATE, Blocks.LADDER)) assertFalse(TrailWalk.closes(block.defaultBlockState()), block.toString());
        for (var block : List.of(Blocks.GLASS_PANE, Blocks.STONE_BRICKS, Blocks.OAK_FENCE, Blocks.CHEST)) {
            assertTrue(TrailWalk.closes(block.defaultBlockState()) && stops(block.defaultBlockState()), block.toString());
        }
        for (var block : List.of(Blocks.STONE_BRICK_STAIRS, Blocks.OAK_SLAB, Blocks.FLOWER_POT)) {
            assertTrue(TrailWalk.closes(block.defaultBlockState()) && !stops(block.defaultBlockState()), block.toString());
        }
        assertTrue(stops(Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)));
    }

    private static boolean stops(BlockState state) {
        return TrailWalk.stops(state, state.getCollisionShape(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO));
    }

    @Test void outOfTheCutOnTheSideThatSuitsTheGoal() {
        var ring = new SiteRing(new net.minecraft.core.BlockPos(0, 0, 0), new net.minecraft.core.BlockPos(25, 8, 13));
        var paths = new Footpaths();
        // Two ways out of the floor at 20, 6: west by the mouth, and up a stair to the north.
        for (int x = 20; x >= -14; x--) paths.step(ATHENA, x, 64, 6);
        for (int z = 6; z >= -10; z--) paths.step(APOLLO, 20, 64 + Math.max(0, 6 - z) / 2, z);
        for (var goal : new int[][]{{60, -5, -7}, {-60, 6, 6}}) {
            var search = paths.leaving(ring, 20.5, 64, 6.5, goal[0], goal[1]);
            while (!search.advance(7)) { }
            var end = search.route().getLast();
            assertTrue(ring.past(end.x(), end.z()));
            assertEquals(goal[2], end.z(), "to " + goal[0]);
        }
        var none = new Footpaths().leaving(ring, 20.5, 64, 6.5, 60, 0);
        assertTrue(none.advance(1) && none.route().isEmpty());
    }

    private static final java.util.function.BiPredicate<Footpaths.Stand, Footpaths.Stand> NOTHING = (from, to) -> false;

    /** A stair that goes down along x from 40, one block each step. */
    private static Footpaths stair(int down) {
        var paths = new Footpaths();
        for (int i = 0; i <= down; i++) paths.step(ATHENA, i, 40 - i, 0);
        return paths;
    }

    /** What is in view at the foot of it. */
    private static Set<Footpaths.Stand> foot(int down, int cells) {
        var foot = new HashSet<Footpaths.Stand>();
        for (int i = down; i > down - cells; i--) foot.add(new Footpaths.Stand(i, 40 - i, 0));
        return foot;
    }

    @Test void theFootOfTheOwnStairIsNoHole() {
        var paths = stair(30);
        assertTrue(paths.leadsOut(foot(30, 4), NOTHING));
        // One who has dug on alone, and the rest of the crew has never been here: it is still a way out.
        assertTrue(paths.leadsOut(Set.of(new Footpaths.Stand(30, 10, 0)), NOTHING));
        assertFalse(stair(10).leadsOut(foot(10, 4), NOTHING), "Too short to be called a way out");
    }

    @Test void whoeverFellInHasNoWayOut() {
        var paths = new Footpaths();
        for (int x = 0; x <= 30; x++) paths.step(ATHENA, x, 64, 0);
        // Two deep, one long and one wide. Down leads a step, up leads none.
        paths.step(ATHENA, 31, 62, 0);
        paths.step(ATHENA, 32, 62, 0);
        paths.step(ATHENA, 31, 62, 0);
        assertFalse(paths.leadsOut(Set.of(new Footpaths.Stand(31, 62, 0), new Footpaths.Stand(32, 62, 0)), NOTHING));
    }

    @Test void aWayPastTheRimDoesNotCount() {
        var paths = new Footpaths();
        for (int x = 0; x <= 30; x++) paths.step(ATHENA, x, 64, 1);
        paths.step(APOLLO, 15, 62, 0);
        assertFalse(paths.leadsOut(Set.of(new Footpaths.Stand(15, 62, 0)), NOTHING));
        // Nor does the one who has got out over a block under the feet: that block may be gone.
        paths.step(APOLLO, 15, 63, 0);
        for (int x = 15; x <= 30; x++) paths.step(APOLLO, x, 64, 1);
        assertFalse(paths.leadsOut(Set.of(new Footpaths.Stand(15, 62, 0)), NOTHING));
    }

    @Test void aWayOutThatHasChangedDoesNotCount() {
        var dug = stair(30);
        dug.dug(24, 15, 0);
        assertFalse(dug.leadsOut(foot(30, 4), NOTHING), "One tread is gone");
        var laid = stair(30);
        laid.laid(24, 17, 0);
        assertFalse(laid.leadsOut(foot(30, 4), NOTHING), "A block where the head was");
        assertFalse(stair(30).leadsOut(foot(30, 4), (from, to) -> to.x() == 25), "Seen from here to be shut");
    }

    /** A stair from the field at Y 62 down to that height, a block for every step, under a roof from Y 59 on. */
    private static void mine(Footpaths paths, UUID who, int bottom) {
        for (int y = 62; y >= bottom; y--) {
            int at = y;
            paths.step(who, 62 - y, y, 0, () -> at < 60);
        }
    }
    private static Footpaths.Way out(Footpaths paths, int x, int y, int z) { return paths.out(x + 0.5, y, z + 0.5, 46, (from, to) -> false); }

    @Test void theWayDownIsTheWayOut() {
        var paths = new Footpaths();
        mine(paths, ATHENA, 0);
        var way = out(paths, 62, 0, 0);
        assertTrue(way.out());
        assertEquals(new Footpaths.Stand(62, 0, 0), way.steps().getFirst());
        assertEquals(new Footpaths.Stand(2, 60, 0), way.steps().getLast(), "the first place under the sky");
        assertEquals(61, way.steps().size());
    }

    /** bot16 was called 102 times from a cave where a fight had ended. The trail began there. The steps of the fight, and those of somebody else, lead on. */
    @Test void aFightBesideTheStairLosesNothing() {
        var paths = new Footpaths();
        mine(paths, ATHENA, 20);
        int[][] fight = {{42, 20, 0}, {43, 20, 1}, {45, 20, 2}, {46, 19, 2}, {47, 18, 3}};
        for (var at : fight) paths.step(APOLLO, at[0], at[1], at[2], () -> true);
        var way = out(paths, 47, 18, 3);
        assertTrue(way.out());
        assertEquals(60, way.steps().getLast().y());
    }

    @Test void whoeverFellIsLedToTheHighestPlaceKnown() {
        var paths = new Footpaths();
        mine(paths, ATHENA, 30);
        for (int i = 0; i < 6; i++) paths.step(ATHENA, 33 + i, 24 + i, 0, () -> true);
        var way = out(paths, 33, 24, 0);
        assertFalse(way.out());
        assertEquals(29, way.steps().getLast().y());
        assertTrue(out(paths, 400, 3, 0).steps().isEmpty(), "nobody has been here");
    }

    /** Three people drowned in one shaft that had filled up. The next one does not go there. */
    @Test void nobodyIsLedThroughWater() {
        var paths = new Footpaths();
        mine(paths, ATHENA, 20);
        paths.lost(30, 32, 0);
        assertFalse(out(paths, 42, 20, 0).out());
        assertEquals(31, out(paths, 42, 20, 0).steps().getLast().y());
        mine(paths, APOLLO, 20);
        assertTrue(out(paths, 42, 20, 0).out(), "walked again");
        assertFalse(paths.out(42.5, 20, 0.5, 46, (from, to) -> to.y() == 25).out(), "seen to be shut");
    }

    /** A mate stood on the tread. For whoever came behind it was no way at that moment, and for everybody else it still is one. */
    @Test void whatIsShutForOneLeadsTheOthersOut() {
        var paths = new Footpaths();
        mine(paths, ATHENA, 20);
        var mate = new Footpaths.Stand(30, 32, 0);
        assertFalse(paths.out(42.5, 20, 0.5, 46, (from, to) -> to.equals(mate)).out());
        assertTrue(out(paths, 42, 20, 0).out());
    }

    @Test void aLeapThatIsTooFarForAClimberIsNoWay() {
        var paths = new Footpaths();
        for (int i = 0; i < 4; i++) paths.step(ATHENA, i, 10 + i, 0, () -> true);
        paths.step(ATHENA, 7, 14, 0, () -> true);
        assertEquals(13, out(paths, 0, 10, 0).steps().getLast().y());
    }

    @Test void theSearchForTheWayOutIsBounded() {
        var paths = new Footpaths();
        for (int z = 0; z < 100; z++) for (int i = 0; i < 100; i++) paths.step(ATHENA, z % 2 == 0 ? i : 99 - i, 10, z, () -> true);
        assertTrue(out(paths, 0, 10, 0).seen() <= Footpaths.CLIMB);
    }

    /** A stone on a tread comes out again when somebody has laid it to step on. A dam looks the same and stays. */
    @Test void onlyAStoneToStepOnIsInTheWay() {
        var paths = new Footpaths();
        paths.laid(0, 64, 0);
        assertFalse(paths.isStep(0, 64, 0, "cobblestone"));
        paths.stone(1, 64, 0, "cobblestone");
        assertTrue(paths.isStep(1, 64, 0, "cobblestone"));
        paths.dug(1, 64, 0);
        assertFalse(paths.isStep(1, 64, 0, "cobblestone"), "whatever is laid there next may be a dam");
    }

    @Test void anotherBlockInItsPlaceIsNoStep() {
        var paths = new Footpaths();
        paths.stone(1, 64, 0, "cobblestone");
        assertFalse(paths.isStep(1, 64, 0, "stone_bricks"), "somebody else has built there");
        assertTrue(paths.isStep(1, 64, 0, "cobblestone"));
    }

    @Test void keepsTheLastStonesOfAStairForTheNotes() {
        var paths = new Footpaths();
        var stair = List.of(new Footpaths.Stand(0, 10, 0), new Footpaths.Stand(1, 11, 0), new Footpaths.Stand(2, 12, 0));
        paths.stone(2, 14, 0, "dirt");
        paths.stone(0, 10, 0, "cobblestone");
        paths.stone(1, 11, 0, "cobblestone");
        paths.stone(1, 14, 0, "cobblestone");
        paths.stone(9, 10, 0, "cobblestone");
        var over = new LaidStone(2, 14, 0, "dirt");
        var low = new LaidStone(0, 10, 0, "cobblestone");
        var next = new LaidStone(1, 11, 0, "cobblestone");
        assertEquals(List.of(over, low, next), paths.stones(stair, 64), "what lies higher or beside is not in the way");
        assertEquals(List.of(low, next), paths.stones(stair, 2), "the oldest goes first");
        paths.dug(0, 10, 0);
        assertEquals(List.of(over, next), paths.stones(stair, 64));
    }

    @Test void whatWasLaidSinceTheRestartCountsMore() {
        var paths = new Footpaths();
        paths.restore(new LaidStone(1, 64, 0, "cobblestone"));
        assertTrue(paths.isStep(1, 64, 0, "cobblestone"));
        paths.laid(2, 64, 0);
        paths.restore(new LaidStone(2, 64, 0, "cobblestone"));
        assertFalse(paths.isStep(2, 64, 0, "cobblestone"), "it may be a dam by now");
        paths.stone(3, 64, 0, "dirt");
        paths.restore(new LaidStone(3, 64, 0, "cobblestone"));
        assertTrue(paths.isStep(3, 64, 0, "dirt"));
    }

    @Test void aStoneThatIsLaidForSomethingElseIsNoStep() {
        var paths = new Footpaths();
        paths.stone(1, 64, 0, "cobblestone");
        paths.laid(1, 64, 0);
        assertFalse(paths.isStep(1, 64, 0, "cobblestone"), "it may hold back water");
        paths.stone(1, 64, 0, "cobblestone");
        assertTrue(paths.isStep(1, 64, 0, "cobblestone"));
    }

    /** Over the head too, for whoever jumps from there. */
    @Test void knowsWhatStandsInAStairThatSomebodyHasWalked() {
        var paths = new Footpaths();
        paths.step(UUID.randomUUID(), 5, 20, 5, () -> true);
        for (int y = 20; y <= 22; y++) assertTrue(paths.under(5, y, 5), "at " + y);
        assertFalse(paths.under(5, 19, 5), "the floor");
        assertFalse(paths.under(5, 23, 5), "the roof");
        assertFalse(paths.under(6, 20, 5));
        paths.step(UUID.randomUUID(), 9, 70, 5, () -> false);
        assertFalse(paths.under(9, 70, 5), "in the open there is a way round");
    }
}
