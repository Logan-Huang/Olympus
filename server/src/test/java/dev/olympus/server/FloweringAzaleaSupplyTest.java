package dev.olympus.server;

import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FloweringAzaleaSupplyTest {
    private static final String SHRUB = "flowering_azalea";

    @BeforeAll static void registry() { ClickBench.start(); }

    @Test void mossyMasonryUnlocksTheShrubWithoutPayingForItOrLocatingIt() {
        var known = Set.copyOf(BlockFamilies.blocks(BlockFamilies.of("mossy_cobblestone")));
        var closed = MaterialGates.shut(known, false, false, item -> false);
        var facts = new MaterialAccess.Facts(known, Map.of("bone", 2, "jungle_log", 1), Set.of("shears"), closed);
        var access = MaterialAccess.of(facts, MaterialGates.skills(List.of()));
        assertEquals(MaterialAccess.State.OBTAINABLE, access.get(SHRUB).state());
        assertEquals(0, access.get(SHRUB).stock());
        assertEquals(List.of(new MaterialOrder.Job(0, "gather", SHRUB, 1, 40)),
                MaterialOrder.of(Map.of(SHRUB, 1), access).jobs());
        var view = new FieldOfView();
        view.fieldSource(ClickBench.state("mossy_cobblestone"), new BlockPos(16, 64, 0), 100);
        view.fieldSource(ClickBench.state("jungle_leaves"), new BlockPos(32, 70, 0), 101);
        assertFalse(view.forage.sighted(SHRUB, 0, 0, MaterialTrip.KNOWN, 102));
    }

    @Test void aFreshFloweringShrubSurvivesAnEarlierMossCheckInTheSameSquare() {
        var view = new FieldOfView();
        var map = view.forage;
        view.fieldSource(ClickBench.state("moss_block"), new BlockPos(320, 64, 0), 100);
        var moss = map.lead(SHRUB, 0, 0, 0, 0, MaterialTrip.KNOWN, 101);
        assertEquals("moss_block", moss.item());
        map.checked(SHRUB, moss, 1800);
        assertFalse(map.sighted(SHRUB, 0, 0, MaterialTrip.KNOWN, 1801));

        // Someone else sees the actual shrub after the first scout left the patch.
        view.fieldSource(ClickBench.state(SHRUB), new BlockPos(322, 65, 0), 1820);
        var shrub = new ForageMap.Patch(SHRUB, 322, 65, 0, 1820);
        var fresh = map.lead(SHRUB, 0, 0, 0, 0, MaterialTrip.KNOWN, 1821);
        assertEquals(shrub, map.lead(SHRUB, 0, 0, 0, 0, MaterialTrip.KNOWN, 4200), "the sighting was recorded");
        map.checked(SHRUB, shrub, 4201);
        assertFalse(map.sighted(SHRUB, 0, 0, MaterialTrip.KNOWN, 4202), "respect an unsuccessful direct check");
        assertEquals(shrub, fresh, "a moss miss must not suppress a later direct sighting");
    }

    @Test void theExactShrubCanBePlantedOnGrassBetweenTheFenceAndHedge() {
        // Wrenstep's drawn garden corner, with the east stance clear before planting the cornflower.
        var bench = new ClickBench();
        var cell = ClickBench.CELL;
        bench.set(cell.below(), ClickBench.state("grass_block"));
        bench.set(cell.east().below(), ClickBench.state("grass_block"));
        bench.set(cell.west(), ClickBench.state("spruce_fence"));
        bench.set(cell.south(), ClickBench.state("spruce_fence"));
        bench.set(cell.north(), ClickBench.state("oak_leaves[persistent=true]"));
        var wanted = ClickBench.state(SHRUB);
        var found = new ArrayList<ClickBench.Shot>();
        bench.shots(new ItemStack(Items.FLOWERING_AZALEA), cell, wanted, shot ->
                shot.feet().equals(cell.east()) && shot.state() == wanted && found.add(shot));
        assertFalse(found.isEmpty());
    }
}
