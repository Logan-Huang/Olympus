package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import java.util.List;

final class DistrictChecks {
    private static final BlockPos HERE = new BlockPos(0,70,1);
    private static final List<Settlement.Building> HOMES = List.of(
            new Settlement.Building("West", -3,70,0,7,7,List.of(),190,0,0),
            new Settlement.Building("East",25,70,0,7,7,List.of(),190,28,0));
    private static final DistrictLayout.Chart LEVEL = (x,z) -> 70;


    private static void assertTrue(boolean value) {
        if (!value) throw new AssertionError("District plan invariant");
    }
    private static void assertFalse(boolean value) { assertTrue(!value); }
    private static void assertEquals(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError(expected + " differs from " + actual);
    }
    private static void reject(Runnable action) {
        try { action.run(); }
        catch (IllegalArgumentException ok) { return; }
        throw new AssertionError("Unexpected district approval");
    }
    static void run() {
        eachBridgeStartsBeyondTheStandingBankAndRequiresAFarBank();
        approachConnectsBothDoorwaysAndDoesNotDoubleSpendCorners();
        enclosureLeavesAnEntranceAndTownUsesIndependentSections();
    }
    private static void eachBridgeStartsBeyondTheStandingBankAndRequiresAFarBank() {
        for (var dir : Direction.Plane.HORIZONTAL) {
            var plan = DistrictLayout.survey("bridge", HERE, dir, List.of(), (x,z) ->
                    HERE.relative(dir,4).equals(new BlockPos(x,70,z)) ? 70 : DistrictLayout.WATER);
            var bridge = plan.rows.getFirst();
            assertEquals(HERE,bridge.access());
            assertEquals(HERE.relative(dir,3),bridge.end());
            assertEquals(3,bridge.plan().demand().get("planks"));
            assertTrue(DistrictReview.accepts(plan,"oak",new Protocol.DistrictVote("tide","oak",List.of(0))));
            assertFalse(DistrictReview.accepts(plan,"oak",new Protocol.DistrictVote("tide","oak",List.of(4))));
            assertFalse(DistrictReview.accepts(plan,"oak",new Protocol.DistrictVote("tide","spruce",List.of(0))));
        }
        for (int y : new int[]{70,72,66,DistrictLayout.WATER,DistrictLayout.HAZARD,DistrictLayout.UNKNOWN})
            reject( () -> DistrictLayout.survey("bridge",HERE,Direction.SOUTH,List.of(),(x,z)->y));
        reject(() -> DistrictLayout.survey("bridge",HERE,Direction.NORTH,List.of(),
                (x,z) -> z == -2 ? 71 : DistrictLayout.WATER));
    }

    private static void approachConnectsBothDoorwaysAndDoesNotDoubleSpendCorners() {
        var path = DistrictLayout.survey("path",HERE,Direction.NORTH,HOMES,LEVEL);
        var road = path.rows.stream().filter(r -> r.kind().equals("road")).toList();
        assertEquals(new BlockPos(0,70,-2),road.getFirst().start());
        assertEquals(new BlockPos(28,70,-2),road.getLast().end());
        assertEquals(29,road.stream().mapToInt(DistrictLayout.Row::length).sum());
        assertTrue(road.stream().allMatch(r -> r.group()==0 && r.length()<=12));
        assertFalse(road.getFirst().intersects(road.get(1),0));
        assertTrue(road.getFirst().intersects(road.get(1),1));
        reject( () -> DistrictLayout.survey("path",HERE,Direction.NORTH,List.of(HOMES.getFirst()),LEVEL));
    }

    private static void enclosureLeavesAnEntranceAndTownUsesIndependentSections() {
        var town = DistrictLayout.survey("town",HERE,Direction.SOUTH,HOMES,LEVEL);
        var wall = town.rows.stream().filter(r -> r.kind().equals("wall")).toList();
        assertTrue(wall.size()>=4);
        assertEquals(4,wall.getFirst().start().distManhattan(wall.getLast().end()));
        assertTrue(town.rows.stream().anyMatch(r -> r.kind().equals("road")));
        assertTrue(town.rows.stream().anyMatch(r -> r.kind().equals("porch")));
        var third = new Settlement.Building("North",-3,70,-25,7,7,List.of(),190,0,-19);
        var network = DistrictLayout.survey("town",HERE,Direction.NORTH,List.of(HOMES.getFirst(),HOMES.getLast(),third),LEVEL);
        var streets = network.rows.stream().filter(r -> r.kind().equals("road")).toList();
        assertEquals(2L,streets.stream().map(DistrictLayout.Row::group).distinct().count());
        for (var road : streets) for (var other : network.rows)
            if (road != other) assertFalse(road.intersects(other,0));
        reject( () -> DistrictLayout.survey("detail",HERE.north(40),Direction.SOUTH,HOMES,LEVEL));
    }

}
