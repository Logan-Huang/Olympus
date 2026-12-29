package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ScoutYardApproachTest {
    private static final BlockPos FROM = new BlockPos(208, 76, 93);

    @BeforeAll static void registry() { ClickBench.start(); }

    private static SchematicBuild site(int grade) {
        var model = new SchematicFile.Model("schem", 2, 1 + grade, 2, List.of("minecraft:air", "minecraft:bricks"),
                grade == 0 ? new short[]{1,1,1,1} : new short[]{0,0,0,0,1,1,1,1}, 4, 0, 0, 0, 1)
                .withSections(null, grade);
        var plan = SchematicPlan.analyze("scout-rejoin.schem", model, List.of(), Map.of());
        return new SchematicBuild(plan, new BlockPos(96, 85, 96), List.of(new Agent("Atlas", "Atlas")),
                null, null, List.of(), null);
    }

    @Test void returningVolunteerMustReachTheFirstCellTheLocalPlannerCanUse() {
        var site = site(0);
        var apron = site.arrival(FROM);
        assertEquals(new BlockPos(100, 86, 93), apron);
        var goal = Vec3.atBottomCenterOf(apron);
        var outside = new BlockPos(104, 85, 93);
        var edge = outside.west();
        assertEquals(7, site.away(outside));
        assertEquals(6, site.away(edge));
        assertTrue(Walk.arrived(Vec3.atBottomCenterOf(outside), goal, 4));
        int radius = site.approachRadius(FROM, apron, true, 1);
        assertFalse(Walk.arrived(Vec3.atBottomCenterOf(outside), goal, radius));
        assertTrue(Walk.arrived(Vec3.atBottomCenterOf(edge), goal, radius));
    }

    @Test void blockedRetriesLocalWorkAndGradedRalliesKeepTheirAllowance() {
        var site = site(0);
        var apron = site.arrival(FROM);
        assertEquals(4, site.approachRadius(FROM, apron, false, 1));
        assertEquals(4, site.approachRadius(FROM, apron, true, 2));
        assertEquals(4, site.approachRadius(FROM, apron, true, 3));
        var local = new BlockPos(113, 85, 93);
        assertEquals(4, site.approachRadius(local, site.arrival(local), true, 1));
        var graded = site(1);
        assertEquals(4, graded.approachRadius(FROM, graded.arrival(FROM), true, 1));
    }
}
