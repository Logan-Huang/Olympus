package dev.olympus.server;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CustomHouseTest {
    // Also asserted by desktop/test/customLayout.test.ts over the actual export, minus implicit parts.
    @Test void exactStudioFootprints() {
        verify(19,34,3628,641266016,147);
        verify(34,19,3467,349023626,131);
        verify(64,64,21435,36843487,909);
        verify(8,7,343,-321439193,11);
    }

    @Test void hallKeepsVerticalSupportsReachableAndAislesClearUntilFitOut() {
        for (String style : List.of("hearth","briarwest","tide")) {
            var hall=CustomHouse.create(style,19,34,"spruce",null,null);
            var placed=new HashSet<CustomHouse.Local>();
            int ceiling=0,posts=0,furniture=0;
            for(int index:hall.order()) {
                var b=hall.cells().get(index);
                if (b.y()==4 && b.role().equals("roof")) ceiling++;
                if (b.role().equals("wall") && (b.x()!=0 || b.z()!=1)) {
                    assertEquals(19*34-1,ceiling);
                    assertEquals(0,furniture);
                    if (b.item().equals("spruce_log")) {
                        assertTrue(placed.contains(new CustomHouse.Local(b.x(),b.y()-1,b.z())));
                        posts++;
                    }
                }
                if (b.role().equals("furniture")) {
                    assertTrue(posts>0);
                    furniture++;
                }
                if (b.role().equals("door")) assertEquals(147,furniture);
                placed.add(new CustomHouse.Local(b.x(),b.y(),b.z()));
            }
            assertEquals(147,furniture);
        }
    }

    private static void verify(int w,int d,int count,int hash,int furniture) {
        var plan=CustomHouse.create("tidewest",w,d,"spruce",new Protocol.Finish("sandstone","deepslate_tiles"),
                new Protocol.StudioDecor("rose","grand","rose"));
        var unique=new HashSet<Integer>();
        var keys=new StringBuilder();
        for(var b:plan.cells()) {
            int pos=b.x()+64*(b.z()+64*b.y());
            assertTrue(b.x()>=0 && b.x()<w && b.z()>=0 && b.z()<d && unique.add(pos));
            assertFalse(b.item().startsWith("oak_"));
            assertEquals(b.item(),b.state().split("\\[")[0]);
            assertTrue(b.y()>0 || b.item().equals("sandstone") || b.item().equals("spruce_planks"));
            if(b.item().equals("white_bed")) assertTrue(unique.add(pos+1));
            if(b.role().equals("door")) assertTrue(unique.add(pos+4096));
            keys.append(b.x()).append(',').append(b.y()).append(',').append(b.z()).append(',').append(b.state()).append('\n');
        }
        assertTrue(plan.cost().containsKey("deepslate_tile_stairs") && plan.cost().containsKey("spruce_door"));
        assertEquals(count,plan.cost().values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(count,plan.cells().size());
        assertEquals(hash,keys.toString().hashCode());
        assertEquals(furniture,plan.preview().room().planned());
        assertEquals(0,plan.preview().room().installed());
        assertEquals(w*d,plan.cells().stream().filter(b->b.role().equals("floor")).count());
        assertEquals(count,new HashSet<>(plan.order()).size());
    }

    @Test void customPreviewReplacesOnlyTheSelection(@TempDir Path config) throws Exception {
        try(var library=new BlueprintLibrary(config)) {
            library.house("hearth",7,7,"oak",0);
            assertNotNull(library.selection());
            library.house("hearth",19,34,"spruce",0);
            assertNull(library.selection());
            assertTrue(library.loading());
            for(int i=0;i<500 && library.loading();i++) {
                Thread.sleep(5);
                library.poll();
            }
            assertEquals(19,library.custom().width());
            assertTrue(library.hasPlan());
            library.clear();
            assertNull(library.custom());
            assertFalse(library.hasPlan());
            for(int invalid:List.of(6,65)) assertThrows(IllegalArgumentException.class,
                    ()->library.house("tide",invalid,19,"oak",0));
            assertThrows(IllegalArgumentException.class,()->library.house("hearth",19,34,"oak",-1));
        }
    }
}
