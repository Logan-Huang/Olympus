package dev.olympus.server;

import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class SiteGroundTest {
    @Test void narrowAndWidePatchesTrackTheFloorInsteadOfTheBoundingBox() {
        int[] targets = new int[30*9];
        java.util.Arrays.fill(targets,-1);
        java.util.Arrays.fill(targets,120,150,1);
        int wide = 0;
        for (int x=0;x<30;x++) {
            assertTrue(SiteGround.shoulder(x,3,30,9,targets));
            assertFalse(SiteGround.shoulder(x,1,30,9,targets));
            if (SiteGround.shoulder(x,2,30,9,targets)) wide++;
        }
        assertTrue(wide>0 && wide<30);
    }
    @Test void foundationUsesRealSurplusAndDoesNotDropSandIntoACavity() {
        var stock=Map.of("sand",3,"snowball",4,"grass_block",1);
        assertEquals("snow_block",SiteGround.fill("snow",true,stock,Map.of()));
        assertEquals("dirt",SiteGround.fill("snow",true,stock,Map.of("snowball",1)));
        assertEquals("sand",SiteGround.fill("sand",true,stock,Map.of()));
        assertEquals("dirt",SiteGround.fill("sand",false,stock,Map.of()));
        assertEquals("dirt",SiteGround.fill("sand",true,stock,Map.of("sand",3)));
        assertEquals("grass_block",SiteGround.fill("grass_block",true,stock,Map.of()));
        assertEquals("dirt",SiteGround.fill("grass_block",true,Map.of(),Map.of()));
    }

    @Test void onlyEdgeConnectedUnusedColumnsKeepTerrain() {
        int[] targets=new int[5*5*4];
        java.util.Arrays.fill(targets,-1);
        for (int i : new int[]{7,11,13,17}) targets[i+25]=0;
        targets[75]=1; // high eave
        var outside=SiteGround.exterior(5,5,targets);
        assertFalse(outside.get(12));
        assertFalse(outside.get(11));
        assertTrue(outside.get(0));
        assertEquals(20,outside.cardinality());
    }
}
