package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.FieldHelp.BenchWood;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.olympus.server.VillageWork.FieldWork.*;
import static org.junit.jupiter.api.Assertions.*;

final class FieldHelpTest {
    private static KitchenGarden terrace(int x) {
        var garden = new KitchenGarden();
        var site = new RiversideGarden.Site(new BlockPos(x, 72, 12), Direction.SOUTH, true);
        garden.restore(site.plots().stream().map(p -> new FieldNotes.Point(p.getX(), p.getY(), p.getZ())).toList(), true);
        assertEquals(site, garden.site());
        return garden;
    }

    @Test void aHelperHoldsOneAisleAndAReportedPlotIsNotAConfirmedHarvest() {
        var near = terrace(8);
        var far = terrace(32);
        near.dispatch(100);
        assertFalse(near.available(299));
        assertTrue(far.worthChecking(120));
        assertTrue(near.available(300));
        assertFalse(near.worthChecking(300));
        assertTrue(near.worthChecking(3700));
        assertFalse(new KitchenGarden().available(3700));
    }

    @Test void aLoafComesBeforeFertilizingAndAnEmptyReportComesLast() {
        assertTrue(HARVEST.compareTo(FEED) > 0);
        assertTrue(FEED.compareTo(CHECK) > 0);
        assertEquals(HARVEST, VillageWork.fieldWork(3, 0, true, true, true));
        assertEquals(HARVEST, VillageWork.fieldWork(2, 1, false, true, false));
        assertEquals(FEED, VillageWork.fieldWork(2, 0, true, true, true));
        assertEquals(CHECK, VillageWork.fieldWork(2, 0, false, true, true));
        assertEquals(NONE, VillageWork.fieldWork(3, 0, false, false, false));
        assertEquals(NONE, VillageWork.fieldWork(0, 3, false, true, false));
    }

    @Test void borrowingRequiresALocalRipeLoafEvenWhenTheFieldIsDueForInspection() {
        assertTrue(terrace(8).worthChecking(200));
        assertFalse(VillageWork.borrowForHarvest(4, 0, 0));
        assertFalse(VillageWork.borrowForHarvest(4, 2, 0));
        assertTrue(VillageWork.borrowForHarvest(4, 3, 0));
        assertTrue(VillageWork.borrowForHarvest(9, 1, 2));
        assertFalse(VillageWork.borrowForHarvest(10, 6, 0));
        assertFalse(VillageWork.borrowForHarvest(65 * 65, 6, 0));
        assertFalse(VillageWork.borrowForHarvest(4, 6, 3));
    }

    private final Agent helper = new Agent("Atlas", "Atlas");

    @Test void onePlainLogFundsExactlyOneTableWithoutMixingInOtherBoards() {
        var before = List.of(new Stack("birch_planks", 2), new Stack("oak_log", 1), new Stack("wheat", 3));
        var quote = BenchWood.quote(helper, before);
        assertEquals(new BenchWood(helper, "oak_log", "oak_planks"), quote);
        var mill = quote.mill();
        var boards = CraftPlan.prepare(mill.recipe(), mill.times(), 2, mill.inputs(before)).orElseThrow().getFirst();
        assertEquals(new CraftPlan("oak_planks", 4, List.of(new CraftPlan.Transfer(1, 0))), boards);
        var table = quote.table();
        var after = List.of(before.getFirst(), new Stack(boards.output(), boards.amount()), before.getLast());
        var paid = CraftPlan.prepare(table.recipe(), table.times(), 2, table.inputs(after)).orElseThrow().getFirst();
        assertEquals("crafting_table", paid.output());
        assertEquals(1, paid.amount());
        assertEquals(List.of(1, 1, 1, 1), paid.transfers().stream().map(CraftPlan.Transfer::inventorySlot).toList());
        var changed = List.of(new Stack("birch_planks", 4), new Stack("oak_planks", 3));
        assertTrue(CraftPlan.prepare(table.recipe(), 1, 2, table.inputs(changed)).isEmpty());
    }

    @Test void aChangedLogOrNonpayableSourceCannotStandInForTheQuotedCut() {
        var oak = BenchWood.quote(helper, List.of(new Stack("oak_log", 1)));
        assertNotEquals(oak, BenchWood.quote(helper, List.of(new Stack("birch_log", 1))));
        for (var id : List.of("reserved:minecraft:oak_log", "bamboo_block", "stripped_oak_log", "oak_wood", "oak_planks"))
            assertNull(BenchWood.quote(helper, List.of(new Stack(id, 3))), id);
        assertNull(BenchWood.quote(helper, List.of(new Stack("oak_wood", 1), new Stack("oak_log", 1))));
    }

    @Test void anUnfinishedCourseOrNewDeliveryCanVetoTheCutAndTheTable() {
        var log = List.of(new Stack("oak_log", 1));
        var boards = List.of(new Stack("oak_planks", 4));
        var wood = BenchWood.quote(helper, log);
        var yard = new CrewBalance.Site(9, 5, Map.of("glass_pane", 1),
                Map.of("spruce_log", 117, "mangrove_slab", 2, "glass_pane", 1), Map.of(), Map.of(), false);
        assertTrue(wood.spare(log, yard));
        assertTrue(wood.spare(boards, yard));
        assertFalse(wood.spare(List.of(log.getFirst(), new Stack("glass_pane", 1)), yard));
        assertFalse(wood.spare(List.of(log.getFirst(), new Stack("mangrove_log", 1)), yard));
        for (var item : List.of("oak_log", "stripped_oak_log", "oak_stairs", "crafting_table", "hay_block")) {
            var changed = new CrewBalance.Site(9, 5, Map.of(), Map.of(item, 1), Map.of(), Map.of(), false);
            assertFalse(wood.spare(log, changed), item);
            assertFalse(wood.spare(boards, changed), item);
        }
    }

    @Test void budgetForBreadBenchAndRealPickups() {
        assertEquals(4, VillageWork.harvestSlots(false, 0, 0, 0));
        assertEquals(3, VillageWork.harvestSlots(false, 0, 6, 0));
        assertEquals(3, VillageWork.harvestSlots(false, 1, 0, 1));
        assertEquals(2, VillageWork.harvestSlots(false, 1, 3, 0));
        assertEquals(1, VillageWork.harvestSlots(false, 1, 3, 1));
        assertEquals(3, VillageWork.harvestSlots(false, 1, 64, 0));
        assertEquals(1, VillageWork.harvestSlots(true, 1, 3, 0));
        assertEquals(2, VillageWork.harvestSlots(true, 2, 3, 0));
    }

    @Test void extraBreadNeedsBothCollectedWheatAndAnotherVisibleBatch() {
        assertFalse(FieldHelp.secondLoaf(3, 3, 0));
        assertFalse(FieldHelp.secondLoaf(2, 4, 2));
        assertFalse(FieldHelp.secondLoaf(3, 2, 3));
        assertTrue(FieldHelp.secondLoaf(3, 3, 3));
        assertTrue(FieldHelp.secondLoaf(4, 2, 4));
        assertTrue(FieldHelp.secondLoaf(5, 1, 5));
        assertFalse(FieldHelp.secondLoaf(6, 1, 5));
        assertFalse(FieldHelp.secondLoaf(5, 1, GardenLayout.HOE));
    }
}
