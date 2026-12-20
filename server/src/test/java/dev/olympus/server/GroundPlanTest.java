package dev.olympus.server;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundPlanTest {
    @Test void keepTheSillAndUseSalvageUnderTheFloor() {
        var ground = new GroundPlan(Blueprint.starter(5, 5, "oak", 0));
        assertTrue(ground.dip(2, 0, true, true));
        assertTrue(ground.dip(2, 2, true, true));
        assertTrue(ground.cut(3, 3, 1));
        var plan = ground.best(0, 0, 5, 5);
        assertEquals("terrace", plan.choice().method());
        assertEquals(1, plan.choice().fills());
        assertEquals(1, plan.choice().supports());
        assertTrue(plan.tiles().contains(new GroundPlan.Tile(2, 0, "timber")));
        assertTrue(plan.tiles().contains(new GroundPlan.Tile(2, 2, "fill")));
        assertEquals(2, plan.alternative().supports());
    }

    @Test void suppliesMustCoverTheYardBeforeAestheticPreferences() {
        var ground = new GroundPlan(Blueprint.starter(5, 5, "oak", 0));
        assertTrue(ground.dip(-1, -3, false, true));
        assertTrue(ground.dip(3, 0, true, false));
        assertNull(ground.best(0, 30, 5, 5));
        var plan = ground.best(1, 0, 5, 5);
        assertEquals(1, plan.choice().fills());
        assertEquals(1, plan.choice().supports());
        assertNull(plan.alternative());
        ground.reset();
        assertEquals("natural", ground.best(0, 0, 5, 5).choice().method());
    }

    @Test void preserveHardLimitsAndRejectUnsupportedGround() {
        var ground = new GroundPlan(Blueprint.starter(5, 5, "oak", 0));
        assertFalse(ground.dip(0, 0, false, false));
        for (int z = 0; z < 12; z++) assertTrue(ground.dip(0, z, true, false));
        assertFalse(ground.dip(1, 2, true, false));
        assertNull(ground.best(12, 12, 5, 5));
        ground.reset();
        assertFalse(ground.cut(0, 2, 4));
        assertFalse(ground.cut(0, 2, 0));
    }

    @Test void allowExactlyThirtyPercentOfTheActualPlacements() {
        var plan = Blueprint.starter(4, 4, "oak", 0, true);
        assertEquals(40, plan.blocks().size());
        var ground = new GroundPlan(plan);
        for (int z = 0; z < 4; z++) assertTrue(ground.cut(0, z, 3));
        assertTrue(ground.cut(0, -1, 3)); // yard
        assertTrue(ground.cut(1, 1, 2));  // hollow interior
        assertTrue(ground.dip(1, 2, false, true));
        var terrace = ground.best(0, 0, 4, 4);
        assertEquals(12, terrace.overlap());
        assertEquals(40, terrace.planned());
        assertEquals(17, terrace.choice().cuts());
        assertEquals(1, terrace.choice().fills());
        assertEquals(7, terrace.tiles().size());
        assertFalse(ground.cut(1, 3, 1));
        assertNull(ground.best(0, 0, 4, 4));
        ground.reset();
        assertEquals(0, ground.best(0, 0, 4, 4).overlap());
    }

    @Test void importedGableChargesTheDoorOnceAndDoesNotInflateItsBudgetWithFoundations(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws java.io.IOException {
        var source = StructureFixtures.gzip(StructureFixtures.nbt("", StructureFixtures.framed(3)));
        var imported = StructureImport.read(java.nio.file.Files.write(dir.resolve("gable.schem"), source));
        assertTrue(imported.imported());
        assertEquals(76, imported.blocks().size());
        var foot = new Blueprint.Block(3, -1, 2, "spruce_planks", Blueprint.Role.FOUNDATION);
        for (int turns = 0; turns < 4; turns++) {
            var exact = new BuildLayout(imported.onFootings(java.util.List.of(foot)).rotate(turns), false);
            assertTrue(exact.exact());
            var ground = new GroundPlan(exact.local());
            for (int z = 0; z < 5; z++) assertTrue(ground.cut(0, z, 3));
            for (int z = 0; z < 2; z++) assertTrue(ground.cut(4, z, 3));
            assertTrue(ground.cut(2, 0, 2)); // both halves, only one item placement
            assertTrue(ground.dip(3, 3, true, false));
            var terrace = ground.best(0, 1, 5, 5);
            assertEquals(22, terrace.overlap());
            assertEquals(76, terrace.planned());
            assertEquals(1, terrace.choice().supports());
            assertFalse(ground.cut(4, 2, 1)); // 23/77 would pass if the foot inflated the denominator
            assertNull(ground.best(0, 1, 5, 5));
        }
    }

    @Test void largePlansHaveNoSmallFixedChangeCap() {
        assertEquals(78, GroundPlan.allowance(262));
        assertEquals(230, GroundPlan.allowance(768));
        var gallery = Blueprint.house("medieval", 11, 7, "spruce", -1);
        var ground = new GroundPlan(gallery);
        int overlap = 0;
        for (int z = 5; z <= 6; z++) {
            int height = z - 3;
            for (int x = 0; x < 11; x++) assertTrue(ground.cut(x, z, height));
            int row = z;
            overlap += (int) gallery.blocks().stream().filter(b -> b.z() == row && b.y() < height).count();
        }
        var terrace = ground.best(0, 0, 11, 7);
        assertEquals(55, terrace.choice().cuts());
        assertEquals(overlap, terrace.overlap());
        assertEquals(gallery.blocks().size(), terrace.planned());
    }

    @Test void compareMovingToLevellingAndRespectADistrictVeto() {
        var natural = new GroundPlan.Option(0, 0, 0, 0);
        var patch = new GroundPlan.Option(1, 1, 0, 8);
        var ridge = new GroundPlan.Option(3, 0, 0, 15);
        int adjacent = GroundPlan.rank(natural, 1, 0, false);
        assertTrue(GroundPlan.rank(patch, 0, 0, false) < adjacent);
        assertTrue(adjacent < GroundPlan.rank(ridge, 0, 0, false));
        assertEquals(Integer.MAX_VALUE, GroundPlan.rank(ridge, 1, Townscape.REJECT, true));
    }
}
