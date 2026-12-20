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
