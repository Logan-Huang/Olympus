package dev.olympus.server;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FloweringAzaleaYieldTest {
    private static final String SHRUB = "flowering_azalea", LEAVES = "flowering_azalea_leaves";

    @BeforeAll static void registry() { ClickBench.start(); }

    private static boolean chanceCut(String item, String block) {
        var seen = ClickBench.state(block);
        assertTrue(new OutcropSight(null, item, null, null).wants(seen));
        var at = ClickBench.CELL;
        assertEquals(at, Excavate.outcrop(null, at, seen, Vec3.atCenterOf(at), item).target());
        return MaterialTrip.chanceCut(item, seen);
    }

    @Test void aHandCutCanYieldNothingWithoutPayingForTheShrub() {
        assertEquals(WildSource.Tool.HAND, WildSource.of(SHRUB).tool());
        assertTrue(chanceCut(SHRUB, LEAVES), "an empty flowering leaf must use FieldCut's chance path");
        assertFalse(chanceCut(SHRUB, SHRUB));
        assertEquals(WildSource.Tool.SHEARS, WildSource.of(LEAVES).tool());
        assertFalse(chanceCut(LEAVES, LEAVES));
        var pack = List.of(new CraftPlan.Stack(LEAVES, 1), new CraftPlan.Stack("stick", 1));
        assertEquals(0, Procurement.count(pack, SHRUB));
        assertEquals(1, Procurement.count(List.of(new CraftPlan.Stack(SHRUB, 1)), SHRUB));
    }

    @Test void knownChanceCutsKeepTheirToolAndDropRules() {
        assertTrue(chanceCut("oak_sapling", "oak_leaves"));
        assertFalse(chanceCut("oak_leaves", "oak_leaves"));
        assertTrue(chanceCut("flint", "gravel"));
        assertTrue(MaterialTrip.chanceCut("gravel", ClickBench.state("gravel")));
        assertTrue(chanceCut("wheat_seeds", "short_grass"));
    }
}
