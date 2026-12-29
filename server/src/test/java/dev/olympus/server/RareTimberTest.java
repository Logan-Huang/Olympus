package dev.olympus.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class RareTimberTest {
    @BeforeAll static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test void onlyTheRightCrownOrUprightStemCanStartTheTreeSurvey() {
        var sight = new OutcropSight(null, "mangrove_log", null, null);
        var leaves = Blocks.MANGROVE_LEAVES.defaultBlockState();
        var stem = Blocks.MANGROVE_LOG.defaultBlockState();
        assertTrue(sight.wants(leaves));
        assertTrue(sight.wants(stem));
        var view = new FieldOfView();
        for (var state : List.of(leaves.setValue(BlockStateProperties.PERSISTENT, true),
                stem.setValue(BlockStateProperties.AXIS, Direction.Axis.X), Blocks.STRIPPED_MANGROVE_LOG.defaultBlockState(),
                Blocks.SPRUCE_LOG.defaultBlockState(), Blocks.JUNGLE_LEAVES.defaultBlockState())) {
            assertFalse(sight.wants(state));
            view.fieldSource(state, BlockPos.ZERO, 1);
        }
        assertFalse(view.forage.sighted("mangrove_log", 0, 0, 96, 1));
        for (var block : List.of(Blocks.MANGROVE_ROOTS, Blocks.MUDDY_MANGROVE_ROOTS)) {
            assertFalse(sight.wants(block.defaultBlockState()));
            var reports = new FieldOfView();
            reports.fieldSource(block.defaultBlockState(), BlockPos.ZERO, 1);
            assertTrue(reports.forage.sighted("mangrove_log", 0, 0, 96, 1));
        }
        view.fieldSource(leaves, new BlockPos(24, 15, 0), 2);
        assertEquals("mangrove_leaves", view.forage.lead("mangrove_log", 0, 0, 0, 0, 96, 2).item());
        view.fieldSource(stem, new BlockPos(26, 7, 0), 3);
        assertEquals("mangrove_log", view.forage.lead("mangrove_log", 0, 0, 0, 0, 96, 3).item());
    }

    @Test void surveyFromBelowAHighCrownWithoutWalkingIntoIt() {
        var mangrove = new OutcropSight(null, "mangrove_log", null, null);
        var spruce = new OutcropSight(null, "spruce_log", null, null);
        var tree = new BlockPos(10, 15, 0);
        assertTrue(mangrove.byTree(BlockPos.ZERO, tree, 10));
        assertTrue(mangrove.byTree(BlockPos.ZERO, tree, 16));
        assertFalse(mangrove.byTree(BlockPos.ZERO, tree.east(10), 16));
        assertFalse(mangrove.byTree(BlockPos.ZERO, tree.above(6), 16));
        assertFalse(mangrove.byTree(BlockPos.ZERO, tree.below(30), 16));
        assertFalse(spruce.byTree(BlockPos.ZERO, tree, 16));
        assertTrue(spruce.byTree(BlockPos.ZERO, tree.below(12), 16));
        assertEquals(27, spruce.passes());
    }

    @Test void twoSlabsNeedOneExactLogEvenWithFourSpruceScouts() {
        var remaining = Map.of("spruce_log", 117, "spruce_stairs", 52, "spruce_trapdoor", 14,
                "spruce_fence", 20, "spruce_door", 1, "spruce_slab", 3, "spruce_planks", 1, "mangrove_slab", 2);
        var away = Collections.nCopies(4, "spruce_log");
        var stock = Map.of("spruce_log", 6, "spruce_planks", 4, "spruce_slab", 6, "mangrove_roots", 20);
        var scouts = new ArrayList<String>();
        var loads = new ArrayList<TimberSearch.Load>();
        for (int i = 0; i < 5; i++) {
            var next = TimberSearch.next(remaining, id -> stock.getOrDefault(id, 0), scouts, 16);
            assertNotNull(next);
            scouts.add(next.item());
            loads.add(next);
        }
        assertEquals(1, Collections.frequency(loads, new TimberSearch.Load("mangrove_log", 1)));
        assertEquals(149, loads.stream().filter(load -> load.item().equals("spruce_log")).mapToInt(TimberSearch.Load::count).sum());
        assertNull(TimberSearch.next(remaining, id -> stock.getOrDefault(id, 0), scouts, 16));
        assertEquals(new TimberSearch.Load("mangrove_log", 1),
                TimberSearch.next(remaining, id -> stock.getOrDefault(id, 0), away, 16));
        assertNull(TimberSearch.next(remaining, id -> id.equals("mangrove_log") ? 1 : stock.getOrDefault(id, 0), away, 16));
        assertNull(TimberSearch.next(remaining, id -> id.equals("mangrove_planks") ? 3 : stock.getOrDefault(id, 0), away, 16));
        var cut = CustomSupply.Cut.price("mangrove_slab", 2);
        assertFalse(SchematicMaterials.canCut(cut, Map.of("crafting_table", 1, "spruce_log", 48)));
        assertTrue(SchematicMaterials.canCut(cut, Map.of("crafting_table", 1, "mangrove_log", 1)));
    }
}
