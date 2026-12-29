package dev.olympus.server;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GradedFloorFaceTest {
    @Test void anUnderBankPlankCanUseTheDirtAfterTheBuilderStepsAside() {
        var bench = new ClickBench();
        var cell = ClickBench.CELL;
        var dirt = ClickBench.state("dirt");
        bench.set(cell.below(), dirt);
        bench.set(cell.west().below(), dirt);
        var plank = ClickBench.state("oak_planks");
        var found = new java.util.ArrayList<ClickBench.Shot>();
        bench.shots(new ItemStack(Items.OAK_PLANKS), cell, plank, shot ->
                shot.feet().equals(cell.west()) && shot.state() == plank && found.add(shot));
        assertFalse(found.isEmpty());
        assertTrue(SchematicBuild.retryFloorFace(5, 5, "oak_planks", 0));
        assertTrue(SchematicBuild.retryFloorFace(5, 6, "cobblestone", NearbyWork.PATIENCE - 1));
        assertFalse(SchematicBuild.retryFloorFace(5, 5, "oak_planks", NearbyWork.PATIENCE));
        assertFalse(SchematicBuild.retryFloorFace(5, 5, "oak_stairs", 0));
        assertFalse(SchematicBuild.retryFloorFace(5, 7, "oak_planks", 0));
        assertFalse(SchematicBuild.retryFloorFace(0, 0, "oak_planks", 0));
    }
}
