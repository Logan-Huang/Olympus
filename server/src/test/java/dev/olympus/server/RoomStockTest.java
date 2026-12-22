package dev.olympus.server;

import dev.olympus.server.CraftPlan.Stack;
import dev.olympus.server.HomeChest.Gift;
import dev.olympus.server.RoomStock.Shelf;
import dev.olympus.server.StorageLedger.Entry;
import dev.olympus.server.StorageLedger.Location;
import dev.olympus.server.StorageLedger.Space;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoomStockTest {
    @Test void aMinerKeepsTheBenchFuelChestAndHandlesInMixedWood() {
        assertTrue(RoomStock.keepMineKit(List.of(new Stack("birch_log", 8), new Stack("oak_planks", 16))));
        assertFalse(RoomStock.keepMineKit(List.of(new Stack("birch_log", 9), new Stack("oak_planks", 16))));
    }

    @Test void minersCanStowPartialQuarryStacksAndKeepOrePrivate() {
        var pack = List.of(new Stack("andesite", 12), new Stack("diorite", 64), new Stack("granite", 23),
                new Stack("tuff", 59), new Stack("diamond", 9), new Stack("raw_iron", 14), new Stack("cobblestone", 42));
        for (boolean keep : List.of(true, false)) {
            var gifts = RoomStock.cargo(pack, keep);
            assertEquals(List.of(new Gift("andesite", 12), new Gift("diorite", 64),
                    new Gift("granite", 23), new Gift("tuff", 59)), gifts);
            for (var gift : gifts) assertTrue(TransferPlan.allowed(gift.item()) && RoomStock.canSpare(gift, pack, keep));
        }
    }
    private static final String OAK = "oak_planks";
    private static Shelf bay(int x, int count, int credit, int empty) {
        var at = new Location("minecraft:overworld",x,70,-4);
        var e = new Entry(at,"barrel",1,1,1,true,count==0?Map.of():Map.of(OAK,count),
                credit==0?Map.of():Map.of(OAK,credit),Map.of());
        var space = new Space(empty,count%64==0?Map.of():Map.of(OAK,64-count%64));
        return new Shelf(null,e,space);
    }

    @Test void exactPilesWinAndOverflowRequiresNoSpaceEvenInPartialStacks() {
        var primary=bay(0,61,61,0);
        var second=bay(1,8,8,26);
        var empty=bay(2,0,0,27);
        var shelves=List.of(empty,second,primary);
        assertSame(primary,RoomStock.destination(shelves,OAK));
        assertSame(empty,RoomStock.destination(shelves,"birch_planks"));
        var move=RoomStock.consolidate(shelves);
        assertSame(second,move.from());
        assertSame(primary,move.to());
        assertEquals(new Gift(OAK,3),move.gift());
        var overflow=List.of(empty,second,bay(0,64,64,0));
        assertSame(second,RoomStock.destination(overflow,OAK));
        assertNull(RoomStock.consolidate(overflow));
        assertSame(primary,RoomStock.destination(List.of(primary,bay(3,61,61,26)),OAK));
    }

    @Test void newStorageRequiresWitnessedFullChestsAfterCompaction() {
        var barrel = bay(0,64,64,0);
        var entry = new Entry(barrel.entry().at(),"chest",4,1,1,true,Map.of(OAK,64),Map.of(OAK,64),Map.of());
        var full = new Shelf(null, entry, new Space(0, Map.of()));
        assertFalse(RoomStock.full(List.of()));
        assertFalse(RoomStock.full(List.of(barrel)));
        assertTrue(RoomStock.full(List.of(full, barrel)));
        assertFalse(RoomStock.full(List.of(full, new Shelf(null,entry,null))));
        assertFalse(RoomStock.full(List.of(full, new Shelf(null,entry,new Space(1,Map.of())))));
        assertFalse(RoomStock.full(List.of(new Shelf(null,entry,new Space(0, Map.of(),true)))));
    }

    @Test void sortOnlyWholeCrewPilesAndKeepPrivateSlotsFixed() {
        var at = new Location("minecraft:overworld", 0, 70, 3);
        var items = List.of(new Stack(OAK,51), new Stack("reserved:minecraft:apple",1),
                new Stack("dirt",12), new Stack(OAK,17), new Stack("cobblestone",16), Stack.EMPTY);
        var limits = Collections.nCopies(items.size(), 64);
        var credit = Map.of(OAK,68,"dirt",10,"cobblestone",16);
        var receipt = new Entry(at,"chest",1,1,1,true,StorageLedger.totals(items),credit,StorageLedger.reserved(items));
        var slots = new ArrayList<>(items);
        assertEquals(new SortPlan.Move(3,0,13), SortPlan.household(slots, limits, receipt));
        slots.set(0,new Stack(OAK,64));
        slots.set(3,new Stack(OAK,4));
        assertEquals(new SortPlan.Move(4,0,0), SortPlan.household(slots, limits, receipt));
        Collections.swap(slots,4,0);
        assertEquals(new SortPlan.Move(4,3,60), SortPlan.household(slots, limits, receipt));
        Collections.swap(slots,4,3);
        assertNull(SortPlan.household(slots, limits, receipt));
        assertEquals(items.subList(1,3),slots.subList(1,3));
        slots.set(3,new Stack(OAK,12));
        assertNull(SortPlan.household(slots, limits, receipt));
    }

    @Test void collapseOnlyCrewContributionsAndRequireReinspectionOfUnknownCapacity() {
        var smaller=bay(0,14,3,26);
        var primary=bay(1,16,16,26);
        assertEquals(new Gift(OAK,3),RoomStock.consolidate(List.of(smaller,primary)).gift());
        assertNull(RoomStock.consolidate(List.of(bay(0,14,0,26),primary)));
        var stale=new Shelf(null,primary.entry(),null);
        assertSame(stale,RoomStock.destination(List.of(smaller,stale),OAK));
        assertNull(RoomStock.consolidate(List.of(smaller,stale)));
        var slots=List.of(new Stack(OAK,9),new Stack(OAK,55),new Stack("reserved:minecraft:oak_planks",1));
        assertEquals(64,Space.of(slots).capacity(OAK));
        assertEquals(0,Space.of(slots).capacity("birch_planks"));
    }

    @Test void aLoadedMinerCanOfferEverySurplusStackWithoutTouchedToolsOrSeeds() {
        var pack=new ArrayList<>(Collections.nCopies(36,new Stack("wheat_seeds",64)));
        for(int i=0;i<15;i++)pack.set(i,new Stack(i<8?"cobbled_deepslate":"cobblestone",64));
        assertTrue(RoomStock.loaded(pack));
        assertEquals(List.of(new Gift("cobblestone",64),new Gift("cobbled_deepslate",64)),RoomStock.cargo(pack,true));
        assertTrue(RoomStock.doorHand("cobbled_deepslate"));
        assertFalse(RoomStock.doorHand("reserved:minecraft:cobblestone"));
        assertTrue(RoomStock.loaded(pack.subList(0,3)));
        assertFalse(RoomStock.loaded(pack.subList(0,2)));
        assertFalse(RoomStock.canSpare(new Gift(OAK,64),List.of(new Stack(OAK,64),new Stack(OAK,64)),true));
        assertFalse(RoomStock.canSpare(new Gift("cobblestone",64),
                List.of(new Stack("cobblestone",64),new Stack("reserved:minecraft:cobblestone",64)),false));
    }

    @Test void exactWholeStackMovementsPreserveThePrivateShare() {
        var old=bay(1,66,64,25).entry();
        assertEquals(Map.of(OAK,128),StorageLedger.reconcile(old,2,Map.of(OAK,130),OAK,64));
        assertEquals(Map.of(),StorageLedger.reconcile(old,2,Map.of(OAK,2),OAK,-64));
        assertEquals(Map.of(),StorageLedger.reconcile(old,2,Map.of(OAK,129),OAK,64));
        assertThrows(IllegalArgumentException.class,() -> StorageLedger.reconcile(old,2,Map.of(OAK,131),OAK,65));
    }
}
