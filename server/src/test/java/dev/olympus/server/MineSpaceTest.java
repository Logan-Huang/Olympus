package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class MineSpaceTest {
    private static final BlockPos HERE = new BlockPos(-90, 97, 218);
    private static final BlockPos TABLE = HERE.north(), CHEST = HERE.east(2);

    @Test void stackedTablesNeedAnOutputSlotAndOnlyOrdinarySurplusCanMove() {
        var pack = new ArrayList<>(Collections.nCopies(36, new Stack("reserved:tool", 1)));
        pack.set(0, new Stack("cobblestone", 64));
        pack.set(2, new Stack("leaf_litter", 64));
        pack.set(8, new Stack("oak_planks", 37));
        pack.set(23, new Stack("crafting_table", 3));
        pack.set(33, new Stack("cobblestone", 64));
        assertTrue(CraftPlan.prepare("chest", 1, 3, pack).isPresent());
        assertEquals(2, MealPolicy.surplus(pack));
        pack.set(2, new Stack("reserved:leaf_litter", 64));
        assertTrue(Set.of(0, 33).contains(MealPolicy.surplus(pack)));
        pack.set(33, new Stack("reserved:cobblestone", 64));
        assertEquals(-1, MealPolicy.surplus(pack));
    }

    @Test void aBenchAndChestCanTakeBothStraightPathsOnASmallTerrace() {
        var floor = new HashSet<BlockPos>();
        for (var pos : BlockPos.betweenClosed(HERE.offset(-2, 0, -2), HERE.offset(2, 0, 2)))
            floor.add(pos.immutable());
        // Ordinary storage still requires a straight three-block path.
        assertNull(MineSpace.lane(HERE, HERE, floor::contains, p -> true));
        floor.add(HERE.north(3));
        floor.add(HERE.east(3));
        var corner = Vec3.atCenterOf(HERE.south(2).west(2)).add(0, .8, 0);
        assertEquals(corner, MineSpace.lane(HERE, HERE, floor::contains, p -> true, TABLE, CHEST));
        assertNull(MineSpace.lane(HERE, HERE, floor::contains, p -> false, TABLE, CHEST));
        // Neither a hidden shoulder nor a reserved landing may be crossed.
        for (var cell : BlockPos.betweenClosed(HERE.west(2), HERE.south(2))) {
            if (cell.equals(HERE)) continue;
            assertNull(MineSpace.lane(HERE, HERE, c -> floor.contains(c) && !cell.equals(c), p -> true, TABLE, CHEST));
            assertNull(MineSpace.lane(HERE, HERE, floor::contains, p -> true, TABLE, CHEST, cell));
        }
        floor.add(HERE.south(3));
        assertEquals(Vec3.atCenterOf(HERE.south(3)).add(0, .8, 0),
                MineSpace.lane(HERE, HERE, floor::contains, p -> true, TABLE, CHEST));
    }
}
